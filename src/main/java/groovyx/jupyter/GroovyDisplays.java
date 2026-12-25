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

import groovy.util.Node;
import groovy.xml.slurpersupport.GPathResult;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.dflib.jjava.jupyter.kernel.display.RenderContext;
import org.dflib.jjava.jupyter.kernel.display.Renderer;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;

import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Built-in rich renderers for common Groovy data shapes, emitted as plain mime
 * bundles (no frontend-specific JavaScript, per the project's display policy):
 * <ul>
 *   <li>{@code List<Map>} rows (e.g. {@code CsvSlurper} output) → HTML table;</li>
 *   <li>a {@code List} or array of records of one type → HTML table, and any other {@code Collection}, such as a
 *       {@code Set}, as a {@code List} is;</li>
 *   <li>two-dimensional arrays → HTML table without headings, and other arrays → their values as text;</li>
 *   <li>{@code Map} → two-column HTML table;</li>
 *   <li>GINQ {@code Queryable} results (incl. {@code NamedRecord} rows) → HTML table;</li>
 *   <li>what {@code XmlSlurper} and {@code XmlParser} parse → indented XML: see {@link XmlDisplay}.</li>
 * </ul>
 * Every bundle keeps the {@code text/plain} fallback the base renderer adds, so
 * console frontends still see useful output.
 */
public final class GroovyDisplays {

    private static final int DEFAULT_ROWS = 100;
    private static final int MAX_VALUES = 100; // of an array shown as text
    private static final int MAX_DECIMALS = 20;
    private static final int MAX_GRID_COLUMNS = 50;
    private static final int MAX_DEPTH = 8;

    private static final String GINQ_QUERYABLE =
            "org.apache.groovy.ginq.provider.collection.runtime.Queryable";

    // Notebook.displaySettings: for the whole JVM, as there's one kernel in it
    private static volatile int maxRows = DEFAULT_ROWS;
    private static volatile Integer decimals; // null to leave numbers as they are

    // showAsRows: how to read a library's objects as the rows of a table
    private static final Map<Class<?>, Function<Object, Map<String, ?>>> ROW_TYPES = new ConcurrentHashMap<>();

    private GroovyDisplays() {
    }

    /**
     * Shows a list, set or array of {@code type} as a table, with a row for each: {@code row} gives its values by column.
     * One on its own shows as it did.
     */
    @SuppressWarnings("unchecked")
    public static <T> void showAsRows(Class<T> type, Function<? super T, Map<String, ?>> row) {
        ROW_TYPES.put(type, (Function<Object, Map<String, ?>>) row);
    }

    private static Object asRow(Object value) {
        for (Map.Entry<Class<?>, Function<Object, Map<String, ?>>> entry : ROW_TYPES.entrySet()) {
            if (entry.getKey().isInstance(value)) {
                return entry.getValue().apply(value);
            }
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static void registerAll(Renderer renderer) {
        renderer.createRegistration(Collection.class)
                .onType(List.class) // and by name, so that a library's renderer for lists adds to this one, not replaces it
                .preferring(MIMEType.TEXT_HTML, XmlDisplay.MARKDOWN)
                .register(GroovyDisplays::renderRows);
        renderer.createRegistration(GPathResult.class)
                .preferring(XmlDisplay.MARKDOWN)
                .register(XmlDisplay::render);
        renderer.createRegistration(Node.class)
                .preferring(XmlDisplay.MARKDOWN)
                .register(XmlDisplay::render);
        renderer.createRegistration(Map.class)
                .preferring(MIMEType.TEXT_HTML)
                .register(GroovyDisplays::renderMap);
        // an array's only registrable supertype; anything else that gets this far shows as its toString()
        renderer.createRegistration(Object.class)
                .preferring(MIMEType.TEXT_HTML)
                .register(GroovyDisplays::renderArray);
        try {
            Class<Object> queryable = (Class<Object>) Class.forName(GINQ_QUERYABLE);
            renderer.createRegistration(queryable)
                    .preferring(MIMEType.TEXT_HTML)
                    .register(GroovyDisplays::renderQueryable);
        } catch (ClassNotFoundException ignored) {
            // groovy-ginq not on the classpath; nothing to register
        }
    }

    /** The most rows, or lines, to show. */
    static int maxRows() {
        return maxRows;
    }

    /** Changes the settings given, all or none, and returns them all. See {@link Notebook#displaySettings(Map)}. */
    static synchronized Map<String, Object> settings(Map<String, ?> changes) {
        Integer rows = maxRows;
        Integer places = decimals;
        for (Map.Entry<String, ?> change : changes.entrySet()) {
            switch (change.getKey()) {
                case "rows" -> {
                    Integer value = wholeNumber(change, Integer.MAX_VALUE);
                    rows = value == null ? DEFAULT_ROWS : value == 0 ? Integer.MAX_VALUE : value;
                }
                case "decimals" -> places = wholeNumber(change, MAX_DECIMALS);
                default -> throw new IllegalArgumentException("no display setting '" + change.getKey() + "': there are rows and decimals");
            }
        }
        maxRows = rows;
        decimals = places;
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("rows", rows == Integer.MAX_VALUE ? 0 : rows);
        all.put("decimals", places);
        return all;
    }

    private static Integer wholeNumber(Map.Entry<String, ?> setting, int most) {
        Object value = setting.getValue();
        if (value == null || value instanceof Integer number && number >= 0 && number <= most) {
            return (Integer) value;
        }
        throw new IllegalArgumentException(setting.getKey() + " should be a whole number"
                + (most == Integer.MAX_VALUE ? ", 0 or more" : " from 0 to " + most) + ", or null for the default, not " + value);
    }

    /**
     * For an object that draws itself as a Vega-Lite chart ({@code DisplayDataRenderable.render}):
     * renders {@code spec}, as {@link Notebook#displayVegaLite} takes it.
     */
    public static void renderVegaLite(Object spec, RenderContext context) {
        context.getOutputContainer().assign(Notebook.vegaLiteBundle(spec));
    }

    private static void renderRows(Collection<?> values, RenderContext context) {
        if (XmlDisplay.isXml(values)) {
            XmlDisplay.render(values, context);
            return;
        }
        List<?> rows = values instanceof List<?> list ? list : new ArrayList<>(values);
        String table = tableFor(rows);
        String html = table != null ? table : gridFor(rows);
        if (html != null) {
            context.renderIfRequested(MIMEType.TEXT_HTML, () -> html);
        }
        // non-tabular collections fall through to the text/plain fallback, unless that would show arrays as [D@1b2c3d
        if (rows.stream().anyMatch(GroovyDisplays::isArray)) {
            context.renderIfRequested(MIMEType.TEXT_PLAIN, () -> text(values));
        }
    }

    private static void renderArray(Object value, RenderContext context) {
        if (!isArray(value)) {
            return;
        }
        if (value instanceof Object[] elements) {
            List<?> rows = Arrays.asList(elements);
            String table = tableFor(rows);
            String html = table != null ? table : gridFor(rows);
            if (html != null) {
                context.renderIfRequested(MIMEType.TEXT_HTML, () -> html);
            }
        }
        context.renderIfRequested(MIMEType.TEXT_PLAIN, () -> text(value));
    }

    private static boolean isArray(Object value) {
        return value != null && value.getClass().isArray();
    }

    /** {@code value} as text, with an array's values, though not all of a long one's. */
    private static String text(Object value) {
        return text(value, 0);
    }

    private static String text(Object value, int depth) {
        if (value instanceof char[] chars) {
            return new String(chars);
        }
        if (value instanceof Double || value instanceof Float || value instanceof BigDecimal) {
            return number((Number) value);
        }
        boolean array = isArray(value);
        if (!array && !(value instanceof Collection<?> all && all.stream().anyMatch(GroovyDisplays::isArray))) {
            return String.valueOf(value);
        }
        if (depth > MAX_DEPTH) {
            return "…"; // an array can hold itself
        }
        int size = array ? Array.getLength(value) : ((Collection<?>) value).size();
        Iterator<?> elements = array ? null : ((Collection<?>) value).iterator();
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < Math.min(size, MAX_VALUES); i++) {
            Object element = array ? Array.get(value, i) : elements.next();
            sb.append(i == 0 ? "" : ", ").append(text(element, depth + 1));
        }
        return sb.append(size > MAX_VALUES ? ", … (" + size + " in all)]" : "]").toString();
    }

    private static String number(Number value) {
        Integer places = decimals;
        double size = Math.abs(value.doubleValue());
        // rounding is no help with a number too large to have decimals, nor with NaN or infinity
        if (places == null || !(size < 1e15)) {
            return value.toString();
        }
        // from a float or double's own digits, so that 1.005 is a tie, as it looks
        BigDecimal exact = value instanceof BigDecimal decimal ? decimal : new BigDecimal(value.toString());
        return exact.setScale(places, RoundingMode.HALF_UP).toPlainString();
    }

    /** An HTML table for a list of arrays of plain values, as a matrix is; returns null if it isn't one. */
    private static String gridFor(List<?> rows) {
        if (rows.isEmpty() || !rows.stream().allMatch(row -> isArray(row) && !(row instanceof char[])
                && !row.getClass().getComponentType().isArray())) {
            return null;
        }
        int columns = rows.stream().mapToInt(Array::getLength).max().getAsInt();
        if (columns == 0) {
            return null;
        }
        int shownColumns = Math.min(columns, MAX_GRID_COLUMNS);
        StringBuilder sb = new StringBuilder("<table><tbody>");
        for (Object row : rows.subList(0, Math.min(rows.size(), maxRows))) {
            sb.append("<tr>");
            for (int column = 0; column < shownColumns; column++) {
                sb.append("<td>").append(column < Array.getLength(row) ? escape(Array.get(row, column)) : "").append("</td>");
            }
            sb.append("</tr>");
        }
        sb.append("</tbody></table>");
        appendTruncationNote(sb, rows.size());
        if (columns > shownColumns) {
            sb.append("<p><em>… showing first ").append(shownColumns).append(" of ").append(columns).append(" columns</em></p>");
        }
        return sb.toString();
    }

    private static void renderMap(Map<?, ?> map, RenderContext context) {
        context.renderIfRequested(MIMEType.TEXT_HTML, () -> {
            StringBuilder sb = new StringBuilder("<table><thead><tr><th>key</th><th>value</th></tr></thead><tbody>");
            int shown = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (shown++ == maxRows) {
                    break;
                }
                sb.append("<tr><td>").append(escape(e.getKey()))
                        .append("</td><td>").append(escape(e.getValue())).append("</td></tr>");
            }
            sb.append("</tbody></table>");
            appendTruncationNote(sb, map.size());
            return sb.toString();
        });
    }

    private static void renderQueryable(Object queryable, RenderContext context) {
        List<?> rows = (List<?>) InvokerHelper.invokeMethod(queryable, "toList", null);
        String html = tableFor(rows);
        if (html == null) {
            // single-column result: one value per row
            StringBuilder sb = new StringBuilder("<table><tbody>");
            int shown = 0;
            for (Object row : rows) {
                if (shown++ == maxRows) {
                    break;
                }
                sb.append("<tr><td>").append(escape(row)).append("</td></tr>");
            }
            sb.append("</tbody></table>");
            appendTruncationNote(sb, rows.size());
            html = sb.toString();
        }
        String result = html;
        context.renderIfRequested(MIMEType.TEXT_HTML, () -> result);
    }

    /**
     * Renders a list of "row-shaped" objects (Maps, GINQ NamedTuples, or records of one type) as an
     * HTML table; returns null if the list isn't tabular.
     */
    private static String tableFor(List<?> rows) {
        if (rows.isEmpty()) {
            return null;
        }
        if (rows.get(0) instanceof Record first) {
            return recordTable(rows, first.getClass());
        }
        Set<String> names = new LinkedHashSet<>();
        List<Object> sample = new ArrayList<>();
        int shown = 0;
        for (Object value : rows) {
            Object row = asRow(value);
            if (columnsOf(row) == null) {
                return null;
            }
            if (shown++ < maxRows) {
                sample.add(row);
            }
            names.addAll(columnsOf(row));
        }
        List<String> columns = new ArrayList<>(names);
        return tableHtml(columns, rows.size(), (row, column) -> cellOf(sample.get(row), columns.get(column)));
    }

    private static String recordTable(List<?> rows, Class<?> type) {
        RecordComponent[] components = type.getRecordComponents();
        if (components.length == 0 || !rows.stream().allMatch(type::isInstance)
                // a record in a module may not let us read it
                || !Arrays.stream(components).allMatch(c -> c.getAccessor().trySetAccessible())) {
            return null;
        }
        return tableHtml(Arrays.stream(components).map(RecordComponent::getName).toList(), rows.size(), (row, column) -> {
            try {
                return components[column].getAccessor().invoke(rows.get(row));
            } catch (InvocationTargetException e) {
                return e.getCause(); // from an accessor that does more than return the value
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /**
     * An HTML table like those for {@code List<Map>}, for data that comes some other way:
     * {@code cell} gets a row and a column index, and is only asked about the rows shown.
     */
    public static String tableHtml(List<String> columns, int rowCount, BiFunction<Integer, Integer, ?> cell) {
        StringBuilder sb = new StringBuilder("<table><thead><tr>");
        for (String column : columns) {
            sb.append("<th>").append(escape(column)).append("</th>");
        }
        sb.append("</tr></thead><tbody>");
        for (int row = 0; row < Math.min(rowCount, maxRows); row++) {
            sb.append("<tr>");
            for (int column = 0; column < columns.size(); column++) {
                sb.append("<td>").append(escape(cell.apply(row, column))).append("</td>");
            }
            sb.append("</tr>");
        }
        sb.append("</tbody></table>");
        appendTruncationNote(sb, rowCount);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static List<String> columnsOf(Object row) {
        if (row instanceof Map) {
            List<String> names = new ArrayList<>();
            ((Map<?, ?>) row).keySet().forEach(k -> names.add(String.valueOf(k)));
            return names;
        }
        if (row != null && hasNameList(row.getClass())) {
            return (List<String>) InvokerHelper.invokeMethod(row, "getNameList", null);
        }
        return null;
    }

    private static Object cellOf(Object row, String column) {
        if (row instanceof Map) {
            return ((Map<?, ?>) row).get(column);
        }
        return InvokerHelper.invokeMethod(row, "get", column);
    }

    private static boolean hasNameList(Class<?> type) {
        try {
            type.getMethod("getNameList");
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static void appendTruncationNote(StringBuilder sb, int totalRows) {
        if (totalRows > maxRows) {
            sb.append("<p><em>… showing first ").append(maxRows)
                    .append(" of ").append(totalRows).append(" rows</em></p>");
        }
    }

    static String escape(Object value) {
        return text(value)
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
