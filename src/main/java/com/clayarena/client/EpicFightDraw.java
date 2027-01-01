package com.clayarena.client;

import com.clayarena.EpicFightImpl;
import yesman.epicfight.api.client.event.EpicFightClientEventHooks;
import yesman.epicfight.api.client.model.Meshes;
import yesman.epicfight.client.renderer.patched.entity.PHumanoidRenderer;
import yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer;
import yesman.epicfight.client.renderer.patched.layer.EmptyLayer;
import yesman.epicfight.client.renderer.patched.layer.PatchedItemInHandLayer;

/** Draws the fighters with Epic Fight's body, in their own skin; the weapon and shield sit in its hands. Only loaded with Epic Fight. */
public final class EpicFightDraw {
    private EpicFightDraw() {}

    private static long counted = -99;
    private static int fighters;

    /** How many soldiers are fighting here, counted anew twice a second. */
    private static int fighters(net.minecraft.client.Minecraft mc) {
        if (mc.level == null) return 0;
        long now = mc.level.getGameTime();
        if (Math.abs(now - counted) >= 10) {
            counted = now;
            fighters = 0;
            for (var e : mc.level.entitiesForRendering()) if (e instanceof net.minecraft.world.entity.Mob m && !m.isNoAi() && m.getType() == EpicFightImpl.type()) fighters++;
        }
        return fighters;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void init() {
        // its keys (R, Alt, the mouse ...) would sit on top of the streamer's own: none of them is bound
        net.minecraft.client.Minecraft.getInstance().execute(() -> {
            int n = 0;
            for (var k : net.minecraft.client.Minecraft.getInstance().options.keyMappings) {
                if (!k.getName().contains("epicfight") && !k.getCategory().contains("epicfight")) continue;
                k.setKey(com.mojang.blaze3d.platform.InputConstants.UNKNOWN);
                n++;
            }
            net.minecraft.client.KeyMapping.resetMapping();
            yesman.epicfight.client.gui.EntityUI.ENTITY_UI_LIST.clear(); // its own health bars and target mark: the arena has its own
            com.clayarena.ClayArena.LOGGER.info("Clay Arena: {} Epic Fight keys left unbound", n);
        });
        EpicFightImpl.near = m -> {
            var mc = net.minecraft.client.Minecraft.getInstance();
            var cfg = com.clayarena.ClayArena.config();
            if (fighters(mc) <= cfg.epicDrawAll || mc.gameRenderer == null) return true;
            var cam = mc.getEntityRenderDispatcher().camera; // the arena TVs' cameras too, each for its own picture
            return cam == null || cam.getPosition().distanceToSqr(m.position()) < cfg.epicDrawBlocks * cfg.epicDrawBlocks;
        };
        EpicFightImpl.guardUp = (m, pt) -> ClayArenaClient.guardBlend(m, pt);
        EpicFightImpl.guardSide = m -> ClayArenaClient.guardDir(m);
        EpicFightImpl.ownLook = m -> DanceFx.on(m) || BreadFx.on(m) || Shatter.broken(m);
        EpicFightClientEventHooks.Registry.ADD_PATCHED_ENTITY.registerEvent(e -> e.addPatchedEntityRenderer(EpicFightImpl.type(), t -> {
            PatchedLivingEntityRenderer r = new PHumanoidRenderer(Meshes.BIPED, e.getContext(), t) {
                @Override public void setJointTransforms(yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch patch, yesman.epicfight.api.model.Armature armature, yesman.epicfight.api.animation.Pose pose, float pt) {
                    super.setJointTransforms(patch, armature, pose, pt);
                    EpicFightImpl.flinched(patch, pose, pt);
                }
            };
            for (var l : new Object[][]{{"Weapon", new PatchedItemInHandLayer()}, {"Shield", new EmptyLayer()}}) {
                try { // Tiny Soldiers' own two layers: the weapon one makes room for Epic Fight's, which draws both hands
                    r.addPatchedLayerAlways(Class.forName("com.tinysoldiers.renderer.TinySoldierEntityRenderer$TinySoldier" + l[0] + "FeatureRenderer"),
                            (yesman.epicfight.client.renderer.patched.layer.PatchedLayer) l[1]);
                } catch (ClassNotFoundException ex) {
                    com.clayarena.ClayArena.LOGGER.warn("Clay Arena: Tiny Soldiers' {} layer not found", l[0]);
                }
            }
            return r.initLayerLast(e.getContext(), t);
        }));
    }
}
