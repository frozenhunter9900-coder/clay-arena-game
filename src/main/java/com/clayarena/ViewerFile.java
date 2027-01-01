package com.clayarena;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.zip.CRC32;

/**
 * The saved viewers on disk, for a stream that never stops. The file itself is the same as ever: {"version": 1, "viewers": {key: ...}}.
 * Next to it is a journal: every two seconds only the viewers that changed are added to it, a line each, and pushed to the disk.
 * A line "saved" ends every such round: without it none of the round counts, so an item handed over is never with both or with neither. Now and then
 * the whole file is written again (beside the old one, then swapped) and the journal starts empty. All of that on a thread of its own.
 * After a crash the file and its journal together are what was saved last. A journal belongs to one exact file (its SHA-256 is in the first line):
 * after an old copy was put back, it is set aside and not used.
 * No Minecraft in here, so tools/ViewerFileTest.java can run it by itself.
 */
final class ViewerFile<T> {
    private static final String HEAD = "clayarena-journal 1 ", DONE = "saved";
    private static final Gson LINE = new GsonBuilder().disableHtmlEscaping().create();
    /** The whole file at least this long after the last time, and never more than a fiftieth of the time. */
    private static final long FULL_MS = 60_000L, JOURNAL_MOST = 64L << 20;

    private final Path file, journal;
    private final Class<T> type;
    private final Gson gson;
    private final Consumer<String> log;
    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Clay Arena viewer saving");
        t.setDaemon(true);
        return t;
    });

    // guarded by this
    private Map<String, T> waiting = new LinkedHashMap<>();
    private boolean fullWanted, busy;

    // only the saving thread (and load(), before it starts)
    private Map<String, T> all = new LinkedHashMap<>();
    private FileChannel open;
    private long good;
    private String hash = "none";
    private long lastFull = System.currentTimeMillis(), fullTook, fulls, lines;

    private volatile String problem;

    ViewerFile(Path file, Class<T> type, Gson gson, Consumer<String> log) {
        this.file = file;
        journal = file.resolveSibling(file.getFileName().toString().replaceFirst("\\.json$", "") + ".journal");
        this.type = type;
        this.gson = gson;
        this.log = log;
    }

    /** What went wrong the last time something was saved, null = nothing. */
    String problem() { return problem; }

    /** For the log: how often the whole file was written, how long the last time took (ms), and the lines in the journal since. */
    String stats() { return fulls + " full saves, the last in " + fullTook + " ms, " + lines + " changes since"; }

    private static String hex(MessageDigest d) { return HexFormat.of().formatHex(d.digest()); }

    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    // ---- reading -------------------------------------------------------------------------------------------------------

    /** Reads the file and what its journal has on top. note: said if the journal was damaged (the good lines are used, both files are kept). Throws if the file itself can't be read; nothing is changed then. */
    Map<String, T> load(Consumer<String> note, String stamp) throws IOException {
        Map<String, T> m = new LinkedHashMap<>();
        if (Files.exists(file)) {
            byte[] b = Files.readAllBytes(file);
            MessageDigest d = sha();
            d.update(b);
            hash = hex(d);
            JsonObject o;
            try { o = gson.fromJson(new String(b, StandardCharsets.UTF_8), JsonObject.class); } catch (RuntimeException e) { throw new IOException(e); }
            if (o == null || !(o.get("viewers") instanceof JsonObject v)) throw new IOException("no viewers in it");
            try {
                for (Map.Entry<String, JsonElement> e : v.entrySet()) {
                    T t = gson.fromJson(e.getValue(), type);
                    if (t != null) m.put(e.getKey(), t);
                }
            } catch (RuntimeException e) { throw new IOException(e); }
        }
        int extra = replay(m, note, stamp);
        all = new LinkedHashMap<>(m);
        if (extra > 0) {
            log.accept(extra + " changes from just before the last stop were not in the viewers file yet, they are now");
            try { full(); } catch (IOException | RuntimeException e) { // the journal still has them
                log.accept("could not write the viewers file yet: " + e);
                fullWanted = true;
            }
        }
        return m;
    }

    private int replay(Map<String, T> m, Consumer<String> note, String stamp) throws IOException {
        if (!Files.exists(journal)) return 0;
        byte[] b = Files.readAllBytes(journal);
        int at = 0, n = 0, bad = 0, badNow = 0;
        List<JsonObject> round = new ArrayList<>();
        boolean first = true, torn = false;
        while (at < b.length) {
            int end = at;
            while (end < b.length && b[end] != '\n') end++;
            if (end == b.length) { torn = true; break; } // the line being written when it stopped
            String s = new String(b, at, end - at, StandardCharsets.UTF_8);
            at = end + 1;
            if (first) {
                first = false;
                if (!s.equals(HEAD + hash)) {
                    boolean empty = at >= b.length;
                    if (empty) Files.delete(journal);
                    else {
                        Path aside = file.resolveSibling(journal.getFileName() + "-unused-" + stamp);
                        Files.move(journal, aside, StandardCopyOption.REPLACE_EXISTING);
                        if (s.startsWith(HEAD)) log.accept("the journal belongs to another viewers file, so it is not used; kept as " + aside);
                        else note.accept("The last changes to saved viewers before the stop could not be read. They are kept in " + aside);
                    }
                    return 0;
                }
                good = at;
                continue;
            }
            if (s.equals(DONE)) {
                for (JsonObject o : round) {
                    String k = o.get("k").getAsString();
                    if (o.has("v")) m.put(k, gson.fromJson(o.get("v"), type));
                    else m.remove(k);
                }
                n += round.size();
                bad += badNow;
                badNow = 0;
                round.clear();
                good = at;
                continue;
            }
            try {
                if (s.length() < 10 || !crc(s.substring(9)).equals(s.substring(0, 8))) throw new IllegalStateException("damaged");
                JsonObject o = JsonParser.parseString(s.substring(9)).getAsJsonObject();
                o.get("k").getAsString();
                if (o.has("v")) gson.fromJson(o.get("v"), type);
                round.add(o);
            } catch (RuntimeException e) { badNow++; }
        }
        if (first) { Files.delete(journal); return 0; } // it stopped before the first line was there
        if (bad > 0) {
            Path aside = file.resolveSibling(journal.getFileName() + "-damaged-" + stamp);
            Files.copy(journal, aside, StandardCopyOption.REPLACE_EXISTING);
            if (Files.exists(file)) Files.copy(file, file.resolveSibling(aside.getFileName() + ".json"), StandardCopyOption.REPLACE_EXISTING);
            note.accept(bad + " of the last changes to saved viewers could not be read. The rest is fine. Both files are kept: " + aside);
        }
        if (torn || badNow > 0 || !round.isEmpty()) log.accept("the last round in the journal was only half written and is left out");
        return n + bad;
    }

    private static String crc(String s) {
        CRC32 c = new CRC32();
        c.update(s.getBytes(StandardCharsets.UTF_8));
        return String.format("%08x", c.getValue());
    }

    // ---- writing -------------------------------------------------------------------------------------------------------

    /**
     * What changed since the last call; null as a value = no longer saved. Nothing in it may be changed afterwards. Comes back at once.
     * full: others wait to read it from the file (a Discord link). Call it every two seconds also without changes: what failed is tried again then.
     */
    synchronized void save(Map<String, T> changed, boolean full) {
        waiting.putAll(changed);
        fullWanted |= full;
        if (busy || waiting.isEmpty() && !fullWanted && !due()) return;
        busy = true;
        thread.execute(this::work);
    }

    private boolean due() { return lines > 0 && (System.currentTimeMillis() - lastFull > Math.max(FULL_MS, 50 * fullTook) || good > JOURNAL_MOST); }

    private void work() {
        Map<String, T> now;
        boolean full;
        synchronized (this) {
            now = waiting;
            waiting = new LinkedHashMap<>();
            full = fullWanted;
            fullWanted = false;
        }
        String wrong = null;
        try {
            if (!now.isEmpty()) {
                append(now);
                now = Map.of();
            }
        } catch (Throwable e) {
            wrong = e.toString();
            synchronized (this) { // again in two seconds, unless there is something newer by then
                now.forEach((k, v) -> { if (!waiting.containsKey(k)) waiting.put(k, v); });
            }
        }
        if (full || due() || wrong != null && System.currentTimeMillis() - lastFull > 10_000) try {
            full();
        } catch (Throwable e) { // the journal has it all; only the file is behind
            lastFull = System.currentTimeMillis() - FULL_MS + 10_000;
            log.accept("could not write the viewers file, the journal goes on: " + e);
            synchronized (this) { fullWanted |= full; }
            if (wrong == null && ++fullFailed >= 6) wrong = e.toString();
        }
        if (wrong != null) log.accept("could not save viewers: " + wrong);
        synchronized (this) {
            problem = wrong;
            if (wrong == null && !waiting.isEmpty()) { // came in while this was being written: not two seconds later, now
                thread.execute(this::work);
                return;
            }
            busy = false;
            notifyAll();
        }
    }

    private int fullFailed;

    private void append(Map<String, T> now) throws IOException {
        StringBuilder b = new StringBuilder();
        for (var e : now.entrySet()) {
            JsonObject o = new JsonObject();
            o.addProperty("k", e.getKey());
            if (e.getValue() != null) o.add("v", LINE.toJsonTree(e.getValue()));
            String s = LINE.toJson(o);
            b.append(crc(s)).append(' ').append(s).append('\n');
        }
        b.append(DONE).append('\n');
        if (open == null) {
            if (good > 0 && Files.exists(journal)) { // the one from before the start still belongs to the file
                open = FileChannel.open(journal, StandardOpenOption.WRITE);
                open.truncate(good);
            } else fresh();
        }
        try {
            ByteBuffer buf = StandardCharsets.UTF_8.encode(b.toString());
            long at = good;
            while (buf.hasRemaining()) at += open.write(buf, at);
            open.force(false);
            good = at;
        } catch (IOException | RuntimeException e) {
            try { open.truncate(good); } catch (IOException x) { close(); } // half a line must not stay in the middle
            throw e;
        }
        now.forEach((k, v) -> { if (v == null) all.remove(k); else all.put(k, v); });
        lines += now.size();
    }

    /** Lets go of the journal. */
    void close() {
        if (open != null) try { open.close(); } catch (IOException ignored) { }
        open = null;
    }

    /** An empty journal for the file as it is on the disk now. */
    private void fresh() throws IOException {
        close();
        Path tmp = file.resolveSibling(journal.getFileName() + ".tmp");
        byte[] head = (HEAD + hash + "\n").getBytes(StandardCharsets.UTF_8);
        try (FileChannel c = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            c.write(ByteBuffer.wrap(head));
            c.force(true);
        }
        swap(tmp, journal);
        open = FileChannel.open(journal, StandardOpenOption.WRITE);
        good = head.length;
        lines = 0;
    }

    /** Everything, as one file. The journal is only emptied once the file is there. */
    private void full() throws IOException {
        long t = System.nanoTime();
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        MessageDigest d = sha();
        try (FileChannel c = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            var w = new OutputStreamWriter(new java.io.BufferedOutputStream(new DigestOutputStream(Channels.newOutputStream(c), d), 1 << 16), StandardCharsets.UTF_8);
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("version", 1);
            o.put("viewers", all);
            gson.toJson(o, w);
            w.flush();
            c.force(true);
        }
        swap(tmp, file);
        hash = hex(d);
        good = 0; // the journal there now belongs to the file before: never added to again
        close();
        lines = 0;
        lastFull = System.currentTimeMillis();
        fullTook = (System.nanoTime() - t) / 1_000_000;
        fulls++;
        fullFailed = 0;
        fresh();
    }

    /** Windows refuses while somebody (the bot, the backup, a virus scanner) is just reading the old one. */
    private static void swap(Path from, Path to) throws IOException {
        for (int i = 0; ; i++) try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return;
        } catch (IOException e) {
            if (i >= 20) throw e;
            try { Thread.sleep(50); } catch (InterruptedException x) { throw new IOException(x); }
        }
    }

    /** The last save: everything is in the file when this comes back true. */
    boolean finish(long ms) {
        long until = System.currentTimeMillis() + ms;
        synchronized (this) {
            for (int tries = 0; ; tries++) {
                while (busy) {
                    long left = until - System.currentTimeMillis();
                    if (left <= 0) return false;
                    try { wait(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
                }
                if (tries > 0 && problem == null && waiting.isEmpty() && !fullWanted) break;
                if (tries > 5) return false;
                fullWanted = true;
                busy = true;
                thread.execute(this::work);
            }
        }
        thread.shutdown();
        try { thread.awaitTermination(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        close();
        return true;
    }
}
