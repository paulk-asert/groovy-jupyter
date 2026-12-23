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

import java.util.Map;

/**
 * Gives SVG from renderer extensions (e.g. {@code matrix-jupyter} charts) the same
 * PNG copy as {@code displaySvg}, unless the extension supplied a PNG itself.
 * Before that, a session's {@link OutputTransforms} have their say about what to show.
 * {@code renderAs} is left out of both: its caller asked for specific mime types.
 */
final class SvgFallbackRenderer extends Renderer {

    private static final MIMEType PNG = MIMEType.parse("image/png");

    private OutputTransforms transforms;

    void setTransforms(OutputTransforms transforms) {
        this.transforms = transforms;
    }

    // render(Object) delegates here
    @Override
    public DisplayData render(Object value, Map<String, Object> params) {
        Object shown = value instanceof DisplayData || transforms == null ? value : transforms.apply(value);
        DisplayData data = shown instanceof DisplayData made ? made : super.render(plain(shown), params);
        if (shown != value && !(shown instanceof DisplayData) && data != null && data.hasDataForType(PNG)) {
            data.putText(String.valueOf(value)); // says more than an image's own toString()
        }
        if (data != null && !data.hasDataForType(PNG)
                && data.getData(MIMEType.IMAGE_SVG) instanceof CharSequence svg) {
            Notebook.putPngCopy(data, svg.toString());
        }
        return data;
    }

    // renderAs(Object, String...) delegates here
    @Override
    public DisplayData renderAs(Object value, Map<String, Object> params, String... types) {
        return super.renderAs(plain(value), params, types);
    }

    /** A GString would be sent as a JSON object of its parts. */
    private static Object plain(Object value) {
        return value instanceof GString ? value.toString() : value;
    }
}
