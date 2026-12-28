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
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
class DebuggerTest {
    private final GroovyEvaluator evaluator = new GroovyEvaluator();
    private final Debugger debugger = evaluator.getDebugger();
    private final BlockingQueue<String> events = new LinkedBlockingQueue<>();
    private CompletableFuture<Object> running;

    @BeforeEach
    void turnOn() {
        debugger.onEvent((event, body) -> events.add(event + (body.containsKey("reason") ? " " + body.get("reason") : "")));
        debugger.turnOn();
    }

    @AfterEach
    void turnOff() {
        debugger.turnOff();
    }

    private void breakAt(String cell, Integer... lines) {
        debugger.setBreakpoints(debugger.add(cell), List.of(lines));
    }

    private void start(String cell) {
        running = CompletableFuture.supplyAsync(() -> evaluator.eval(cell), task -> new Thread(task, "a cell").start());
    }

    private String event() throws InterruptedException {
        String event = events.poll(30, TimeUnit.SECONDS);
        return event == null ? "none" : event;
    }

    /** Where it's paused: the lines of its frames, and the variables. */
    private String paused(String reason) throws InterruptedException {
        assertEquals("stopped " + reason, event());
        return where();
    }

    private String where() {
        Debugger.Stop stop = debugger.stop();
        return stop.frames().stream().map(frame -> frame.name() + ":" + frame.line()).toList() + " " + stop.locals();
    }

    private String step(Debugger.Step how) throws InterruptedException {
        debugger.resume(how);
        assertEquals("continued", event());
        return paused("step");
    }

    private Object finish() throws Exception {
        debugger.resume(null);
        assertEquals("continued", event());
        Object result = running.get(30, TimeUnit.SECONDS);
        assertNull(events.poll(), "it has ended");
        return result;
    }

    @Test
    void namesACellAsJupyterLabDoes() {
        // from its own murmur2, with a seed of 0
        assertEquals(0, Debugger.murmur2(new byte[0]));
        assertEquals(2355083700L, Integer.toUnsignedLong(Debugger.murmur2("x = 1".getBytes(UTF_8))));
        assertEquals(3469085189L, Integer.toUnsignedLong(Debugger.murmur2("println 'Grüße 👋'".getBytes(UTF_8))));
        assertEquals(324500635L, Integer.toUnsignedLong(Debugger.murmur2("abc".getBytes(UTF_8))));
    }

    @Test
    void pausesAtABreakpointAndGoesOn() throws Exception {
        String cell = """
                def total(prices) {
                    def sum = 0
                    for (price in prices) {
                        sum += price
                    }
                    sum
                }
                total([1, 2])""";
        breakAt(cell, 4);
        start(cell);
        assertEquals("[total:4, cell:8] {prices=[1, 2], sum=0, price=1}", paused("breakpoint"));
        debugger.resume(null);
        assertEquals("continued", event());
        assertEquals("[total:4, cell:8] {prices=[1, 2], sum=1, price=2}", paused("breakpoint"));
        assertEquals(3, finish());
    }

    @Test
    void steps() throws Exception {
        String cell = """
                def twice(n) {
                    def result = n * 2
                    result
                }
                a = twice(1)
                b = [3, 4].collect {
                    twice(it)
                }
                a + b.sum()""";
        breakAt(cell, 5);
        start(cell);
        assertEquals("[cell:5] {}", paused("breakpoint"));
        assertEquals("[twice:2, cell:5] {n=1}", step(Debugger.Step.INTO));
        assertEquals("[twice:3, cell:5] {n=1, result=2}", step(Debugger.Step.OVER));
        assertEquals("[cell:6] {}", step(Debugger.Step.OUT));
        assertEquals("[closure:7, cell:6] {it=3}", step(Debugger.Step.INTO));
        assertEquals("[closure:7, cell:6] {it=4}", step(Debugger.Step.OVER));
        assertEquals("[twice:2, closure:7, cell:6] {n=4}", step(Debugger.Step.INTO));
        assertEquals("[cell:9] {}", step(Debugger.Step.OUT).replaceFirst("^\\[closure.*", "unexpected"));
        assertEquals(16, finish());
    }

