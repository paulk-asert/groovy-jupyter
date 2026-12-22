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

import org.dflib.jjava.jupyter.kernel.BaseKernel;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** The bar behind {@link Notebook#progress}: an HTML progress element, redrawn in place. */
final class ProgressBar {

    private static final long REDRAW_MS = 100;

    private final String id = UUID.randomUUID().toString();
    private final String label;
    private final int total; // negative when it isn't known
    private final long started = System.nanoTime();
    private long drawn;

    ProgressBar(String label, int total) {
        this.label = label;
        this.total = total;
        DisplayData data = bundle(label, 0, total, 0);
        data.setDisplayId(id);
        BaseKernel.notebookKernel().display(data);
    }

    void done(int count) {
        long now = System.nanoTime();
        if (count == total || TimeUnit.NANOSECONDS.toMillis(now - drawn) >= REDRAW_MS) {
            redraw(count, total);
            drawn = now;
        }
    }

    /** The last item is done, so the total is known. */
    void finish(int count) {
        redraw(count, count);
    }

    private void redraw(int count, int total) {
        long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started);
        BaseKernel.notebookKernel().getIO().display.updateDisplay(id, bundle(label, count, total, seconds));
    }

    static DisplayData bundle(String label, int count, int total, long seconds) {
        String text = (total < 0 ? String.valueOf(count) : count + " / " + total) + (seconds > 0 ? ", " + seconds + " s" : "");
        String name = label == null ? "" : label + " ";
        DisplayData data = new DisplayData(name + text);
        // an HTML progress bar without a value is one that shows it's busy
        String value = total < 0 ? "" : " value=\"" + count + "\" max=\"" + Math.max(total, 1) + "\"";
        data.putHTML("<div>" + GroovyDisplays.escape(name) + "<progress" + value + "></progress> " + text + "</div>");
        return data;
    }
}
