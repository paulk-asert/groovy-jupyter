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

// Records the demos: types each cell of a demo script into a real JupyterLab, runs it, and makes a
// GIF of the result. See README.md for how to run it and the format of a demo script.
@GrabResolver(name = 'apache-snapshots', root = 'https://repository.apache.org/content/repositories/snapshots/')
@Grab('org.apache.groovy.geb:geb-playwright:8.0.2-SNAPSHOT')
@Grab('org.seleniumhq.selenium:selenium-support:4.27.0')
// Geb asks for the Groovy it was built with, which would clash with the one running this
@GrabExclude('org.apache.groovy:groovy')
@GrabExclude('org.apache.groovy:groovy-xml')
@GrabExclude('org.apache.groovy:groovy-templates')
@GrabExclude('org.apache.groovy:groovy-json')
@GrabExclude('org.apache.groovy:groovy-macro')
@GrabExclude('org.apache.groovy:groovy-test')
import com.google.gson.JsonObject
import com.microsoft.playwright.Keyboard
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import geb.Browser
import geb.playwright.PlaywrightDriver
import groovy.json.JsonOutput

import java.util.function.BooleanSupplier

def options = [jupyter: 'jupyter lab', kernel: 'groovy', out: null, format: 'gif'], demos = []
def given = args.toList()
while (given) {
    def arg = given.remove(0)
    if (!arg.startsWith('--')) {
        demos << new File(arg)
    } else if (options.containsKey(arg - '--') && given) {
        options[arg - '--'] = given.remove(0)
    } else {
        println """usage: groovy record.groovy [options] [demo.groovy ...]
  --jupyter 'jupyter lab'  the command that starts JupyterLab
  --kernel groovy          the kernel to run the demos with, but for one which names its own
  --out dir                where the recordings go (default: beside this script)
  --format gif             gif or mp4"""
        return
    }
}
def here = new File(getClass().protectionDomain.codeSource.location.toURI()).parentFile
def out = options.out ? new File(options.out) : here
def scripts = demos ?: here.listFiles().findAll { it.name.endsWith('.groovy') && it.name != 'record.groovy' }.sort()

class Demo {
    static final int WIDTH = 640
    static final BigDecimal LONGEST_PAUSE = 0.6 // seconds nothing changes, e.g. as a cell compiles
    String name
    Map options = [height: '520']
    List<Map> cells = []

    static Demo read(File file) {
        def demo = new Demo(name: file.name - '.groovy')
        file.eachLine { line ->
            def settings = { it.trim().split(/\s+/).findAll().collectEntries { def (k, v) = it.split('=', 2) as List; [k, v] } }
            if (line.startsWith('// %demo')) demo.options += settings(line - '// %demo')
            else if (line.startsWith('// %%')) demo.cells << [options: settings(line - '// %%'), lines: []]
            else if (demo.cells) demo.cells[-1].lines << line
        }
        demo.cells.each { cell -> while (cell.lines && !cell.lines[-1].trim()) cell.lines.remove(cell.lines.size() - 1) }
        demo
    }

    int getHeight() { options.height as int }
}

class Recorder {
    // the bottom of the page that isn't in the recording: Chrome leaves off the height of its own toolbars
    static final int UNSEEN = 120
    // hides JupyterLab's own furniture, and draws a pointer, which a browser under test doesn't show
    static final String PAGE_SETUP = """
        const style = document.createElement('style')
        style.textContent = `#top-panel-wrapper, #menu-panel-wrapper, #jp-top-panel, #top-panel, #menu-panel, #jp-main-statusbar,
            #spacer-widget-top, #jp-left-stack, #jp-right-stack, .jp-Toolbar, .jp-SideBar, .jp-cell-toolbar, .jp-Notebook-footer,
            .jp-Collapser, .Toastify, .lm-TabBar, .lm-MenuBar, .demo-hidden {display: none !important}
            #demo-pointer {position: fixed; z-index: 99999; pointer-events: none; width: 14px; height: 14px; border-radius: 50%;
            background: #e6006688; border: 2px solid #e60066; display: none}`
        document.head.append(style)
        const pointer = document.createElement('div')
        pointer.id = 'demo-pointer'
        document.body.append(pointer)
        addEventListener('mousemove', e => { pointer.style.left = e.clientX - 8 + 'px'; pointer.style.top = e.clientY - 8 + 'px' }, true)
    """
    String base, token, kernel
    File work, out
    String format

