package com.clayarena.client;

import com.clayarena.ArenaConfig;
import com.clayarena.ClayArena;
import com.clayarena.client.voice.Mixer;
import com.clayarena.client.voice.Speech;
import com.clayarena.client.voice.Throat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.loading.FMLPaths;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import org.lwjgl.system.MemoryUtil;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Soldiers mumble what their viewers chat: all capitals = they yell, exclamation points and wild emotes = louder still,
 * thousands of them = a screaming crowd. Everything is mixed on a thread of its own into one stereo sound of the game's own sound
 * system (so it follows the chosen device and the master volume), and nothing at all runs while the slider "Soldier Voices" is off.
 */
public final class Voices {
    /** 0 = off, 1 = the 100% it always was, 3 = three times as loud to the ear, the top of the slider. Kept in config/clayarena-voices.txt, so nothing gets louder by itself. */
    private static volatile float volume = 0.25f;
    private static volatile boolean paused;
    private static volatile int engine;
    private static long saveAt;
    private static volatile Mixer mixer;
    private static final Object WAKE = new Object();
    /** Works out the words, off the game's own thread; whoever finds the queue full is just one more in the crowd. */
    private static final ThreadPoolExecutor WORDS = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(300), r -> daemon(r, "Clay Arena words"));
    static { WORDS.allowCoreThreadTimeOut(true); }
    private static OptionInstance<Double> slider;

    private Voices() {}

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    static void init(net.neoforged.bus.api.IEventBus modBus) {
        try {
            if (Files.exists(file())) volume = Math.max(0, Math.min(Mixer.MOST_VOLUME, Float.parseFloat(Files.readString(file()).strip())));
        } catch (Exception e) { ClayArena.LOGGER.warn("Clay Arena: could not read {}", file(), e); }
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST, (net.neoforged.neoforge.client.event.ViewportEvent.ComputeFov e) -> {
            if (e.usedConfiguredFov()) zoom = (float) Math.min(1, Math.tan(Math.toRadians(e.getFOV() / 2)) / Math.tan(Math.toRadians(35)));
        });
        modBus.addListener((net.neoforged.neoforge.client.event.sound.SoundEngineLoadEvent e) -> engine++); // another device, or F3+T: our source is gone with the old one
    }

    private static Path file() { return FMLPaths.CONFIGDIR.get().resolve("clayarena-voices.txt"); }

    /** The slider in Options > Music & Sounds. */
    public static OptionInstance<Double> slider() {
        if (slider == null) slider = new OptionInstance<>("Soldier Voices",
                OptionInstance.cachedConstantTooltip(Component.literal("The mumbling and yelling of the soldiers when viewers chat, and the crowd made of it. All the way left: completely off. All the way right: very loud.")),
                (name, v) -> Options.genericValueLabel(name, v == 0 ? CommonComponents.OPTION_OFF : Component.literal(Math.round(v * 100 * Mixer.MOST_VOLUME) + "%")),
                OptionInstance.UnitDouble.INSTANCE, volume / (double) Mixer.MOST_VOLUME, v -> {
                    volume = v.floatValue() * Mixer.MOST_VOLUME;
                    saveAt = System.currentTimeMillis() + 500;
                });
        return slider;
    }

    // ---- who says what, where (the game's thread) ------------------------------------------------------------------------

    /** entity: the soldier (below 0 a figure of the crowd); seed: from the viewer's permanent id, so they always sound the same; picked: the voice they chose in Discord, empty = random; first: a fighter or somebody on the screens. */
    public static void say(int entity, int seed, String picked, String text, boolean first) {
        Minecraft mc = Minecraft.getInstance();
        if (volume <= 0 || paused || mc.level == null || text == null || text.isBlank()) return;
        Vec3 at = where(mc, entity);
        if (at == null) return;
        Set<String> emotes = new HashSet<>();
        for (String w : text.strip().split("\\s+")) if (w.length() > 1 && w.chars().anyMatch(c -> c < 128 && Character.isLetter(c))) {
            var p = EmotePics.cut(w);
            if (p != null && p.size() == 1 && p.get(0).picture()) emotes.add(w); // KEKW is a picture, nobody yells it
        }
        float far = far(mc, at), side = side(mc, at);
        Mixer m = start();
        try {
            WORDS.execute(() -> words(m, entity, seed, picked, text, emotes, far, side, first));
        } catch (java.util.concurrent.RejectedExecutionException full) {
            m.crowd(0.5f, 1.5f, near(far, 0.5f), side);
        }
        wake();
    }

    private static void words(Mixer m, int entity, int seed, String picked, String text, Set<String> emotes, float far, float side, boolean first) {
        try {
            Speech.Said said = Speech.read(text, emotes);
            if (said == null || volume <= 0) return; // turned off while it waited
            if (first && m.front(entity, text)) return; // heard already, now they are on the screens too
            m.crowd(said.level(), Math.min(LONGEST, 0.3f + said.sounds().length() * 0.075f), near(far, said.level()), side); // everybody counts for the murmur
            if (first) far = Math.min(far, front());
            float near = near(far, said.level());
            int range = far <= near() ? Mixer.NEAR : far <= middle() ? Mixer.MIDDLE : Mixer.FAR;
            if (m.room(entity, said.level(), near, range, first)) {
                Mixer.Voice v = new Mixer.Voice(entity, new Throat(said, seed, LONGEST, Throat.Style.of(picked, seed)), said.level(), near, side, range, first);
                v.line = text;
                m.say(v);
            }
            wake();
        } catch (RuntimeException e) { ClayArena.LOGGER.warn("Clay Arena: a voice failed", e); }
    }

    /** Seconds the longest mumble lasts; the bubble is up for 5 to 14. */
    private static final float LONGEST = 6;

    static void tick(Minecraft mc) {
        paused = mc.isPaused();
        if (saveAt != 0 && System.currentTimeMillis() > saveAt) {
            saveAt = 0;
            try {
                Files.writeString(file(), String.format(Locale.ROOT, "%.3f", volume));
            } catch (Exception e) { ClayArena.LOGGER.warn("Clay Arena: could not save {}", file(), e); }
        }
        Mixer m = mixer;
        if (m == null) return;
        ArenaConfig c = settings();
        m.nearMost = Math.max(0, Math.min(8, c.voiceNearMost));
        m.middleMost = Math.max(0, Math.min(8, c.voiceMiddleMost));
        m.middleGap = (float) Math.max(0, c.voiceMiddleGap);
        m.murmur = (float) Math.max(0, Math.min(3, c.voiceMurmur));
        if (mc.level == null) {
            m.clear();
            return;
        }
        for (Mixer.Voice v : m.voices()) {
            Vec3 at = where(mc, v.who);
            if (at == null) { m.hush(v); continue; } // gone: smashed, banned, out through the gate
            float far = far(mc, at);
            v.near = near(v.first ? Math.min(far, front()) : far, v.level);
            v.side = side(mc, at);
        }
    }

    private static Vec3 where(Minecraft mc, int id) {
        if (id < 0) { // somebody in the crowd
            return ArmyClient.voiceAt(id);
        }
        var e = mc.level.getEntity(id);
        return e == null ? null : e.position();
    }

    /** Blocks from the camera whose picture is on the stream; one that zooms in brings everybody closer, by as much as it makes them bigger. */
    private static float far(Minecraft mc, Vec3 at) { return (float) Math.sqrt(mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(at)) * zoom; }
    private static volatile float zoom = 1;

    private static final ArenaConfig DEFAULTS = new ArenaConfig();
    private static ArenaConfig settings() { return ClayArena.config() == null ? DEFAULTS : ClayArena.config(); }
    private static float near() { return (float) Math.max(0, settings().voiceNear); }
    private static float middle() { return (float) Math.max(near(), settings().voiceMiddle); }
    /** So far away at most are fighters and whoever is on the screens: a fight filmed from the last row is still heard. */
    private static float front() { return (float) Math.max(2, settings().voiceReach * 0.6); }

    /** How much of a voice arrives: a yell carries further. */
    private static float near(float far, float level) {
        double reach = Math.max(1, settings().voiceReach) * (1 + 0.8 * level);
        return (float) (1 / (1 + Math.pow(far / reach, 1.5)));
    }

    private static float side(Minecraft mc, Vec3 at) {
        var cam = mc.gameRenderer.getMainCamera();
        Vec3 d = at.subtract(cam.getPosition());
        var l = cam.getLeftVector();
        double len = Math.max(2, d.length()); // right in front of the nose: not all in one ear
        return (float) (-(d.x * l.x() + d.y * l.y() + d.z * l.z()) / len * 0.8);
    }

    // ---- the sound itself (its own thread) --------------------------------------------------------------------------------

    private static void wake() { synchronized (WAKE) { WAKE.notifyAll(); } }

    private static synchronized Mixer start() {
        if (mixer != null) return mixer;
        float[] talk = null, yell = null;
        try (InputStream in = Voices.class.getResourceAsStream("/assets/clayarena/voices/crowd.bin")) {
            ShortBuffer s = ByteBuffer.wrap(in.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            int n = s.remaining() / 2;
            float[] a = new float[n], b = new float[n];
            for (int i = 0; i < n; i++) {
                a[i] = s.get(i) / 32768f;
                b[i] = s.get(n + i) / 32768f;
            }
            talk = a;
            yell = b;
        } catch (Exception e) { ClayArena.LOGGER.warn("Clay Arena: the crowd's sound is missing, only single voices", e); }
        mixer = new Mixer(talk, yell);
        daemon(Voices::run, "Clay Arena voices").start();
        return mixer;
    }

    private static final int BLOCK = 1024, BLOCKS = 4; // 43 ms each

    private static void run() {
        float[] mix = new float[BLOCK * 2];
        ShortBuffer pcm = MemoryUtil.memAllocShort(BLOCK * 2);
        int source = 0, known = -1, failed = 0;
        long context = 0;
        java.util.ArrayDeque<Integer> free = new java.util.ArrayDeque<>();
        while (true) {
            try {
                boolean on = volume > 0 && !paused;
                if (volume <= 0) mixer.off();
                if (!on || !mixer.busy()) {
                    if (source != 0 && !on && known == engine && context == ALC10.alcGetCurrentContext()) AL10.alSourceStop(source);
                    synchronized (WAKE) { WAKE.wait(on ? 200 : 500); }
                    continue;
                }
                int now = engine;
                long here = ALC10.alcGetCurrentContext();
                if (here == 0) { // the sound system is just starting again
                    Thread.sleep(500);
                    continue;
                }
                if (source == 0 || now != known || here != context) {
                    known = now;
                    context = here;
                    free.clear();
                    AL10.alGetError();
                    source = AL10.alGenSources();
                    if (AL10.alGetError() != AL10.AL_NO_ERROR || source == 0) {
                        source = 0;
                        Thread.sleep(1000);
                        continue;
                    }
                    AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
                    AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
                    for (int i = 0; i < BLOCKS; i++) free.add(AL10.alGenBuffers());
                }
                for (int i = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED); i > 0; i--) free.add(AL10.alSourceUnqueueBuffers(source));
                while (!free.isEmpty()) {
                    mixer.render(mix, BLOCK, volume);
                    pcm.clear();
                    for (float x : mix) pcm.put((short) (x * 32767));
                    pcm.flip();
                    int b = free.poll();
                    AL10.alBufferData(b, AL10.AL_FORMAT_STEREO16, pcm, Throat.RATE);
                    AL10.alSourceQueueBuffers(source, b);
                }
                if (AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) AL10.alSourcePlay(source); // the master volume is the listener's: it counts for this too
                failed = 0;
                Thread.sleep(12);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable e) { // no sound device
                source = 0;
                if (failed++ == 0) ClayArena.LOGGER.warn("Clay Arena: voices stopped, trying again", e);
                try { Thread.sleep(Math.min(30, failed) * 1000L); } catch (InterruptedException x) { return; }
            }
        }
    }
}
