package com.thecurator.media.api;

import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Only names and signatures, for the build. See stubs/README.md. */
public interface PanelCameras {
    String PERSON = "person:";

    record Cam(String id, String name, UUID feed, boolean aims, boolean follows) {}

    List<Cam> cameras(ServerLevel level);
    default void onAir(ServerLevel level, Set<String> ids) {}
    default void aim(ServerLevel level, String id, float yaw, float pitch, float fov) {}
    default void follow(ServerLevel level, String id, boolean on) {}
    default List<String> people(ServerLevel level, String search, int most) { return List.of(); }
    default Cam person(ServerLevel level, String name) { return null; }
    default void focusAll(ServerLevel level, String name, String by) {}
    default String focusedAll(ServerLevel level) { return null; }
}
