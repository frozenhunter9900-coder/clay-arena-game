package com.clayarena.client;

import com.clayarena.ClayArena;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.opengl.GL33;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/** What the TVs' pictures cost, for tests only (-Dclayarena.stats=true): every 5 s in the log, with where the time goes. */
public final class TvCost {
    private TvCost() {}

    private static boolean up;
    private static volatile Thread game;
    private static volatile boolean busy;
    private static long frameFrom, pictureFrom, cpu, gpu, with, without;
    private static int pictures, timed, withN, withoutN, seen, frames;
    private static volatile boolean inFrame;
    private static boolean inView;
    private static final java.util.Map<String, Integer> TARGETS = new java.util.TreeMap<>();
    private static final Map<String, Integer> PART = new HashMap<>(), DEEP = new HashMap<>();
    private static int samples;
    private static final Map<String, Integer> WITH = new HashMap<>(), WITHOUT = new HashMap<>();
    private static final ArrayDeque<int[]> QUERIES = new ArrayDeque<>();
    private static int[] query;

    static void init() {
        if (up || !TestHooks.ON) return;
        up = true;
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Pre e) -> frame());
        Thread t = new Thread(TvCost::watch, "tv-cost");
        t.setDaemon(true);
        t.start();
    }

    /** A TV that wants its picture this frame. */
    public static void wanted() { inView = true; }

    private static void frame() {
        game = Thread.currentThread();
        long now = System.nanoTime();
        if (frameFrom != 0) {
            long took = now - frameFrom;
            if (inFrame) { with += took; withN++; } else { without += took; withoutN++; }
            frames++;
            if (inView) seen++;
        }
        frameFrom = now;
        inFrame = inView = false;
        while (!QUERIES.isEmpty() && GL33.glGetQueryObjecti(QUERIES.peek()[1], GL33.GL_QUERY_RESULT_AVAILABLE) != 0) {
            int[] q = QUERIES.poll();
            gpu += GL33.glGetQueryObjecti64(q[1], GL33.GL_QUERY_RESULT) - GL33.glGetQueryObjecti64(q[0], GL33.GL_QUERY_RESULT);
            timed++;
            GL33.glDeleteQueries(q);
        }
    }

    public static void kind(String size) { if (up) TARGETS.merge(size, 1, Integer::sum); }

    public static void begin() {
        if (!up || pictureFrom != 0) return;
        inFrame = true;
        query = new int[]{GL33.glGenQueries(), GL33.glGenQueries()};
        GL33.glQueryCounter(query[0], GL33.GL_TIMESTAMP);
        pictureFrom = System.nanoTime();
        busy = true;
    }

    public static void end() {
        if (!up || pictureFrom == 0) return;
        busy = false;
        cpu += System.nanoTime() - pictureFrom;
        pictureFrom = 0;
        pictures++;
        GL33.glQueryCounter(query[1], GL33.GL_TIMESTAMP);
        QUERIES.add(query);
    }

    /** Looks at the game's own thread while it draws a picture: the step of the world's drawing it is in, and the mod or call below. */
    private static void watch() {
        try {
            while (true) {
                Thread.sleep(1);
                Thread t = game;
                if (t == null) continue;
                boolean picture = busy, with = inFrame;
                StackTraceElement[] s = t.getStackTrace();
                if (picture != busy) continue;
                if (!picture) { // the rest of a frame: the same step in frames with and without a picture
                    String at = "";
                    for (int i = s.length - 1, n = 0; i >= 0 && n < 2; i--) {
                        if (n == 0 ? !s[i].getMethodName().equals("render") || !s[i].getClassName().endsWith(".GameRenderer") : false) continue;
                        if (n++ == 0) { at = i > 0 ? name(s[i - 1]) : name(s[i]); if (!at.contains("renderLevel")) break; }
                        for (int k = i; k > 0; k--) if (s[k].getMethodName().equals("renderLevel") && s[k].getClassName().endsWith(".LevelRenderer")) { at = "level: " + name(s[k - 1]); break; }
                        break;
                    }
                    if (at.isEmpty()) for (int i = s.length - 1; i > 0; i--) if (s[i].getMethodName().equals("runTick")) { at = "tick: " + name(s[i - 1]); break; }
                    synchronized (PART) { (with ? WITH : WITHOUT).merge(at, 1, Integer::sum); }
                    continue;
                }
                int level = -1;
                for (int i = 0; i < s.length; i++) if (s[i].getMethodName().equals("renderLevel") && s[i].getClassName().endsWith(".LevelRenderer")) { level = i; break; }
                String part = level > 0 ? name(s[level - 1]) : "outside renderLevel";
                String deep = "";
                for (int i = 0, n = 0; i < s.length && i != level && n < 3; i++) {
                    if (s[i].getClassName().startsWith("java.")) continue;
                    deep += (n++ == 0 ? "" : " < ") + name(s[i]);
                }
                synchronized (PART) {
                    samples++;
                    PART.merge(part, 1, Integer::sum);
                    DEEP.merge(deep, 1, Integer::sum);
                }
            }
        } catch (InterruptedException ignored) { }
    }

    private static String name(StackTraceElement e) { return e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1) + "." + e.getMethodName(); }

    static void log() {
        if (!up || frames == 0) return;
        double each = pictures == 0 ? 0 : cpu / 1e6 / pictures;
        ClayArena.LOGGER.info("Clay Arena TV cost: {} pictures {} in {} frames, {} ms each, {} ms on the graphics card; a frame {} ms with one, {} ms without; a TV wanted one in {}% of the frames; off: {}",
                pictures, TARGETS, frames, r(each), r(timed == 0 ? 0 : gpu / 1e6 / timed), r(withN == 0 ? 0 : with / 1e6 / withN), r(withoutN == 0 ? 0 : without / 1e6 / withoutN), 100 * seen / frames,
                ClayArena.config() == null ? "" : ClayArena.config().tvSaver ? ClayArena.config().tvSaverOff : "all");
        synchronized (PART) {
            if (samples > 0) {
                ClayArena.LOGGER.info("Clay Arena TV parts (ms a picture): {}", top(PART, each, 14));
                ClayArena.LOGGER.info("Clay Arena TV deepest (ms a picture): {}", top(DEEP, each, 14));
            }
            if (withN > 0 && withoutN > 0 && samples > 0) { // a sample is worth about this many ms
                double ms = cpu / 1e6 / samples;
                java.util.List<Map.Entry<String, Double>> more = new java.util.ArrayList<>();
                for (var en : WITH.entrySet()) more.add(Map.entry(en.getKey(), ms * en.getValue() / withN - ms * WITHOUT.getOrDefault(en.getKey(), 0) / withoutN));
                more.sort((x, y) -> Double.compare(y.getValue(), x.getValue()));
                StringBuilder b = new StringBuilder();
                more.stream().limit(9).forEach(en -> b.append(r(en.getValue())).append(' ').append(en.getKey()).append("; "));
                ClayArena.LOGGER.info("Clay Arena TV rest (ms more in a frame with a picture): {}", b);
            }
            WITH.clear();
            WITHOUT.clear();
            PART.clear();
            DEEP.clear();
            samples = 0;
        }
        pictures = frames = seen = withN = withoutN = timed = 0;
        TARGETS.clear();
        cpu = gpu = with = without = 0;
    }

    private static String top(Map<String, Integer> m, double each, int n) {
        StringBuilder b = new StringBuilder();
        m.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(n).forEach(e -> b.append(b.isEmpty() ? "" : "; ").append(r(each * e.getValue() / samples)).append(' ').append(e.getKey()));
        return b.toString();
    }

    private static double r(double v) { return Math.round(v * 100) / 100.0; }
}