    @Test
    void steppingEndsWithTheCell() throws Exception {
        breakAt("x = 1", 1);
        start("x = 1");
        paused("breakpoint");
        debugger.resume(Debugger.Step.OVER);
        assertEquals("continued", event());
        assertEquals(1, running.get());
        assertEquals(2, evaluator.eval("x + 1"));
        assertNull(events.poll());
        assertTrue(Debugger.anyArmed(), "for the breakpoint");
        breakAt("x = 1");
        assertFalse(Debugger.anyArmed());
    }

    /** With several on a line, or a closure there, the breakpoint is for the first: stepping goes to the rest. */
    @Test
    void aBreakpointPausesOncePerLine() throws Exception {
        String cell = "a = 1; b = 2; [a, b].collect { it * 2 }";
        breakAt(cell, 1);
        start(cell);
        assertEquals("[cell:1] {}", paused("breakpoint"));
        step(Debugger.Step.INTO);
        step(Debugger.Step.INTO);
        assertEquals("[closure:1, cell:1] {it=1}", step(Debugger.Step.INTO));
        assertEquals(List.of(2, 4), finish());
    }

    @Test
    void aBreakpointGoesToTheNextStatement() {
        String cell = """
                // a comment
                import java.time.LocalDate

                class Person {
                    String name
                    String greet() {
                        "Hello $name"
                    }
                }
                if (true)
                    println 'x'
                """;
        String path = debugger.add(cell);
        assertEquals("[7, 10, 11]", debugger.setBreakpoints(path, List.of(1, 7, 8, 11)).toString());
        assertEquals("[]", debugger.setBreakpoints(path, List.of(12)).toString());
        assertEquals("[2]", debugger.setBreakpoints(debugger.add("x = [1,\n"), List.of(2)).toString(), "it can't be parsed yet");
        evaluator.rewriteCells(code -> code.startsWith("%%") ? List.of("'not Groovy'") : List.of(code));
        assertEquals("[]", debugger.setBreakpoints(debugger.add("%%python\n1 + 1"), List.of(1, 2)).toString());
    }

    @Test
    void anInterruptEndsAPause() throws Exception {
        String cell = "try {\n  x = 1\n} finally {\n  tidied = true\n}";
        breakAt(cell, 2);
        start(cell);
        paused("breakpoint");
        evaluator.interruptEval();
        assertEquals("continued", event());
        Throwable cause = assertThrows(ExecutionException.class, () -> running.get()).getCause();
        assertInstanceOf(InterruptedException.class, cause);
        assertEquals(Map.of("tidied", true), evaluator.ownVariables());
        assertNull(debugger.stop());
        assertEquals(2, evaluator.eval("1 + 1"));
    }

    @Test
    void turningItOffLetsAPausedCellGoOn() throws Exception {
        String cell = "for (i in 1..3) {\n  last = i\n}";
        breakAt(cell, 2);
        start(cell);
        paused("breakpoint");
        debugger.turnOff();
        running.get(30, TimeUnit.SECONDS);
        assertEquals(3, evaluator.ownVariables().get("last"));
        assertTrue(debugger.breakpoints().isEmpty());
        assertFalse(Debugger.anyArmed());
    }

    @Test
    void codeFromBeforeItWasTurnedOnDoesNotPause() throws Exception {
        debugger.turnOff();
        String before = "def early(n) {\n  n + 1\n}\nHIDDEN";
        evaluator.eval(before);
        debugger.turnOn();
        breakAt(before, 2);
        assertEquals(2, evaluator.eval("early(1)"));
        assertNull(events.poll());
        // and code from while it was on still does after it's been off
        String since = "def later(n) {\n  n + 1\n}\nHIDDEN";
        evaluator.eval(since);
        debugger.turnOff();
        debugger.turnOn();
        breakAt(since, 2);
        start("later(1)");
        assertEquals("[later:2, cell:1] {n=1}", paused("breakpoint"));
        assertEquals(2, finish());
    }

    @Test
    void onlyTheCellsOwnThreadPauses() throws Exception {
        String cell = "def seen = []\nThread.start {\n  seen << 1\n}.join()\nseen";
        breakAt(cell, 3);
        assertEquals(List.of(1), evaluator.eval(cell));
        assertNull(events.poll());
    }

