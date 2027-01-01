package com.clayarena.client;

import org.w3c.dom.Node;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** An emote's picture as it came from its site (PNG or GIF), cut into frames of one size. No Minecraft in here. */
final class EmoteFrames {
    static final int H = 64, WIDEST = 256, MOST = 48, BIGGEST = 1024;

    /** The frames, and when each of them ends (ms from the start). */
    final List<BufferedImage> frames = new ArrayList<>();
    final List<Integer> ends = new ArrayList<>();

    static EmoteFrames read(byte[] file) throws IOException {
        try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(file))) {
            var it = ImageIO.getImageReaders(in);
            if (!it.hasNext()) throw new IOException("no picture");
            ImageReader r = it.next();
            try {
                r.setInput(in);
                boolean gif = "gif".equalsIgnoreCase(r.getFormatName());
                int n = gif ? Math.min(600, r.getNumImages(true)) : 1, w = r.getWidth(0), h = r.getHeight(0);
                if (gif) {
                    Node screen = child(r.getStreamMetadata().getAsTree("javax_imageio_gif_stream_1.0"), "LogicalScreenDescriptor");
                    w = Math.max(w, num(screen, "logicalScreenWidth", w));
                    h = Math.max(h, num(screen, "logicalScreenHeight", h));
                }
                if (n < 1 || w < 1 || h < 1 || w > BIGGEST || h > BIGGEST) throw new IOException("odd size " + w + "x" + h + ", " + n + " frames");
                EmoteFrames out = new EmoteFrames();
                BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                int every = (n + MOST - 1) / MOST, time = 0;
                for (int i = 0; i < n; i++) {
                    BufferedImage f = r.read(i);
                    if (f.getWidth() > BIGGEST || f.getHeight() > BIGGEST) throw new IOException("odd frame");
                    int x = 0, y = 0, wait = 100;
                    String then = "none";
                    if (gif) {
                        Node m = r.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0"), d = child(m, "ImageDescriptor"), c = child(m, "GraphicControlExtension");
                        x = num(d, "imageLeftPosition", 0);
                        y = num(d, "imageTopPosition", 0);
                        int cs = num(c, "delayTime", 10);
                        wait = cs <= 1 ? 100 : cs * 10; // as the browsers do it
                        if (c != null && c.getAttributes().getNamedItem("disposalMethod") != null) then = c.getAttributes().getNamedItem("disposalMethod").getNodeValue();
                    }
                    BufferedImage before = then.equals("restoreToPrevious") ? copy(canvas) : null;
                    Graphics2D g = canvas.createGraphics();
                    g.drawImage(f, x, y, null);
                    time += wait;
                    if (i % every == 0) {
                        out.frames.add(small(canvas));
                        out.ends.add(time);
                    } else out.ends.set(out.ends.size() - 1, time);
                    if (then.equals("restoreToBackgroundColor")) {
                        g.setComposite(AlphaComposite.Clear);
                        g.fillRect(x, y, f.getWidth(), f.getHeight());
                    }
                    g.dispose();
                    if (before != null) canvas = before;
                }
                return out;
            } finally {
                r.dispose();
            }
        } catch (RuntimeException e) {
            throw new IOException("broken picture: " + e, e);
        }
    }

    private static BufferedImage copy(BufferedImage a) {
        BufferedImage b = new BufferedImage(a.getWidth(), a.getHeight(), BufferedImage.TYPE_INT_ARGB);
        b.setData(a.getData());
        return b;
    }

    private static BufferedImage small(BufferedImage a) {
        int w = Math.max(1, Math.min(WIDEST, Math.round(a.getWidth() * (float) H / a.getHeight())));
        BufferedImage b = new BufferedImage(w, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = b.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(a, 0, 0, w, H, null);
        g.dispose();
        return b;
    }

    private static Node child(Node n, String name) {
        for (Node c = n == null ? null : n.getFirstChild(); c != null; c = c.getNextSibling()) if (c.getNodeName().equals(name)) return c;
        return null;
    }

    private static int num(Node n, String key, int or) {
        Node a = n == null ? null : n.getAttributes().getNamedItem(key);
        return a == null ? or : Integer.parseInt(a.getNodeValue());
    }
}
