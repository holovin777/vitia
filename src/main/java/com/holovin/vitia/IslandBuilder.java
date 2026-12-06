package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Independent settlement. Construction fills empty blocks only.
 * A 4x4 wooden shelter has a 2x2 interior, two-high doorway and flat roof.
 */
final class IslandBuilder {
    private static final int TOTAL = 38;
    private static final Material[] LOGS = {
        Material.OAK_LOG, Material.SPRUCE_LOG, Material.BIRCH_LOG, Material.JUNGLE_LOG,
        Material.ACACIA_LOG, Material.DARK_OAK_LOG, Material.MANGROVE_LOG,
        Material.CHERRY_LOG, Material.PALE_OAK_LOG
    };
    private static final Material[] PLANKS = {
        Material.OAK_PLANKS, Material.SPRUCE_PLANKS, Material.BIRCH_PLANKS, Material.JUNGLE_PLANKS,
        Material.ACACIA_PLANKS, Material.DARK_OAK_PLANKS, Material.MANGROVE_PLANKS,
        Material.CHERRY_PLANKS, Material.PALE_OAK_PLANKS
    };
    private Location site;
    private int cooldown;
    private int built;
    private boolean complete;
    private String state = "searching for a home";

    IslandBuilder(Location site) { this.site = site == null ? null : site.clone(); }
    boolean complete() { return complete; }
    Location site() { return site == null ? null : site.clone(); }

    String describe() {
        String coordinates = site == null ? "not chosen" :
                site.getBlockX() + "," + site.getBlockY() + "," + site.getBlockZ();
        return "Island: " + state + " | House: " + coordinates + " | " + built + "/" + TOTAL;
    }

    boolean tick(Mannequin body, WanderController wander, Backpack bag,
                 Woodwork woodwork, Predicate<Location> saveSite) {
        if (complete) return false;
        if (cooldown > 0) { cooldown--; return false; }
        Location here = body.getLocation();
        if (site == null) {
            Location candidate = chooseSite(here, wander);
            cooldown = 20;
            if (candidate == null || !saveSite.test(candidate)) {
                state = "searching for a home";
                return false;
            }
            site = candidate;
            state = "home site chosen";
        }
        // Return as soon as we have building materials, even if the site is far away.
        if (!loaded(site.getWorld(), site.getBlockX() - 2, site.getBlockZ() - 2,
                site.getBlockX() + 3, site.getBlockZ() + 3)) {
            if (plankCount(bag) == 0) {
                cooldown = 20;
                return gather(here, wander, bag, woodwork);
            }
            state = "returning to home area";
            if (wander.approach(body, site)) { wander.setWorkState(state); return true; }
            cooldown = 20;
            return false;
        }
        List<Block> missing = new ArrayList<>();
        if (!inspect(missing)) {
            complete = false;
            state = "site obstructed; no existing blocks will be replaced";
            cooldown = 30;
            return false;
        }
        built = TOTAL - missing.size();
        if (missing.isEmpty()) {
            complete = true;
            state = "shelter complete";
            cooldown = 30;
            return false;
        }
        complete = false;
        // Build incrementally. The permanent open doorway permits further resource trips.
        if (plankCount(bag) == 0) {
            cooldown = 20;
            return gather(here, wander, bag, woodwork);
        }
        woodwork.clear();
        // Keep the doorway open; from this interior position all planned blocks are in reach.
        if (here.distanceSquared(site) > 0.12) {
            state = "walking to build site";
            if (wander.approach(body, site)) { wander.setWorkState(state); return true; }
            cooldown = 20;
            return false;
        }
        Block block = missing.getFirst();
        BoundingBox box = new BoundingBox(block.getX(), block.getY(), block.getZ(),
                block.getX() + 1, block.getY() + 1, block.getZ() + 1);
        for (var entity : body.getNearbyEntities(5, 5, 5)) {
            if (entity instanceof LivingEntity && entity.getBoundingBox().overlaps(box)) {
                state = "waiting for clear building space";
                // Hold position until the obstruction leaves.
                wander.setWorkState(state);
                return true;
            }
        }
        if (body.getBoundingBox().overlaps(box) || !block.getType().isAir()) return true;
        for (Material plank : PLANKS) {
            if (bag.count(plank) == 0) continue;
            if (bag.consumePlain(plank, 1)) {
                block.setType(plank, false);
                built++;
                state = built == TOTAL ? "shelter complete" : "building shelter";
                complete = built == TOTAL;
                wander.setWorkState(state);
            } else {
                state = "backpack unavailable";
            }
            break;
        }
        // Place at most one block per 10 controller steps; hold position between placements.
        cooldown = 9;
        return true;
    }

    // Called during the cooldown so the body does not wander out of a partly built shelter.
    boolean holding() {
        return !complete && site != null &&
                (state.equals("building shelter") || state.equals("waiting for clear building space"));
    }