    /** Or a closure could no longer be serialized, which is how Spark sends it to its tasks. */
    @Test
    void aClosureHoldsOnToNoMoreThanItUses() throws Exception {
        String cell = """
                def closures(unused, used) {
                    def other = new Object()
                    return { n ->
                        def sum = n + used
                        sum
                    }
                }
                c = closures(new Object(), 10)
                new ObjectOutputStream(new ByteArrayOutputStream()).writeObject(c.dehydrate())
                c(1)""";
        breakAt(cell, 5);
        start(cell);
        assertEquals("[closure:5, cell:10] {used=10, n=1, sum=11}", paused("breakpoint"));
        assertEquals(11, finish());
    }

    @Test
    void showsThisInAClassButNotInACell() throws Exception {
        String cell = """
                class Counter {
                    int n
                    Counter(int start) {
                        super()
                        n = start
                    }
                    static zero() {
                        new Counter(0)
                    }
                    String toString() { "at $n" }
                }
                Counter.zero()""";
        breakAt(cell, 5, 8);
        start(cell);
        assertEquals("[Counter.zero:8, cell:12] {}", paused("breakpoint"));
        debugger.resume(null);
        event();
        assertEquals("[new Counter:5, Counter.zero:8, cell:12] {this=at 0, start=0}", paused("breakpoint"));
        assertEquals("at 0", finish().toString());
    }

    @Test
    void typedVariablesAreListedByTheirOwnNames() throws Exception {
        String cell = "int rate = 3\ndef (a, b) = [1, 2]\nrate + a + b";
        breakAt(cell, 1);
        start(cell);
        paused("breakpoint");
        assertEquals("[cell:2] {}", step(Debugger.Step.OVER));
        assertEquals("[cell:3] {}", step(Debugger.Step.OVER));
        assertEquals(6, finish());
    }

    @Test
    void codeRunAsideSeesTheVariablesButChangesNone() throws Exception {
        evaluator.eval("import java.time.LocalDate as Day\nfactor = 10\ndef scale(n) { n * factor }\nHIDDEN");
        String cell = "[1, 2].each { n ->\n  def square = n * n\n  last = square\n}";
        breakAt(cell, 3);
        start(cell);
        paused("breakpoint");
        Map<String, Object> locals = debugger.stop().locals();
        assertEquals(10, evaluator.evalAside("scale(square)", locals));
        assertEquals("1970-01-01", evaluator.evalAside("Day.EPOCH", locals).toString());
        assertEquals(5, evaluator.evalAside("factor = 5", locals));
        assertEquals(10, evaluator.ownVariables().get("factor"));
        breakAt(cell);
        finish();
        assertEquals(4, evaluator.ownVariables().get("last"));
    }

