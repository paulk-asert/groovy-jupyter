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

/**
 * Hears when a cell starts, ends and is interrupted, for a profile whose library does work outside the cell's own
 * thread, such as Spark. A widget's listener counts as a cell. Add one with {@link GroovyEvaluator#addCellListener}.
 */
public interface CellListener {

    /** A cell is about to run, on the thread that runs it. */
    default void started() {
    }

    /**
     * The user interrupted the cell, whose thread has already been told. This is on another thread, never after
     * {@link #finished} has begun, and the cell can't end until it returns: so be quick, and leave anything slow to a thread.
     */
    default void interrupted() {
    }

    /** The cell has ended, however it did, on the thread that ran it. What's displayed now is still part of its output. */
    default void finished() {
    }
}
