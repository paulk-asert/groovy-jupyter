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

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * An experiment: pauses cells at breakpoints and steps through them, for {@link DebugMessages}. It needs nothing of the JVM.
 * While it's on, cells are compiled with a {@link PausePoint} ahead of each statement, where the cell's own thread waits.
 * So only code from cells pauses, and only from cells run since it was turned on.
 */
final class Debugger {

    enum Step {INTO, OVER, OUT}

    /** Where a cell is paused: its cells' frames, the innermost first, and the variables that one can see. */
    record Stop(Thread thread, List<Frame> frames, Map<String, Object> locals) {
    }

    record Frame(String path, String name, int line) {
    }

    private static final String PATH_PREFIX = "groovy-jupyter/";
    private static final String PATH_SUFFIX = ".groovy";

    private static final Set<Debugger> ARMED = ConcurrentHashMap.newKeySet();
    private static volatile boolean anyArmed; // so that every other statement only has this to ask

    private final GroovyEvaluator evaluator;
    private final Map<String, String> paths = new ConcurrentHashMap<>();                // by the file name in stack traces
    private final Map<String, String> sources = new ConcurrentHashMap<>();              // by path
    private final Map<String, Set<Integer>> breakpoints = new ConcurrentHashMap<>();    // lines, by path
    private volatile BiConsumer<String, Map<String, Object>> events = (event, body) -> { };
    private volatile boolean on;
    private volatile Step step; // what the cell was told, if it's to pause again without a breakpoint
    private int stepDepth;
    private volatile Stop stop;

    Debugger(GroovyEvaluator evaluator) {
        this.evaluator = evaluator;
    }

    static boolean anyArmed() {
        return anyArmed;
    }

    /** Who to tell that a cell has paused or gone on. */
    void onEvent(BiConsumer<String, Map<String, Object>> events) {
        this.events = events;
    }

    boolean isOn() {
        return on;
    }

    void turnOn() {
        on = true;
    }

    /** Forgets the breakpoints, and lets a paused cell go on. */
    void turnOff() {
        on = false;
        breakpoints.clear();
        resume(null);
    }

    /** A cell is about to be compiled, as it's written in the notebook. */
    void compiling(String file, String source) {
        if (on) {
            paths.put(file, add(source));
        }
    }

    /** Whether to put pause points in that file: not in profiles, nor in what's not as it was written, such as a Python cell. */
    boolean covers(String file) {
        return on && paths.containsKey(file);
    }

    /** Remembers a cell's source, and returns the path that JupyterLab knows it by. */
    String add(String source) {
        String path = PATH_PREFIX + Integer.toUnsignedString(murmur2(source.getBytes(UTF_8))) + PATH_SUFFIX;
        sources.put(path, source);
        return path;
    }

    String source(String path) {
        return sources.get(path);
    }

    /** How JupyterLab is to work out a cell's path for itself. */
    static Map<String, Object> naming() {
        return Map.of("hashMethod", "Murmur2", "hashSeed", 0, "tmpFilePrefix", PATH_PREFIX, "tmpFileSuffix", PATH_SUFFIX);
    }

    /** The hash that JupyterLab names a cell by, with a seed of 0. */
    static int murmur2(byte[] data) {
        int multiplier = 0x5bd1e995;
        int hash = data.length;
        int i = 0;
        for (; data.length - i >= 4; i += 4) {
            int next = data[i] & 0xff | (data[i + 1] & 0xff) << 8 | (data[i + 2] & 0xff) << 16 | (data[i + 3] & 0xff) << 24;
            next *= multiplier;
            next ^= next >>> 24;
            next *= multiplier;
            hash *= multiplier;
            hash ^= next;
        }
        int left = data.length - i;
        if (left > 0) {
            for (int j = left - 1; j >= 0; j--) {
                hash ^= (data[i + j] & 0xff) << 8 * j;
            }
            hash *= multiplier;
        }
        hash ^= hash >>> 13;
        hash *= multiplier;
        hash ^= hash >>> 15;
        return hash;
    }

