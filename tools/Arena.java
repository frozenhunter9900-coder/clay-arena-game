import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Talks to the test server ("gradlew runServer" in another window). Only ever to this PC, only to the test ports.
 *
 *   java tools/Arena.java setup                    once in a new test world: builds the arena
 *   java tools/Arena.java cmd "arena status"       a command on the server, prints the answer
 *   java tools/Arena.java join 12                  twelve invented viewers come in (Ava, Kai, Mia ...)
 *   java tools/Arena.java chat Ava "!attack left"
 *   java tools/Arena.java like Ava 200
 *   java tools/Arena.java gift Ava "Boxing Gloves" 299 1
 *   java tools/Arena.java save Ava                 from now on this one is saved, like a real viewer (id "tiktok:9900...")
 *   java tools/Arena.java log 40 [words]           the last lines of the server's log, with these words in them
 *   java tools/Arena.java smoke                    a 1v1, Red vs. Blue and Extraction with 24 viewers; says what went wrong
 *   java tools/Arena.java stop
 */
public final class Arena {
    static final int HTTP = Integer.getInteger("http", 4580), RCON = Integer.getInteger("rcon", 25580);
    static final String[] NAMES = {"Ava", "Kai", "Mia", "Leo", "Zoe", "Max", "Ivy", "Sam", "Nia", "Eli", "Ruby", "Finn", "Luna", "Owen", "Jade", "Theo", "Cleo", "Axel", "Nova", "Remy", "Iris", "Hugo", "Lena", "Otto"};
    static final Path LOG = Path.of("run/server/logs/latest.log");
    static final HttpClient WEB = HttpClient.newHttpClient();

    public static void main(String[] a) throws Exception {
        if (a.length == 0) {
            System.out.println("See the comment at the top of tools/Arena.java");
            return;
        }
        switch (a[0]) {
            case "setup" -> setup();
            case "cmd" -> System.out.println(cmd(a[1]));
            case "join" -> join(Integer.parseInt(a[1]));
            case "chat" -> event("chat", a[1], 1, null, 0, a[2]);
            case "like" -> event("like", a[1], Integer.parseInt(a[2]), null, 0, null);
            case "gift" -> event("gift", a[1], a.length > 4 ? Integer.parseInt(a[4]) : 1, a[2], Integer.parseInt(a[3]), null);
            case "save" -> {
                Files.createDirectories(SAVED.getParent());
                List<String> l = saved();
                if (!l.contains(a[1])) l.add(a[1]);
                Files.write(SAVED, l);
                event("join", a[1], 1, null, 0, null);
            }
            case "log" -> {
                List<String> l = new ArrayList<>(Files.readAllLines(LOG, StandardCharsets.UTF_8));
                for (int i = 2; i < a.length; i++) {
                    String w = a[i].toLowerCase();
                    l.removeIf(x -> !x.toLowerCase().contains(w));
                }
                l.subList(Math.max(0, l.size() - Integer.parseInt(a[1])), l.size()).forEach(System.out::println);
            }
            case "smoke" -> smoke();
            case "stop" -> System.out.println(cmd("stop"));
            default -> System.out.println("Unknown: " + a[0]);
        }
    }

    static void setup() throws Exception {
        System.out.println(cmd("forceload add -48 -48 48 48"));
        System.out.println(cmd("execute positioned 0 64 0 run arena setup"));
        System.out.println(cmd("arena status"));
    }

    static void join(int n) throws Exception {
        for (int i = 0; i < n; i++) event("join", NAMES[i % NAMES.length] + (i < NAMES.length ? "" : i / NAMES.length + 1), 1, null, 0, null);
        System.out.println(n + " viewers joined");
    }

    // ---- the smoke test ----

    static void smoke() throws Exception {
        int from = Files.readAllLines(LOG, StandardCharsets.UTF_8).size();
        List<String> bad = new ArrayList<>();
        if (!Files.readString(Path.of("run/server/config/clayarena.json")).contains("\"center\": [")) setup(); // no arena yet
        join(24);
        check(bad, "a 1v1 begins", 120, "arena status", "FIGHT");
        for (String n : NAMES) event("like", n, 50, null, 0, null);
        event("gift", "Ava", 1, "Boxing Gloves", 299, null);
        event("chat", "Kai", 1, null, 0, "!attack left");
        System.out.println(cmd("arena end"));
        check(bad, "the 1v1 ends", 90, "arena status", "IDLE", "RESULTS");
        mode(bad, "rvb", "Round");
        mode(bad, "extraction", "Extraction: fighting");
        check(bad, "back to 1v1s", 150, "arena status", "FIGHT");
        List<String> log = Files.readAllLines(LOG, StandardCharsets.UTF_8);
        for (String l : log.subList(Math.min(from, log.size()), log.size()))
            if (l.contains("/ERROR]") || l.contains("Exception") || l.contains(" failed: ") || l.contains("went missing")) bad.add("log: " + l);
        System.out.println(bad.isEmpty() ? "SMOKE PASSED" : "SMOKE FAILED\n" + String.join("\n", bad));
        if (!bad.isEmpty()) System.exit(1);
    }

