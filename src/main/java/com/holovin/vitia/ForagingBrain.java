package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.FluidCollisionMode;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/** Renewable foraging and simulated shore fishing. No player inventory access. */
final class ForagingBrain {
    private static final int SEARCH_RADIUS=7;
    private static final int FISH_TICKS=150; // controller runs every two ticks
    private Location source;
    private Location stand;
    private Material kind;
    private int progress;
    private int retry;
    private Location deferred;
    private int deferTicks;
    private String state="idle";

    String describe() { return "Food activity: "+state; }

    void reset() {
        source=null; stand=null; kind=null; progress=0; retry=0;
        deferred=null; deferTicks=0; state="idle";
    }

    void interrupt() { progress=0; }

    boolean tick(Mannequin body, WanderController wander, Backpack bag, SurvivalNeeds needs) {
        if (deferTicks>0 && --deferTicks==0) deferred=null;
        if (needs.food()>16.0 || bag.foodReserve()>=8) {
            source=null; stand=null; progress=0; state="enough food";
            return false;
        }
        if (retry>0) { retry--; return false; }
        Location here=body.getLocation();
        if (source==null || !valid(source,kind) || (kind==Material.WATER&&!bag.has(Material.FISHING_ROD)) || !wander.canStand(stand)) {
            source=null; stand=null; progress=0;
            if (!find(here,wander,bag.has(Material.FISHING_ROD))) {
                state="searching for food"; retry=20; return false;
            }
        }
        if (here.distanceSquared(stand)>.12) {
            progress=0;
            state="walking to food";
            if (wander.approach(body,stand)) { wander.setWorkState(state); return true; }
            postpone(); return false;
        }
        if (!visible(body.getEyeLocation(),source,kind)) { postpone(); return false; }
        Vector facing=source.clone().add(.5,.5,.5).toVector().subtract(body.getEyeLocation().toVector());
        if (facing.lengthSquared()>.001) {
            Location look=here.clone().setDirection(facing);
            body.setRotation(look.getYaw(),look.getPitch());
        }
        state=kind==Material.WATER?"fishing with rod":"harvesting food";
        wander.setWorkState(state);
        if (++progress < (kind==Material.WATER?FISH_TICKS:10)) return true;
        if (!valid(source,kind)) { postpone(); return false; }
        Block block=source.getBlock();
        Material result;
        int amount;
        if (kind==Material.WATER) {
            result=ThreadLocalRandom.current().nextBoolean()?Material.COD:Material.SALMON;
            amount=1;
        } else {
            result=kind==Material.CARROTS?Material.CARROT:Material.SWEET_BERRIES;
            amount=2;
        }
        if (!(kind==Material.WATER ? bag.useTool(Material.FISHING_ROD,new ItemStack(result,amount)) : bag.add(new ItemStack(result,amount)))) {
            state="food storage unavailable"; postpone(); return false;
        }
        if (kind!=Material.WATER && block.getBlockData() instanceof Ageable age) {
            age.setAge(kind==Material.CARROTS?0:1);
            block.setBlockData(age,false);
        }
        state="collected "+result.name();
        wander.setWorkState(state);
        source=null; stand=null; progress=0;
        retry=5;
        return true;
    }

    private void postpone() {
        deferred=source; deferTicks=150;
        source=null; stand=null; progress=0; retry=15;
    }

    private boolean find(Location here,WanderController wander,boolean rod) {
        World w=here.getWorld();
        double best=Double.POSITIVE_INFINITY;
        // Prefer edible crops to slower fishing, while avoiding a recently failed target.
        for(int dx=-SEARCH_RADIUS;dx<=SEARCH_RADIUS;dx++) for(int dz=-SEARCH_RADIUS;dz<=SEARCH_RADIUS;dz++) {
            int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
            if(!w.isChunkLoaded(x>>4,z>>4)) continue;
            for(int dy=-2;dy<=2;dy++) {
                int y=here.getBlockY()+dy;
                if(y<=w.getMinHeight() || y+1>=w.getMaxHeight()) continue;
                Block block=w.getBlockAt(x,y,z);
                Material m=block.getType();
                if(m!=Material.SWEET_BERRY_BUSH && m!=Material.CARROTS && !(m==Material.WATER&&rod)) continue;
                Location candidate=block.getLocation();
                if(candidate.equals(deferred) || !valid(candidate,m)) continue;
                double lower=here.distanceSquared(candidate.clone().add(.5,.5,.5))+(m==Material.WATER?16:0);
                if(lower>best+12) continue;
                for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) for(int h=-1;h<=1;h++) {
                    Location next=new Location(w,x+d[0]+.5,y+h,z+d[1]+.5);
                    if(!wander.canStand(next) || !visible(next.clone().add(0,1.62,0),candidate,m)) continue;
                    double score=here.distanceSquared(next)+(m==Material.WATER?16:0);
                    if(score>=best) continue;
                    best=score; source=candidate; stand=next; kind=m;
                }
            }
        }
        return source!=null;
    }

    private boolean valid(Location point,Material type) {
        if(point==null || type==null) return false;
        World w=point.getWorld();
        if(!w.isChunkLoaded(point.getBlockX()>>4,point.getBlockZ()>>4)) return false;
        Block block=point.getBlock();
        if(block.getType()!=type) return false;
        if(type==Material.WATER) {
            // Surface water at least two blocks deep, with air above.
            return block.getY()>w.getMinHeight() && block.getY()+1<w.getMaxHeight()
                    && w.getBlockAt(block.getX(),block.getY()-1,block.getZ()).getType()==Material.WATER
                    && w.getBlockAt(block.getX(),block.getY()+1,block.getZ()).getType().isAir();
        }
        return block.getBlockData() instanceof Ageable age && age.getAge()==age.getMaximumAge();
    }

    private boolean visible(Location eye,Location point,Material type) {
        World w=eye.getWorld();
        if(!w.equals(point.getWorld())) return false;
        Vector delta=point.clone().add(.5,.5,.5).toVector().subtract(eye.toVector());
        double distance=delta.length();
        if(distance<.01 || distance>3.0) return false;
        for(int x=Math.min(eye.getBlockX(),point.getBlockX())>>4;x<=Math.max(eye.getBlockX(),point.getBlockX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),point.getBlockZ())>>4;z<=Math.max(eye.getBlockZ(),point.getBlockZ())>>4;z++)
                if(!w.isChunkLoaded(x,z)) return false;
        var hit=w.rayTraceBlocks(eye,delta.normalize(),distance,FluidCollisionMode.NEVER,true);
        return hit==null || (hit.getHitBlock()!=null && hit.getHitBlock().getLocation().equals(point));
    }
}
