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

import groovy.namespace.QName;
import groovy.util.Node;
import groovy.util.NodeList;
import groovy.xml.slurpersupport.Attributes;
import groovy.xml.slurpersupport.GPathResult;
import org.dflib.jjava.jupyter.kernel.display.RenderContext;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Shows what {@code XmlSlurper} and {@code XmlParser} parse as indented XML: Markdown with a code block, which
 * frontends highlight, and the same as text. Several elements show one after another.
 * <p>
 * Not with {@code XmlUtil.serialize}, which needs a single root element, and writes all of a document however large.
 */
public final class XmlDisplay {

    static final MIMEType MARKDOWN = MIMEType.parse("text/markdown");

    private static final String XML_NAMESPACE = "http://www.w3.org/XML/1998/namespace";
    private static final int LINE_WIDTH = 200; // on average, at most, so that a few very long lines are cut off too

    private final StringBuilder out = new StringBuilder();
    private final Map<String, String> knownPrefixes = new HashMap<>(); // by namespace, as the document had them
    private final int maxLines;
    private final long maxLength;
    private int lines;
    private boolean cutOff;

    private XmlDisplay(int maxLines) {
        this.maxLines = maxLines;
        this.maxLength = maxLines == Integer.MAX_VALUE ? Integer.MAX_VALUE : (long) maxLines * LINE_WIDTH;
    }

    /** For a {@code GPathResult}: attributes show as their text, as do no elements at all. */
    static void render(GPathResult result, RenderContext context) {
        if (!(result instanceof Attributes) && !result.isEmpty()) {
            render(List.of(result), context);
        }
    }

    static void render(Node node, RenderContext context) {
        render(List.of(node), context);
    }

    /** Are these all elements, or what {@code XmlParser} gives for an element's content, which can have text too? */
    static boolean isXml(Collection<?> values) {
        boolean elements = false;
        for (Object value : values) {
            if (value instanceof Node || value instanceof GPathResult && !(value instanceof Attributes)) {
                elements = true;
            } else if (!(values instanceof NodeList && value instanceof CharSequence)) {
                return false;
            }
        }
        return elements;
    }

    /** All of the XML that these elements show as, however long: {@code xml.text(...)} in the {@code xml} profile. */
    public static String text(Collection<?> elements) {
        XmlDisplay display = new XmlDisplay(Integer.MAX_VALUE);
        display.write(elements);
        if (display.cutOff) {
            throw new IllegalArgumentException("too much XML for a string");
        }
        return display.out.toString();
    }

    private void write(Collection<?> values) {
        for (Object value : values) {
            if (cutOff) {
                break;
            }
            if (value instanceof GPathResult result) {
                rememberPrefixes(result);
                for (Iterator<?> nodes = result.nodeIterator(); nodes.hasNext() && !cutOff; ) {
                    line(nodes.next(), 0, Map.of());
                }
            } else {
                line(value, 0, Map.of());
            }
        }
    }

    static void render(Collection<?> values, RenderContext context) {
        XmlDisplay display = new XmlDisplay(GroovyDisplays.maxRows());
        display.write(values);
        String xml = display.out.toString();
        String note = display.cutOff ? "… showing the first " + (display.lines == 1 ? "line" : display.lines + " lines") : null;
        context.renderIfRequested(MARKDOWN, () -> {
            String fence = "```";
            while (xml.contains(fence)) {
                fence += "`";
            }
            return fence + "xml\n" + xml + "\n" + fence + (note == null ? "" : "\n\n*" + note + "*");
        });
        context.renderIfRequested(MIMEType.TEXT_PLAIN, () -> note == null ? xml : xml + "\n" + note);
    }

    /** {@code XmlSlurper}'s elements don't have their prefixes, but the result keeps what the document declared. */
    private void rememberPrefixes(GPathResult result) {
        try {
            Field hints = GPathResult.class.getDeclaredField("namespaceTagHints");
            hints.setAccessible(true);
            ((Map<?, ?>) hints.get(result)).forEach((prefix, uri) -> knownPrefixes.putIfAbsent((String) uri, (String) prefix));
        } catch (ReflectiveOperationException | RuntimeException e) {
            // each element declares its namespace as the default one instead, which means the same
        }
    }

    /** Writes an element, or text, on a line of its own, or more if it has elements in it. */
    private void line(Object content, int depth, Map<String, String> scope) {
        if (!(content instanceof Node || content instanceof groovy.xml.slurpersupport.Node) && String.valueOf(content).isBlank()) {
            return;
        }
        if (!newLine(depth)) {
            return;
        }
        if (content instanceof Node || content instanceof groovy.xml.slurpersupport.Node) {
            element(content, depth, scope, false);
        } else {
            append(escape(String.valueOf(content).strip(), false));
        }
    }

    private boolean newLine(int depth) {
        if (cutOff || lines == maxLines) {
            cutOff = true;
            return false;
        }
        lines++;
        append((out.isEmpty() ? "" : "\n") + "  ".repeat(depth));
        return true;
    }

