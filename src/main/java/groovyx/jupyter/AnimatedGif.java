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

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/** Writes pictures as an animated GIF that repeats forever, for {@link Notebook#saveGif}. */
final class AnimatedGif {

    private AnimatedGif() {
    }

    /**
     * @param frames each a {@code BufferedImage}, a PNG's (or other image file's) bytes, or an SVG string
     * @param millis how long to show each frame, given its index
     */
    static byte[] encode(Iterable<?> frames, IntUnaryOperator millis) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        int count = 0;
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            int width = 0;
            int height = 0;
            for (Object frame : frames) {
                BufferedImage image = onWhite(read(frame, count));
                if (count == 0) {
                    width = image.getWidth();
                    height = image.getHeight();
                } else if (image.getWidth() != width || image.getHeight() != height) {
                    throw new IllegalArgumentException("a GIF's frames must be the same size, but the first is "
                            + width + "x" + height + " and frame " + count + " is " + image.getWidth() + "x" + image.getHeight());
                }
                writer.writeToSequence(new IIOImage(image, null, details(writer, image, millis.applyAsInt(count))), null);
                count++;
            }
            if (count == 0) {
                throw new IllegalArgumentException("a GIF needs at least one frame");
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    private static BufferedImage read(Object frame, int index) throws IOException {
        if (frame instanceof BufferedImage image) {
            return image;
        }
        BufferedImage image = null;
        if (frame instanceof byte[] bytes) {
            image = ImageIO.read(new ByteArrayInputStream(bytes));
        } else if (frame instanceof CharSequence svg) {
            image = SvgRaster.image(svg.toString(), 1).orElse(null);
        }
        if (image == null) {
            throw new IllegalArgumentException("frame " + index
                    + " isn't a picture: each should be a BufferedImage, a PNG's bytes or an SVG string");
        }
        return image;
    }

    /** A GIF has no half-transparent pixels, so what shows through is white, as in most notebooks. */
    private static BufferedImage onWhite(BufferedImage image) {
        if (image.getType() == BufferedImage.TYPE_INT_RGB) {
            return image;
        }
        BufferedImage opaque = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = opaque.createGraphics();
        g.drawImage(image, 0, 0, Color.WHITE, null);
        g.dispose();
        return opaque;
    }

    private static IIOMetadata details(ImageWriter writer, BufferedImage image, int millis) throws IOException {
        IIOMetadata metadata = writer.getDefaultImageMetadata(new ImageTypeSpecifier(image), null);
        String format = metadata.getNativeMetadataFormatName();
        IIOMetadataNode root = new IIOMetadataNode(format);
        root.appendChild(node("GraphicControlExtension", Map.of(
                "disposalMethod", "none", "userInputFlag", "FALSE", "transparentColorFlag", "FALSE",
                // in hundredths of a second; browsers slow anything under two of them right down
                "delayTime", String.valueOf(Math.min(65535, Math.max(2, Math.round(millis / 10f)))),
                "transparentColorIndex", "0")));
        IIOMetadataNode repeat = node("ApplicationExtension", Map.of("applicationID", "NETSCAPE", "authenticationCode", "2.0"));
        repeat.setUserObject(new byte[]{1, 0, 0}); // no limit
        IIOMetadataNode extensions = new IIOMetadataNode("ApplicationExtensions");
        extensions.appendChild(repeat);
        root.appendChild(extensions);
        metadata.mergeTree(format, root);
        return metadata;
    }

    private static IIOMetadataNode node(String name, Map<String, String> attributes) {
        IIOMetadataNode node = new IIOMetadataNode(name);
        attributes.forEach(node::setAttribute);
        return node;
    }
}
