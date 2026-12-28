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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MonitorProfileTest {

    private final GroovyKernel kernel = GroovyKernel.builder().build();
    private final GroovyEvaluator evaluator = kernel.getEvaluator();

    @BeforeEach
    void load() {
        kernel.onStartup(); // which the charts are shown by
        evaluator.getProfiles().searchPath().clear();
        evaluator.eval("profile 'monitor'");
    }

    @AfterEach
    void close() {
        kernel.onShutdown(false);
    }

    private String show(String code) {
        return String.valueOf(evaluator.eval(code));
    }

    @Test
    @SuppressWarnings("unchecked")
    void nowSaysWhatIsInUse() {
        List<Map<String, Object>> rows = (List<Map<String, Object>>) evaluator.eval("monitor.now()");
        List<Object> names = rows.stream().map(r -> r.get("what")).toList();
        assertTrue(names.containsAll(List.of("CPU, this kernel", "Memory, whole machine", "Kernel's heap")), names.toString());
        assertTrue(rows.stream().allMatch(r -> r.get("used").toString().matches("\\d+%|\\d+\\.\\d GB")), rows.toString());
    }

    @Test
    void duringGivesTheResultAndKeepsReadings() {
        evaluator.eval("profileSettings 'monitor', every: 0.1; monitor.now()"); // which waits for PowerShell to start, on Windows
        assertEquals("7", show("monitor.during { def end = System.nanoTime() + 1_000_000_000L; while (System.nanoTime() < end) { }; 7 }"));
        assertEquals("true", show("monitor.readings.size() >= 2"));
        assertEquals("true", show("monitor.readings.every { it.heap > 0 && it.memory > 0 && it.kernelCpu >= 0 && it.kernelCpu <= 100 }"));
        // one busy thread is one core's worth
        assertEquals("true", show("monitor.readings*.kernelCpu.max() >= 40 / Runtime.runtime.availableProcessors()"));
        assertEquals("true", show("monitor.readings.every { it.kernelMemory > 0.05 && it.kernelMemory < it.memory }"));
        assertEquals("boom", assertThrows(IllegalStateException.class,
                () -> evaluator.eval("monitor.during { throw new IllegalStateException('boom') }")).getMessage());
        assertEquals("true", show("n = monitor.readings.size(); sleep 700; monitor.readings.size() == n")); // nothing is watching
    }

    @Test
    void interruptingStillLeavesTheReadings() throws Exception {
        Thread cell = new Thread(() -> evaluator.eval("monitor.during { try { Thread.sleep(60_000) } catch (InterruptedException e) { stopped = true } }"));
        cell.start();
        Thread.sleep(1000);
        evaluator.interruptEval();
        cell.join(10_000);
        assertFalse(cell.isAlive());
        assertEquals("true", show("stopped && monitor.readings.size() >= 1 && !monitor.watching && !monitor.ticks"));
    }

    @Test
    void howOftenIsANumberOfSeconds() {
        for (String wrong : new String[]{"0", "-1", "4000", "Double.NaN"}) {
            String message = assertThrows(IllegalArgumentException.class,
                    () -> evaluator.eval("profileSettings 'monitor', every: " + wrong)).getMessage();
            assertTrue(message.contains("from 0.1 to 3600"), message);
        }
        assertEquals("1.0", show("monitor.every"));
        evaluator.eval("profileSettings 'monitor', every: 5");
        assertEquals("5.0", show("monitor.every"));
        evaluator.eval("profileSettings 'monitor', every: null");
        assertEquals("1.0", show("monitor.every"));
    }

    @Test
    void readsWhatTheSystemsToolsWrite() {
        evaluator.eval("source = monitor.source.class");
        assertEquals("[gpu:46.0, memory:3.0, name:Apple M4 Pro]", show("""
                source.macGpu('''+-o AGXAcceleratorG16X
                    "model" = "Apple M4 Pro"
                    "PerformanceStatistics" = {"In use system memory (driver)"=0,"Device Utilization %"=46,"In use system memory"=3221225472}
                ''').toString()"""));
        assertEquals("null", show("source.macGpu('') as String"));
        // each list is what it says when asked, and then what's left of it
        assertEquals("[[35.0, []], [0.0, []], [46.0, [9]], [0.0, []], [null, [9]]]", show("""
                [[0, 35], [0, 0], [46, 9], [0, null], [null, 9]].collect { says ->
                    [source.settledMacGpu { says.pop().with { it == null ? null : /"Device Utilization %"=$it/.toString() } }?.gpu, says]
                }.toString()"""));
        assertEquals("[25.0, null, null, null]", show("[0.25d, 0d, -1d, Double.NaN].collect { source.cpu(it) }.toString()"));
        assertEquals("[gpu:35.0, memory:2.0, total:8.0, name:NVIDIA GeForce RTX 4070]",
                show("source.nvidiaGpu('35, 2048, 8192, NVIDIA GeForce RTX 4070\\n').toString()"));
        assertEquals("[gpu:90.0, memory:3.0, total:48.0, name:A and 1 more]",
                show("source.nvidiaGpu('5, 1024, 24576, A\\n90, 2048, 24576, B\\n').toString()"));
        assertEquals("[gpu:5.0, memory:null, total:null, name:A]", show("source.nvidiaGpu('5, [N/A], [N/A], A').toString()"));
        assertEquals("null", show("source.nvidiaGpu('[N/A], 1, 2, A') as String"));
        assertEquals("null", show("source.nvidiaGpu(null) as String"));
        assertEquals(String.valueOf((100 - 10 + 20 + 5) * 16384L), show("""
                source.macMemory('''Mach Virtual Memory Statistics: (page size of 16384 bytes)
                Pages free:                                   303.
                Pages wired down:                              20.
                Pages purgeable:                               10.
                Anonymous pages:                              100.
                Pages occupied by compressor:                   5.
                '''.stripIndent())"""));
        assertEquals("null", show("source.macMemory(null) as String"));

        evaluator.eval("windows = Class.forName('WindowsCounters', true, monitor.class.classLoader)");
        assertEquals("[kernelMemory:119709696, gpu:72.9, kernelGpu:0.0, memory:1.0, total:47.0, name:Intel(R) Arc(TM) B390 GPU]",
                show("windows.parse('119709696\\t72.9\\t0.0\\t1073741824\\t50465865728\\tIntel(R) Arc(TM) B390 GPU').toString()"));
        assertEquals("[kernelMemory:5]", show("windows.parse('5').toString()")); // no GPU
        assertEquals("false", show("windows.getDeclaredField('SCRIPT').with { it.accessible = true; it.get(null) }.contains('\"')"));
    }

    @Test
    void aLongRunKeepsItsPeakInTheChart() {
        String html = show("""
                panel = Class.forName('MonitorPanel', true, monitor.class.classLoader).newInstance(monitor.source, 0)
                1000.times { panel.add(cpu: it == 501 ? 100d : 1d, heap: 0.1d) }
                panel.html('<note>')""");
        assertTrue(html.contains(",3.0 "), html); // the top of the chart
        assertTrue(html.contains(">1%</td>") && html.contains(">100%</td>"), html);
        assertTrue(html.contains("&lt;note&gt;"), html);
        assertFalse(html.contains("GPU"), html);
        assertTrue(html.split("<polyline points=\"")[1].split("\"")[0].split(" ").length <= 120, html);
        String svg = show("panel.svg('<note>')");
        assertTrue(svg.contains(",3.0 ") && svg.contains(">100%</text>") && svg.contains("&lt;note&gt;"), svg);
        assertEquals("true", show("new groovy.xml.XmlSlurper().parseText(panel.svg(\"it's <&> that\")).name() == 'svg'"));
    }
}
