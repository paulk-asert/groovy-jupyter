/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */
// Jupyter's own sliders, checkboxes, dropdowns and text boxes, with interact (needs the ipywidgets extension)
//
//   interact(n: 1..25) { n -> "$n squared is ${n * n}" }
//
// Each control's kind follows from its value: a range is a slider, a boolean a checkbox, a list a
// dropdown and a string a text box. For where a slider starts, use slider(5, 1..25). The closure
// gets the controls' values in order, and runs again whenever one changes. What it returns, prints
// or displays (a table, displayVegaLite, ...) replaces what it showed before.
//
// The widgets are the ones ipywidgets has, drawn by its frontend extension: this profile has no
// JavaScript of its own. JupyterLab and Notebook get the extension with pip install
// jupyterlab_widgets; VS Code and Colab have it.
provides 'slider', 'interact'

// %%
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.dflib.jjava.jupyter.kernel.display.DisplayData

class WidgetSlider {
    Number start
    Range range
}

class JupyterWidget {
    def channel // one of groovyx.jupyter.SessionComms
    Map state
    Closure changed

    /** Opens the frontend's widget {@code name}, e.g. IntSlider, with {@code state} (its ipywidgets traits). */
    static JupyterWidget open(String name, Map state, String module = 'controls', String version = '2.0.0') {
        def widget = new JupyterWidget(state: [
                _model_name: name + 'Model', _model_module: '@jupyter-widgets/' + module, _model_module_version: version,
                _view_name: name + 'View', _view_module: '@jupyter-widgets/' + module, _view_module_version: version] + state)
        widget.channel = BaseKernel.notebookKernel().commManager.open('jupyter.widget',
                [state: widget.state, buffer_paths: []], [version: '2.1.0']) { Map message -> widget.received(message) }
        widget
    }

    String getReference() { 'IPY_MODEL_' + channel.id }

    void update(Map changes) {
        state.putAll(changes)
        channel.send(method: 'update', state: changes, buffer_paths: [])
    }

    void received(Map message) {
        if (message.method == 'update') {
            state.putAll(message.state)
            changed?.call()
        } else if (message.method == 'request_state') { // from a page that was reloaded
            channel.send(method: 'update', state: state, buffer_paths: [])
        }
    }
}

// %%
import org.dflib.jjava.jupyter.kernel.BaseKernel
import org.dflib.jjava.jupyter.kernel.display.DisplayData

def slider(Number start, Range range) { new WidgetSlider(start: start, range: range) }

/** A control for {@code value}: the widget, and a closure that reads its value. */
private List widgetControl(String name, value) {
    def common = [description: name, layout: JupyterWidget.open('Layout', [:], 'base').reference]
    if (value instanceof Range) {
        def whole = value.from instanceof Integer && value.to instanceof Integer
        value = new WidgetSlider(range: value, start: whole ? value.from + (value.to - value.from).intdiv(2) : (value.from + value.to) / 2)
    }
    switch (value) {
        case WidgetSlider:
            def (from, to) = [value.range.from, value.range.to]
            if (!(from instanceof Number)) throw new IllegalArgumentException("$name: a slider needs a range of numbers, not $value.range")
            def step = value.range instanceof NumberRange ? value.range.stepSize : null
            def traits = [min: from, max: to, value: value.start, continuous_update: true, readout: true, orientation: 'horizontal'] + common
            if ([from, to, value.start, step ?: 1].every { it instanceof Integer || it instanceof Long }) {
                def widget = JupyterWidget.open('IntSlider', traits + [step: step ?: 1, readout_format: 'd'])
                return [widget, { -> widget.state.value as int }]
            }
            def widget = JupyterWidget.open('FloatSlider', traits + [step: step ?: (to - from) / 100, readout_format: '.2f'])
            return [widget, { -> widget.state.value as double }]
        case Boolean:
            def widget = JupyterWidget.open('Checkbox', [value: value, indent: true] + common)
            return [widget, { -> widget.state.value as boolean }]
        case Collection:
            def choices = value.toList()
            if (!choices) throw new IllegalArgumentException("$name: nothing to choose from")
            def widget = JupyterWidget.open('Dropdown', [_options_labels: choices*.toString(), index: 0] + common)
            return [widget, { -> choices[(widget.state.index ?: 0) as int] }]
        case CharSequence:
            def widget = JupyterWidget.open('Text', [value: value.toString(), continuous_update: false] + common)
            return [widget, { -> widget.state.value as String }]
        default:
            throw new IllegalArgumentException("$name: no control for a ${value?.getClass()?.simpleName}; use a range, boolean, list or string")
    }
}

/**
 * What a page without widgets, such as GitHub, can show of {@code outputs}: the first picture or table, or
 * else the text. Frontends with widgets prefer those.
 */
private void addFirstLook(DisplayData data, List<Map> outputs, String title) {
    for (output in outputs) {
        // not a chart drawn by a script, which would be a gap on such a page
        def pictures = output.data.findAll { mime, content ->
            mime.startsWith('image/') || (mime.startsWith('text/') && mime != 'text/plain' && !content.toString().contains('<script'))
        }
        if (pictures) {
            pictures.each { mime, content ->
                data.putData(mime, content)
                def details = output.metadata?.get(mime)
                if (details) data.putMetaData(mime, details)
            }
            return
        }
    }
    def text = outputs.collect { it.text ?: it.data?.get('text/plain') ?: '' }.join('')
    data.putData('text/plain', text ? "$title\n$text".toString() : title)
}

def interact(Map controls, Closure body) {
    def kernel = BaseKernel.notebookKernel()
    def layout = JupyterWidget.open('Layout', [:], 'base').reference
    def made = controls.collect { name, value -> widgetControl(name.toString(), value) }
    def run = { -> kernel.capture { body.call(*made.collect { it[1].call() }) } }
    def first = run()
    def output = JupyterWidget.open('Output', [outputs: first, msg_id: '', layout: layout], 'output', '1.0.0')
    made.each { widget, read -> widget.changed = { -> output.update(outputs: run()) } }
    def box = JupyterWidget.open('VBox', [children: made.collect { it[0].reference } + output.reference, layout: layout])
    def title = "<interactive: ${controls.keySet().join(', ')}>".toString()
    def data = new DisplayData(title)
    addFirstLook(data, first, title)
    data.putData('application/vnd.jupyter.widget-view+json', [version_major: 2, version_minor: 0, model_id: box.channel.id])
    kernel.display(data)
    null
}
'interact(n: 1..25) { n -> ... } shows a slider and what the closure makes of it'
