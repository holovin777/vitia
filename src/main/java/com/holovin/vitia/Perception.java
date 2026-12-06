package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;

/** A bounded local snapshot. All Bukkit access occurs on the server thread. */
record Perception(String player, String threat, Location threatPosition,
                  Location wood, Location water, boolean night) {
    private static final int BLOCK_RADIUS = 5;
    private static final double ENTITY_RADIUS = 8.0;

    static Perception scan(Mannequin body) {
        Location origin = body.getLocation();
        World world = origin.getWorld();
        String player = null;
        String threat = null;
        Location threatPosition = null;
        double playerDistance = ENTITY_RADIUS * ENTITY_RADIUS;
        double threatDistance = playerDistance;
        for (Entity entity : body.getNearbyEntities(ENTITY_RADIUS, ENTITY_RADIUS, ENTITY_RADIUS)) {
            if (!entity.isValid() || entity.isDead()) continue;
            Location position = entity.getLocation();
            double distance = origin.distanceSquared(position);
            if (entity instanceof Player p && p.getGameMode() != GameMode.SPECTATOR
                    && distance < playerDistance) {
                player = p.getName();
                playerDistance = distance;
            }
            if (entity instanceof Monster && distance < threatDistance) {
                threat = entity.getType().name();
                threatPosition = position;
                threatDistance = distance;
            }
        }

        Location wood = null;
        Location water = null;
        double woodDistance = Double.POSITIVE_INFINITY;
        double waterDistance = Double.POSITIVE_INFINITY;
        for (int dx = -BLOCK_RADIUS; dx <= BLOCK_RADIUS; dx++) {
            for (int dz = -BLOCK_RADIUS; dz <= BLOCK_RADIUS; dz++) {
                if (dx * dx + dz * dz > BLOCK_RADIUS * BLOCK_RADIUS) continue;
                int x = origin.getBlockX() + dx;
                int z = origin.getBlockZ() + dz;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                for (int dy = -1; dy <= 2; dy++) {
                    int y = origin.getBlockY() + dy;
                    if (y < world.getMinHeight() || y >= world.getMaxHeight()) continue;
                    Block block = world.getBlockAt(x, y, z);
                    Material material = block.getType();
                    boolean log = Tag.LOGS.isTagged(material);
                    boolean liquid = material == Material.WATER;
                    if (!log && !liquid) continue;
                    Location position = block.getLocation().add(0.5, 0.5, 0.5);
                    double distance = origin.distanceSquared(position);
                    if (log && distance < woodDistance) {
                        woodDistance = distance;
                        wood = position;
                    }
                    if (liquid && distance < waterDistance) {
                        waterDistance = distance;
                        water = position;
                    }
                }
            }
        }
        long time = world.getTime();
        return new Perception(player, threat, threatPosition, wood, water,
                time >= 13000 && time < 23000);
    }

    String describe() {
        return "Time: " + (night ? "night" : "day")
                + " | Player: " + (player == null ? "none" : player)
                + " | Threat: " + (threat == null ? "none" : threat)
                + " | Wood: " + coordinates(wood)
                + " | Water: " + coordinates(water);
    }

    private static String coordinates(Location loc) {
        if (loc == null) return "none";
        return loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ();
    }
}