    void record(Demo demo) {
        def notebook = "${demo.name}.ipynb"
        new File(work, "notebooks/$notebook").text = JsonOutput.toJson([nbformat: 4, nbformat_minor: 5,
                metadata: [kernelspec: [name: demo.options.kernel ?: kernel, display_name: 'Groovy', language: 'groovy']],
                cells: [[id: 'first', cell_type: 'code', source: '', metadata: [:], outputs: [], execution_count: null]]])
        def driver = PlaywrightDriver.create {
            channel = 'chrome' // the one that's installed, so there's no browser to download
            viewportWidth = Demo.WIDTH
            viewportHeight = demo.height
            launchArgs = ['--enable-unsafe-swiftshader', '--use-angle=swiftshader'] // WebGL without a GPU, for 3D charts
        }
        def browser = new Browser(driver: driver)
        def frames = new File(work, demo.name)
        frames.mkdirs()
        String crop
        try {
            crop = play(demo, browser, "$base/doc/tree/$notebook?token=$token", frames)
        } catch (Throwable e) {
            def picture = new File(out, "${demo.name}-failed.png")
            driver.page.screenshot(new Page.ScreenshotOptions().setPath(picture.toPath()))
            println "$demo.name failed: $picture shows the page as it was"
            throw e
        } finally {
            browser.quit()
        }
        encode(demo, frames, crop)
    }

    private String play(Demo demo, Browser browser, String url, File dir) {
        Page page = browser.driver.page
        browser.go url
        browser.waitFor(60) { browser.$('.jp-Notebook .cm-content').displayed }
        browser.js.exec PAGE_SETUP
        page.locator('.jp-Notebook .cm-content').first().click()
        page.waitForTimeout(5000) // the kernel starts off camera

        // makes the notebook the size asked for, whatever JupyterLab keeps around it, which it lays out again on a resize
        int left = 0, top = 0, width = Demo.WIDTH
        3.times {
            page.setViewportSize(width, demo.height + top + UNSEEN + it % 2)
            page.waitForTimeout(500)
            def box = page.locator('.jp-Notebook').first().boundingBox()
            left = box.x
            top = page.locator('.jp-Notebook .jp-Cell').first().boundingBox().y - 6
            width += Demo.WIDTH - (box.width as int)
        }
        def (offcamera, filmed) = demo.cells.split { it.options.containsKey('offcamera') }
        offcamera.each { cell -> run(demo, cell, page, browser, 0) }
        def frames = []
        def cdp = browser.driver.context.newCDPSession(page)
        cdp.on('Page.screencastFrame') { JsonObject frame ->
            frames << [time: frame.getAsJsonObject('metadata').get('timestamp').asBigDecimal, png: frame.get('data').asString]
            cdp.send('Page.screencastFrameAck', json(sessionId: frame.get('sessionId').asInt))
        }
        cdp.send('Page.startScreencast', json(format: 'png'))
        filmed.eachWithIndex { cell, i -> run(demo, cell, page, browser, i) }
        cdp.send('Page.stopScreencast')

        // how long each frame shows, with long pauses cut short
        def list = new StringBuilder('ffconcat version 1.0\n')
        frames.eachWithIndex { frame, i ->
            new File(dir, "${i}.png").bytes = frame.png.decodeBase64()
            def shown = i + 1 < frames.size() ? (frames[i + 1].time - frame.time).min(Demo.LONGEST_PAUSE).max(0.001) : 2.0
            list << "file '${i}.png'\nduration $shown\n"
        }
        new File(dir, 'frames.txt').text = list
        "crop=$Demo.WIDTH:$demo.height:$left:$top"
    }

