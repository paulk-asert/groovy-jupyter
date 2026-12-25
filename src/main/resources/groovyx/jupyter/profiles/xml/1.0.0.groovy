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
// Groovy's XML support, as xml: xml.parse(...) reads a document, xml.rows(doc.whisky) shows a table, and xml.builder writes XML
//
// It downloads nothing, as groovy-xml comes with the kernel, which shows parsed XML indented with or without this profile.
provides 'xml'

// %%
import groovy.namespace.QName
import groovy.xml.XmlParser
import groovy.xml.XmlSlurper
import groovy.xml.XmlUtil
import groovy.xml.slurpersupport.Attributes
import groovy.xml.slurpersupport.GPathResult
import groovyx.jupyter.XmlDisplay

class XmlSupport {
    /** A new one each time, as one can't be used by two threads at once. */
    XmlSlurper getSlurper() { new XmlSlurper() }

    /** As slurper, but giving groovy.util.Nodes, which are easier to change. */
    XmlParser getParser() { new XmlParser() }

    /** Builds a groovy.util.Node, as XmlParser gives: xml.builder.bar { whisky(smoky: 4) }. */
    NodeBuilder getBuilder() { new NodeBuilder() }

    /** What XmlSlurper makes of a file, path, URL, stream or reader, or of a string: XML itself, a URL, or a file's path. */
    GPathResult parse(source) {
        switch (source) {
            case CharSequence:
                String text = source.toString().replaceFirst('^\uFEFF', '')
                if (text.stripLeading().startsWith('<')) return slurper.parseText(text.stripLeading())
                return text ==~ /(?s)[A-Za-z][A-Za-z0-9+.-]+:.*/ ? slurper.parse(text) : slurper.parse(new File(text))
            case URL:
            case URI:
                return slurper.parse(source.toString())
            case null:
                throw new IllegalArgumentException('xml.parse needs some XML, or a file, path, URL, stream or reader, not null')
            default:
                return slurper.parse(source)
        }
    }

    /**
     * A map for each element, to show as a table or query: its attributes, then the text of the elements in it, by name.
     * Several of one name give a list, and one with only elements in it a map. An attribute whose name an element has too is '@name'.
     */
    List<Map<String, Object>> rows(elements) {
        all(elements, 'rows').collect { row(it) }
    }

    /** The XML for a document, or some elements, as it shows but all of it: indented, with no <?xml ...?> line. */
    String text(elements) {
        XmlDisplay.text(all(elements, 'text'))
    }

    private static List all(elements, String method) {
        def all = elements instanceof Iterable && !(elements instanceof Attributes) ? elements.collect { it } : [elements]
        def wrong = all.find { !isElement(it) }
        if (wrong != null || all.contains(null)) {
            throw new IllegalArgumentException("xml.$method needs elements, such as doc.whisky, not ${wrong instanceof Attributes ? 'attributes' : wrong?.class?.name}")
        }
        all
    }

    private static boolean isElement(value) {
        value instanceof Node || value instanceof GPathResult && !(value instanceof Attributes)
    }

    private Map<String, Object> row(element) {
        Map<String, Object> inside = [:]
        elementsIn(element).groupBy { localName(it.name()) }.each { name, same ->
            def values = same.collect { elementsIn(it) && it.localText().every { it.isBlank() } ? row(it) : it.text() }
            inside[name] = values.size() == 1 ? values[0] : values
        }
        if (!inside && element.text()) {
            inside[localName(element.name())] = element.text()
        }
        Map<String, Object> row = [:]
        element.attributes().each { key, value ->
            String name = localName(key)
            row[inside.containsKey(name) ? '@' + name : name] = value
        }
        row + inside
    }

    private static List elementsIn(element) {
        element.children().findAll { isElement(it) }.collect { it }
    }

    /** Without its namespace, or prefix: XmlSlurper's attributes are {uri}name. */
    private static String localName(name) {
        name instanceof QName ? name.localPart : name.toString().replaceFirst(/^\{.*\}/, '')
    }

    String toString() { "Groovy's XML support: parse(...), rows(...), text(...), slurper, parser and builder" }
}

xml = new XmlSupport()
"xml.parse(...) reads XML and xml.rows(...) shows elements as a table; XmlSlurper, XmlParser and XmlUtil imported"
