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

import geb.spock.GebReportingSpec
import org.openqa.selenium.Keys
import spock.lang.AutoCleanup
import spock.lang.Shared

/** What someone sees in JupyterLab, which the kernel's own tests can't tell. A cell can be done just before its output is drawn, so wait for that. */
class JupyterLabSpec extends GebReportingSpec {
    @Shared @AutoCleanup JupyterLab lab = new JupyterLab()

    def setupSpec() { lab.start() }

    private NotebookPage open(String name, String... cells) {
        browser.go lab.notebook(name, cells as List)
        browser.at NotebookPage
    }

    def 'results show as text and as a table'() {
        given:
        def notebook = open('results', '6 * 7',
                "[[name: 'Groovy', born: 2003], [name: 'Java', born: 1995]]",
                "assert 'groovy'.size() == 5")

        when:
        3.times { notebook.run(it) }

        then:
        waitFor { notebook.output(0).text() == '42' }
        waitFor { notebook.output(1).find('th')*.text().containsAll(['name', 'born']) }
        waitFor { notebook.output(1).find('td')*.text().containsAll(['Groovy', '2003', 'Java', '1995']) }

        and: 'the power assertion'
        waitFor { notebook.red(2).contains("assert 'groovy'.size() == 5") }
    }

    def 'moving a slider runs its code again'() {
        given:
        def notebook = open('slider', "profile 'widgets'", "interact(n: 1..10) { n -> (1..n).collect { [n: it, squared: it ** 2] } }")
        notebook.run(0)
        notebook.run(1)
        def rows = { notebook.cells[1].find('table tbody tr').size() }
        def before = waitFor { notebook.sliderValue.text() } as int

        expect:
        waitFor { rows() == before }

        when:
        interact { dragAndDropBy(notebook.sliderHandle, 60, 0) }

        then:
        waitFor { notebook.sliderValue.text() as int > before }
        waitFor { rows() == notebook.sliderValue.text() as int }
    }

    def 'drawing on a pad runs its code with the strokes'() {
        given:
        def notebook = open('pad', "profile 'widgets'", '''\
            interact(drawing: pad(size: 200, strokes: [[[0, 0], [9, 9]]])) { strokes ->
                strokes.collect { "from ${it[0]} to ${it[-1]}" }.join(', ') ?: 'nothing'
            }'''.stripIndent())
        2.times { notebook.run(it) }
        def result = { notebook.cells[1].find('pre')*.text().join(' ') }

        expect:
        waitFor { result().contains('from [0, 0] to [9, 9]') }
        !notebook.hiddenBox.displayed

        when:
        notebook.clearButton.click()

        then:
        waitFor { result().contains('nothing') }

        when: 'from the middle'
        interact { dragAndDropBy(notebook.canvas, 60, 0) }

        then:
        waitFor { result() ==~ /(?s).*from \[(99|100|101), (99|100|101)\] to \[1(59|60|61), (99|100|101)\].*/ }

        when: 'a second stroke'
        interact { dragAndDropBy(notebook.canvas, 0, 40) }

        then:
        waitFor { result().count('from') == 2 }
    }

    def 'Tab completes a name from an earlier cell'() {
        given:
        def notebook = open('completion', "greeting = 'hello'; greetings = [greeting] * 3", 'greet')
        notebook.run(0)

        when:
        notebook.focus(1)
        notebook.type Keys.TAB

        then:
        waitFor { notebook.completions*.text().containsAll(['greeting', 'greetings']) }

        when:
        notebook.type Keys.ENTER

        then:
        waitFor { notebook.source(1) == 'greeting' }

        when:
        notebook.run(1)

        then:
        waitFor { notebook.output(1).text() == 'hello' }
    }

    def 'the stop button stops an endless loop, and the session goes on'() {
        given:
        def notebook = open('interrupt', 'x = 41', "println 'round and round'\nwhile (true) { }", 'x + 1')
        notebook.run(0)

        when:
        notebook.start(1)

        then:
        waitFor { notebook.output(1).text()?.contains('round and round') }
        notebook.prompt(1) == '[*]:'

        when:
        notebook.stopButton.click()

        then:
        waitFor { notebook.red(1).contains('Execution interrupted') }

        when:
        notebook.run(2)

        then:
        waitFor { notebook.output(2).text() == '42' }
    }

