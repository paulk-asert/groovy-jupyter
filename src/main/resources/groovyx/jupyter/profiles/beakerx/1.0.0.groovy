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
// Runs notebooks written for BeakerX: %%classpath, %import, OutputCell and its XY charts (drawn as Vega-Lite)
//
// BeakerX's own jars aren't used: they're not on Maven Central, and its charts need a front-end
// extension. These are small stand-ins with the same names, so the session's classpath gets only
// what the notebook adds. Cells that aren't Groovy are rewritten before they're compiled:
//   %%classpath add mvn, %classpath add mvn|jar, %classpath config resolver   fetch at once
//   %import a.b.C, %import static a.b.C.*                                     a plain import
// Any other BeakerX magic is an error that says what to use instead.
//
// The classes in packages are those that libraries written for BeakerX link against, such as
// tablesaw-beakerx: tech.tablesaw.beakerx.TablesawDisplayer.register() then works as it is.
import groovy.grape.Grape
import groovyx.jupyter.GroovyDisplays
import groovyx.jupyter.GroovyEvaluator
import org.dflib.jjava.jupyter.kernel.display.DisplayDataRenderable
import org.dflib.jjava.jupyter.kernel.display.RenderContext

/** What %classpath add mvn becomes: each item is a group:name:version[:type[:classifier]] or the same split by spaces. */
String beakerxAddMvn(List<String> items) {
    def deps = items.collect { item ->
        def parts = item.trim().split(/\s+/) as List
        if (parts.size() == 1) {
            parts = item.trim().split(':') as List
        }
        if (parts.size() < 3 || parts.size() > 5) {
            throw new IllegalArgumentException("expected 'group name version [type classifier]' or 'group:name:version', got: $item")
        }
        def dep = [group: parts[0], module: parts[1], version: parts[2]]
        if (parts.size() > 3) dep.ext = parts[3]
        if (parts.size() > 4) dep.classifier = parts[4]
        dep
    }
    Grape.grab([classLoader: GroovyEvaluator.current().classLoader], *deps)
    'added ' + deps.collect { "${it.module} ${it.version}" }.join(', ')
}

/** What %classpath add jar becomes: jars, class directories, or dir/* for every jar in a directory. */
String beakerxAddJar(List<String> items) {
    def files = items.collectMany { item ->
        def path = item.trim()
        if (path.endsWith('*')) {
            return (new File(path[0..<-1] ?: '.').listFiles() ?: []).findAll { it.name.endsWith('.jar') }.sort()
        }
        [new File(path)]
    }
    def missing = files.findAll { !it.exists() }
    if (missing || !files) {
        throw new FileNotFoundException("no jar at ${(missing ?: items).join(', ')}")
    }
    files.each { GroovyEvaluator.current().classLoader.addURL(it.toURI().toURL()) }
    "added ${files*.name.join(', ')}"
}

/** What %classpath config resolver becomes. */
String beakerxResolver(String name, String url) {
    Grape.addResolver([name: name, root: url])
    "added repository $name"
}

// %%
package com.twosigma.beakerx.jvm.object

class OutputCell {
    public static final Object HIDDEN = null
    /** What a Displayer returns when it has displayed the value itself. */
    public static final Map DISPLAYER_HIDDEN = Collections.emptyMap()
}

// %%
package jupyter

/** Turns a value into its representation for each MIME type (from jvm-repr, which BeakerX shares with other kernels). */
abstract class Displayer<T> {
    abstract Map<String, String> display(T value)
}

// %%
package jupyter

/** The displayers the kernel asks, as it does jvm-repr's own, about values that it would only show as text. */
class Displayers {
    private static final Map<Class, Displayer> DISPLAYERS = new java.util.concurrent.ConcurrentHashMap<>()
    private static final ThreadLocal<Map<String, String>> SHOWN = new ThreadLocal<>()

    /** Displays values of the type with the displayer, replacing an earlier one. */
    static <T> void register(Class<T> type, Displayer<T> displayer) {
        DISPLAYERS[type] = displayer
    }

    /** The value's representations, from the displayer for its nearest type. Empty if it has none. */
    static Map<String, String> display(Object value) {
        def displayer = find(value.getClass())
        if (displayer == null) {
            return [:]
        }
        def outer = SHOWN.get()
        Map<String, String> shown = [:]
        SHOWN.set(shown)
        try {
            shown + displayer.display(value)
        } finally {
            SHOWN.set(outer)
        }
    }

