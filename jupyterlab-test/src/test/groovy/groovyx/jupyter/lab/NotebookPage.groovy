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
package groovyx.jupyter.lab

import geb.Page
import geb.navigator.Navigator
import org.openqa.selenium.Keys

/** A notebook on a page of its own. What depends on how JupyterLab builds its pages is all here. */
class NotebookPage extends Page {
    // it says "No Kernel" at first
    static at = { cells && kernelName.text().startsWith('Groovy ') && kernelStatus == 'Idle' }

    static content = {
        cells { $('.jp-Notebook .jp-CodeCell') }
        kernelName { $('.jp-Toolbar-kernelName') }
        kernelIcon { $('.jp-Notebook-ExecutionIndicator') }
        stopButton(wait: true) { $('[data-command="notebook:interrupt-kernel"]') }
        completions(wait: true) { $('.jp-Completer:not(.lm-mod-hidden) .jp-Completer-match') }
        sliderHandle(wait: true) { $('.noUi-handle') }
        sliderValue { $('.widget-readout') }
        canvas(wait: true) { $('.jp-Notebook canvas') }
        clearButton(wait: true) { $('.jp-Notebook button', text: 'Clear') }
        hiddenBox(required: false) { $('.widget-text input') }
        debuggerButton(wait: true) { $('.jp-DebuggerBugButton:not([aria-disabled="true"])') }
        debuggerTab(wait: true) { $('.jp-SideBar.jp-mod-right .lm-TabBar-tab[data-id="jp-debugger-sidebar"]') }
        callStack(required: false) { $('.jp-DebuggerCallstack') }
        variables(required: false) { $('.jp-DebuggerVariables .jp-TreeView > .jp-TreeItem') }
    }

    String getKernelStatus() { kernelIcon.attr('data-status')?.capitalize() }

    /** Starts a cell, counting from 0. */
    void start(int index) {
        focus(index)
        interact { keyDown(Keys.SHIFT); sendKeys(Keys.ENTER); keyUp(Keys.SHIFT) }
    }

    /** Runs a cell and waits until it's done. */
    void run(int index) {
        start(index)
        waitFor { prompt(index) ==~ /\[\d+]:/ }
    }

    String prompt(int index) { cells[index].find('.jp-InputPrompt').text() }

    Navigator output(int index) { cells[index].find('.jp-OutputArea-output') }

    /** What a cell shows in red: an error, or anything it wrote to stderr. */
    String red(int index) { cells[index].find('[data-mime-type="application/vnd.jupyter.stderr"]')*.text().join('\n') }

    /** The Variables panel's names and values, for those at the top. */
    Map<String, String> getListed() {
        variables.collectEntries { [it.children('.jp-DebuggerVariables-name').text(), it.children('.jp-DebuggerVariables-detail').text()] }
    }

    /** What's running in a paused cell, the innermost first. */
    List<String> getFrames() { $('.jp-DebuggerCallstackFrame-name')*.text() }

    /** The line it's paused at. */
    String getPausedLine() { $('.jp-DebuggerEditor-highlight').text()?.trim() }

    /** Clicks one of the buttons above the call stack: continue, next, stepIn or stepOut. */
    void debug(String command) { $("[data-command=\"debugger:$command\"]").find { it.displayed }.click() }

    /** Whether there's a breakpoint's dot to be seen. Each cell has one that's hidden, to keep its place. */
    boolean isDotted() { $('.cm-breakpoint-icon').any { it.displayed } }

    /** Clicks to the left of a line's number, counting from 1, where JupyterLab puts breakpoints. */
    void clickBeside(int index, int line) {
        // the first is hidden, to keep the column's width
        def beside = { cells[index].find('div.cm-breakpoint-gutter > .cm-gutterElement') }
        waitFor { beside().size() > line }
        beside()[line].click()
    }

    /** Presses the triangle above the breakpoints, and picks the only kind of error there. */
    void pauseOnErrors() {
        $('jp-button.jp-PauseOnExceptions').click()
        waitFor { $('.jp-PauseOnExceptions-menu .lm-Menu-item').displayed }
        $('.jp-PauseOnExceptions-menu .lm-Menu-item').click()
        waitFor { $('jp-button.jp-PauseOnExceptions').attr('aria-pressed') == 'true' }
    }

    /** Puts the cursor at the end of a line of a cell, counting from 1. */
    void focusLine(int index, int line) {
        cells[index].find('.cm-line')[line - 1].click()
        type Keys.END
    }

    String source(int index) { cells[index].find('.cm-content').text() }

    /** Puts the cursor in a cell, at the end of a line. */
    void focus(int index) {
        cells[index].find('.cm-content').click()
        type Keys.END
    }

    void type(CharSequence keys) { interact { sendKeys(keys) } }
}
