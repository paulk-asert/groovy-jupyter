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

import groovy.lang.GString;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.Renderer;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Gives SVG from renderer extensions (e.g. {@code matrix-jupyter} charts) the same
 * PNG copy as {@code displaySvg}, unless the extension supplied a PNG itself.
 * Before that, a session's {@link OutputTransforms} have their say about what to show, and after it
 * a library's displayer ({@link JvmRepr}) does, if there'd otherwise be only text.
 * {@code renderAs} is left out of all but the last: its caller asked for specific mime types.
 */
final class SvgFallbackRenderer extends Renderer {

    private static final MIMEType PNG = MIMEType.parse("image/png");

    private OutputTransforms transforms;
    private JvmRepr libraries;
    private ClassLoader sessionLoader;

    void setSession(ClassLoader sessionLoader, OutputTransforms transforms, JvmRepr libraries) {
        this.sessionLoader = sessionLoader;
        this.transforms = transforms;
        this.libraries = libraries;
    }

    // render(Object) delegates here
    @Override
    public DisplayData render(Object value, Map<String, Object> params) {
        return inSession(() -> rendered(value, params));
    }

    private DisplayData rendered(Object value, Map<String, Object> params) {
        Object shown = value instanceof DisplayData || transforms == null ? value : transforms.apply(value);
        DisplayData data = shown instanceof DisplayData made ? made : super.render(plain(shown), params);
        if (!(shown instanceof DisplayData) && data != null && libraries != null && libraries.inUse() && MimeBundle.isOnlyText(data)) {
            DisplayData library = libraries.registered(shown);
            data = library == null ? data : library;
        }
        if (shown != value && !(shown instanceof DisplayData) && data != null && data.hasDataForType(PNG)) {
            data.putText(String.valueOf(value)); // says more than an image's own toString()
        }
        if (data != null && data.getData(MIMEType.IMAGE_SVG) instanceof CharSequence svg) {
            data.putData(MIMEType.IMAGE_SVG, SvgRaster.withoutApostrophes(svg.toString()));
            if (!data.hasDataForType(PNG)) {
                Notebook.putPngCopy(data, svg.toString());
            }
        }
        return data;
    }

    // renderAs(Object, String...) delegates here
    @Override
    public DisplayData renderAs(Object value, Map<String, Object> params, String... types) {
        return inSession(() -> renderedAs(value, params, types));
    }

    /**
     * A cell has finished when its result is shown, but libraries may still look for their services as it is.
     * As from a cell itself, an {@code Error}, such as a library's that lacks a class, would end the kernel's loop.
     */
    private DisplayData inSession(Supplier<DisplayData> rendering) {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        if (sessionLoader != null) {
            thread.setContextClassLoader(sessionLoader);
        }
        try {
            return rendering.get();
        } catch (Error e) {
            throw new GroovyKernel.CellError(e);
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    private DisplayData renderedAs(Object value, Map<String, Object> params, String... types) {
        DisplayData data = super.renderAs(plain(value), params, types);
        List<MIMEType> missing = Stream.of(types).map(MIMEType::parse).filter(type -> !data.hasDataForType(type)).toList();
        if (!missing.isEmpty()) {
            DisplayData itself = JvmRepr.ofItself(value, value);
            DisplayData library = itself != null || libraries == null ? itself : libraries.registered(value);
            if (library != null) {
                missing.stream().filter(library::hasDataForType).forEach(type -> data.putData(type, library.getData(type)));
            }
        }
        return data;
    }

    /** A GString would be sent as a JSON object of its parts. */
    private static Object plain(Object value) {
        return value instanceof GString ? value.toString() : value;
    }
}
