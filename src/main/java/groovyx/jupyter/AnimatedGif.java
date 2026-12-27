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
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntUnaryOperator;

/** Writes pictures as an animated GIF that repeats forever, for {@link Notebook#saveGif}. */
final class AnimatedGif {

    private AnimatedGif() {
    }

    /** A frame as a GIF of its own. */
    private record Picture(int width, int height, byte[] gif) {
    }

    /**
     * Choosing each frame's 256 colours takes most of the time, so frames are done side by side, a few at a time.
     *
     * @param frames each a {@code BufferedImage}, a PNG's (or other image file's) bytes, or an SVG string
     * @param millis how long to show each frame, given its index
     */
    static byte[] encode(Iterable<?> frames, IntUnaryOperator millis) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int cores = Runtime.getRuntime().availableProcessors();
        ExecutorService pool = Executors.newFixedThreadPool(cores, work -> {
            Thread thread = new Thread(work, "saveGif");
            thread.setDaemon(true);
            return thread;
        });
        try {
            Deque<Future<Picture>> waiting = new ArrayDeque<>();
            Picture first = null;
            int submitted = 0;
            int written = 0;
            Iterator<?> each = frames.iterator();
            while (each.hasNext() || !waiting.isEmpty()) {
                if (each.hasNext() && waiting.size() < cores * 2) {
                    int index = submitted++;
                    // a copy, as the next frame might be drawn on the same image
                    Object given = each.next();
                    Object frame = given instanceof BufferedImage image ? onWhite(image) : given;
                    int time = millis.applyAsInt(index);
                    waiting.add(pool.submit(() -> picture(frame, index, time)));
                    continue;
                }
                Picture next = result(waiting.remove());
                if (first == null) {
                    first = next;
                } else if (next.width != first.width || next.height != first.height) {
                    throw new IllegalArgumentException("a GIF's frames must be the same size, but the first is "
                            + first.width + "x" + first.height + " and frame " + written + " is " + next.width + "x" + next.height);
                }
                append(out, next.gif, written++ == 0);
            }
            if (first == null) {
                throw new IllegalArgumentException("a GIF needs at least one frame");
            }
        } finally {
            pool.shutdownNow();
        }
        out.write(TRAILER);
        return out.toByteArray();
    }

    private static Picture result(Future<Picture> work) throws IOException {
        try {
            return work.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted while making a GIF");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) {
                throw io;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw (RuntimeException) cause;
        }
    }

    private static Picture picture(Object frame, int index, int millis) throws IOException {
        BufferedImage image = read(frame, index);
        if (image != frame) {
            image = onWhite(image);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (ImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, details(writer, image, millis)), null);
        } finally {
            writer.dispose();
        }
        return new Picture(image.getWidth(), image.getHeight(), bytes.toByteArray());
    }

    private static final int EXTENSION = 0x21;
    private static final int APPLICATION = 0xFF;
    private static final int IMAGE = 0x2C;
    private static final int TRAILER = 0x3B;
    private static final int HAS_COLOURS = 0x80;

    /**
     * Adds a GIF of one frame to those before it. The first gives the file's header, and its colours are
     * the file's. The others' colours move from their header to their image.
     */
    private static void append(ByteArrayOutputStream out, byte[] gif, boolean first) {
        int colours = 13; // after the signature and the screen's size
        int packed = gif[10] & 0xFF;
        int size = (packed & HAS_COLOURS) == 0 ? 0 : 3 * (2 << (packed & 7));
        int at = colours + size;
        if (first) {
            out.write(gif, 0, at);
        }
        while ((gif[at] & 0xFF) != TRAILER) {
            int start = at;
            if ((gif[at] & 0xFF) == EXTENSION) {
                at = afterBlocks(gif, at + 2);
                if (first || (gif[start + 1] & 0xFF) != APPLICATION) { // to repeat, which is said once
                    out.write(gif, start, at - start);
                }
            } else if ((gif[at] & 0xFF) == IMAGE) {
                int own = gif[at + 9] & 0xFF;
                int ownSize = (own & HAS_COLOURS) == 0 ? 0 : 3 * (2 << (own & 7));
                boolean move = !first && ownSize == 0;
                out.write(gif, at, 9);
                out.write(move ? own | (packed & (HAS_COLOURS | 7)) : own);
                if (move) {
                    out.write(gif, colours, size);
                }
                at = afterBlocks(gif, at + 10 + ownSize + 1);
                out.write(gif, start + 10, at - start - 10);
            } else {
                throw new IllegalStateException("not a GIF block: " + gif[at]);
            }
        }
    }

    /** Where a run of blocks, each with its length first, ends. */
    private static int afterBlocks(byte[] gif, int at) {
        while (gif[at] != 0) {
            at += 1 + (gif[at] & 0xFF);
        }
        return at + 1;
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
