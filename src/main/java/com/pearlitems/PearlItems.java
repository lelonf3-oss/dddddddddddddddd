package com.pearlitems;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.s2c.play.EntityPositionS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * After a pearl lands, the player's inventory (hotbar, main, armor, offhand) is emptied slot by slot.
 * Every stack becomes an item entity that flies along the exact path the pearl took.
 */
public final class PearlItems {
    private PearlItems() {}

    /** How many stacks leave the inventory per tick (20 ticks = 1 second). */
    private static final int STACKS_PER_TICK = 1;

    // ---------- pearl path recording ----------
    private static final class Tracked {
        final EnderPearlEntity pearl;
        final List<Vec3d> points = new ArrayList<>();

        Tracked(EnderPearlEntity pearl) {
            this.pearl = pearl;
            points.add(pearl.getPos());
        }
    }

    private static final Map<Integer, Tracked> TRACKED = new HashMap<>();

    public static void track(Entity entity) {
        if (entity instanceof EnderPearlEntity pearl) {
            TRACKED.put(pearl.getId(), new Tracked(pearl));
        }
    }

    /** The positions the pearl has flown through so far (empty if unknown). */
    public static List<Vec3d> pathOf(EnderPearlEntity pearl) {
        Tracked t = TRACKED.get(pearl.getId());
        return t == null ? new ArrayList<>() : new ArrayList<>(t.points);
    }

    // ---------- jobs & flights ----------
    private static final class Job {
        final UUID player;
        final Vec3d target;
        final List<Vec3d> path;
        int slot = 0;

        Job(UUID player, Vec3d target, List<Vec3d> path) {
            this.player = player;
            this.target = target;
            this.path = path;
        }
    }

    private static final class Flight {
        final ServerWorld world;
        final ItemEntity entity;
        final Vec3d[] pts;
        final double[] cum;
        final double total;
        final int duration;
        int age = 0;

        Flight(ServerWorld world, ItemEntity entity, List<Vec3d> path) {
            this.world = world;
            this.entity = entity;
            this.pts = path.toArray(new Vec3d[0]);
            this.cum = new double[pts.length];
            for (int i = 1; i < pts.length; i++) cum[i] = cum[i - 1] + pts[i].distanceTo(pts[i - 1]);
            this.total = cum[pts.length - 1];
            // Same speed as before: roughly 2 blocks per tick, between 8 and 50 ticks.
            this.duration = (int) MathHelper.clamp(total / 2.0, 8, 50);
        }

        Vec3d pointAt(double dist) {
            if (dist <= 0) return pts[0];
            if (dist >= total) return pts[pts.length - 1];
            int i = 1;
            while (i < pts.length - 1 && cum[i] < dist) i++;
            double seg = cum[i] - cum[i - 1];
            double f = seg <= 0 ? 1.0 : (dist - cum[i - 1]) / seg;
            return pts[i - 1].lerp(pts[i], f);
        }
    }

    private static final List<Job> JOBS = new ArrayList<>();
    private static final List<Flight> FLIGHTS = new ArrayList<>();

    public static void start(ServerPlayerEntity player, Vec3d target, List<Vec3d> pearlPath) {
        ServerWorld world = player.getServerWorld();
        world.spawnParticles(ParticleTypes.PORTAL, target.x, target.y, target.z, 32, 0.3, 0.3, 0.3, 0.6);
        world.playSound(null, target.x, target.y, target.z, SoundEvents.ENTITY_ENDERMAN_TELEPORT,
                SoundCategory.PLAYERS, 1f, 1f);
        JOBS.add(new Job(player.getUuid(), target, pearlPath));
    }

    public static void tick(MinecraftServer server) {
        // 0) record pearl paths
        Iterator<Tracked> tracked = TRACKED.values().iterator();
        while (tracked.hasNext()) {
            Tracked t = tracked.next();
            if (t.pearl.isRemoved()) {
                tracked.remove();
            } else {
                t.points.add(t.pearl.getPos());
            }
        }

        // 1) launch stacks
        Iterator<Job> jobs = JOBS.iterator();
        while (jobs.hasNext()) {
            Job job = jobs.next();
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(job.player);
            if (player == null || player.isRemoved()) {
                jobs.remove();
                continue;
            }
            PlayerInventory inv = player.getInventory();
            int launched = 0;
            while (job.slot < inv.size() && launched < STACKS_PER_TICK) {
                int slot = job.slot++;
                ItemStack stack = inv.getStack(slot);
                if (stack.isEmpty()) continue;
                launch(player, stack.copy(), job);
                inv.setStack(slot, ItemStack.EMPTY);
                launched++;
            }
            if (job.slot >= inv.size()) jobs.remove();
        }

        // 2) move flying items along the pearl's path
        Iterator<Flight> flights = FLIGHTS.iterator();
        while (flights.hasNext()) {
            Flight f = flights.next();
            if (f.entity.isRemoved()) {
                flights.remove();
                continue;
            }
            f.age++;
            double t = Math.min(1.0, f.age / (double) f.duration);
            f.entity.setPosition(f.pointAt(t * f.total));
            f.entity.setVelocity(Vec3d.ZERO);
            f.entity.velocityModified = true;
            sendPosition(f.world, f.entity); // every tick, otherwise item entities only update once per second
            if (f.age >= f.duration) {
                land(f);
                flights.remove();
            }
        }
    }

    private static void launch(ServerPlayerEntity player, ItemStack stack, Job job) {
        ServerWorld world = player.getServerWorld();
        Vec3d start = player.getPos().add(0, player.getHeight() * 0.6, 0);
        ItemEntity item = new ItemEntity(world, start.x, start.y, start.z, stack);
        item.setNoGravity(true);
        item.setPickupDelay(32767); // cannot be picked up while flying
        item.setVelocity(Vec3d.ZERO);
        world.spawnEntity(item);

        List<Vec3d> path = new ArrayList<>();
        path.add(start);
        path.addAll(job.path);
        path.add(job.target);
        FLIGHTS.add(new Flight(world, item, path));
        world.playSound(null, start.x, start.y, start.z, SoundEvents.ENTITY_ENDER_EYE_LAUNCH,
                SoundCategory.PLAYERS, 0.4f, 1.0f + world.random.nextFloat() * 0.6f);
    }

    private static void land(Flight f) {
        ItemEntity e = f.entity;
        Vec3d end = f.pts[f.pts.length - 1];
        e.setPosition(end);
        e.setNoGravity(false);
        e.setPickupDelay(10);
        e.setVelocity((f.world.random.nextDouble() - 0.5) * 0.1, 0.15, (f.world.random.nextDouble() - 0.5) * 0.1);
        e.velocityModified = true;
        sendPosition(f.world, e);
        f.world.spawnParticles(ParticleTypes.PORTAL, end.x, end.y, end.z, 6, 0.2, 0.2, 0.2, 0.3);
    }

    /** Item entities are only synced to clients about once per second by default - force a sync every tick. */
    private static void sendPosition(ServerWorld world, ItemEntity entity) {
        world.getChunkManager().sendToNearbyPlayers(entity, new EntityPositionS2CPacket(entity));
    }
}