    private static Displayer find(Class type) {
        List<Class> types = [type]
        for (int i = 0; i < types.size(); i++) {
            def displayer = DISPLAYERS[types[i]]
            if (displayer != null) {
                return displayer
            }
            types.addAll(types[i].interfaces as List)
            if (types[i].superclass != null) {
                types << types[i].superclass
            }
        }
        null
    }

    /** What has been shown for the value being displayed on this thread, to add to, or null if there's no such value. */
    static Map<String, String> shown() { SHOWN.get() }
}

// %%
package com.twosigma.beakerx.table

import groovyx.jupyter.GroovyDisplays
import groovyx.jupyter.Notebook
import jupyter.Displayers

/** An HTML table of the first rows. BeakerX's could also be sorted, filtered and formatted. */
class TableDisplay {
    interface Element {
        String get(int columnIndex, int rowIndex)
    }

    private final String html

    TableDisplay(int rowCount, int columnCount, List<String> columnNames, Element element) {
        html = GroovyDisplays.tableHtml(columnNames, rowCount) { row, column -> element.get(column, row) }
    }

    void display() {
        def shown = Displayers.shown()
        if (shown != null) {
            shown['text/html'] = html
        } else {
            Notebook.displayHtml(html)
        }
    }
}

// %%
import com.twosigma.beakerx.jvm.object.OutputCell

/** Text in a cell that BeakerX handled itself, as the Groovy to run instead (see GroovyEvaluator.rewriteCells). */
class BeakerXCells {

    private static final Map<String, String> INSTEAD = [
            html  : 'displayHtml(...)', HTML: 'displayHtml(...)', javascript: 'displayHtml(...)', js: 'displayHtml(...)',
            bash  : "Groovy's 'command'.execute().text", sql: "the spark profile's spark.rows(...) or groovy.sql.Sql",
            time  : 'System.timedMillis { ... }', timeit: 'System.timedMillis { ... }',
            groovy: 'the cell without its %%groovy line', unimport: "an alias: import a.b.C as D"]

    static List<String> rewrite(String source) {
        def lines = source.split(/\r?\n/, -1) as List // a notebook file may have Windows line endings
        int first = lines.findIndexOf { it.trim() }
        if (first >= 0 && lines[first].startsWith('%%')) {
            def magic = lines[first].trim()
            def add = magic =~ /^%%classpath\s+add\s+(mvn|jar)\b(.*)$/
            if (!add.matches()) {
                throw unsupported(magic)
            }
            def items = ([add.group(2)] + lines.drop(first + 1))*.trim().findAll { it && !it.startsWith('//') }
            return [helperCall(add.group(1), items)]
        }
        // a line magic runs before the code after it compiles, so that code can use what it adds
        List<String> parts = []
        List<String> code = []
        lines.eachWithIndex { line, i ->
            def magic = line =~ /^%(classpath|import|unimport|time|timeit|lsmagic|async)\b\s*(.*)$/
            if (!magic.matches()) {
                code << line
            } else if (magic.group(1) == 'import') {
                code << 'import ' + magic.group(2)
            } else {
                def add = magic.group(2) =~ /^add\s+(mvn|jar)\s+(.+)$/
                def resolver = magic.group(2) =~ /^config\s+resolver\s+(\S+)\s+(\S+)\s*$/
                if (magic.group(1) != 'classpath' || !(add.matches() || resolver.matches())) {
                    throw unsupported(line.trim())
                }
                if (code.any { it.trim() }) {
                    parts << code.join('\n')
                }
                parts << (add.matches() ? helperCall(add.group(1), [add.group(2).trim()])
                        : "beakerxResolver(${resolver.group(1).inspect()}, ${resolver.group(2).inspect()})".toString())
                code = [''] * (i + 1) // keeps the line numbers in errors
            }
        }
        if (!parts || code.any { it.trim() }) {
            parts << code.join('\n')
        }
        parts
    }

    private static String helperCall(String kind, List<String> items) {
        "${kind == 'mvn' ? 'beakerxAddMvn' : 'beakerxAddJar'}(${items*.toString().inspect()})"
    }

