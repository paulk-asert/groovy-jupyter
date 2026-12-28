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

import com.github.weisj.jsvg.SVGDocument;
import com.github.weisj.jsvg.parser.DocumentLimits;
import com.github.weisj.jsvg.parser.LoaderContext;
import com.github.weisj.jsvg.parser.SVGLoader;
import com.github.weisj.jsvg.parser.resources.ResourcePolicy;
import com.github.weisj.jsvg.renderer.NullPlatformSupport;
import com.github.weisj.jsvg.view.FloatSize;
import com.github.weisj.jsvg.view.ViewBox;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rasterizes SVG to PNG so {@code displaySvg} output also carries an
 * {@code image/png} copy. JupyterLab won't render {@code image/svg+xml} from an
 * untrusted notebook (e.g. one just cloned), but it does render PNG; frontends
 * that can show SVG still prefer it.
 */
final class SvgRaster {

    /** Rendered at 2x and displayed at 1x (via PNG width/height metadata) so it stays crisp on HiDPI screens. */
    static final int SCALE = 2;

    /** Refuse to allocate absurd bitmaps for huge or malformed sizes (pixels per side, after scaling). */
    static final int MAX_SIDE = 8192;

    record Png(byte[] bytes, int width, int height) {
    }

    /**
     * Most elements a document may render, counting each {@code <use>} copy. jsvg's default, 2000, refuses
     * an ordinary scatter plot of a thousand points; this still stops a document that multiplies
     * {@code <use>} references into millions of copies.
     */
    static final int MAX_ELEMENTS = 200_000;

    private static final LoaderContext CONTEXT = LoaderContext.builder()
            .externalResourcePolicy(ResourcePolicy.DENY_EXTERNAL) // never fetch files/URLs referenced by a cell's SVG
            .documentLimits(new DocumentLimits(DocumentLimits.DEFAULT_MAX_NESTING_DEPTH,
                    DocumentLimits.DEFAULT_MAX_USE_NESTING_DEPTH, MAX_ELEMENTS))
            .build();

    /**
     * jsvg logs a stack trace through java.util.logging when it can't read a document, which would land in
     * the cell's output; here that only means the SVG is shown without a PNG copy, so it's turned off.
     * Held here because java.util.logging keeps loggers only weakly, and a new one would log again.
     */
    static final java.util.logging.Logger JSVG_LOGGER = java.util.logging.Logger.getLogger("com.github.weisj.jsvg");

    static {
        JSVG_LOGGER.setLevel(java.util.logging.Level.OFF);
    }

    private SvgRaster() {
    }

    /** A comment, CDATA, a declaration, a tag, or the text between them. */
    private static final Pattern PART = Pattern.compile("<!--.*?-->|<!\\[CDATA\\[.*?]]>|<[!?][^>]*>"
            + "|(<(?:[^<>\"']++|\"[^\"]*\"|'[^']*')*+>)|([^<]++)", Pattern.DOTALL);
    private static final Pattern QUOTED = Pattern.compile("\"[^\"]*\"|'[^']*'");

    /**
     * The same SVG with no plain apostrophes, if it has both kinds of quote: GitHub then shows it with a backslash
     * before each apostrophe, which spoils its text, or an attribute that's in them.
     */
    static String withoutApostrophes(String svg) {
        if (svg.indexOf('\'') < 0 || svg.indexOf('"') < 0) {
            return svg;
        }
        return PART.matcher(svg).replaceAll(part -> Matcher.quoteReplacement(
                part.group(2) != null ? part.group().replace("'", "&#39;")
                        : part.group(1) == null ? part.group()
                        : QUOTED.matcher(part.group()).replaceAll(value -> {
                            String inside = value.group().substring(1, value.group().length() - 1);
                            return Matcher.quoteReplacement('"' + inside.replace("\"", "&quot;").replace("'", "&#39;") + '"');
                        })));
    }

    /** The PNG rendering of {@code svg}, or empty if it can't be parsed or rendered (the SVG is still shown). */
    static Optional<Png> rasterize(String svg) {
        return image(svg, SCALE).flatMap(image -> {
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(image, "png", out);
                return Optional.of(new Png(out.toByteArray(), image.getWidth() / SCALE, image.getHeight() / SCALE));
            } catch (Exception | LinkageError e) {
                return Optional.empty();
            }
        });
    }

    /**
     * {@code svg} drawn at {@code scale} times its size, or empty if it can't be parsed or rendered. One at a time, as
     * jsvg remembers the fonts it's used in a map that isn't safe for several threads, and {@code saveGif} has many.
     */
    static synchronized Optional<BufferedImage> image(String svg, int scale) {
        try {
            SVGDocument doc = new SVGLoader().load(
                    new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)), null, CONTEXT);
            if (doc == null) {
                return Optional.empty();
            }
            FloatSize size = doc.size();
            int width = (int) Math.ceil(size.width);
            int height = (int) Math.ceil(size.height);
            if (width <= 0 || height <= 0 || width * scale > MAX_SIDE || height * scale > MAX_SIDE) {
                return Optional.empty();
            }
            BufferedImage image = new BufferedImage(width * scale, height * scale, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g.scale(scale, scale);
                doc.renderWithPlatform(NullPlatformSupport.INSTANCE, g, new ViewBox(size));
            } finally {
                g.dispose();
            }
            return Optional.of(image);
        } catch (Exception | LinkageError e) {
            // a malformed SVG, or no java.desktop in a trimmed JVM: show the SVG alone, as before
            return Optional.empty();
        }
    }
}