    /**
     * Replaces the breakpoints in a cell, and returns the lines they're really on: one beside a blank line, a comment or
     * the start of a method is for the next statement, and there may be none.
     */
    Set<Integer> setBreakpoints(String path, Collection<Integer> lines) {
        String source = sources.get(path);
        NavigableSet<Integer> possible = source == null ? null : evaluator.statementLines(source);
        Set<Integer> set = new TreeSet<>();
        for (Integer line : lines) {
            Integer actual = possible == null ? line : possible.ceiling(line);
            if (actual != null) {
                set.add(actual);
            }
        }
        breakpoints.put(path, set);
        arm();
        return set;
    }

    Map<String, Set<Integer>> breakpoints() {
        return new TreeMap<>(breakpoints);
    }

    private void arm() {
        synchronized (ARMED) {
            if (on && (step != null || breakpoints.values().stream().anyMatch(lines -> !lines.isEmpty()))) {
                ARMED.add(this);
            } else {
                ARMED.remove(this);
            }
            anyArmed = !ARMED.isEmpty();
        }
    }

    boolean wanted(String file, int line, boolean first) {
        return step != null || first && hasBreakpoint(file, line);
    }

    private boolean hasBreakpoint(String file, int line) {
        String path = paths.get(file);
        return path != null && breakpoints.getOrDefault(path, Set.of()).contains(line);
    }

    void reached(String file, int line, boolean first, Map<String, Object> locals) throws InterruptedException {
        boolean breakpoint = first && hasBreakpoint(file, line);
        Step wanted = step;
        List<Frame> frames = frames();
        boolean stepped = wanted != null && switch (wanted) {
            case INTO -> true;
            case OVER -> frames.size() <= stepDepth;
            case OUT -> frames.size() < stepDepth;
        };
        if (breakpoint || stepped) {
            System.out.flush(); // what it's printed so far
            System.err.flush();
            pause(new Stop(Thread.currentThread(), frames, new LinkedHashMap<>(locals)), breakpoint ? "breakpoint" : "step");
        }
    }

    private synchronized void pause(Stop here, String reason) throws InterruptedException {
        if (!on) {
            return; // it's just been turned off
        }
        step = null;
        arm();
        stop = here;
        try {
            events.accept("stopped", Map.of("reason", reason, "threadId", 1, "allThreadsStopped", false));
            while (stop != null) {
                wait();
            }
        } finally {
            stop = null;
            events.accept("continued", Map.of("threadId", 1, "allThreadsContinued", true));
        }
    }

    /** Lets a paused cell go on: to the next breakpoint, or with {@code how}, until it's gone that far. */
    synchronized void resume(Step how) {
        if (stop != null) {
            stepDepth = stop.frames().size();
            step = how;
            stop = null;
            notifyAll();
        }
        arm();
    }

    /** The cell has ended, so there's no more to step through. */
    void ended() {
        if (step != null) {
            step = null;
            arm();
        }
    }

    /** Where a cell is paused, or null if none is. */
    Stop stop() {
        return stop;
    }

    /** The running code that's from cells: what's between, such as Groovy's own, is left out. */
    private List<Frame> frames() {
        List<Frame> frames = new ArrayList<>();
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            String path = frame.getFileName() == null ? null : paths.get(frame.getFileName());
            if (path != null && frame.getLineNumber() > 0) {
                frames.add(new Frame(path, name(frame), frame.getLineNumber()));
            }
        }
        return frames;
    }

    private static String name(StackTraceElement frame) {
        String method = frame.getMethodName();
        if (method.equals("doCall")) {
            return "closure";
        }
        if (method.contains("lambda$")) {
            return "lambda";
        }
        // a cell's own class is named after its file
        String type = frame.getClassName();
        String cell = frame.getFileName().substring(0, frame.getFileName().length() - ".groovy".length());
        if (type.equals(cell) || type.startsWith(cell + "$")) { // or one without a name
            return method.equals("run") ? "cell" : method;
        }
        String name = type.substring(type.lastIndexOf('.') + 1).replace("$Trait$Helper", "");
        return method.equals("<init>") ? "new " + name : method.equals("<clinit>") ? name : name + "." + method;
    }
}
