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
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(30)
class TaskProgressTest {

    private final List<String> shown = new CopyOnWriteArrayList<>();

    private TaskProgress progress(long quietMs) {
        return new TaskProgress("Work", quietMs, () -> false, (first, data) -> shown.add((first ? "new: " : "") + text(data)));
    }

    private static String text(DisplayData data) {
        return String.valueOf(data.getData(MIMEType.TEXT_PLAIN));
    }

    private void awaitShown(int count) throws InterruptedException {
        while (shown.size() < count) {
            Thread.sleep(10);
        }
    }

    @Test
    void quickWorkShowsNothing() {
        TaskProgress progress = progress(60_000);
        progress.begin(1);
        progress.done();
        progress.end(0);
        progress.finish(false);
        assertEquals(List.of(), shown);
    }

    @Test
    void lotsAddUpAndTheSkippedOnesDoNotCount() throws InterruptedException {
        TaskProgress progress = progress(0);
        progress.begin(2);
        awaitShown(1);
        progress.done();
        progress.done();
        progress.end(0);
        progress.begin(10);
        progress.done();
        progress.end(9);
        progress.finish(false);
        assertTrue(shown.get(0).startsWith("new: Work 0 / 2 tasks"), shown.toString());
        assertTrue(shown.get(shown.size() - 1).startsWith("Work: 3 tasks in "), shown.toString());
        int count = shown.size();
        progress.done(); // too late to show
        assertEquals(count, shown.size());
    }

    @Test
    void theTimeMovesThoughNoTaskEnds() throws InterruptedException {
        TaskProgress progress = progress(0);
        progress.begin(4);
        awaitShown(2);
        assertTrue(shown.get(1).startsWith("Work 0 / 4 tasks, 1 s"), shown.toString());
        progress.finish(true);
        assertTrue(shown.get(shown.size() - 1).startsWith("Work: stopped after 0 of 4 tasks in "), shown.toString());
    }

    @Test
    void theEndWaitsAMomentForTheLastNews() throws InterruptedException {
        TaskProgress progress = progress(0);
        progress.begin(1);
        awaitShown(1);
        Thread late = new Thread(() -> {
            try {
                TimeUnit.MILLISECONDS.sleep(100);
            } catch (InterruptedException e) {
                return;
            }
            progress.done();
            progress.end(0);
        });
        late.start();
        progress.finish(false);
        late.join();
        assertTrue(shown.get(shown.size() - 1).startsWith("Work: 1 task in "), shown.toString());
    }
}
