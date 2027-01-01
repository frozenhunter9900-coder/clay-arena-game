package com.thecurator.media.api;

import java.util.List;
import java.util.function.Supplier;

/** Only names and signatures, for the build. See stubs/README.md. */
public final class Overlays {
    private Overlays() {}

    public record Overlay(String id, String name, int color, boolean single) {}
    public record Page(String key, String name) {}

    public static void add(String id, String name, int color) { throw stub(); }
    public static Overlay get(String id) { throw stub(); }
    public static void pages(String id, Supplier<List<Page>> pages) { throw stub(); }
    public static List<Page> pages(String id) { throw stub(); }
    public static String base(String id) { throw stub(); }
    public static String page(String id) { throw stub(); }
    public static boolean fine(String id) { throw stub(); }
    public static String name(String id) { throw stub(); }
    public static List<Overlay> all() { throw stub(); }
    public static boolean together(String a, String b) { throw stub(); }

    private static UnsupportedOperationException stub() { return new UnsupportedOperationException("a stub: the Curator Media mod is missing"); }
}
