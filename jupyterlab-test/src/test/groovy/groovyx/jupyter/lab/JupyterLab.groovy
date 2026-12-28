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

import groovy.json.JsonOutput

/** A JupyterLab with the kernel's zip installed, and its settings and notebooks in a folder of its own. */
class JupyterLab implements Closeable {
    static final String KERNEL = 'under-test'

    private final File dir = File.createTempDir('jupyterlab-test')
    private final String bin = System.getProperty('test.jupyter')
    private final String token = UUID.randomUUID()
    private final int port = new ServerSocket(0).withCloseable { it.localPort }
    private final File log = new File(dir, 'jupyter.log')
    private Process server

    void start() {
        // as the installation instructions say
        def unzipped = new File(dir, 'unzipped')
        def zip = new File(System.getProperty('test.zip'))
        run(['python', '-m', 'zipfile', '-e', zip.path, unzipped.path])
        run(['jupyter', 'kernelspec', 'install', unzipped.listFiles().first().path, '--user', '--name', KERNEL])

        [
                'apputils-extension/notification': [checkForUpdates: false, fetchNews: 'false'],
                'completer-extension/manager'    : [autoCompletion: false], // only when asked
                'notebook-extension/tracker'     : [windowingMode: 'none']  // every cell is in the page
        ].each { id, settings ->
            def file = new File(dir, "settings/@jupyterlab/${id}.jupyterlab-settings")
            file.parentFile.mkdirs()
            file.text = JsonOutput.toJson(settings)
        }
        new File(dir, 'notebooks').mkdirs()
        server = process(['jupyter', 'lab', '--no-browser', "--port=$port", '--ip=127.0.0.1',
                          "--IdentityProvider.token=$token", "--ServerApp.root_dir=$dir/notebooks"])
                .redirectOutput(log).start()
        def deadline = System.currentTimeMillis() + 60_000
        while (!up()) {
            if (!server.alive || System.currentTimeMillis() > deadline) {
                throw new IllegalStateException("JupyterLab didn't start:\n$log.text")
            }
            sleep 200
        }
    }

    /** Writes a notebook with these cells, and gives the address of a page with only that. */
    String notebook(String name, List<String> cells) {
        new File(dir, "notebooks/${name}.ipynb").text = JsonOutput.toJson([
                nbformat: 4, nbformat_minor: 5,
                metadata: [kernelspec: [name: KERNEL, display_name: 'Groovy', language: 'groovy']],
                cells   : cells.withIndex().collect { source, i ->
                    [id: "cell$i".toString(), cell_type: 'code', source: source, metadata: [:], outputs: [], execution_count: null]
                }])
        "http://127.0.0.1:$port/doc/tree/${name}.ipynb?token=$token"
    }

    private boolean up() {
        try {
            new URL("http://127.0.0.1:$port/api/status?token=$token").text
            true
        } catch (IOException ignored) {
            false
        }
    }

    private ProcessBuilder process(List command) {
        def builder = new ProcessBuilder(["$bin/${command.head()}", *command.tail()]*.toString()).redirectErrorStream(true)
        builder.environment().putAll(JUPYTER_DATA_DIR: "$dir/data".toString(), JUPYTER_CONFIG_DIR: "$dir/config".toString(),
                JUPYTERLAB_SETTINGS_DIR: "$dir/settings".toString())
        builder
    }

    private void run(List command) {
        def process = process(command).start()
        def output = process.inputStream.text
        if (process.waitFor()) throw new IllegalStateException("$command failed:\n$output")
    }

    @Override
    void close() {
        if (server) {
            server.destroy() // which stops its kernels too
            server.waitFor()
            def reports = new File(System.getProperty('geb.build.reportsDir'))
            reports.mkdirs()
            new File(reports, 'jupyter.log').text = log.text
        }
        dir.deleteDir()
    }
}
