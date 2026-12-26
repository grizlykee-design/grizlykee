package hu.pearlfollow;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.*;

public class PearlFollow implements ClientModInitializer {
    private static final class Tracked {
        Entity owner;
        Vec3d last;
        int goneTicks;
    }

    private final Map<Integer, Tracked> pearls = new HashMap<>();
    private final Physics physics = new Physics();
    private final List<Physics.Sample> samples = new ArrayList<>();
    private Vec3d target;
    private int targetAge;

    // folyamatban lévő kalibráló dobás
    private Vec3d calStart, lastPos;
    private double calPitch;
    private int calTicks;

    @Override
    public void onInitializeClient() {
        KeyBinding follow = key("follow", GLFW.GLFW_KEY_R);
        KeyBinding calibrate = key("calibrate", GLFW.GLFW_KEY_O);

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            ClientPlayerEntity me = mc.player;
            if (me == null || mc.world == null) {
                pearls.clear();
                target = null;
                calStart = null;
                return;
            }
            trackPearls(mc, me);
            checkCalibration(me);
            while (follow.wasPressed()) follow(mc, me);
            while (calibrate.wasPressed()) startCalibration(mc, me);
            lastPos = me.getPos();
        });
    }

    private static KeyBinding key(String name, int code) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.pearlfollow." + name, InputUtil.Type.KEYSYM, code, "category.pearlfollow"));
    }

    private void trackPearls(MinecraftClient mc, ClientPlayerEntity me) {
        Set<Integer> seen = new HashSet<>();
        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof EnderPearlEntity pearl)) continue;
            seen.add(e.getId());
            Tracked t = pearls.get(e.getId());
            if (t == null) {
                Entity owner = pearl.getOwner();
                if (owner == null) owner = nearestPlayer(mc, e.getPos()); // egyedi szervereknél
                if (owner == null || owner == me) continue;
                t = new Tracked();
                t.owner = owner;
                pearls.put(e.getId(), t);
            }
            t.last = e.getPos();
        }

        Iterator<Map.Entry<Integer, Tracked>> it = pearls.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Tracked> en = it.next();
            Tracked t = en.getValue();
            if (seen.contains(en.getKey()) || ++t.goneTicks < 4) continue;
            // ha az ellenfél odateleportált, az ő pozíciója a pontosabb
            boolean near = t.owner.isAlive() && t.owner.getPos().distanceTo(t.last) < 10;
            target = near ? t.owner.getPos() : t.last;
            targetAge = 0;
            me.sendMessage(Text.literal("Ellenfél pearl leért – nyomd meg a követés gombot"), true);
            it.remove();
        }
        if (target != null && ++targetAge > 200) target = null;
    }

    private Entity nearestPlayer(MinecraftClient mc, Vec3d pos) {
        PlayerEntity best = null;
        double bestD = 16;
        for (PlayerEntity p : mc.world.getPlayers()) {
            double d = p.getEyePos().squaredDistanceTo(pos);
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    private void follow(MinecraftClient mc, ClientPlayerEntity me) {
        if (target == null) {
            me.sendMessage(Text.literal("Nincs követhető pearl"), true);
            return;
        }
        Vec3d start = me.getEyePos().add(0, -0.1, 0);
        double dx = target.x - start.x, dz = target.z - start.z;
        double pitch = physics.solvePitch(Math.sqrt(dx * dx + dz * dz), target.y - start.y);
        if (Double.isNaN(pitch)) {
            me.sendMessage(Text.literal("A cél túl messze van"), true);
            return;
        }
        me.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
        me.setPitch((float) pitch);
        if (throwPearl(mc, me)) target = null;
    }

    private boolean throwPearl(MinecraftClient mc, ClientPlayerEntity me) {
        for (int slot = 0; slot < 9; slot++) {
            var stack = me.getInventory().getStack(slot);
            if (!stack.isOf(Items.ENDER_PEARL)) continue;
            if (me.getItemCooldownManager().isCoolingDown(Items.ENDER_PEARL)) {
                me.sendMessage(Text.literal("A pearl még cooldownon van"), true);
                return false;
            }
            int previous = me.getInventory().selectedSlot;
            me.getInventory().selectedSlot = slot;
            mc.interactionManager.interactItem(me, Hand.MAIN_HAND);
            me.getInventory().selectedSlot = previous;
            return true;
        }
        me.sendMessage(Text.literal("Nincs pearl a hotbaron"), true);
        return false;
    }

    private void startCalibration(MinecraftClient mc, ClientPlayerEntity me) {
        if (calStart != null) return;
        Vec3d start = me.getEyePos().add(0, -0.1, 0);
        double pitch = me.getPitch();
        if (throwPearl(mc, me)) {
            calStart = start;
            calPitch = pitch;
            calTicks = 0;
        }
    }

    private void checkCalibration(ClientPlayerEntity me) {
        if (calStart == null) return;
        if (++calTicks > 200) {
            calStart = null;
            return;
        }
        if (lastPos == null || me.getPos().distanceTo(lastPos) < 4) return;
        double dx = me.getX() - calStart.x, dz = me.getZ() - calStart.z;
        samples.add(new Physics.Sample(calPitch, Math.sqrt(dx * dx + dz * dz), me.getY() - calStart.y));
        calStart = null;
        if (samples.size() >= 3) {
            physics.fit(samples);
            me.sendMessage(Text.literal(String.format("Kalibrálva: sebesség %.2f, gravitáció %.3f",
                    physics.speed, physics.gravity)), false);
        } else {
            me.sendMessage(Text.literal("Kalibráció " + samples.size() + "/3, dobj más szögben"), false);
        }
    }
}