    /** Steps through every statement, to see that the pause points don't change what code does. */
    @ParameterizedTest
    @ValueSource(strings = {
            "def f(n) { switch (n) { case 1: 'one'; break; case 2: return 'two'; default: 'many' } }\n(1..3).collect { f(it) }",
            "x = 2\nswitch (x) { case 1 -> 'a'\n case 2 -> 'b'\n default -> 'c' }",
            "def r = []\nouter:\nfor (int i = 0; i < 3; i++) {\n  for (j in 0..3) {\n    if (j == 2) continue outer\n    if (i == 2) break outer\n    r << [i, j]\n  }\n}\nr",
            "int n = 0\ndo n++\nwhile (n < 3)\nwhile (n < 6) n++\nn",
            "def r = []\nfor (int i, v in ['a', 'b']) r << i + v\nr",
            "def f(n) { if (n > 1) 'big' else if (n == 1) 'one' else 'small' }\n[f(0), f(1), f(2)]",
            "def f(n) { switch (n) { case 1:\n 'one'\n break\n case 2:\n for (i in 1..3) { if (i == 2) break }\n break\n default: 'other' } }\n[f(1), f(2), f(3)]",
            "def r = []\ntry { throw new IOException('x') } catch (IOException | IllegalStateException e) { r << e.message } finally { r << 'done' }\nr",
            "def f(final int a) { final int b\n if (a > 1) { b = 1 } else { b = 2 }\n final c = a + b\n c }\nf(3)",
            "def f(a, b = a + 1, ... rest) { [a, b, rest.length] }\n[f(1), f(1, 5, 6)]",
            "[[1, 2], [3, 4]].collect { _, b -> b }",
            "def add = { a, b = 2 -> a + b }\n[add(1), add(1, 5), add.curry(3)()]",
            "java.util.function.Function<Integer, Integer> f = x -> x + 1\n[f.apply(1), [1, 2].stream().map(y -> { def z = y * 2; z }).toList()]",
            "interface Shape { double area(); default String text() { \"area ${area()}\" } }\nrecord Square(double side) implements Shape { double area() { side * side } }\nnew Square(3).text()",
            "record Range2(int low, int high) { Range2 { if (low > high) throw new IllegalArgumentException() } }\nnew Range2(1, 2).toString()",
            "enum Planet { EARTH(9.8), MARS(3.7); final g; Planet(g) { this.g = g }; def weight(m) { m * g } }\nPlanet.values()*.weight(2)",
            "trait Loud { String prefix = 'HEY'; def shout(s) { def up = s.toUpperCase(); \"$prefix $up\" } }\nclass Dog implements Loud { }\nnew Dog().shout('woof')",
            "def make(int n) { def r = new Comparator<Integer>() { int compare(Integer a, Integer b) { def d = b - a; d * n } }; r }\n[1, 3, 2].sort(make(1))",
            "class Base { def v; Base(v) { this.v = v } }\nclass Sub extends Base { static made = 0; static { made = 5 }; Sub(a, b) { super(a + b); made++ }; Sub() { this(1, 2) } }\n[new Sub().v, Sub.made]",
            "@groovy.transform.CompileStatic\nint sum(List<Integer> ns) { int t = 0\n for (Integer n : ns) { t += n }\n ns.each { Integer i -> t += i }\n long big = t\n double d = big / 2\n t + (int) d }\nsum([1, 2, 3])",
            "@groovy.transform.CompileStatic\nclass Calc { private int base = 2\n int run(int x) { int y = x + base; def f = { int z -> z * y + base }; f(3) }\n static List<String> up(List<String> s) { s.stream().map(t -> t.toUpperCase()).toList() }\n static <T extends Comparable<T>> T most(Collection<T> c) { T best = null; for (T t in c) { if (best == null || t > best) best = t }; best } }\n[new Calc().run(1), Calc.up(['a']), Calc.most([3, 9, 4])]",
            "@groovy.transform.CompileStatic\nint f(Object o) { if (o instanceof String) { return o.length() } else if (o instanceof Integer) { o + 1 } else { 0 } }\n[f('abc'), f(4), f(null)]",
            "@groovy.transform.TailRecursive\ndef fact(BigInteger n, BigInteger acc = 1G) { if (n < 2) return acc\n fact(n - 1, n * acc) }\nfact(20)",
            "@groovy.transform.Memoized\ndef fib(n) { n < 2 ? n : fib(n - 1) + fib(n - 2) }\nfib(20)",
            "@groovy.transform.Canonical class P { String n; int a = 3 }\n@groovy.transform.Field int twice = 2\ndef go() { twice * 2 }\n[new P('x').toString(), go()]",
            "GQ { from n in [1, 2, 3]\n where n > 1\n select n, n * n as sq }.toList().collect { it.sq }",
            "def e = groovy.json.JsonSlurper.simpleName\ndef s = new StringBuilder()\ns.with { append('a')\n append('b') }\n[e, s.toString()]",
            "def m = [a: 1]\nm.b ?= 5\ndef (p, *q) = [1, 2, 3]\n[m, p, q]",
            "synchronized (this) { x = 1 }\ntry (def r = new StringReader('hi')) { x = r.text }\nassert x == 'hi' : 'no'\nx",
            "def gen(n) { def count = 0; def next\n next = { -> count++ < n ? next() : count }\n next() }\ngen(5)",
            "class A { def m() { def x = 1; [1, 2].collect { a -> [3].collect { b -> a + b + x + hashCode() * 0 } }.flatten() } }\nnew A().m()",
            "var s = 0\ndef up = { -> s += 1 }\nup()\n(1..3).each { s += it }\ns",
    })
    void doesNotChangeWhatCodeDoes(String cell) throws Exception {
        String expected = String.valueOf(new GroovyEvaluator().eval(cell));
        List<String> seen = new ArrayList<>();
        breakAt(cell, 1);
        start(cell);
        while (!running.isDone()) {
            String event = events.poll(50, TimeUnit.MILLISECONDS);
            if (event != null && event.startsWith("stopped")) {
                seen.add(where());
                debugger.resume(Debugger.Step.INTO);
            }
        }
        assertEquals(expected, String.valueOf(running.get()));
        assertTrue(!seen.isEmpty(), "it paused");
    }
}
