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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.BindException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IpcSocketShimTest {

    /** Why the tests that create jjava-jupyter's {@code {ip}:{port}} sockets can't run on Windows. */
    private static final String COLON_NAMES = "':' is not a legal Windows filename character, so jjava-jupyter's ipc socket names can't exist";

    private static KernelConnectionProperties props(String transport, String ip) {
        // (ip, control, shell, stdin, hb, iopub, transport, signatureScheme, key)
        return new KernelConnectionProperties(ip, 4, 1, 3, 5, 2, transport, "hmac-sha256", "");
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = COLON_NAMES)
    void linksJupyterNamesToBoundSockets(@TempDir Path dir) throws IOException {
        String base = dir.resolve("kernel-abc").toString();
        for (int port = 1; port <= 5; port++) {
            Files.createFile(Path.of(base + ":" + port)); // stands in for the socket jjava-jupyter bound
        }

        List<Path> links = IpcSocketShim.link(props("ipc", base));

        assertEquals(5, links.size());
        for (int port = 1; port <= 5; port++) {
            Path link = Path.of(base + "-" + port);
            assertTrue(Files.isSymbolicLink(link), link + " should be a symlink");
            assertEquals(Path.of(base + ":" + port).toAbsolutePath(), Files.readSymbolicLink(link));
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = COLON_NAMES)
    void noOpWhenKernelAlreadyBindsJupyterNames(@TempDir Path dir) throws IOException {
        String base = dir.resolve("kernel-abc").toString();
        for (int port = 1; port <= 5; port++) {
            Files.createFile(Path.of(base + "-" + port)); // jjava-jupyter with dflib/jjava#134 fixed
        }

        assertTrue(IpcSocketShim.link(props("ipc", base)).isEmpty());
        for (int port = 1; port <= 5; port++) {
            assertFalse(Files.isSymbolicLink(Path.of(base + "-" + port)));
        }
    }

    @Test
    void noOpForTcp(@TempDir Path dir) {
        assertTrue(IpcSocketShim.link(props("tcp", "127.0.0.1")).isEmpty());
        assertEquals(0, dir.toFile().list().length);
    }

    /** A Unix socket bound then closed leaves its file behind, just like a killed kernel's. */
    private static void leaveSocket(Path p) throws IOException {
        try (ServerSocketChannel ch = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            ch.bind(UnixDomainSocketAddress.of(p));
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = COLON_NAMES)
    void clearStaleRemovesDeadKernelSocketsSoBindSucceeds(@TempDir Path dir) throws IOException {
        String base = dir.resolve("kernel-abc").toString();
        for (int port = 1; port <= 5; port++) {
            leaveSocket(Path.of(base + ":" + port));
        }
        assertThrows(BindException.class, () -> leaveSocket(Path.of(base + ":1")));

        assertEquals(5, IpcSocketShim.clearStale(props("ipc", base)).size());

        for (int port = 1; port <= 5; port++) {
            assertFalse(Files.exists(Path.of(base + ":" + port), LinkOption.NOFOLLOW_LINKS));
        }
        leaveSocket(Path.of(base + ":1")); // binds cleanly now
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = COLON_NAMES)
    void clearStaleKeepsSocketsOfALiveKernel(@TempDir Path dir) throws IOException {
        String base = dir.resolve("kernel-abc").toString();
        for (int port = 1; port <= 5; port++) {
            leaveSocket(Path.of(base + ":" + port));
        }
        IpcSocketShim.link(props("ipc", base)); // a live kernel has its Jupyter-named links

        assertTrue(IpcSocketShim.clearStale(props("ipc", base)).isEmpty());
        for (int port = 1; port <= 5; port++) {
            assertTrue(Files.exists(Path.of(base + ":" + port), LinkOption.NOFOLLOW_LINKS));
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = COLON_NAMES)
    void clearStaleLeavesNonSocketsAlone(@TempDir Path dir) throws IOException {
        String base = dir.resolve("kernel-abc").toString();
        Files.createFile(Path.of(base + ":1"));
        Files.createDirectory(Path.of(base + ":2"));

        assertTrue(IpcSocketShim.clearStale(props("ipc", base)).isEmpty());
        assertTrue(Files.isRegularFile(Path.of(base + ":1")));
        assertTrue(Files.isDirectory(Path.of(base + ":2")));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void ipcOnWindowsReportsRatherThanThrows(@TempDir Path dir) {
        String base = dir.resolve("kernel-abc").toString(); // base + ":1" is not a valid Windows path
        assertTrue(IpcSocketShim.clearStale(props("ipc", base)).isEmpty());
        assertTrue(IpcSocketShim.link(props("ipc", base)).isEmpty());
        assertEquals(0, dir.toFile().list().length);
    }

    @Test
    void clearStaleNoOpForTcp() {
        assertTrue(IpcSocketShim.clearStale(props("tcp", "127.0.0.1")).isEmpty());
    }
}
