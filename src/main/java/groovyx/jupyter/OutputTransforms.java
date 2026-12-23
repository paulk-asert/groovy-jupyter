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

import groovy.lang.Binding;
import groovy.lang.Closure;
import org.dflib.jjava.jupyter.kernel.display.DisplayData;
import org.dflib.jjava.jupyter.kernel.display.mime.MIMEType;

import javax.imageio.ImageIO;
import javax.swing.Icon;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Output transforms, as groovyConsole has: closures in the session's {@code transforms} list,
 * each given a result to be shown, which return what to show in its place, or null to leave it to the
 * next. Libraries can bring their own. Swing components and icons, whether from a transform or a cell, are drawn as PNGs.
 */
final class OutputTransforms {

    static final String VARIABLE = "transforms";

    private static final int SCALE = 2; // for sharp text on HiDPI screens
    private static final int MAX_SIDE = 16_384; // of an image, in pixels

    private final Binding session;
    private final Supplier<List<?>> libraries;
    // a transform which displays something itself mustn't be asked about that
    private final ThreadLocal<Boolean> transforming = ThreadLocal.withInitial(() -> false);

    /** @param libraries gives the transforms that libraries bring, asked after the session's own */
    OutputTransforms(Binding session, Supplier<List<?>> libraries) {
        this.session = session;
        this.libraries = libraries;
        session.setVariable(VARIABLE, new CopyOnWriteArrayList<Closure<?>>());
    }

    /** What to show for {@code value}: the value itself, unless a transform or a Swing drawing replaces it. */
    Object apply(Object value) {
        Object result = session.getVariables().get(VARIABLE) instanceof List<?> own ? transformed(value, own) : null;
        DisplayData itself = result instanceof DisplayData ? null : JvmRepr.ofItself(result == null ? value : result, value);
        if (itself != null) {
            return itself;
        }
        if (result == null) {
            result = transformed(value, libraries.get());
        }
        if (result == null) {
            result = value;
        }
        try {
            if (result instanceof Icon icon) {
                return png(icon.getIconWidth(), icon.getIconHeight(), g -> icon.paintIcon(new JLabel(), g, 0, 0), value);
            }
            // one that has a parent is in a window the user is looking at
            if (result instanceof Component component && !(result instanceof Window) && component.getParent() == null) {
                component.addNotify();
                Dimension size = component.getWidth() > 0 ? component.getSize() : component.getPreferredSize();
                component.setSize(size);
                layOut(component);
                return png(size.width, size.height, component::printAll, value);
            }
        } catch (Exception | LinkageError e) {
            return result; // it can't be drawn, on a server without fonts, say, so it shows as text
        }
        return result;
    }

    /** The first answer from {@code transforms}, or null if none has one. */
    private Object transformed(Object value, List<?> transforms) {
        if (transforming.get()) {
            return null;
        }
        transforming.set(true);
        try {
            for (Object transform : transforms) {
                if (!(transform instanceof Closure<?> closure)) {
                    continue; // a variable of the user's own that has the name
                }
                try {
                    Object result = closure.call(value);
                    if (result instanceof DisplayData data) {
                        describe(data, value);
                    } else if (MimeBundle.isOne(result)) {
                        return MimeBundle.of((Map<?, ?>) result, value);
                    }
                    if (result != null) {
                        return result;
                    }
                } catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
                    System.err.println("An output transform failed, and was skipped: " + e);
                }
            }
            return null;
        } finally {
            transforming.remove();
        }
    }

    /** Frontends that show only text get the value's, rather than the LaTeX, HTML or image made from it. */
    private static void describe(DisplayData data, Object value) {
        Object text = data.getData(MIMEType.TEXT_PLAIN);
        if (text == null || text.equals(data.getData(MIMEType.TEXT_HTML)) || text.equals(data.getData(MIMEType.TEXT_MARKDOWN))
                || data.hasDataForType(MIMEType.TEXT_LATEX) || data.hasDataForType(MIMEType.IMAGE_PNG)) {
            data.putText(String.valueOf(value));
        }
    }

    private static void layOut(Component component) {
        component.doLayout();
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                layOut(child);
            }
        }
    }

    private static DisplayData png(int width, int height, Consumer<Graphics2D> drawing, Object value) throws IOException {
        if (width <= 0 || height <= 0 || width > MAX_SIDE / SCALE || height > MAX_SIDE / SCALE) {
            throw new IllegalArgumentException("can't draw an image of " + width + "x" + height);
        }
        BufferedImage image = new BufferedImage(width * SCALE, height * SCALE, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE); // most drawings expect it, and would be hard to see on a dark theme
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.scale(SCALE, SCALE);
            drawing.accept(g);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        DisplayData data = Notebook.pngBundle(bytes.toByteArray(), width, height);
        data.putText(String.valueOf(value));
        return data;
    }
}
