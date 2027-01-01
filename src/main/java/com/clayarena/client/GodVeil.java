package com.clayarena.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** The picture as it was before a spell's glow, laid over it again half see-through: nobody only sees white from inside a blast. */
public final class GodVeil {
    private GodVeil() {}

    /** For the screen, and for the TVs' pictures. */
    private static final RenderTarget[] KEPT = new RenderTarget[2];


    private static RenderTarget kept(RenderTarget from) {
        int i = GodTv.drawing() ? 1 : 0;
        if (KEPT[i] == null) KEPT[i] = new TextureTarget(from.width, from.height, false, Minecraft.ON_OSX);
        else if (KEPT[i].width != from.width || KEPT[i].height != from.height) KEPT[i].resize(from.width, from.height, Minecraft.ON_OSX);
        return KEPT[i];
    }

    private static final boolean[] FRESH = new boolean[2];

    /** Before the spell's own shapes are drawn: they are as bright as its glow. */
    public static void before() {
        if (GodWandFx.big() && GodWandFx.veil() > 0.01f) copy();
    }

    /** Before the glow: unless the picture without the shapes is there already. */
    public static void keep() { if (!FRESH[GodTv.drawing() ? 1 : 0]) copy(); }

    private static void copy() {
        FRESH[GodTv.drawing() ? 1 : 0] = true;
        int bound = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        RenderTarget from = Minecraft.getInstance().getMainRenderTarget(), to = kept(from);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, from.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, to.frameBufferId);
        GlStateManager._glBlitFrameBuffer(0, 0, from.width, from.height, 0, 0, to.width, to.height, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        RenderSystem.colorMask(false, false, false, true); // the sky has no alpha: all of it counts here
        RenderSystem.clearColor(0, 0, 0, 1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        RenderSystem.colorMask(true, true, true, true);
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, bound);
    }

    public static void show(float much) {
        FRESH[GodTv.drawing() ? 1 : 0] = false;
        RenderTarget on = Minecraft.getInstance().getMainRenderTarget(), old = kept(on);
        on.bindWrite(true);
        RenderSystem.backupProjectionMatrix();
        RenderSystem.setProjectionMatrix(new Matrix4f(), VertexSorting.ORTHOGRAPHIC_Z);
        var stack = RenderSystem.getModelViewStack();
        stack.pushMatrix().identity();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.colorMask(true, true, true, false);
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, old.getColorTextureId());
        RenderSystem.setShaderColor(1, 1, 1, 1);
        var b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        b.addVertex(-1, -1, 0).setUv(0, 0).setColor(1, 1, 1, much);
        b.addVertex(1, -1, 0).setUv(1, 0).setColor(1, 1, 1, much);
        b.addVertex(1, 1, 0).setUv(1, 1).setColor(1, 1, 1, much);
        b.addVertex(-1, 1, 0).setUv(0, 1).setColor(1, 1, 1, much);
        BufferUploader.drawWithShader(b.buildOrThrow());
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.disableBlend();
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        stack.popMatrix();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.restoreProjectionMatrix();
    }
}