    private static Exception unsupported(String magic) {
        def name = (magic =~ /^%+(\w*)/)[0][1]
        def instead = INSTEAD[name]
        new UnsupportedOperationException("the beakerx profile doesn't support '$magic'" + (instead ? "; use $instead" : ''))
    }
}

/** BeakerX's colours; it also took java.awt.Color's, and code may declare either as a parameter.
 *  The constants are public fields, as a property named red would replace getRed(). */
@groovy.transform.InheritConstructors
class Color extends java.awt.Color {
    public static final Color WHITE = new Color(255, 255, 255), white = WHITE
    public static final Color LIGHT_GRAY = new Color(192, 192, 192), lightGray = LIGHT_GRAY
    public static final Color GRAY = new Color(128, 128, 128), gray = GRAY
    public static final Color DARK_GRAY = new Color(64, 64, 64), darkGray = DARK_GRAY
    public static final Color BLACK = new Color(0, 0, 0), black = BLACK
    public static final Color RED = new Color(255, 0, 0), red = RED
    public static final Color PINK = new Color(255, 175, 175), pink = PINK
    public static final Color ORANGE = new Color(255, 200, 0), orange = ORANGE
    public static final Color YELLOW = new Color(255, 255, 0), yellow = YELLOW
    public static final Color GREEN = new Color(0, 255, 0), green = GREEN
    public static final Color LIGHT_GREEN = new Color(144, 238, 144), lightGreen = LIGHT_GREEN
    public static final Color DARK_GREEN = new Color(0, 100, 0), darkGreen = DARK_GREEN
    public static final Color OLIVE = new Color(128, 128, 0), olive = OLIVE
    public static final Color MAGENTA = new Color(255, 0, 255), magenta = MAGENTA
    public static final Color ORANGE_RED = new Color(255, 69, 0), orangeRed = ORANGE_RED
    public static final Color MAROON = new Color(128, 0, 0), maroon = MAROON
    public static final Color CYAN = new Color(0, 255, 255), cyan = CYAN
    public static final Color BLUE = new Color(0, 0, 255), blue = BLUE
    public static final Color LIGHT_BLUE = new Color(173, 216, 230), lightBlue = LIGHT_BLUE
    public static final Color PURPLE = new Color(128, 0, 128), purple = PURPLE
    public static final Color INDIGO = new Color(75, 0, 130), indigo = INDIGO
}

enum StrokeType {
    NONE([0, 1]), SOLID([1, 0]), DASH([8, 5]), DOT([2, 4]), DASHDOT([8, 4, 2, 4]), LONGDASH([14, 6])

    final List<Integer> dash

    StrokeType(List<Integer> dash) { this.dash = dash }
}

enum ShapeType {
    DEFAULT('circle'), CIRCLE('circle'), SQUARE('square'), DIAMOND('diamond'), CROSS('cross'),
    TRIANGLE('triangle-up'), DOWNTRIANGLE('triangle-down')

    final String mark

    ShapeType(String mark) { this.mark = mark }
}

/** Options these stand-ins don't have are reported and skipped, so the rest of the chart still shows. */
trait BeakerXOptions {
    void propertyMissing(String name, Object value) {
        println "note: the beakerx profile ignores ${getClass().simpleName}'s $name"
    }
}

/** Something drawn on an XY chart. Values are one for all, or a list with one for each point. */
abstract class BeakerXItem implements BeakerXOptions {
    def x, y, color
    String displayName

    /** Vega-Lite needs times as milliseconds; those without a zone are drawn as they read. */
    static Number number(Object value) {
        switch (value) {
            case null: return null
            case Number: return value
            case java.time.LocalDate: return value.atStartOfDay().toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
            case java.time.LocalDateTime: return value.toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
            case java.time.ZonedDateTime: return number(value.toLocalDateTime())
            case java.time.Instant: return number(java.time.LocalDateTime.ofInstant(value, java.time.ZoneId.systemDefault()))
            case Date: return number(java.time.Instant.ofEpochMilli(value.time))
            case Calendar: return number(value.toInstant())
        }
        throw new IllegalArgumentException("can't plot a ${value.getClass().name}")
    }

    static List list(Object value) {
        value == null ? [] : value instanceof Iterable || value.getClass().array ? value as List : [value]
    }

