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

import groovy.lang.Script;

import java.io.InvalidObjectException;
import java.io.ObjectStreamException;
import java.io.Serial;
import java.io.Serializable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What every cell is an instance of. A closure in a cell belongs to it, so a library that serializes the functions it's given,
 * as Flink and Spark do even when they run in the kernel, would try to serialize the cell, and with it the whole session.
 * This leaves a reference to the cell in its place, which stands for the same cell when it's read back. So a closure
 * can use the session's variables and methods as usual.
 * <p>
 * That only works within the kernel. A cluster's other machines don't have the cell, and there it's an error that says so.
 */
public abstract class CellScript extends Script implements Serializable {

    /** The cells that have been serialized, for as long as the kernel runs, as there's no telling when they'll be read. */
    private static final Map<UUID, CellScript> SERIALIZED = new ConcurrentHashMap<>();

    private transient UUID id;

    /** Not private, for the subclass that a cell is to have it. */
    @Serial
    protected final Object writeReplace() {
        synchronized (SERIALIZED) {
            if (id == null) {
                id = UUID.randomUUID();
                SERIALIZED.put(id, this);
            }
        }
        return new Reference(id, getClass().getName());
    }

    private record Reference(UUID id, String cell) implements Serializable {

        @Serial
        private Object readResolve() throws ObjectStreamException {
            CellScript script = SERIALIZED.get(id);
            if (script == null) {
                throw new InvalidObjectException("a closure from " + cell + " can only run in the notebook's kernel, as it may use the session's "
                        + "variables. To run elsewhere, use a class that implements the library's interface and Serializable");
            }
            return script;
        }
    }
}
