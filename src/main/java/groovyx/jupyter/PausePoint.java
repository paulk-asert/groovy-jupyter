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

import java.util.Map;

/**
 * What a cell calls ahead of each of its statements when it was compiled with the debugger on (see {@link PausePoints}). Public
 * only for that: it's not for a notebook to call.
 */
public final class PausePoint {

    private PausePoint() {
    }

    /**
     * Whether to look into pausing here, which is asked so often that it has to be quick. Only the thread a cell runs on
     * pauses: the session isn't {@link GroovyEvaluator#current() current} on any other.
     *
     * @param first whether this is the first statement on its line, the one that a breakpoint there is for
     */
    public static boolean wanted(String file, int line, boolean first) {
        if (!Debugger.anyArmed()) {
            return false;
        }
        GroovyEvaluator session = GroovyEvaluator.current();
        return session != null && session.getDebugger().wanted(file, line, first);
    }

    /**
     * Pauses here until told to go on, unless it turns out that this isn't the place.
     *
     * @throws InterruptedException if the cell is interrupted while it's paused
     */
    public static void reached(String file, int line, boolean first, Map<String, Object> locals) throws InterruptedException {
        GroovyEvaluator session = GroovyEvaluator.current();
        if (session != null) {
            session.getDebugger().reached(file, line, first, locals);
        }
    }

    /**
     * Notes that a method or closure has been entered.
     *
     * @return what to give {@link #left} once it's over, or null if nobody needs to know
     */
    public static Object entering(String file, int from, int to) {
        if (!Debugger.anyArmed()) {
            return null;
        }
        GroovyEvaluator session = GroovyEvaluator.current();
        return session == null ? null : session.getDebugger().entering(file, from, to);
    }

    /** Notes that an error is ending it, and gives the error back to be thrown again. */
    public static Throwable failing(Object call, Throwable error) {
        if (call instanceof Debugger.Call it) {
            it.failing(error);
        }
        return error;
    }

    /** Notes that it's over, by returning or with an error. */
    public static void left(Object call) {
        if (call instanceof Debugger.Call it) {
            it.left();
        }
    }
}