    private void append(String text) {
        if (cutOff) {
            return;
        }
        // text can have lines of its own
        int from = text.startsWith("\n") ? 1 : 0;
        for (int end = text.indexOf('\n', from); end >= 0; end = text.indexOf('\n', end + 1)) {
            if (lines == maxLines) {
                text = text.substring(0, end);
                cutOff = true;
                break;
            }
            lines++;
        }
        long room = maxLength - out.length();
        if (text.length() > room) {
            text = text.substring(0, (int) room) + "…";
            cutOff = true;
        }
        out.append(text);
    }

    /** {@code scope}: the namespaces declared so far, by prefix. {@code inline}: with text around it, where a space would matter. */
    private void element(Object node, int depth, Map<String, String> scope, boolean inline) {
        Map<String, String> declared = new HashMap<>(scope);
        StringBuilder attributes = new StringBuilder();
        String name;
        Map<?, ?> values;
        List<?> children;
        if (node instanceof Node parsed) {
            name = parsed.name() instanceof QName q
                    ? qualified(q.getNamespaceURI(), q.getPrefix(), q.getLocalPart(), false, declared, attributes)
                    : qualified("", "", String.valueOf(parsed.name()), false, declared, attributes);
            values = parsed.attributes();
            children = childrenOf(parsed);
        } else {
            groovy.xml.slurpersupport.Node slurped = (groovy.xml.slurpersupport.Node) node;
            String uri = slurped.namespaceURI() == null ? "" : slurped.namespaceURI();
            name = qualified(uri, knownPrefixes.getOrDefault(uri, ""), slurped.name(), false, declared, attributes);
            values = slurped.attributes();
            children = slurped.children();
        }
        for (Map.Entry<?, ?> attribute : values.entrySet()) {
            String key = String.valueOf(attribute.getKey()); // {uri}name from XmlSlurper
            String uri = "";
            String prefix = "";
            if (attribute.getKey() instanceof QName q) {
                uri = q.getNamespaceURI();
                prefix = q.getPrefix();
                key = q.getLocalPart();
            } else if (key.startsWith("{") && key.indexOf('}') > 0) {
                uri = key.substring(1, key.indexOf('}'));
                prefix = knownPrefixes.getOrDefault(uri, "");
                key = key.substring(key.indexOf('}') + 1);
            }
            String attributeName = qualified(uri, prefix, key, true, declared, attributes);
            attributes.append(' ').append(attributeName).append("=\"").append(escape(String.valueOf(attribute.getValue()), true)).append('"');
        }
        append("<" + name + attributes);

        boolean elements = false;
        boolean text = false;
        for (Object child : children) {
            if (child instanceof Node || child instanceof groovy.xml.slurpersupport.Node) {
                elements = true;
            } else {
                text |= !String.valueOf(child).isBlank();
            }
        }
        if (!elements && (!text || children.isEmpty())) {
            append("/>");
            return;
        }
        append(">");
        boolean onOwnLines = elements && !text && !inline;
        for (Object child : children) {
            if (cutOff) {
                return;
            }
            if (onOwnLines) {
                line(child, depth + 1, declared);
            } else if (child instanceof Node || child instanceof groovy.xml.slurpersupport.Node) {
                element(child, depth, declared, true);
            } else {
                append(escape(String.valueOf(child), false));
            }
        }
        if (!onOwnLines || newLine(depth)) {
            append("</" + name + ">");
        }
    }

    private static List<?> childrenOf(Node node) {
        Object value = node.value(); // a node someone made can have a single value, or none
        return value instanceof List<?> list ? list : value == null ? List.of() : List.of(value);
    }

    /** The name with a prefix for its namespace, adding a declaration to {@code attributes} if there's none in scope. */
    private static String qualified(String uri, String prefix, String name, boolean attribute,
                                    Map<String, String> scope, StringBuilder attributes) {
        if (XML_NAMESPACE.equals(uri)) {
            return "xml:" + name;
        }
        if (uri.isEmpty() && attribute) {
            return name;
        }
        if (attribute && prefix.isEmpty()) { // the default namespace isn't for attributes
            int n = 1;
            while (scope.containsKey("ns" + n) && !uri.equals(scope.get("ns" + n))) {
                n++;
            }
            prefix = "ns" + n;
        }
        if (!uri.equals(scope.getOrDefault(prefix, ""))) {
            scope.put(prefix, uri);
            attributes.append(prefix.isEmpty() ? " xmlns" : " xmlns:" + prefix).append("=\"").append(escape(uri, true)).append('"');
        }
        return prefix.isEmpty() ? name : prefix + ":" + name;
    }

    private static String escape(String text, boolean attribute) {
        String escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return attribute ? escaped.replace("\"", "&quot;").replace("\n", "&#10;") : escaped;
    }
}
