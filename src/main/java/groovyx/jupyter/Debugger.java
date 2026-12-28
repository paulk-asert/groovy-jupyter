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

import org.codehaus.groovy.control.CompilationFailedException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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

    /** The {@code locals} are only known for the innermost frame, and, for an error, each one that was seen on the way there. */
    record Frame(String path, String name, int line, Map<String, Object> locals) {
    }

    /** A call to one of a cell's methods or closures, which is on the lines given. */
    static final class Call {
        private final Debugger debugger;
        private final Call caller;
        private final String file;
        private final int from;
        private final int to;
        private Map<String, Object> locals; // ahead of the last statement it got to

        private Call(Debugger debugger, Call caller, String file, int from, int to) {
            this.debugger = debugger;
            this.caller = caller;
            this.file = file;
            this.from = from;
            this.to = to;
        }

        private boolean covers(String file, int line) {
            return line >= from && line <= to && this.file.equals(file);
        }

        void failing(Throwable error) {
            debugger.failing(this, error);
        }

        void left() {
            debugger.running = caller;
        }
    }

    private record Noted(Call call, Map<String, Object> locals) {
    }

    /** What to ask before pausing at a breakpoint, compiled when it's first needed. */
    private static final class Condition {
        private final String code;
        private Class<?> compiled;
        private boolean failed;

        Condition(String code) {
            this.code = code;
        }
    }

    /** A breakpoint's condition, as a comment at the end of its line, or as one of its own on the line above. */
    private static final Pattern CONDITION = Pattern.compile("//\\s*pause\\s+if\\b:?\\s*(\\S.*?)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final int ALIKE = 20; // characters: many short cells differ by only a few
    private static final int DEEPEST = 1_000; // calls, which is about as much of a stack as an error remembers

    private static final String PATH_PREFIX = "groovy-jupyter/";
    private static final String PATH_SUFFIX = ".groovy";

    private static final Set<Debugger> ARMED = ConcurrentHashMap.newKeySet();
    private static volatile boolean anyArmed; // so that every other statement only has this to ask

    private final GroovyEvaluator evaluator;
    private final Map<String, String> paths = new ConcurrentHashMap<>();                // by the file name in stack traces
    private final Map<String, String> sources = new ConcurrentHashMap<>();              // by path
    private final Map<String, Set<Integer>> breakpoints = new ConcurrentHashMap<>();    // lines, by path
    private final Map<String, Map<Integer, Condition>> conditions = new ConcurrentHashMap<>(); // for those with one, by line
    private Call running; // the innermost, while pausing on errors: for the cell's thread
    private Throwable ending; // the latest to end a call
    private final List<Noted> noted = new ArrayList<>(); // what was running when it was thrown, the innermost first
    private volatile boolean pausingOnErrors;
    private boolean asking; // a condition, which mustn't pause itself: for the cell's thread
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
        conditions.clear();
        pausingOnErrors = false;
        resume(null);
    }

    /** Whether to pause when a cell is about to end with an error. */
    void pauseOnErrors(boolean wanted) {
        pausingOnErrors = on && wanted;
        arm();
    }

    /** A cell is about to be compiled, as it's written in the notebook. */
    void compiling(String file, String source) {
        if (on) {
            String path = add(source);
            paths.put(file, path);
            if (!breakpoints.containsKey(path)) {
                carryOver(path, source);
            }
        }
    }

    /**
     * JupyterLab only says where a cell's breakpoints are a second after the last change to it, which is too late for one that's
     * run straight away. So if this is mostly the same as a cell that has some, they move with the change until it does.
     */
    private void carryOver(String path, String source) {
        int[] best = null;
        String from = null;
        for (Map.Entry<String, Set<Integer>> each : breakpoints.entrySet()) {
            String old = each.getValue().isEmpty() ? null : sources.get(each.getKey());
            if (old == null) {
                continue;
            }
            int shortest = Math.min(old.length(), source.length());
            int before = 0;
            while (before < shortest && old.charAt(before) == source.charAt(before)) {
                before++;
            }
            int after = 0;
            while (after < shortest - before && old.charAt(old.length() - 1 - after) == source.charAt(source.length() - 1 - after)) {
                after++;
            }
            if (before + after >= ALIKE && (before + after) * 2 > Math.max(old.length(), source.length()) && (best == null || before + after > best[0] + best[1])) {
                best = new int[]{before, after};
                from = each.getKey();
            }
        }
        if (best == null) {
            return;
        }
        String old = sources.get(from);
        List<Integer> moved = new ArrayList<>();
        for (int line : breakpoints.get(from)) {
            int start = 0;
            for (int i = 1; i < line; i++) {
                start = old.indexOf('\n', start) + 1;
            }
            int now = start <= best[0] ? start : start >= old.length() - best[1] ? start + source.length() - old.length() : best[0];
            moved.add(1 + (int) source.substring(0, now).chars().filter(c -> c == '\n').count());
        }
        setBreakpoints(path, moved);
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
        Map<Integer, String> without = new LinkedHashMap<>();
        lines.forEach(line -> without.put(line, null));
        return setBreakpoints(path, without);
    }

    /** As {@link #setBreakpoints(String, Collection)}, with each line's condition, or null for what a comment there says. */
    Set<Integer> setBreakpoints(String path, Map<Integer, String> lines) {
        String source = sources.get(path);
        NavigableSet<Integer> possible = source == null ? null : evaluator.statementLines(source);
        Set<Integer> set = new TreeSet<>();
        Map<Integer, Condition> asked = new HashMap<>();
        lines.forEach((line, given) -> {
            Integer actual = possible == null ? line : possible.ceiling(line);
            if (actual != null) {
                set.add(actual);
                String condition = given != null && !given.isBlank() ? given : condition(source, actual);
                if (condition != null) {
                    asked.put(actual, new Condition(condition));
                }
            }
        });
        conditions.put(path, asked);
        breakpoints.put(path, set);
        arm();
        return set;
    }

    private static String condition(String source, int line) {
        if (source == null) {
            return null;
        }
        List<String> lines = source.lines().toList();
        Matcher beside = CONDITION.matcher(line <= lines.size() ? lines.get(line - 1) : "");
        if (beside.find()) {
            return beside.group(1);
        }
        Matcher above = CONDITION.matcher(line >= 2 && line <= lines.size() ? lines.get(line - 2).strip() : "");
        return above.lookingAt() ? above.group(1) : null;
    }

    Map<String, Set<Integer>> breakpoints() {
        return new TreeMap<>(breakpoints);
    }

    private void arm() {
        synchronized (ARMED) {
            if (on && (step != null || pausingOnErrors || breakpoints.values().stream().anyMatch(lines -> !lines.isEmpty()))) {
                ARMED.add(this);
            } else {
                ARMED.remove(this);
            }
            anyArmed = !ARMED.isEmpty();
        }
    }

    boolean wanted(String file, int line, boolean first) {
        return (step != null || pausingOnErrors || first && hasBreakpoint(file, line)) && !asking;
    }

    private boolean hasBreakpoint(String file, int line) {
        String path = paths.get(file);
        return path != null && breakpoints.getOrDefault(path, Set.of()).contains(line);
    }

    void reached(String file, int line, boolean first, Map<String, Object> locals) throws InterruptedException {
        if (pausingOnErrors) {
            remember(file, line, locals);
        }
        boolean breakpoint = first && hasBreakpoint(file, line) && holds(file, line, locals);
        Step wanted = step;
        if (!breakpoint && wanted == null) {
            return;
        }
        Map<String, Object> seen = new LinkedHashMap<>(locals);
        List<Frame> frames = frames(Thread.currentThread().getStackTrace(), Map.of());
        boolean stepped = wanted != null && switch (wanted) {
            case INTO -> true;
            case OVER -> frames.size() <= stepDepth;
            case OUT -> frames.size() < stepDepth;
        };
        if (breakpoint || stepped) {
            System.out.flush(); // what it's printed so far
            System.err.flush();
            pause(new Stop(Thread.currentThread(), frames, seen), breakpoint ? "breakpoint" : "step");
        }
    }

    /** Whether a breakpoint's condition is true, or it has none. One that fails pauses, rather than being missed, and says why once. */
    private boolean holds(String file, int line, Map<String, Object> locals) throws InterruptedException {
        Condition condition = conditions.getOrDefault(paths.get(file), Map.of()).get(line);
        if (condition == null) {
            return true;
        }
        asking = true;
        try {
            if (condition.compiled == null && !condition.failed) {
                condition.compiled = evaluator.compileAside(condition.code);
            }
            return condition.compiled == null || evaluator.isTrueAside(condition.compiled, locals);
        } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
            if (e instanceof InterruptedException interrupt) {
                throw interrupt;
            }
            if (!condition.failed) {
                condition.failed = true;
                System.err.println("Paused, as \"pause if " + condition.code + "\" failed: " + firstLine(e));
            }
            return true;
        } finally {
            asking = false;
        }
    }

    private static String firstLine(Throwable error) {
        return error.toString().lines().map(String::strip).filter(line -> !line.isEmpty() && !line.equals("startup failed:"))
                .limit(error instanceof CompilationFailedException ? 2 : 1).collect(Collectors.joining(" "));
    }

    /** Notes a call into a method or closure, for which there's something to say if an error comes from it. */
    Call entering(String file, int from, int to) {
        if (!pausingOnErrors || asking) {
            return null;
        }
        running = new Call(this, running, file, from, to);
        return running;
    }

    /** Notes that an error is ending a call. The first that it ends is where it's from, and its variables are kept from then on. */
    private void failing(Call call, Throwable error) {
        if (error == ending) {
            return;
        }
        ending = error;
        noted.clear();
        for (Call each = call; each != null && noted.size() < DEEPEST; each = each.caller) {
            noted.add(new Noted(each, each.locals));
        }
    }

    /** Notes the variables ahead of a statement, in case it turns out to be where an error comes from. */
    private void remember(String file, int line, Map<String, Object> locals) {
        Call call = running;
        if (call != null && call.covers(file, line)) {
            call.locals = locals;
        }
    }

    /**
     * A cell is about to end with an error, which is the time to look into it. Its own thread waits here. What it called has
     * gone, so the variables are those noted ahead of the statements that the error came through.
     */
    void failed(Throwable error) {
        if (!pausingOnErrors || error instanceof InterruptedException) {
            return;
        }
        Throwable shown = error;
        List<Frame> frames = framesOf(error);
        while (frames.isEmpty() && shown.getCause() != null && shown.getCause() != shown) {
            shown = shown.getCause();
            frames = framesOf(shown);
        }
        if (frames.isEmpty()) {
            return; // such as a cell that doesn't compile
        }
        System.out.flush();
        System.err.println("Paused, as this isn't caught: " + firstLine(shown));
        System.err.flush();
        try {
            Map<String, Object> locals = frames.get(0).locals();
            pause(new Stop(Thread.currentThread(), frames, locals == null ? Map.of() : locals), "exception");
        } catch (InterruptedException e) {
            // it's ending anyway, with the error
        }
    }

    /** An error's frames, with the variables of those that were noted. */
    private List<Frame> framesOf(Throwable error) {
        StackTraceElement[] trace = error.getStackTrace();
        Map<Integer, Map<String, Object>> locals = new HashMap<>();
        int next = 0;
        for (int i = 0; i < trace.length && next < noted.size(); i++) {
            if (noted.get(next).call().covers(trace[i].getFileName(), trace[i].getLineNumber())) {
                locals.put(i, noted.get(next++).locals());
            }
        }
        return frames(trace, locals);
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
        running = null;
        ending = null;
        noted.clear();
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
    private List<Frame> frames(StackTraceElement[] trace, Map<Integer, Map<String, Object>> locals) {
        List<Frame> frames = new ArrayList<>();
        for (int i = 0; i < trace.length; i++) {
            StackTraceElement frame = trace[i];
            String path = frame.getFileName() == null ? null : paths.get(frame.getFileName());
            if (path != null && frame.getLineNumber() > 0) {
                frames.add(new Frame(path, name(frame), frame.getLineNumber(), locals.get(i)));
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
