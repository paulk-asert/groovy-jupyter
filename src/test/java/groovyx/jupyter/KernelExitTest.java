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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.zeromq.SocketType;
import org.zeromq.ZMQ;

import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A kernel in a JVM of its own, as Jupyter starts it, ends when Jupyter asks it to. */
class KernelExitTest {

    @TempDir
    Path dir;

    @Test
    @Timeout(90)
    void aThreadLeftRunningDoesNotKeepTheKernelGoing() throws Exception {
        List<ServerSocket> held = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            held.add(new ServerSocket(0));
        }
        int[] ports = held.stream().mapToInt(ServerSocket::getLocalPort).toArray();
        for (ServerSocket socket : held) {
            socket.close();
        }
        Path file = Files.writeString(dir.resolve("connection.json"), ("{'ip':'127.0.0.1','transport':'tcp','key':'',"
                + "'signature_scheme':'hmac-sha256','shell_port':" + ports[0] + ",'iopub_port':" + ports[1] + ",'stdin_port':" + ports[2]
                + ",'control_port':" + ports[3] + ",'hb_port':" + ports[4] + "}").replace('\'', '"'));
        Path log = dir.resolve("kernel.log");
        Process kernel = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), "groovyx.jupyter.GroovyKernelLauncher", file.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        ZMQ.Context context = ZMQ.context(1);
        ZMQ.Socket shell = context.socket(SocketType.DEALER);
        ZMQ.Socket control = context.socket(SocketType.DEALER);
        try {
            shell.setLinger(0);
            shell.setReceiveTimeOut(60_000);
            shell.connect("tcp://127.0.0.1:" + ports[0]);
            control.setLinger(1_000);
            control.connect("tcp://127.0.0.1:" + ports[3]);
            send(shell, "execute_request", "{\"code\":\"Thread.start { sleep 600_000 }\",\"silent\":false,\"store_history\":true,"
                    + "\"user_expressions\":{},\"allow_stdin\":false,\"stop_on_error\":true}");
            assertNotNull(shell.recvStr(), () -> "no reply from the kernel: " + read(log));
            send(control, "shutdown_request", "{\"restart\":false}");
            assertTrue(kernel.waitFor(20, TimeUnit.SECONDS), () -> "still running: " + read(log));
            assertEquals(0, kernel.exitValue(), () -> read(log));
        } finally {
            kernel.destroyForcibly().waitFor(); // Windows can't delete its log until it has gone
            shell.close();
            control.close();
            context.close();
        }
    }

    private static void send(ZMQ.Socket socket, String type, String content) {
        socket.sendMore("<IDS|MSG>");
        socket.sendMore("");
        socket.sendMore("{\"msg_id\":\"" + type + "\",\"username\":\"u\",\"session\":\"s\",\"date\":\"2026-01-01T00:00:00.000000Z\","
                + "\"msg_type\":\"" + type + "\",\"version\":\"5.3\"}");
        socket.sendMore("{}");
        socket.sendMore("{}");
        socket.send(content);
    }

    private static String read(Path log) {
        try {
            return Files.readString(log);
        } catch (java.io.IOException e) {
            return e.toString();
        }
    }
}
