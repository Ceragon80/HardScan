package dev.hardscan.radio;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;

/**
 * Offline preview of the graphic screen: replays a raw recording through the decoders, feeds RadioState like the
 * live session does (one decoder tick (a block of the stream) counts as 1/8 s, about the real rate, so the charts have a time axis), and draws RadioGraph with Java2D into PNG files (phone width 392 dp at density 2.75).
 *   java ... dev.hardscan.radio.GraphPreview raw.bin.gz out-prefix [frames]
 * frames > 1 also saves intermediate screens spread over the recording.
 */
public final class GraphPreview implements GraphPainter {
    private static int ticks;
    private final Graphics2D g;

    private GraphPreview(Graphics2D g) { this.g = g; }
    static GraphPreview on(Graphics2D g) { return new GraphPreview(g); }

    public static void main(String[] a) throws Exception {
        int frames = a.length > 2 ? Integer.parseInt(a[2]) : 1;
        java.util.List<RadioState.Snap> snaps = new java.util.ArrayList<>();
        try (Writer w = new BufferedWriter(new OutputStreamWriter(new ByteArrayOutputStream(), "UTF-8"));
             InputStream in = new BufferedInputStream(new java.util.zip.GZIPInputStream(new FileInputStream(a[0])))) {
            DmfTrace t = new DmfTrace(w, false);
            t.dataPs = Integer.getInteger("ps", 1);
            final long[] clock = {0};
            final int[] tick = {0};
            final boolean caFrame = Boolean.getBoolean("ca");
            // -Devery=true: keep one screen per second of the recording (e.g. to see the screen during a call).
            final boolean every = Boolean.getBoolean("every");
            t.live(in, () -> {
                clock[0] += 125; ++tick[0]; RadioState.update(t.cells, null, t.dataPs, clock[0]);
                // -Dca=true: also keep the screens where a SIM shows more than one carrier.
                if (caFrame) for (RadioState.Sim m : RadioState.latest.sims)
                    if (m.carriers.size() > 1 && tick[0] % 8 == 0) { snaps.add(RadioState.latest); break; }
                if (every && tick[0] % 8 == 0) snaps.add(RadioState.latest);
                return clock[0]; }, (bytes, fields, l, changes, carriers, avg, carrierMcs, ul, primary, cfg, ident, sec) -> {
                RadioState.update(t.cells, null, t.dataPs, clock[0]);
                snaps.add(RadioState.latest);
            });
            RadioState.update(t.cells, null, t.dataPs, clock[0]);
            snaps.add(RadioState.latest);
            ticks = tick[0];
        }
        for (int f = 0; f < frames; f++) {
            int i = frames == 1 ? snaps.size() - 1 : (int) ((long) (snaps.size() - 1) * (f + 1) / frames);
            render(snaps.get(i), a[1] + (frames == 1 ? "" : "-" + f) + ".png");
        }
        System.out.println("snapshots " + snaps.size() + " ticks " + ticks);
    }

    static void render(RadioState.Snap s, String file) throws IOException {
        float density = 2.75f, width = 392 * density;
        BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        float h = RadioGraph.draw(new GraphPreview(probe.createGraphics()), s, width, density, null);
        BufferedImage img = new BufferedImage((int) width, (int) Math.ceil(h), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(RadioGraph.BG, true));
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        RadioGraph.draw(new GraphPreview(g), s, width, density, null);
        javax.imageio.ImageIO.write(img, "png", new File(file));
    }

    private static Font font(float size, boolean bold) { return new Font("DejaVu Sans", bold ? Font.BOLD : Font.PLAIN, 1).deriveFont(size); }

    public void rect(float l, float t, float r, float b, float radius, int argb) {
        g.setColor(new Color(argb, true));
        if (radius > 0) g.fill(new RoundRectangle2D.Float(l, t, r - l, b - t, 2 * radius, 2 * radius));
        else g.fill(new Rectangle2D.Float(l, t, r - l, b - t));
    }

    public void line(float x1, float y1, float x2, float y2, float w, int argb) {
        g.setColor(new Color(argb, true));
        g.setStroke(new BasicStroke(w));
        g.draw(new Line2D.Float(x1, y1, x2, y2));
    }

    public void shade(float l, float t, float r, float b, float radius, int from, int to, boolean down) {
        g.setPaint(new GradientPaint(l, t, new Color(from, true), down ? l : Math.max(r, l + .01f), down ? Math.max(b, t + .01f) : t, new Color(to, true)));
        if (radius > 0) g.fill(new RoundRectangle2D.Float(l, t, r - l, b - t, 2 * radius, 2 * radius));
        else g.fill(new Rectangle2D.Float(l, t, r - l, b - t));
    }
    private static Path2D.Float path(float[] xy, int n) {
        Path2D.Float p = new Path2D.Float();
        for (int i = 0; i < n; i++) if (i == 0) p.moveTo(xy[0], xy[1]); else p.lineTo(xy[2 * i], xy[2 * i + 1]);
        return p;
    }
    public void curve(float[] xy, int n, float w, int argb, float bottom) {
        float top = bottom;
        for (int i = 0; i < n; i++) top = Math.min(top, xy[2 * i + 1]);
        Path2D.Float p = path(xy, n);
        p.lineTo(xy[2 * n - 2], bottom); p.lineTo(xy[0], bottom); p.closePath();
        g.setPaint(new GradientPaint(0, top, new Color(argb & 0xffffff | 0x2a000000, true), 0, top + Math.max(1, bottom - top), new Color(argb & 0xffffff, true)));
        g.fill(p);
        polyline(xy, n, 3.4f * w, argb & 0xffffff | 0x30000000);
        polyline(xy, n, w, argb);
    }
    public void body(float[] xy, int n, float top, float bottom, int argb) {
        g.setPaint(new GradientPaint(0, top, new Color(Relief.lit(argb, .18f), true), 0, bottom, new Color(Relief.dim(argb, .42f), true)));
        Path2D.Float p = path(xy, n); p.closePath(); g.fill(p);
    }

    public void polyline(float[] xy, int n, float w, int argb) {
        Path2D.Float p = new Path2D.Float();
        for (int i = 0; i < n; i++) if (i == 0) p.moveTo(xy[0], xy[1]); else p.lineTo(xy[2 * i], xy[2 * i + 1]);
        g.setColor(new Color(argb, true));
        g.setStroke(new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(p);
    }

    public void polygon(float[] xy, int n, int argb) {
        Path2D.Float p = new Path2D.Float();
        for (int i = 0; i < n; i++) if (i == 0) p.moveTo(xy[0], xy[1]); else p.lineTo(xy[2 * i], xy[2 * i + 1]);
        p.closePath();
        g.setColor(new Color(argb, true));
        g.fill(p);
    }

    public float text(String s, float x, float y, float size, boolean bold, int argb, int align) {
        g.setFont(font(size, bold));
        float w = (float) g.getFontMetrics().getStringBounds(s, g).getWidth();
        g.setColor(new Color(argb, true));
        g.drawString(s, align == CENTER ? x - w / 2 : align == RIGHT ? x - w : x, y);
        return w;
    }

    public float measure(String s, float size, boolean bold) {
        g.setFont(font(size, bold));
        return (float) g.getFontMetrics().getStringBounds(s, g).getWidth();
    }
}
