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
    private static final double RADIUS_SQUARED = 144.0;
    private static final double HALF_WIDTH = 0.30;
    private final Location home;
    private float yaw;
    private int stepsRemaining;
    private int restTicks;
    private boolean paused;
    private String state = "resting";

    WanderController(Location home) {
        this.home = home.clone();
        this.yaw = home.getYaw();
        this.restTicks = 10;
    }

    String state() {
        return paused ? "paused" : state;
    }

    void setPaused(boolean paused) {
        this.paused = paused;
    }

    void tick(Mannequin entity) {
        if (paused) return;
        Location current = entity.getLocation();
        if (!home.getWorld().equals(current.getWorld())) {
            state = "outside home world";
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

    private boolean withinHome(Location location) {
        double dx = location.getX() - home.getX();
        double dz = location.getZ() - home.getZ();
        return dx * dx + dz * dz <= RADIUS_SQUARED;
    }

    private void rest() {
        stepsRemaining = 0;
        restTicks = ThreadLocalRandom.current().nextInt(8, 26);
        state = "resting";
    }

    private boolean canStand(Location location) {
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
