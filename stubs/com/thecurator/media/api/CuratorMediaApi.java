package com.thecurator.media.api;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** Only names and signatures, for the build. See stubs/README.md. */
public final class CuratorMediaApi {
    private CuratorMediaApi() {}

    public static final String CAMERA_ONLY_TAG = "curator_media.camera_only";

    public static void interfere(ServerLevel level, Vec3 at, double radius, int ticks, float strength) { throw stub(); }
    public static void interfere(ServerLevel level, UUID feed, int ticks, float strength) { throw stub(); }
    public static UUID feedId(ItemStack stack) { throw stub(); }
    public static void setCameraOnly(Entity entity, boolean on) { throw stub(); }
    public static void driveCamera(ServerLevel level, UUID feed, Vec3 at, float yaw, float pitch, float fov, boolean cut) { throw stub(); }
    public static void driveCamera(ServerLevel level, UUID feed, Vec3 at, float yaw, float pitch, float roll, float fov, boolean cut) { throw stub(); }
    public static ItemStack onTripod(Entity tripod) { throw stub(); }
    public static void aimTripod(Entity tripod, float yaw, float pitch) { throw stub(); }
    public static boolean hasTelescope(ItemStack stack) { throw stub(); }
    public static UUID feedInHand(ServerPlayer player) { throw stub(); }
    public static boolean showOnVcr(ServerLevel level, BlockPos vcr, UUID feed) { throw stub(); }
    public static boolean splitOnVcr(ServerLevel level, BlockPos vcr, UUID a, UUID b) { throw stub(); }
    public static boolean stackOnVcr(ServerLevel level, BlockPos vcr, UUID a, UUID b) { throw stub(); }
    public static void panelCameras(PanelCameras cameras) { throw stub(); }
    public static void panelCrew(Predicate<ServerPlayer> crew) { throw stub(); }
    public static List<String> overlaysOf(BlockEntity vcr) { throw stub(); }
    public static boolean hollow(BlockEntity vcr) { throw stub(); }
    public static boolean alone(BlockEntity vcr) { throw stub(); }
    public static boolean linked(BlockEntity vcr, UUID feed) { throw stub(); }
    public static boolean split(BlockEntity vcr) { throw stub(); }
    public static float dark(BlockEntity vcr) { throw stub(); }

    private static UnsupportedOperationException stub() { return new UnsupportedOperationException("a stub: the Curator Media mod is missing"); }
}
