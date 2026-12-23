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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Timeout(30)
class CellListenerTest {

    private final GroovyEvaluator evaluator = new GroovyEvaluator();
    private final List<String> heard = new CopyOnWriteArrayList<>();
    private final CountDownLatch startedOnce = new CountDownLatch(1);

    private final CellListener listener = new CellListener() {
        @Override
        public void started() {
            heard.add("started");
            startedOnce.countDown();
        }

        @Override
        public void interrupted() {
            heard.add("interrupted");
        }

        @Override
        public void finished() {
            heard.add("finished" + (Thread.currentThread().isInterrupted() ? ", still interrupted" : ""));
        }
    };

    @Test
    void hearsEachCellStartAndEndEvenIfItFails() {
        evaluator.addCellListener(listener);
        assertEquals(List.of(), heard);
        evaluator.eval("1");
        assertThrows(IllegalStateException.class, () -> evaluator.eval("throw new IllegalStateException()"));
        assertEquals(List.of("started", "finished", "started", "finished"), heard);
    }

    @Test
    void oneAddedByACellHearsOfThatCell() {
        evaluator.getBinding().setVariable("listener", listener);
        evaluator.eval("groovyx.jupyter.GroovyEvaluator.current().addCellListener(listener)");
        assertEquals(List.of("started", "finished"), heard);
    }

    @Test
    void aWidgetsListenerCountsAsACell() {
        evaluator.addCellListener(listener);
        evaluator.callback(() -> heard.add("ran"));
        assertEquals(List.of("started", "ran", "finished"), heard);
    }

    @Test
    void hearsOfAnInterruptBeforeTheEnd() throws InterruptedException {
        evaluator.addCellListener(listener);
        Thread runner = new Thread(() -> assertThrows(InterruptedException.class, () -> evaluator.eval("while (true) { }")));
        runner.start();
        startedOnce.await();
        evaluator.interruptEval();
        runner.join(10_000);
        assertFalse(runner.isAlive());
        evaluator.interruptEval(); // nothing is running
        assertEquals(List.of("started", "interrupted", "finished"), heard);
    }

    @Test
    void aListenerThatFailsDoesNotStopTheCell() {
        evaluator.addCellListener(new CellListener() {
            @Override
            public void started() {
                throw new IllegalStateException("mine");
            }
        });
        evaluator.addCellListener(listener);
        assertEquals(42, evaluator.eval("6 * 7"));
        assertEquals(List.of("started", "finished"), heard);
    }
}
