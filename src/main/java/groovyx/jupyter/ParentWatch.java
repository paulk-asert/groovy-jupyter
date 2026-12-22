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

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Ends the kernel when the Jupyter that started it is gone, as when it crashed or
 * was killed: nothing else would ever stop the kernel.
 */
final class ParentWatch {

    private ParentWatch() {
    }

    /** The Jupyter process that started this kernel, if one did. */
    static Optional<Long> parentPid(String jpyParentPid, boolean windows) {
        if (jpyParentPid == null || jpyParentPid.isBlank()) {
            return Optional.empty(); // started by hand, or meant to outlive its starter
        }
        if (windows) { // there it's a handle rather than a process id
            return ProcessHandle.current().parent().map(ProcessHandle::pid);
        }
        try {
            long pid = Long.parseLong(jpyParentPid.trim());
            return pid > 1 ? Optional.of(pid) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** Runs {@code gone} once the process has ended, or straight away if it already has. */
    static void watch(long pid, Runnable gone) {
        ProcessHandle.of(pid).ifPresentOrElse(parent -> parent.onExit().thenRun(gone), gone);
    }

    static void install() {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        parentPid(System.getenv("JPY_PARENT_PID"), windows).ifPresent(pid -> watch(pid, ParentWatch::exit));
    }

    private static void exit() {
        Thread halt = new Thread(() -> {
            try {
                TimeUnit.SECONDS.sleep(10);
            } catch (InterruptedException ignored) {
                // halt now
            }
            Runtime.getRuntime().halt(1); // a library's shutdown hook hung
        }, "parent-gone");
        halt.setDaemon(true);
        halt.start();
        System.exit(1);
    }
}
