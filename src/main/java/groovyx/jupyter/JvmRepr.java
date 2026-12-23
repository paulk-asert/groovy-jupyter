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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.function.Function;

/**
 * How libraries that use jvm-repr, which several JVM kernels share, show their values: an object may be a
 * {@code jupyter.AsDisplayData}, or its type have a displayer registered with {@code jupyter.Displayers}.
 * Called by name, since those classes are the session's, if it has them at all.
 */
final class JvmRepr {

    private final Function<String, Class<?>> loadedClasses;

    /** @param loadedClasses gives a class of the session by its name, or null if the session hasn't used it */
    JvmRepr(Function<String, Class<?>> loadedClasses) {
        this.loadedClasses = loadedClasses;
    }

    /** What {@code value} says to show for itself, described as {@code original}, or null if it's no {@code AsDisplayData}. */
    static DisplayData ofItself(Object value, Object original) {
        Class<?> type = value == null ? null : interfaceOf(value.getClass());
        return type == null ? null : bundle(type, "display", value, original);
    }

    /** Whether there may be displayers: none can have been registered without the class. */
    boolean inUse() {
        return loadedClasses.apply("jupyter.Displayers") != null;
    }

    /** What the displayer registered for {@code value} shows, or null if there isn't one. */
    DisplayData registered(Object value) {
        Class<?> displayers = value == null ? null : loadedClasses.apply("jupyter.Displayers");
        return displayers == null ? null : bundle(displayers, "display", null, value, value);
    }

    private static DisplayData bundle(Class<?> type, String name, Object target, Object value, Object... args) {
        try {
            Method method = args.length == 0 ? type.getMethod(name) : type.getMethod(name, Object.class);
            // jvm-repr's answer for a type without a displayer is its toString()
            if (method.invoke(target, args) instanceof Map<?, ?> shown && MimeBundle.isOne(shown)
                    && !(shown.size() == 1 && String.valueOf(value).equals(shown.get("text/plain")))) {
                return MimeBundle.of(shown, value);
            }
        } catch (InvocationTargetException e) {
            System.err.println("A " + value.getClass().getName() + " failed to display: " + e.getCause());
        } catch (ReflectiveOperationException | LinkageError e) {
            System.err.println("A " + value.getClass().getName() + " can't be displayed: " + e);
        }
        return null;
    }

    private static Class<?> interfaceOf(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Class<?> implemented : c.getInterfaces()) {
                Class<?> found = implemented.getName().equals("jupyter.AsDisplayData") ? implemented : interfaceOf(implemented);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
