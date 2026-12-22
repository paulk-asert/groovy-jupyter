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

import groovy.grape.Grape;
import groovy.lang.Closure;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * Shows the jars {@code @Grab} downloads, as a line in the cell's output that
 * updates in place. Quick downloads, and jars already in the cache, show nothing.
 */
final class GrabProgress {

    static final long QUIET_MS = 800;
    private static final long REDRAW_MS = 200;
    private static final String ID_PREFIX = "groovy-grab-";

    private final BiConsumer<Boolean, DisplayData> output; // first showing, or an update of it
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "grab-progress");
        thread.setDaemon(true);
        return thread;
    });
    private int shows;
    private int files;
    private long started;
    private long drawn;
    private boolean showing;
    private String latest;

    GrabProgress(BiConsumer<Boolean, DisplayData> output) {
        this.output = output;
    }

    /** Listens to the session's Grape engine, if it's one that reports its downloads. */
    void install() {
        try {
            InvokerHelper.invokeMethod(Grape.getInstance(), "addProgressListener", new Closure<Object>(this) {
                @SuppressWarnings("unused") // called by Groovy
                public Object doCall(Object event) {
                    Map<?, ?> details = (Map<?, ?>) event;
                    if ("downloading".equals(String.valueOf(details.get("type")))) {
                        downloading(String.valueOf(details.get("name")));
                    }
                    return null;
                }
            });
        } catch (RuntimeException e) {
            // another Grape engine: grabs work all the same, without the progress
        }
    }

    synchronized void downloading(String file) {
        latest = file;
        if (files++ == 0) {
            started = System.nanoTime();
            int show = shows;
            timer.schedule(() -> showIfStill(show), QUIET_MS, TimeUnit.MILLISECONDS);
        } else if (showing && elapsedMs(drawn) >= REDRAW_MS) {
            draw(false);
        }
    }

    private synchronized void showIfStill(int show) {
        if (show == shows && files > 0) {
            draw(true);
            showing = true;
        }
    }

    /** The cell is done, so its downloads are too. */
    synchronized void finish() {
        if (showing) {
            send(false, String.format(Locale.ROOT, "Downloaded %d %s in %.1f s", files, files == 1 ? "file" : "files",
                    elapsedMs(started) / 1000.0));
        }
        if (files > 0) {
            shows++;
        }
        files = 0;
        showing = false;
    }

    private void draw(boolean first) {
        send(first, "Downloading " + latest + (files > 1 ? " (file " + files + ")" : "") + " ...");
        drawn = System.nanoTime();
    }

    private void send(boolean first, String text) {
        DisplayData data = new DisplayData(text);
        data.putHTML("<small>" + GroovyDisplays.escape(text) + "</small>");
        data.setDisplayId(ID_PREFIX + ProcessHandle.current().pid() + "-" + shows);
        output.accept(first, data);
    }

    private static long elapsedMs(long since) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - since);
    }
}
