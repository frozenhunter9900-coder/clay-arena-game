package com.thecurator.media.api;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;

/** Only names and signatures, for the build. See stubs/README.md. */
public final class OverlayPainters {
    private OverlayPainters() {}

    @FunctionalInterface
    public interface Painter {
        void paint(PoseStack pose, MultiBufferSource.BufferSource buffers, String overlay, boolean alone, double width, double height);
    }

    public static Painter painter;
}
