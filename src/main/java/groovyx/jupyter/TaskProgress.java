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

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * How far a library has got with the tasks it runs for a cell, such as Spark's, as a line in the cell's output that
 * updates in place. The tasks can come in several lots, and be reported from any thread. Quick work shows nothing.
 */
public final class TaskProgress {

    private static final long QUIET_MS = 800;
    private static final long REDRAW_MS = 200;
    private static final long TICK_MS = 1000; // redrawn this often even if no task ends, for the time to move
    private static final long SETTLE_MS = 500;

    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "task-progress");
        thread.setDaemon(true);
        return thread;
    });

    private final String label;
    private final BooleanSupplier hidden;
    private final BiConsumer<Boolean, DisplayData> output; // first showing, or an update of it
    private final String id = UUID.randomUUID().toString();
    private final long quietMs;
    private int lots; // still running
    private int total;
    private int done;
    private long started;
    private long drawn;
    private boolean showing;
    private boolean over;

    /** For the cell that's running. Make another for the next. */
    public TaskProgress(String label) {
        this(label, QUIET_MS, TaskProgress::capturing, TaskProgress::show);
    }

    TaskProgress(String label, long quietMs, BooleanSupplier hidden, BiConsumer<Boolean, DisplayData> output) {
        this.label = label;
        this.quietMs = quietMs;
        this.hidden = hidden;
        this.output = output;
    }

    private static void show(boolean first, DisplayData data) {
        BaseKernel kernel = BaseKernel.notebookKernel();
        if (first) {
            kernel.display(data);
        } else {
            kernel.getIO().display.updateDisplay(data);
        }
    }

    /** More tasks are to run. */
    public synchronized void begin(int tasks) {
        if (over) {
            return;
        }
        if (total == 0 && started == 0) {
            started = System.nanoTime();
            TIMER.schedule(this::showIfStill, quietMs, TimeUnit.MILLISECONDS);
        }
        lots++;
        total += tasks;
        redraw();
    }

    /** One of the tasks is done. */
    public synchronized void done() {
        if (!over) {
            done++;
            redraw();
        }
    }

    /** A lot begun earlier has ended, without needing this many of its tasks. */
    public synchronized void end(int unneeded) {
        if (!over) {
            lots--;
            total -= unneeded;
            redraw();
            notifyAll();
        }
    }

    /** The cell has ended, so nothing more will show. */
    public synchronized void finish(boolean interrupted) {
        if (showing && !interrupted) {
            settle();
        }
        over = true;
        if (showing) {
            String tasks = interrupted ? "stopped after " + done + " of " + total + " tasks"
                    : done + (done == 1 ? " task" : " tasks");
            String text = String.format(Locale.ROOT, "%s: %s in %.1f s", label, tasks, elapsedMs(started) / 1000.0);
            send(false, text, "<small>" + GroovyDisplays.escape(text) + "</small>");
        }
    }

    /** What the last tasks did may be reported a moment after the cell has its answer. */
    private void settle() {
        long asked = System.nanoTime();
        try {
            for (long left = SETTLE_MS; lots > 0 && left > 0; left = SETTLE_MS - elapsedMs(asked)) {
                wait(left);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized void showIfStill() {
        if (!over && !hidden.getAsBoolean()) {
            draw(true);
            showing = true;
            TIMER.schedule(this::tick, TICK_MS, TimeUnit.MILLISECONDS);
        }
    }

    private synchronized void tick() {
        if (!over) {
            redraw();
            TIMER.schedule(this::tick, TICK_MS, TimeUnit.MILLISECONDS);
        }
    }

    /** What a widget shows is replaced whole once it's ready, so a line in it couldn't be updated. */
    private static boolean capturing() {
        return BaseKernel.notebookKernel() instanceof GroovyKernel kernel && kernel.isCapturing();
    }

    private void redraw() {
        if (showing && elapsedMs(drawn) >= REDRAW_MS) {
            draw(false);
        }
    }

    private void draw(boolean first) {
        String text = done + " / " + total + " tasks, " + elapsedMs(started) / 1000 + " s";
        send(first, label + " " + text, "<div>" + GroovyDisplays.escape(label) + " <progress value=\"" + done + "\" max=\""
                + Math.max(total, 1) + "\"></progress> " + text + "</div>");
        drawn = System.nanoTime();
    }

    private void send(boolean first, String text, String html) {
        DisplayData data = new DisplayData(text);
        data.putHTML(html);
        data.setDisplayId(id);
        output.accept(first, data);
    }

    private static long elapsedMs(long since) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - since);
    }
}