    private boolean gather(Location here, WanderController wander, Backpack bag, Woodwork woodwork) {
        state = "gathering building materials";
        for (int i=0; i<LOGS.length; i++) {
            if (bag.count(LOGS[i])>0 && bag.craft(Map.of(LOGS[i],1),new ItemStack(PLANKS[i],4))) {
                state = "crafted building planks";
                wander.setWorkState(state);
                return true;
            }
        }
        if (woodwork.count()==0) {
            Block tree=findTree(here,wander,woodwork);
            if (tree!=null && woodwork.mark(tree,wander)) state = "wood source queued";
            else state = "no nearby accessible logs; exploring";
        } else state = "waiting for queued woodwork";
        return false;
    }

    static int plankCount(Backpack bag) {
        int count = 0;
        for (Material plank : PLANKS) count += bag.count(plank);
        return count;
    }

    private static boolean plank(Material m) {
        for (Material p : PLANKS) if (p == m) return true;
        return false;
    }

    private static boolean floor(Material m) {
        return switch (m.name()) {
            case "GRASS_BLOCK", "DIRT", "COARSE_DIRT", "PODZOL", "SAND", "RED_SAND",
                 "STONE", "ANDESITE", "GRANITE", "DIORITE", "GRAVEL", "MOSS_BLOCK" -> true;
            default -> false;
        };
    }

    private static boolean loaded(World w, int x1, int z1, int x2, int z2) {
        for (int x = x1 >> 4; x <= x2 >> 4; x++)
            for (int z = z1 >> 4; z <= z2 >> 4; z++)
                if (!w.isChunkLoaded(x, z)) return false;
        return true;
    }

    private static Location chooseSite(Location here, WanderController wander) {
        World w = here.getWorld();
        int y = here.getBlockY();
        if (y <= w.getMinHeight() || y + 2 >= w.getMaxHeight()) return null;
        // Choose among nearby clear plots, preferring a site slightly away from the arrival point.
        for (int radius = 3; radius <= 6; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    int x = here.getBlockX() + dx, z = here.getBlockZ() + dz;
                    Location candidate = new Location(w, x + 0.5, y, z + 0.5);
                    if (!wander.contains(candidate) || !loaded(w, x - 2, z - 2, x + 3, z + 3)) continue;
                    boolean clear = true;
                    for (int a = -2; a <= 3 && clear; a++)
                        for (int b = -2; b <= 3 && clear; b++) {
                            Location cell = new Location(w, x + a + 0.5, y, z + b + 0.5);
                            if (!wander.contains(cell) || !w.getWorldBorder().isInside(cell)
                                    || !floor(w.getBlockAt(x+a,y-1,z+b).getType())) { clear = false; break; }
                            for (int h = 0; h <= 2; h++)
                                if (!w.getBlockAt(x+a,y+h,z+b).getType().isAir()) { clear = false; break; }
                        }
                    if (!clear) continue;
                    // A straight, safe approach at this stage avoids selecting an isolated plot.
                    double distance = here.distance(candidate);
                    int steps = Math.max(1, (int) Math.ceil(distance / 0.25));
                    for (int i = 1; i <= steps; i++) {
                        Location step = here.clone().add(candidate.toVector().subtract(here.toVector()).multiply((double)i / steps));
                        if (!wander.canStand(step)) { clear = false; break; }
                    }
                    if (clear) return candidate;
                }
            }
        }
        return null;
    }

    private boolean inspect(List<Block> missing) {
        World w = site.getWorld();
        int x = site.getBlockX(), y = site.getBlockY(), z = site.getBlockZ();
        if (y <= w.getMinHeight() || y + 2 >= w.getMaxHeight()) return false;
        for (int h = 0; h <= 2; h++)
            for (int a = -1; a <= 2; a++)
                for (int b = -1; b <= 2; b++) {
                    Block block = w.getBlockAt(x+a,y+h,z+b);
                    if (!floor(w.getBlockAt(x+a,y-1,z+b).getType())) return false;
                    boolean wall = a == -1 || a == 2 || b == -1 || b == 2;
                    boolean doorway = a == 0 && b == -1;
                    boolean planned = h == 2 || (wall && !doorway);
                    if (!planned) {
                        if (!block.getType().isAir()) return false;
                    } else if (block.getType().isAir()) {
                        missing.add(block);
                    } else if (!plank(block.getType())) return false;
                }
        return true;
    }

    private static Block findTree(Location here, WanderController wander, Woodwork woodwork) {
        World w = here.getWorld();
        int y = here.getBlockY();
        Block best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (int dx = -6; dx <= 6; dx++)
            for (int dz = -6; dz <= 6; dz++) {
                int x = here.getBlockX() + dx, z = here.getBlockZ() + dz;
                if (!w.isChunkLoaded(x>>4,z>>4)) continue;
                for (int h = -1; h <= 3; h++) {
                    if (y+h < w.getMinHeight() || y+h >= w.getMaxHeight()) continue;
                    Block block = w.getBlockAt(x,y+h,z);
                    boolean log = false;
                    for (Material m : LOGS) if (block.getType() == m) { log = true; break; }
                    if (!log || !wander.inWorkArea(block.getLocation()) || woodwork.isDeferred(block)) continue;
                    if (h == -1 && x == here.getBlockX() && z == here.getBlockZ()) continue;
                    double d = here.distanceSquared(block.getLocation().add(.5,.5,.5));
                    if (d >= distance) continue;
                    best = block; distance = d;
                }
            }
        return best;
    }

}