    def 'the Variables panel lists the variables, and keeps up with the cells'() {
        given:
        def notebook = open('variables', "rate = 0.25\npeople = [[name: 'Ada', born: 1815]]\ndef twice(n) { n * 2 }", 'rate = twice(rate)')

        when:
        notebook.debuggerButton.click()
        if (!notebook.variables.displayed) notebook.debuggerTab.click()
        notebook.run(0)

        then: 'without the method'
        waitFor { notebook.listed.keySet() == ['people', 'rate'] as Set }
        waitFor { notebook.listed.rate == '0.25' }
        waitFor { notebook.listed.people.contains('Ada') }

        when:
        notebook.run(1)

        then:
        waitFor { notebook.listed.rate == '0.50' }
    }

    def 'a cell pauses at a breakpoint, and goes on a step at a time'() {
        given:
        def notebook = open('breakpoints', """\
            def scale(n) {
                def scaled = n * 10

                scaled + 1
            }
            [1, 2].collect {
                scale(it)
            }""".stripIndent(), 'scale(5)')
        notebook.debuggerButton.click()
        waitFor { notebook.debuggerButton.attr('aria-pressed') == 'true' }

        when: 'it goes to the next line with something to run'
        notebook.clickBeside(0, 1)
        waitFor { notebook.dotted }
        if (!notebook.callStack.displayed) notebook.debuggerTab.click()
        notebook.start(0)

        then:
        waitFor { notebook.frames == ['scale', 'closure', 'cell'] }
        waitFor { notebook.pausedLine == 'def scaled = n * 10' }
        waitFor { notebook.listed == [n: '1'] }
        notebook.prompt(0) == '[*]:'

        when:
        notebook.debug('next')

        then:
        waitFor { notebook.pausedLine == 'scaled + 1' }
        waitFor { notebook.listed == [n: '1', scaled: '10'] }

        when:
        notebook.debug('next')

        then: 'the closure again, for the next number'
        waitFor { notebook.frames == ['closure', 'cell'] }
        waitFor { notebook.pausedLine == 'scale(it)' }
        waitFor { notebook.listed.it == '2' }

        when: 'to the breakpoint, and then to the end'
        notebook.debug('continue')
        waitFor { notebook.listed == [n: '2'] }
        notebook.debug('continue')

        then:
        waitFor { notebook.output(0).text() == '[11, 21]' }
        waitFor { !notebook.frames }

        when: 'another cell calls it'
        notebook.start(1)

        then:
        waitFor { notebook.listed == [n: '5'] }

        when:
        notebook.stopButton.click()

        then:
        waitFor { notebook.red(1).contains('Execution interrupted') }
        waitFor { !notebook.frames }
    }

    def 'a cell pauses when a condition is true, and at an error'() {
        given:
        def notebook = open('errors', """\
            def share(sum, people) {
                sum.intdiv(people)
            }
            [4, 3, 0].collect { n ->
                share(12, n)
            }""".stripIndent())
        notebook.debuggerButton.click()
        waitFor { notebook.debuggerButton.attr('aria-pressed') == 'true' }
        notebook.clickBeside(0, 5)
        waitFor { notebook.dotted }
        if (!notebook.callStack.displayed) notebook.debuggerTab.click()
        notebook.pauseOnErrors()

        when: "a condition is added and the cell run at once, before JupyterLab says where the dot is"
        notebook.focusLine(0, 5)
        notebook.type(' // pause if n == 3')
        notebook.start(0)

        then:
        waitFor { notebook.frames == ['closure', 'cell'] }
        waitFor { notebook.listed == [n: '3'] }

        when:
        notebook.debug('continue')

        then:
        waitFor { notebook.frames == ['share', 'closure', 'cell'] }
        waitFor { notebook.pausedLine == 'sum.intdiv(people)' }
        waitFor { notebook.listed == [sum: '12', people: '0'] }
        waitFor { notebook.red(0).contains('ArithmeticException: / by zero') }

        when:
        notebook.debug('continue')

        then:
        waitFor { !notebook.frames }
        waitFor { notebook.red(0).contains('share(Cell') }
    }
}
