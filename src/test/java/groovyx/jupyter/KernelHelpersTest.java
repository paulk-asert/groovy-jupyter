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

import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parent watch, the download progress line and the progress bar. */
class KernelHelpersTest {

    @Test
    void parentIsWhatJupyterSaysItIs() {
        assertEquals(Optional.empty(), ParentWatch.parentPid(null, false));
        assertEquals(Optional.empty(), ParentWatch.parentPid("", false));
        assertEquals(Optional.empty(), ParentWatch.parentPid("1", false));
        assertEquals(Optional.empty(), ParentWatch.parentPid("nonsense", false));
        assertEquals(Optional.of(4321L), ParentWatch.parentPid("4321", false));
        // on Windows it's a handle, so the actual parent is what's watched
        assertEquals(ProcessHandle.current().parent().map(ProcessHandle::pid), ParentWatch.parentPid("4321", true));
    }

    @Test
    void noticesAProcessEnding() throws Exception {
        Process process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-version")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        CountDownLatch gone = new CountDownLatch(1);
        ParentWatch.watch(process.pid(), gone::countDown);
        assertTrue(gone.await(30, TimeUnit.SECONDS));
    }

    @Test
    void slowDownloadsShowOneLineThatUpdates() throws Exception {
        List<String> shown = new CopyOnWriteArrayList<>();
        GrabProgress progress = new GrabProgress((first, data) -> shown.add(first + " " + data.getData(MIMEType.TEXT_PLAIN)));
        progress.downloading("a.jar");
        progress.downloading("b.jar");
        assertEquals(List.of(), shown);
        Thread.sleep(GrabProgress.QUIET_MS + 700);
        progress.downloading("c.jar");
        progress.finish();
        assertEquals(3, shown.size(), shown.toString());
        assertEquals("true Downloading b.jar (file 2) ...", shown.get(0));
        assertEquals("false Downloading c.jar (file 3) ...", shown.get(1));
        assertTrue(shown.get(2).startsWith("false Downloaded 3 files in "), shown.get(2));
    }

    @Test
    void quickDownloadsShowNothing() throws Exception {
        List<DisplayData> shown = new CopyOnWriteArrayList<>();
        GrabProgress progress = new GrabProgress((first, data) -> shown.add(data));
        progress.downloading("a.jar");
        progress.finish();
        Thread.sleep(GrabProgress.QUIET_MS + 300);
        assertEquals(List.of(), shown);
    }

    @Test
    void progressBarEscapesItsLabelAndAllowsAnUnknownTotal() {
        DisplayData known = ProgressBar.bundle("<b>", 3, 10, 0);
        assertEquals("<b> 3 / 10", known.getData(MIMEType.TEXT_PLAIN));
        assertEquals("<div>&lt;b&gt; <progress value=\"3\" max=\"10\"></progress> 3 / 10</div>", known.getData(MIMEType.TEXT_HTML));
        String busy = (String) ProgressBar.bundle(null, 3, -1, 2).getData(MIMEType.TEXT_HTML);
        assertFalse(busy.contains("value="), busy);
        assertTrue(busy.contains("3, 2 s"), busy);
    }
}