    /** The value for point i: the same for all, or that point's. */
    static Object at(Object value, int i) {
        value instanceof Iterable || value?.getClass()?.array ? (value as List)[i] : value
    }

    static String css(Object color) {
        // getters, as color.red is the constant
        color == null ? null : "rgba(${color.getRed()}, ${color.getGreen()}, ${color.getBlue()}, ${(color.alpha / 255).round(3)})"
    }

    /** One row for each point, with what the marks below read. */
    List<Map> rows() {
        def ys = list(y)
        def xs = x == null ? ys.indices as List : list(x)
        def rows = []
        for (int i = 0; i < Math.min(xs.size(), ys.size()); i++) {
            if (xs[i] != null && ys[i] != null) {
                rows << [x: number(xs[i]), y: number(ys[i]), i: i]
            }
        }
        rows
    }

    abstract Map layer(Map xy, String fallback)

    /** The colour encoding: a field when each point has its own, a legend entry when there's a name. */
    Map colored(List<Map> rows, String fallback) {
        if (color instanceof Iterable) {
            rows.each { it.color = css(at(color, it.i)) ?: fallback }
            return [field: 'color', type: 'nominal', scale: null]
        }
        displayName ? [datum: displayName] : [value: css(color) ?: fallback]
    }
}

class Line extends BeakerXItem {
    def width = 1.5
    StrokeType style = StrokeType.SOLID
    Integer interpolation

    Map layer(Map xy, String fallback) {
        def rows = rows()
        [data    : [values: rows],
         mark    : [type: 'line', strokeWidth: width, strokeDash: style.dash, interpolate: interpolation == 0 ? 'step-after' : 'linear'],
         encoding: xy + [color: colored([], fallback), order: [field: 'i', type: 'quantitative']]]
    }
}

class Points extends BeakerXItem {
    def size = 6
    def shape = ShapeType.DEFAULT
    def fill = true
    def outlineColor

    Map layer(Map xy, String fallback) {
        def rows = rows()
        rows.each { row ->
            row.size = (at(size, row.i) ?: 6)**2
            row.shape = (at(shape, row.i) ?: ShapeType.DEFAULT).mark
        }
        def mark = [type: 'point', filled: at(fill, 0) as boolean, opacity: 1, tooltip: true]
        if (outlineColor) {
            mark.stroke = css(at(outlineColor, 0))
        }
        [data    : [values: rows], mark: mark,
         encoding: xy + [color: colored(rows, fallback),
                         size : [field: 'size', type: 'quantitative', scale: null],
                         shape: [field: 'shape', type: 'nominal', scale: null]]]
    }
}

class Bars extends BeakerXItem {
    def width, outlineColor
    def base = 0

    List<Map> rows() {
        def rows = super.rows()
        def xs = rows*.x.unique(false).sort()
        def gap = xs.size() > 1 ? xs.collate(2, 1, false).collect { a, b -> b - a }.min() : 1
        rows.each { row ->
            def half = (at(width, row.i) ?: gap * 0.8) / 2
            row.putAll(y2: number(at(base, row.i) ?: 0), left: row.x - half, right: row.x + half)
        }
    }

    Map layer(Map xy, String fallback) {
        def rows = rows()
        def mark = [type: 'bar', tooltip: true]
        if (outlineColor) {
            mark.stroke = css(at(outlineColor, 0))
        }
        [data    : [values: rows], mark: mark,
         encoding: xy + [x: xy.x + [field: 'left'], x2: [field: 'right'], y2: [field: 'y2'], color: colored(rows, fallback)]]
    }
}

class Stems extends BeakerXItem {
    def width = 1.5
    def base = 0
    def style = StrokeType.SOLID

    List<Map> rows() {
        super.rows().each { it.y2 = number(at(base, it.i) ?: 0) }
    }

    Map layer(Map xy, String fallback) {
        def rows = rows()
        fallback = 'black'
        [data    : [values: rows], mark: [type: 'rule', strokeWidth: width, strokeDash: (at(style, 0) ?: StrokeType.SOLID).dash],
         encoding: xy + [y2: [field: 'y2'], color: colored(rows, fallback)]]
    }
}

/** Text at a point; BeakerX's pointer is left out, but the text keeps clear of the point as it would with one. */
class Text extends BeakerXItem {
    String text = ''
    boolean showPointer = true
    def size = 13

