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

import groovy.lang.Closure;
import org.codehaus.groovy.runtime.DefaultGroovyMethods;
import org.codehaus.groovy.runtime.FormatHelper;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The session's variables, as JupyterLab's Variables panel lists them (see {@link DebugMessages}): each with some of its value,
 * and a number to ask for its parts by, if it has any.
 * <p>
 * It's asked for them on the thread that also hears the stop button. Showing a value runs its class's own code, which may
 * be slow or never end, so that's done on another thread, and only waited for so long.
 */
final class Variables {

    static final int MAX_WIDTH = 200;
    static final int MAX_PARTS = 100;
    private static final int MAX_ARRAY_VALUES = 20;
    private static final String TOO_SLOW = "(took too long to show)";

    private final GroovyEvaluator evaluator;
    private final long limitMillis;
    private final Map<Integer, Object> expandable = new HashMap<>(); // since the variables were last listed
    private int lastReference; // never used again, so an old one can't find another value

    Variables(GroovyEvaluator evaluator, long limitMillis) {
        this.evaluator = evaluator;
        this.limitMillis = limitMillis;
    }

    /** The variables the notebook's cells made, by name: not its methods, nor what the kernel and its profiles add for cells to call. */
    synchronized List<Map<String, Object>> list() {
        expandable.clear();
        Map<Object, Object> own = new TreeMap<>();
        evaluator.ownVariables().forEach(own::put);
        return describe(own, 0);
    }

    /** A number to ask for these by, along with those already listed. */
    synchronized int refer(Map<String, Object> variables) {
        expandable.put(++lastReference, variables);
        return lastReference;
    }

    /** One value, described as those listed are. */
    synchronized Map<String, Object> describe(Object value) {
        return describe(Collections.singletonMap("", value), 0).get(0);
    }

    /** Lets go of the values listed. */
    synchronized void forget() {
        expandable.clear();
    }

    /** What's in the value with that number: the items of a collection, or the properties of an object. */
    synchronized List<Map<String, Object>> parts(int reference) {
        Object value = expandable.get(reference);
        if (value == null) {
            return List.of();
        }
        Map<Object, Object> parts = new LinkedHashMap<>();
        int[] more = new int[1];
        try {
            within(limitMillis, () -> {
                more[0] = addParts(value, parts);
                return null;
            });
        } catch (TimeoutException e) {
            return List.of(row("…", TOO_SLOW, 0));
        } catch (Exception e) {
            return List.of(row("…", "(" + e + ")", 0));
        }
        return describe(parts, more[0]);
    }

    private List<Map<String, Object>> describe(Map<?, ?> values, int more) {
        List<Map<String, Object>> rows = new ArrayList<>();
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limitMillis);
        for (Map.Entry<?, ?> entry : values.entrySet()) {
            Object value = entry.getValue();
            String shown;
            try {
                long left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
                shown = left <= 0 ? TOO_SLOW : within(left, () -> text(value));
            } catch (TimeoutException e) {
                shown = TOO_SLOW;
            } catch (Exception e) {
                shown = "(" + e + ")";
            }
            int reference = 0;
            if (hasParts(value)) {
                reference = ++lastReference;
                expandable.put(reference, value);
            }
            rows.add(row(String.valueOf(entry.getKey()), shown, reference));
        }
        if (more > 0) {
            rows.add(row("…", more + " more", 0));
        }
        return rows;
    }

    /** No type, as JupyterLab would show that rather than the value. */
    private static Map<String, Object> row(String name, String value, int reference) {
        return Map.of("name", name, "value", value, "variablesReference", reference, "evaluateName", name);
    }

    private static String text(Object value) {
        String text;
        if (value instanceof Closure<?> closure) {
            int parameters = closure.getMaximumNumberOfParameters();
            text = "a closure with " + (parameters == 1 ? "1 parameter" : parameters + " parameters");
        } else if (value != null && value.getClass().isArray()) {
            text = array(value);
        } else {
            text = FormatHelper.format(value, true, MAX_WIDTH);
        }
        return text.length() > MAX_WIDTH ? text.substring(0, text.offsetByCodePoints(0, text.codePointCount(0, MAX_WIDTH - 1))) + "…" : text;
    }

    /** The first few values, as there may be millions. */
    private static String array(Object array) {
        int length = Array.getLength(array);
        List<Object> first = new ArrayList<>();
        for (int i = 0; i < Math.min(length, MAX_ARRAY_VALUES); i++) {
            first.add(Array.get(array, i));
        }
        String text = FormatHelper.format(first, true, MAX_WIDTH);
        return length <= MAX_ARRAY_VALUES ? text : text.substring(0, text.length() - 1) + ", … " + length + " values]";
    }

    private static boolean hasParts(Object value) {
        if (value instanceof Map<?, ?> map) {
            return !map.isEmpty();
        }
        if (value instanceof Collection<?> items) {
            return !items.isEmpty();
        }
        if (value == null || value instanceof Closure || value instanceof Class || value instanceof CharSequence || value instanceof Enum) {
            return false;
        }
        if (value.getClass().isArray()) {
            return Array.getLength(value) > 0;
        }
        // Java's own, such as dates and files, say all there is to say already
        ClassLoader loader = value.getClass().getClassLoader();
        return loader != null && loader != ClassLoader.getPlatformClassLoader();
    }

    /** Adds the parts to show, and returns how many more there are. */
    private static int addParts(Object value, Map<Object, Object> parts) {
        if (value instanceof Map<?, ?> map) {
            Iterator<? extends Map.Entry<?, ?>> entries = map.entrySet().iterator();
            while (entries.hasNext() && parts.size() < MAX_PARTS) {
                Map.Entry<?, ?> entry = entries.next();
                parts.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return Math.max(0, map.size() - MAX_PARTS);
        }
        if (value instanceof Collection<?> items) {
            Iterator<?> each = items.iterator();
            for (int i = 0; each.hasNext() && i < MAX_PARTS; i++) {
                parts.put("[" + i + "]", each.next());
            }
            return Math.max(0, items.size() - MAX_PARTS);
        }
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            for (int i = 0; i < Math.min(length, MAX_PARTS); i++) {
                parts.put("[" + i + "]", Array.get(value, i));
            }
            return Math.max(0, length - MAX_PARTS);
        }
        Map<?, ?> properties = new TreeMap<>(DefaultGroovyMethods.getProperties(value));
        properties.remove("class");
        parts.putAll(properties);
        return 0;
    }

    /** Runs {@code body} as code in the session, on a thread of its own, which is left behind if it takes too long. */
    <T> T within(long millis, Callable<T> body) throws Exception {
        FutureTask<T> task = new FutureTask<>(body);
        Thread thread = new Thread(task, "groovy-jupyter-variables");
        thread.setDaemon(true);
        thread.setContextClassLoader(evaluator.getClassLoader());
        thread.start();
        try {
            return task.get(millis, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof Exception cause ? cause : e; // an Error may only be a value's own mistake
        } finally {
            task.cancel(true);
        }
    }
}