    private void run(Demo demo, Map cell, Page page, Browser browser, int index) {
        def element = page.locator('.jp-Notebook .jp-Cell:not(.demo-hidden)').nth(index)
        def typing = new Keyboard.TypeOptions().setDelay((demo.options.typing ?: 25) as double)
        cell.lines.eachWithIndex { line, i ->
            if (i) {
                page.keyboard().press('Enter')
                page.keyboard().press('Shift+Home') // so typing replaces any indent the editor added
                if (!line) page.keyboard().press('Delete')
            }
            line.split(/(?=«)|(?<=»)/).each { part ->
                def action = part =~ /«(\w+) ?(.*)»/
                action.matches() ? act(page, action.group(1), action.group(2)) : page.keyboard().type(part, typing)
            }
            follow(element)
        }
        if (page.evaluate("Array.from(document.querySelectorAll('.cm-scroller')).some(e => e.scrollWidth > e.clientWidth + 1)")) {
            throw new IllegalStateException("$demo.name: cell ${index + 1} has a line too long to show")
        }
        page.waitForTimeout(400)
        page.keyboard().press('Shift+Enter')
        def prompt = element.locator('.jp-InputPrompt').first()
        page.waitForCondition({ follow(element); prompt.innerText() ==~ /\[\d+\]:/ } as BooleanSupplier, new Page.WaitForConditionOptions().setTimeout(120_000))
        def failure = element.locator('[data-mime-type="application/vnd.jupyter.error"]' +
                (cell.options.containsKey('offcamera') ? '' : ', [data-mime-type="application/vnd.jupyter.stderr"]'))
        if (failure.count()) {
            throw new IllegalStateException("$demo.name: cell ${index + 1} failed: ${failure.first().innerText()}")
        }
        if (cell.options.containsKey('offcamera')) {
            element.evaluate("cell => cell.classList.add('demo-hidden')")
            page.waitForTimeout(500)
            return
        }
        if (cell.options.wait) {
            page.locator(cell.options.wait).first().waitFor()
        }
        follow(element)
        if (cell.options.drag) {
            def (selector, moves) = cell.options.drag.split(':')
            drag(page, browser, selector, moves.split(',')*.toDouble())
        }
        page.waitForTimeout((cell.options.pause ?: 900) as double)
    }

    /** What a line has between « and »: tab, pick or tooltip. */
    private static void act(Page page, String action, String what) {
        def popup = page.locator('.jp-Completer:not(.lm-mod-hidden) .jp-Completer-item')
        switch (action) {
            case 'tab':
                page.keyboard().press('Tab')
                popup.first().waitFor()
                page.waitForTimeout(1200)
                break
            case 'pick':
                page.waitForTimeout(500)
                def active = page.locator('.jp-Completer-item.jp-mod-active .jp-Completer-match')
                for (int i = popup.count(); active.innerText() != what; i--) {
                    if (!i) throw new IllegalStateException("completion doesn't offer $what")
                    page.keyboard().press('ArrowDown')
                    page.waitForTimeout(350)
                }
                page.keyboard().press('Enter')
                page.waitForTimeout(500)
                break
            case 'tooltip':
                page.keyboard().press('Shift+Tab')
                page.locator('.jp-Tooltip').waitFor()
                page.waitForTimeout(2500) // it goes when the next key is typed; Escape would leave the cell too
                break
            default:
                throw new IllegalArgumentException("no such action: $action")
        }
    }

    // scrolls the end of a cell into the part of the page that's recorded
    private static void follow(Locator cell) {
        cell.evaluate('''(cell, unseen) => {
            cell.style.scrollMarginBottom = unseen + 'px'
            if (cell.getBoundingClientRect().bottom > innerHeight - unseen) cell.scrollIntoView({block: 'end'})
        }''', UNSEEN)
    }

