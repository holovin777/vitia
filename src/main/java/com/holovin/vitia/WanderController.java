package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Mannequin;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Lightweight, bounded wandering. Called synchronously every two server ticks.
 * No terrain generation, pathfinding search or block modifications.
 */
final class WanderController {
    private static final double STEP = 0.18;
    private final double radiusSquared;
    private static final double HALF_WIDTH = 0.30;
    private final Location home;
    private float yaw;
    private int stepsRemaining;
    private int restTicks;
    private boolean paused;
    private String state = "resting";

    WanderController(Location home) { this(home, false); }

    WanderController(Location home, boolean island) {
        this.radiusSquared = island ? Double.POSITIVE_INFINITY : 144.0;
        this.home = home.clone();
        this.yaw = home.getYaw();
        this.restTicks = 10;
    }

    String state() {
        return paused ? "paused" : state;
    }

    boolean isPaused() { return paused; }

    boolean contains(Location location) {
        return home.getWorld().equals(location.getWorld()) && withinHome(location)
                && Math.abs(location.getY() - home.getY()) < 0.01;
    }

    void setPaused(boolean paused) {
        this.paused = paused;
    }

    void tick(Mannequin entity, Perception perception, boolean hungry, Woodwork woodwork, Backpack backpack,
              IslandBuilder island, java.util.function.Predicate<Location> saveSite) {
        if (paused) return;
        Location current = entity.getLocation();
        if (!home.getWorld().equals(current.getWorld())) {
            state = "outside home world";
            return;
        }
        Location threat = perception == null ? null : perception.threatPosition();
        if (threat != null && current.getWorld().equals(threat.getWorld())
                && current.distanceSquared(threat) < 25.0) {
            woodwork.interrupt();
            evade(entity, current, threat);
            stepsRemaining = 0;
            return;
        }
        if (hungry) {
            stepsRemaining = 0;
            woodwork.interrupt();
            state = "hungry: resting";
            return;
        }
        if (island != null && (island.tick(entity, this, backpack, woodwork, saveSite) || island.holding())) {
            stepsRemaining = 0;
            return;
        }
        if (woodwork.tick(entity, this, backpack)) {
            stepsRemaining = 0;
            return;
        }
        if (restTicks > 0) {
            restTicks--;
            state = "resting";
            return;
        }
        if (stepsRemaining <= 0) {
            yaw = ThreadLocalRandom.current().nextFloat() * 360.0f - 180.0f;
            stepsRemaining = ThreadLocalRandom.current().nextInt(12, 41);
        }
        double angle = Math.toRadians(yaw);
        Location next = current.clone().add(-Math.sin(angle) * STEP, 0,
                Math.cos(angle) * STEP);
        next.setYaw(yaw);
        next.setPitch(0);
        if (!withinHome(next) || !canStand(next)) {
            rest();
            return;
        }
        if (!entity.teleport(next)) {
            rest();
            return;
        }
        state = "walking";
        if (--stepsRemaining == 0) rest();
    }

    private void evade(Mannequin entity, Location current, Location threat) {
        double dx = current.getX() - threat.getX();
        double dz = current.getZ() - threat.getZ();
        double away = Math.atan2(-dx, dz);
        double initialDistance = dx * dx + dz * dz;
        for (double offset : new double[] {0, 45, -45, 80, -80}) {
            double angle = away + Math.toRadians(offset);
            Location next = current.clone().add(-Math.sin(angle) * STEP, 0,
                    Math.cos(angle) * STEP);
            double nx = next.getX() - threat.getX();
            double nz = next.getZ() - threat.getZ();
            if (nx * nx + nz * nz <= initialDistance || !withinHome(next) || !canStand(next)) continue;
            next.setYaw((float) Math.toDegrees(angle));
            next.setPitch(0);
            if (entity.teleport(next)) {
                state = "avoiding danger";
                return;
            }
        }
        state = "danger: no safe step";
    }

    void setWorkState(String state) { this.state = state; }

    boolean inWorkArea(Location location) {
        return home.getWorld().equals(location.getWorld())
                && withinHome(location.clone().add(0.5, 0, 0.5))
                && location.getBlockY() >= home.getBlockY()
                && location.getBlockY() <= home.getBlockY() + 2;
    }

    boolean approach(Mannequin entity, Location target) {
        Location current = entity.getLocation();
        double dx = target.getX() - current.getX();
        double dz = target.getZ() - current.getZ();
        double distance = dx * dx + dz * dz;
        double direction = Math.atan2(-dx, dz);
        for (double offset : new double[] {0, 30, -30, 60, -60}) {
            double angle = direction + Math.toRadians(offset);
            Location next = current.clone().add(-Math.sin(angle) * STEP, 0, Math.cos(angle) * STEP);
            double nx = target.getX() - next.getX();
            double nz = target.getZ() - next.getZ();
            if (nx * nx + nz * nz >= distance || !withinHome(next) || !canStand(next)) continue;
            next.setYaw((float) Math.toDegrees(angle));
            next.setPitch(0);
            if (entity.teleport(next)) {
                state = "approaching wood";
                return true;
            }
        }
        return false;
    }

    private boolean withinHome(Location location) {
        double dx = location.getX() - home.getX();
        double dz = location.getZ() - home.getZ();
        return dx * dx + dz * dz <= radiusSquared;
    }

    private void rest() {
        stepsRemaining = 0;
        restTicks = ThreadLocalRandom.current().nextInt(8, 26);
        state = "resting";
    }

    boolean canStand(Location location) {
        World world = location.getWorld();
        int y = location.getBlockY();
        if (Math.abs(location.getY() - y) > 0.01
                || y <= world.getMinHeight() || y + 1 >= world.getMaxHeight()
                || !world.getWorldBorder().isInside(location)) return false;

        // Sample the edges of a player-sized footprint; refuse unloaded chunks.
        int minX = (int) Math.floor(location.getX() - HALF_WIDTH);
        int maxX = (int) Math.floor(location.getX() + HALF_WIDTH);
        int minZ = (int) Math.floor(location.getZ() - HALF_WIDTH);
        int maxZ = (int) Math.floor(location.getZ() + HALF_WIDTH);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
                Block floor = world.getBlockAt(x, y - 1, z);
                Block feet = world.getBlockAt(x, y, z);
                Block head = world.getBlockAt(x, y + 1, z);
                if (!floor.getType().isOccluding() || hazardous(floor)
                        || !feet.isPassable() || hazardous(feet)
                        || !head.isPassable() || hazardous(head)) return false;
            }
        }
        return true;
    }

    private boolean hazardous(Block block) {
        return block.isLiquid() || switch (block.getType().name()) {
            case "FIRE", "SOUL_FIRE", "CACTUS", "MAGMA_BLOCK", "CAMPFIRE",
                 "SOUL_CAMPFIRE", "SWEET_BERRY_BUSH", "POWDER_SNOW",
                 "WITHER_ROSE", "POINTED_DRIPSTONE", "BUBBLE_COLUMN",
                 "COBWEB", "NETHER_PORTAL", "END_PORTAL", "END_GATEWAY" -> true;
            default -> false;
        };
    }
}
