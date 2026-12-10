package dev.avarice;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Client-only. Plays thunder + a visual-only lightning bolt when you kill another player.
 * Two triggers (either one fires, never twice):
 *   1. A player you hit dies (health 0) within 6 seconds.
 *   2. The server's vanilla death message names you as the killer ("death.attack.player" etc.).
 */
public class AvariceClient implements ClientModInitializer {
    private static final int WINDOW_TICKS = 120;

    private static UUID target;
    private static long lastHitTime;
    private static Vec3 lastPos = Vec3.ZERO;
    private static long lastStrike = -1000;

    @Override
    public void onInitializeClient() {
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            Minecraft mc = Minecraft.getInstance();
            if (level.isClientSide() && player == mc.player && entity instanceof Player victim && victim != mc.player) {
                target = victim.getUUID();
                lastHitTime = level.getGameTime();
                lastPos = victim.position();
            }
            return InteractionResult.PASS;
        });

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (target == null || mc.level == null) { target = null; return; }
            if (mc.level.getGameTime() - lastHitTime > WINDOW_TICKS) { target = null; return; }
            Player victim = mc.level.getPlayerByUUID(target);
            if (victim == null) return;
            lastPos = victim.position();
            if (victim.isDeadOrDying() || victim.getHealth() <= 0f) {
                strike(mc, lastPos);
                target = null;
            }
        });

        // Trigger 2: death message that names you as the killer
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null || overlay) return;
            if (!(message.getContents() instanceof TranslatableContents tc)) return;
            if (!tc.getKey().startsWith("death.")) return;
            Object[] args = tc.getArgs();
            if (args.length < 2) return;
            String me = mc.player.getName().getString();
            String victimName = text(args[0]);
            if (victimName.equals(me)) return;
            boolean iAmKiller = false;
            for (int i = 1; i < args.length; i++) if (text(args[i]).equals(me)) iAmKiller = true;
            if (!iAmKiller) return;

            Vec3 pos = null;
            for (Player p : mc.level.players()) {
                if (p.getName().getString().equals(victimName)) { pos = p.position(); break; }
            }
            if (pos == null) pos = target != null ? lastPos : mc.player.position();
            final Vec3 at = pos;
            mc.execute(() -> strike(mc, at));
            target = null;
        });

        // /avarice test -> strikes in front of you to check sound/visuals
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("avarice")
                        .then(ClientCommandManager.literal("test").executes(ctx -> {
                            Minecraft mc = Minecraft.getInstance();
                            if (mc.player != null) {
                                Vec3 p = mc.player.position().add(mc.player.getLookAngle().multiply(6, 0, 6));
                                lastStrike = -1000;
                                mc.execute(() -> strike(mc, p));
                            }
                            return 1;
                        }))));
    }

    private static String text(Object o) {
        return o instanceof Component c ? c.getString() : String.valueOf(o);
    }

    private static void strike(Minecraft mc, Vec3 pos) {
        ClientLevel level = mc.level;
        if (level == null) return;
        if (level.getGameTime() - lastStrike < 20) return;   // dedupe the two triggers
        lastStrike = level.getGameTime();
        boolean spawned = false;
        try {
            LightningBolt bolt = new LightningBolt(EntityType.LIGHTNING_BOLT, level);
            bolt.setPos(pos.x, pos.y, pos.z);
            bolt.setVisualOnly(true);
            level.addEntity(bolt);
            spawned = true;
        } catch (Throwable ignored) { }
        if (!spawned) {
            level.playLocalSound(pos.x, pos.y, pos.z, SoundEvents.LIGHTNING_BOLT_THUNDER,
                    SoundSource.WEATHER, 10000f, 0.8f + level.random.nextFloat() * 0.2f, false);
        }
    }
}