    Map layer(Map xy, String fallback) {
        [data    : [values: rows()],
         mark    : [type: 'text', text: text, fontSize: size] + (showPointer ? [align: 'left', dx: 10, dy: -10] : [:]),
         encoding: xy + [color: [value: css(color) ?: 'black']]]
    }
}

/** A line across the chart at each x, or at each y. */
class ConstantLine extends BeakerXItem {
    def width = 1.5
    StrokeType style = StrokeType.SOLID
    boolean showLabel = false

    List<Map> rows() {
        x != null ? list(x).collect { [x: number(it), label: "$it".toString()] } : list(y).collect { [y: number(it), label: "$it".toString()] }
    }

    Map layer(Map xy, String fallback) {
        boolean vertical = x != null
        def paint = [value: css(color) ?: 'black']
        def where = vertical ? [x: xy.x] : [y: xy.y]
        def layers = [[mark: [type: 'rule', strokeWidth: width, strokeDash: style.dash], encoding: where + [color: paint]]]
        if (showLabel) {
            layers << [mark    : [type: 'text', text: [expr: 'datum.label'], align: 'left', dx: 4, dy: vertical ? -6 : -8],
                       encoding: where + [color: paint] + (vertical ? [y: [value: 'height']] : [x: [value: 0]])]
        }
        [data: [values: rows()], layer: layers]
    }
}

class Plot implements BeakerXOptions, DisplayDataRenderable {
    private static final List<String> PALETTE = // Vega's default colours
            ['#4c78a8', '#f58518', '#e45756', '#72b7b2', '#54a24b', '#eeca3b', '#b279a2', '#ff9da6', '#9d755d', '#bab0ac']

    String title, xLabel, yLabel
    int initWidth = 640, initHeight = 480
    List xBound, yBound
    boolean logX, logY
    boolean xTickLabelsVisible = true, yTickLabelsVisible = true
    Boolean showLegend
    Integer lodThreshold // BeakerX thinned out big datasets; everything is drawn here
    List<BeakerXItem> items = []

    protected String axisType() { 'quantitative' }

    Plot add(Object item) {
        BeakerXItem.list(item).each { items << (BeakerXItem) it }
        this
    }

    Plot leftShift(Object item) { add(item) }

    /** The axis range BeakerX would pick: that of the data plus a margin, which needn't include zero. */
    private static List range(List values, List bound, boolean log, boolean fromZero) {
        if (bound) {
            return bound.collect { BeakerXItem.number(it) }
        }
        values = values.findAll { it != null && (!log || it > 0) }
        if (!values) {
            return [0, 1]
        }
        def (low, high) = [values.min(), values.max()]
        if (log) {
            return [low / 1.1, high * 1.1]
        }
        def margin = (high - low) * 0.05 ?: 1
        [fromZero && low == 0 ? 0 : low - margin, high + margin]
    }

    /** This chart as a Vega-Lite specification. */
    Map vegaLite() {
        def rows = items.collectMany { it.rows() }
        boolean bars = items.any { it instanceof Bars }
        def x = [field: 'x', type: axisType(), title: xLabel,
                 scale: [domain: range(rows.collectMany { [it.x, it.left, it.right] }, xBound, logX, false), nice: false, zero: false]]
        def y = [field: 'y', type: 'quantitative', title: yLabel,
                 scale: [domain: range(rows.collectMany { [it.y, it.y2] }, yBound, logY, bars), nice: false, zero: false]]
        if (axisType() == 'temporal') x.scale.type = 'utc' // see BeakerXItem.number
        if (logX) x.scale.type = 'log'
        if (logY) y.scale.type = 'log'
        if (!xTickLabelsVisible) x.axis = [labels: false]
        if (!yTickLabelsVisible) y.axis = [labels: false]

        def named = [:]
        int series = 0
        // data, then lines across the chart, then text, whatever the order they were added in
        def layers = items.toSorted { it instanceof Text ? 2 : it instanceof ConstantLine ? 1 : 0 }.collect { item ->
            def fallback = item instanceof Text || item instanceof ConstantLine ? 'black' : PALETTE[series++ % PALETTE.size()]
            if (item.displayName && !(item.color instanceof Iterable)) {
                named[item.displayName] = BeakerXItem.css(item.color) ?: fallback
            }
            item.layer([x: x, y: y], fallback)
        }
        if (logY) { // which has no zero for bars and stems to start at
            layers.collectMany { it.data.values }.findAll { it.y2 != null && it.y2 <= 0 }.each { it.y2 = y.scale.domain[0] }
        }
        def spec = [title: title, width: initWidth, height: initHeight, layer: layers]
        if (named) {
            def legend = [scale: [domain: named.keySet() as List, range: named.values() as List], title: null]
            if (showLegend == false) legend.legend = null
            layers*.encoding.findAll { it?.color?.datum }.each { it.color.putAll(legend) }
        }
        spec.findAll { it.value != null }
    }

