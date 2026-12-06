package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.LinkedHashMap;
import java.util.Map;

/** Queued single-block harvesting for autonomous or manually assigned work. */
final class Woodwork {
    private static final int LIMIT = 16;
    private static final int WORK_STEPS = 25; // 50 ticks
    private final Map<Location, Material> marked = new LinkedHashMap<>();
    private Location working;
    private int progress,harvested;
    private Material activeAxe;
    private int retry;
    private final Map<Location, Long> deferred = new LinkedHashMap<>();

    private static boolean log(Material material) {
        return material.name().endsWith("_LOG") && !material.name().startsWith("STRIPPED_");
    }

    boolean isDeferred(Block block) {
        return deferred.getOrDefault(block.getLocation(), 0L) > System.currentTimeMillis();
    }

    boolean mark(Block block, WanderController wander) {
        Location key = block.getLocation();
        if (!log(block.getType()) || !wander.inWorkArea(key) || isDeferred(block) || wander.targetDeferred(key,true) ||
                (!marked.containsKey(key) && marked.size() >= LIMIT)) return false;
        marked.put(key, block.getType());
        return true;
    }

    void forget(Block block) {
        marked.remove(block.getLocation());
        if (block.getLocation().equals(working)) interrupt();
    }

    void clear() {
        marked.clear();
        deferred.clear();
        interrupt();
        retry = 0;
    }

    int count() { return marked.size(); }

    String describe() {
        return "Queued logs: " + marked.size() + "/16 | Active work: " +
                (working == null ? "none" : working.getBlockX()+","+working.getBlockY()+","+working.getBlockZ()+" ("+progress+" steps)")+" | Harvested logs: "+harvested+" | Axe: "+(activeAxe==null?"hand":activeAxe);
    }

    void interrupt() {
        working = null;
        progress = 0;activeAxe=null;
    }

    boolean tick(Mannequin body, WanderController wander, Backpack backpack) {
        deferred.values().removeIf(until -> until <= System.currentTimeMillis());
        if (retry > 0) { retry--; return false; }
        Location origin = body.getLocation();
        Location target = null;
        double best = Double.POSITIVE_INFINITY;
        var iterator = marked.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            Location key = entry.getKey();
            if (!key.getWorld().equals(origin.getWorld()) ||
                    !key.getWorld().isChunkLoaded(key.getBlockX() >> 4, key.getBlockZ() >> 4)) {
                iterator.remove(); // Do not let unavailable old targets block new local work.
                continue;
            }
            if (key.getBlock().getType() != entry.getValue() || wander.targetDeferred(key,true)) { iterator.remove(); continue; }
            double distance = origin.distanceSquared(key.clone().add(0.5, 0.5, 0.5));
            if (distance < best) { best = distance; target = key; }
        }
        if (target == null) { interrupt(); return false; }
        Location center = target.clone().add(0.5, 0.5, 0.5);
        // Do not remove the support directly under Vitia.
        if (target.getBlockY() == origin.getBlockY()-1 && target.getBlockX() == origin.getBlockX()
                && target.getBlockZ() == origin.getBlockZ()) {
            marked.remove(target); interrupt(); return false;
        }
        if (!reachable(body, center, target)) {
            interrupt();
            if (wander.approachWood(body, center)) return true;
            marked.remove(target);
            if (deferred.size() >= 64) deferred.remove(deferred.keySet().iterator().next());
            deferred.put(target, System.currentTimeMillis()+120_000);
            retry = 10;
            return false;
        }
        if (!target.equals(working)) { working = target; progress = 0; }
        Vector facing = center.toVector().subtract(body.getEyeLocation().toVector());
        if (facing.lengthSquared() > 0.0001) {
            Location look = origin.clone().setDirection(facing);
            body.setRotation(look.getYaw(), look.getPitch());
        }
        wander.setWorkState("gathering wood");
        Material axe=CraftingBrain.bestTool(backpack,"AXE");
        if(axe!=activeAxe){activeAxe=axe;progress=0;}
        int duration=axe==null?35:axe==Material.WOODEN_AXE?20:axe==Material.STONE_AXE?15:10;
        if(progress%6==0)body.swingMainHand();
        if (++progress < duration) return true;
        Block block = target.getBlock();
        // Recheck identity and reach immediately before the single-block edit.
        if (block.getType() != marked.get(target) || !reachable(body, center, target)) {
            interrupt();
            return true;
        }
        // Avoid removing a block that a living entity is standing on.
        for (var entity : body.getNearbyEntities(5, 5, 5)) {
            Location feet = entity.getLocation();
            if (entity instanceof org.bukkit.entity.LivingEntity
                    && feet.getBlockX() == block.getX()
                    && feet.getBlockZ() == block.getZ()
                    && feet.getY() >= block.getY() + 0.9
                    && feet.getY() <= block.getY() + 1.2) {
                interrupt(); retry = 30; return true;
            }
        }
        ItemStack resource=new ItemStack(block.getType(),1);
        boolean collected=axe==null?backpack.add(resource):backpack.useTool(axe,resource);
        if (!collected) {
            interrupt(); retry = 100;
            wander.setWorkState("woodwork: backpack full or unavailable");
            return true;
        }
        // Direct plugin edit of the selected resource; not a real player BlockBreakEvent.
        block.setType(Material.AIR, false);body.swingMainHand();harvested++;
        marked.remove(target);
        interrupt();
        wander.setWorkState("collected wood");
        return true;
    }

    private boolean reachable(Mannequin body, Location center, Location target) {
        Location eye = body.getEyeLocation();
        Vector delta = center.toVector().subtract(eye.toVector());
        double distance = delta.length();
        if (distance < 0.01 || distance > 2.8) return false;
        World world = eye.getWorld();
        int minX = Math.min(eye.getBlockX(), target.getBlockX()) >> 4;
        int maxX = Math.max(eye.getBlockX(), target.getBlockX()) >> 4;
        int minZ = Math.min(eye.getBlockZ(), target.getBlockZ()) >> 4;
        int maxZ = Math.max(eye.getBlockZ(), target.getBlockZ()) >> 4;
        for (int x = minX; x <= maxX; x++)
            for (int z = minZ; z <= maxZ; z++)
                if (!world.isChunkLoaded(x, z)) return false;
        RayTraceResult hit = world.rayTraceBlocks(eye, delta.normalize(), distance,
                FluidCollisionMode.NEVER, true);
        return hit != null && hit.getHitBlock() != null
                && hit.getHitBlock().getLocation().equals(target);
    }
}
