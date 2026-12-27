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
package groovyx.jupyter;

import org.dflib.jjava.jupyter.kernel.KernelConnectionProperties;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Entry point invoked by Jupyter with the connection file as the only argument
 * (see the {@code argv} in kernel.json), or by hand with {@code --install} (see {@link KernelInstaller}).
 */
public final class GroovyKernelLauncher {

    private GroovyKernelLauncher() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.print(KernelInstaller.USAGE);
            System.exit(2);
        }
        if (args[0].startsWith("--")) {
            System.exit(KernelInstaller.run(args, System.out, System.err));
        }

        // default kernel-side logging (slf4j-simple) to warn — INFO chatter from
        // Grape's maven-resolver etc. otherwise floods notebook stderr; users can
        // override with -Dorg.slf4j.simpleLogger.defaultLogLevel=info in jvmArgs
        if (System.getProperty("org.slf4j.simpleLogger.defaultLogLevel") == null) {
            System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
        }
        // @Grab says so for each library with an untidy POM, which a notebook can do nothing about
        String poms = "org.slf4j.simpleLogger.log.org.apache.maven.repository.internal";
        if (System.getProperty(poms) == null) {
            System.setProperty(poms, "error");
        }
        // it says so for each try of a file it can do without, such as where a proxy blocks a site. If
        // something it needs won't download, the cell fails and says why
        String downloads = "org.slf4j.simpleLogger.log.org.eclipse.aether.transport";
        if (System.getProperty(downloads) == null) {
            System.setProperty(downloads, "error");
        }

        String connectionFile = Files.readString(Path.of(args[0]));
        KernelConnectionProperties connProps = KernelConnectionProperties.parse(connectionFile);
        KernelConnection connection = new KernelConnection(connProps);

        GroovyKernel kernel = GroovyKernel.builder().build();
        kernel.getEvaluator().setTransformsFile(
                Path.of(System.getProperty("user.home"), ".groovy-jupyter", "OutputTransforms.groovy"));
        Proxies.install(System.getenv());
        kernel.onStartup();
        kernel.becomeHandlerForConnection(connection);

        // ipc transport: sockets left behind by a killed kernel would make the bind below fail
        IpcSocketShim.clearStale(connProps);
        connection.connect();
        // ipc transport (e.g. hosted Google Colab): expose the bound sockets under Jupyter's socket names
        IpcSocketShim.install(connProps);
        ParentWatch.install();
        connection.waitUntilClose();
        // a thread that a cell or library left running, such as JavaFX's, would keep the JVM going
        System.exit(0);
    }
}