    static void mode(List<String> bad, String id, String on) throws Exception {
        System.out.println(cmd("arena " + id));
        check(bad, id + " is on", 240, "arena " + id + " status", on);
        for (String n : NAMES) event("chat", n, 1, null, 0, "!join");
        checkMatches(bad, id + ": soldiers fight on the field", 90, "arena " + id + " status", "fighting [1-9]");
        Thread.sleep(15_000);
        System.out.println(cmd("arena " + id + " status"));
        System.out.println(cmd("arena " + id + " stop"));
    }

    /** Asks until one of the words is in the answer. */
    static void check(List<String> bad, String what, int seconds, String ask, String... words) throws Exception {
        checkMatches(bad, what, seconds, ask, java.util.Arrays.stream(words).map(java.util.regex.Pattern::quote).toArray(String[]::new));
    }

    static void checkMatches(List<String> bad, String what, int seconds, String ask, String... patterns) throws Exception {
        String s = "";
        for (long end = System.currentTimeMillis() + seconds * 1000L; System.currentTimeMillis() < end; Thread.sleep(1000)) {
            s = cmd(ask);
            for (String w : patterns) if (java.util.regex.Pattern.compile(w).matcher(s).find()) {
                System.out.println("ok: " + what);
                return;
            }
        }
        bad.add("not within " + seconds + " s: " + what + ". Last answer: " + s);
        System.out.println(bad.get(bad.size() - 1));
    }

    // ---- what the bridge sends ----

    static final Path SAVED = Path.of("run/server/saved-viewers.txt");

    static List<String> saved() throws IOException { return Files.exists(SAVED) ? new ArrayList<>(Files.readAllLines(SAVED)) : new ArrayList<>(); }

    static void event(String type, String who, int count, String gift, int coins, String text) throws Exception {
        int at = saved().indexOf(who); // invented ones are "test:..." and never saved; a saved one looks like a TikTok viewer
        String e = "{\"type\":" + q(type) + ",\"userId\":" + q(at < 0 ? "test:" + who : "invented_" + who.toLowerCase()) + ",\"nickname\":" + q(who) + ",\"count\":" + count
                + ",\"eventId\":" + q("tool-" + System.nanoTime()) + (gift == null ? "" : ",\"giftName\":" + q(gift) + ",\"diamonds\":" + coins)
                + (text == null ? "" : ",\"text\":" + q(text)) + (at < 0 ? "" : ",\"platform\":\"tiktok\",\"platformId\":\"99000" + at + "\"") + "}";
        HttpResponse<String> r = WEB.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + HTTP + "/event")).POST(HttpRequest.BodyPublishers.ofString(e)).build(), HttpResponse.BodyHandlers.ofString());
        if (!r.body().contains("\"accepted\":1")) System.out.println("not accepted: " + e + " -> " + r.body());
    }

    static String q(String s) { return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"") + '"'; }

    // ---- commands (Minecraft's RCON) ----

    static String cmd(String c) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", RCON), 3000);
            s.setSoTimeout(60_000);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            DataInputStream in = new DataInputStream(s.getInputStream());
            send(out, 1, 3, "arenatest");
            read(in);
            send(out, 2, 2, c);
            return read(in);
        } catch (java.net.ConnectException e) {
            throw new IOException("The test server isn't running (gradlew runServer), or isn't ready yet", e);
        }
    }

    static void send(DataOutputStream out, int id, int type, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.write(ByteBuffer.allocate(14 + b.length).order(ByteOrder.LITTLE_ENDIAN).putInt(10 + b.length).putInt(id).putInt(type).put(b).put((byte) 0).put((byte) 0).array());
        out.flush();
    }

    static String read(DataInputStream in) throws IOException {
        byte[] b = new byte[Integer.reverseBytes(in.readInt())];
        in.readFully(b);
        return new String(b, 8, Math.max(0, b.length - 10), StandardCharsets.UTF_8);
    }
}