    void render(RenderContext context) { GroovyDisplays.renderVegaLite(vegaLite(), context) }

    String toString() { "<${getClass().simpleName}${title ? ": $title" : ''}>" }
}

/** A plot whose x values are times, or milliseconds. */
class TimePlot extends Plot {
    protected String axisType() { 'temporal' }
}

/** Counts the data in equal bins, the way BeakerX's front end did. */
class Histogram extends Plot {
    enum DisplayMode { OVERLAP, STACK, SIDE_BY_SIDE }

    List data = [] // numbers, or a list of them for each dataset
    List<String> names
    def color // one for all, or a list with one for each dataset
    int binCount = 10
    Number rangeMin, rangeMax
    boolean rightClose, cumulative, normed
    DisplayMode displayMode = DisplayMode.OVERLAP

    void setLog(boolean log) { logY = log }

    boolean getLog() { logY }

    private List<Bars> bars() {
        def datasets = (data && data[0] instanceof Iterable ? data : [data]).collect { numbers ->
            numbers.findAll { it != null && !Double.isNaN(it as double) }.collect { it as double }
        }
        def all = datasets.flatten()
        if (!all) {
            return []
        }
        double low = rangeMin != null ? rangeMin : all.min()
        double high = rangeMax != null ? rangeMax : all.max()
        if (low == high) {
            (low, high) = [low - 0.5d, high + 0.5d]
        }
        int bins = Math.max(binCount, 1)
        double width = (high - low) / bins
        // a bin has the values from its start up to the next one's, and the last also has those at its end; with
        // rightClose it's those after its start up to its end, so an extra first bin takes any at the very start
        double start = rightClose ? low - width : low
        int total = rightClose ? bins + 1 : bins
        boolean several = datasets.size() > 1
        def below = [0d] * total
        datasets.withIndex().collect { numbers, n ->
            def counts = [0d] * total
            numbers.each { value ->
                if (value >= low && value <= high) {
                    double at = (value - low) / width
                    counts[rightClose ? Math.min((int) Math.ceil(at), bins) : Math.min((int) at, bins - 1)]++
                }
            }
            if (normed) {
                def sum = counts.sum()
                counts = counts.collect { sum ? it / sum : 0d }
            }
            if (cumulative) {
                counts = counts.inject([]) { done, count -> done << count + (done ? done.last() : 0d) }
            }
            def base = [0d] * total
            if (several && displayMode == DisplayMode.STACK) {
                base = below
                below = counts = [counts, base].transpose()*.sum()
            }
            boolean beside = several && displayMode == DisplayMode.SIDE_BY_SIDE
            double barWidth = beside ? width / datasets.size() : width
            double first = start + barWidth * (beside ? n + 0.5d : 0.5d)
            def drawn = (0..<total).findAll { !logY || counts[it] > base[it] } // empty bins count for the axis range
            new Bars(x: drawn.collect { first + it * width }, y: drawn.collect { counts[it] }, base: drawn.collect { base[it] },
                    width: barWidth, color: color instanceof Iterable ? color[n] : color,
                    displayName: several ? names ? names[n] : "dataset${n + 1}" : null)
        }
    }

    Map vegaLite() {
        items = bars()
        def spec = super.vegaLite()
        if (items.size() > 1 && displayMode == DisplayMode.OVERLAP && !color) {
            spec.layer.each { it.mark.opacity = 0.6 } // BeakerX's were opaque, hiding the datasets behind
        }
        spec
    }
}

// %%
GroovyEvaluator.current().rewriteCells { BeakerXCells.rewrite(it) }
'BeakerX notebooks: %%classpath, %import, OutputCell.HIDDEN, Plot, TimePlot and Histogram work from the next cell on'