    private void drag(Page page, Browser browser, String selector, List<Double> moves) {
        page.waitForTimeout(1200)
        def box = page.locator(selector).first().boundingBox()
        def (x, y) = [box.x + box.width / 2, box.y + box.height / 2]
        browser.js.exec "document.getElementById('demo-pointer').style.display = 'block'"
        page.mouse().move(x, y)
        page.mouse().down()
        moves.each { distance ->
            40.times {
                page.mouse().move(x += distance / 40, y)
                page.waitForTimeout(25)
            }
            page.waitForTimeout(500)
        }
        page.mouse().up()
    }

    private void encode(Demo demo, File frames, String crop) {
        def target = new File(out, "${demo.name}.$format")
        def filters = format == 'gif' ? "fps=12,$crop,split[a][b];[a]palettegen=max_colors=128[p];[b][p]paletteuse=dither=none:diff_mode=rectangle"
                : "fps=30,$crop,pad=ceil(iw/2)*2:ceil(ih/2)*2"
        def command = ['ffmpeg', '-y', '-v', 'error', '-f', 'concat', '-safe', '0', '-i', new File(frames, 'frames.txt').path, '-vf', filters]
        def ffmpeg = (command + (format == 'gif' ? [] : ['-pix_fmt', 'yuv420p', '-movflags', '+faststart']) + target.path).execute()
        ffmpeg.waitForProcessOutput(System.out, System.err)
        if (ffmpeg.exitValue()) throw new IllegalStateException("ffmpeg failed on $demo.name")
        println "$target (${target.size().intdiv(1024)} KB)"
    }

    static JsonObject json(Map properties) {
        def object = new JsonObject()
        properties.each { name, value -> object.addProperty(name, value) }
        object
    }
}

def work = File.createTempDir('groovy-jupyter-demos')
new File(work, 'notebooks').mkdirs()
def settings = [
        'apputils-extension/notification'     : [checkForUpdates: false, fetchNews: 'false'],
        'completer-extension/manager'         : [autoCompletion: false],
        'codemirror-extension/plugin'         : [defaultConfig: [autoClosingBrackets: false]],
        'notebook-extension/tracker'          : [codeCellConfig: [autoClosingBrackets: false, lineNumbers: false], windowingMode: 'none']]
settings.each { id, value ->
    def file = new File(work, "settings/@jupyterlab/${id}.jupyterlab-settings")
    file.parentFile.mkdirs()
    file.text = JsonOutput.toJson(value)
}
def port = new ServerSocket(0).withCloseable { it.localPort }
def token = UUID.randomUUID().toString()
def base = "http://127.0.0.1:$port"
def command = options.jupyter.tokenize() + ['--no-browser', "--port=$port", '--ip=127.0.0.1', "--IdentityProvider.token=$token",
        "--ServerApp.root_dir=${new File(work, 'notebooks')}"]*.toString()
def builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(new File(work, 'jupyter.log'))
builder.environment().putAll(JUPYTER_CONFIG_DIR: new File(work, 'config').path, JUPYTERLAB_SETTINGS_DIR: new File(work, 'settings').path)
def jupyter = builder.start()
try {
    def deadline = System.currentTimeMillis() + 60_000
    while (true) {
        try {
            new URI("$base/api/status?token=$token").toURL().text
            break
        } catch (IOException e) {
            if (!jupyter.alive || System.currentTimeMillis() > deadline) {
                throw new IllegalStateException("JupyterLab didn't start: see $work/jupyter.log", e)
            }
            sleep 500
        }
    }
    def recorder = new Recorder(base: base, token: token, kernel: options.kernel, work: work, out: out, format: options.format)
    scripts.each { recorder.record(Demo.read(it)) }
} finally {
    jupyter.destroy()
    jupyter.waitFor()
}
work.deleteDir()
