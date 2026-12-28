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

    String source(int index) { cells[index].find('.cm-content').text() }

    /** Puts the cursor in a cell, at the end of a line. */
    void focus(int index) {
        cells[index].find('.cm-content').click()
        type Keys.END
    }

    void type(CharSequence keys) { interact { sendKeys(keys) } }
}
