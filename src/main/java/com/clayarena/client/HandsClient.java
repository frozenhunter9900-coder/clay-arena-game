package com.clayarena.client;

import com.clayarena.HandNet;
import com.clayarena.Hammers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

/** The crew's hands on their own screen: which soldier they click, and the one they hold stays in front of them without a lag. The server decides everything. */
public final class HandsClient {
    private HandsClient() {}

    private static final double PICK_REACH = 5, HAMMER_REACH = 8;
    private static int held = -1;
    /** The buttons were down a tick ago: only a fresh press counts, holding one must never confirm a ban. */
    private static boolean attackDown, useDown;

    static void init() {
        NeoForge.EVENT_BUS.addListener(HandsClient::onKey);
        NeoForge.EVENT_BUS.addListener(HandsClient::onTick);
    }

    public static void holds(int entity) { held = entity; }

    private static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        attackDown = mc.options.keyAttack.isDown();
        useDown = mc.options.keyUse.isDown();
        if (mc.level == null || mc.player == null) {
            held = -1;
            return;
        }
        if (held < 0) return;
        Entity s = mc.level.getEntity(held);
        if (s == null) return;
        Vec3 at = com.clayarena.HandSpot.of(mc.player, s.getBbHeight());
        s.setPos(at.x, at.y, at.z);
    }

    private static void send(int what, int entity) { PacketDistributor.sendToServer(new HandNet.Act(what, entity)); }

    private static void onKey(InputEvent.InteractionKeyMappingTriggered e) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || p.isSpectator() || e.getHand() != InteractionHand.MAIN_HAND || !e.isAttack() && !e.isUseItem()) return;
        boolean fresh = e.isAttack() ? !attackDown : !useDown;
        if (held >= 0) {
            e.setCanceled(true);
            if (fresh) send(e.isAttack() ? HandNet.SMASH : p.isShiftKeyDown() ? HandNet.BACK : HandNet.THROW, held);
            return;
        }
        ItemStack s = p.getMainHandItem();
        if (Hammers.of(s) != null) {
            int m = aimed(p, HAMMER_REACH, false);
            if (m == 0 && !e.isAttack()) return; // a door, a button
            e.setCanceled(true); // and a hammer never breaks a block
            if (m != 0 && fresh) send(HandNet.HAMMER, m);
            return;
        }
        if (!s.isEmpty() || e.isAttack() && !p.isShiftKeyDown()) return;
        int m = aimed(p, PICK_REACH, true);
        if (m == 0) return;
        e.setCanceled(true);
        if (fresh) send(e.isAttack() ? HandNet.SMASH : HandNet.PICK, m);
    }

    /** The nearest soldier in the crosshair, a little generous: they are small. Not through walls. Its entity id, below 0 = a figure of the crowd, 0 = nobody. */
    private static int aimed(LocalPlayer p, double reach, boolean stands) {
        Vec3 eye = p.getEyePosition(), to = eye.add(p.getLookAngle().scale(reach));
        var wall = p.level().clip(new ClipContext(eye, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        double most = (wall.getType() == HitResult.Type.MISS ? to : wall.getLocation()).distanceTo(eye) + 0.15;
        int best = 0;
        for (Entity m : p.level().getEntities(p, p.getBoundingBox().inflate(reach + 1), ClayArenaClient::soldier)) {
            var box = m.getBoundingBox().inflate(0.06);
            double d = box.contains(eye) ? 0 : box.clip(eye, to).map(v -> v.distanceTo(eye)).orElse(1e9);
            if (d >= most) continue;
            most = d;
            best = stands && !ClayArenaClient.isAudience(m) ? 0 : m.getId();
        }
        int figure = ArmyClient.aimed(eye, to, most);
        return figure != 0 ? figure : best;
    }
}
