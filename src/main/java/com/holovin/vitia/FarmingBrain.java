package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.type.Farmland;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Small garden near the self-selected shelter. Crops persist as ordinary world blocks. */
final class FarmingBrain {
    private static final int RADIUS=7;
    private static final int TARGET_PER_CROP=8;
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private Location crop, stand, deferred;
    private Material type;
    private boolean harvest;
    private int cooldown, work, failures, deferTicks;
    private String state="waiting for settlement";
    private int berries, carrots, wheat;

    String describe() {
        return "Farm: "+state+" | Berry bushes observed: "+berries+" | Carrot plants observed: "+carrots+" | Wheat observed: "+wheat;
    }

    void reset() {
        crop=null; stand=null; deferred=null; type=null; cooldown=0; work=0;
        failures=0; deferTicks=0; berries=0; carrots=0; wheat=0; state="waiting for settlement";
    }

    void interrupt() { work=0; }

    boolean tick(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,Location home) {
        if (deferTicks>0 && --deferTicks==0) deferred=null;
        if (home==null) { state="waiting for home site"; return false; }
        Location here=body.getLocation();
        if (!home.getWorld().equals(here.getWorld())) return false;
        if (needs.food()<=6) { interrupt(); return false; }
        if (cooldown>0) { cooldown--; return false; }
        if (crop==null) {
            if (here.distanceSquared(home)>18*18) {
                if (bag.count(Material.CARROT)>0 || bag.count(Material.SWEET_BERRIES)>0 || bag.count(Material.WHEAT_SEEDS)>0) {
                    state="returning to garden";
                    if (nav.approach(body,home)) { nav.setWorkState(state); return true; }
                }
                cooldown=30; return false;
            }
            if (!choose(home,here,nav,bag)) { cooldown=40; return false; }
        }
        if (!valid(crop,type,harvest) || !nav.canStand(stand)) {
            abandon(); return false;
        }
        if (here.distanceSquared(stand)>.12) {
            work=0; state="walking to garden";
            if(nav.approach(body,stand)) { nav.setWorkState(state); failures=0; return true; }
            if(++failures>=2) abandon();
            return false;
        }
        if (!visible(body.getEyeLocation(),crop)) { abandon(); return false; }
        state=harvest?"harvesting garden":"planting garden";
        nav.setWorkState(state);
        Vector facing=crop.clone().add(.5,.4,.5).toVector().subtract(body.getEyeLocation().toVector());
        if(facing.lengthSquared()>.001) {
            Location look=here.clone().setDirection(facing);
            body.setRotation(look.getYaw(),look.getPitch());
        }
        if(++work<10) return true;
        Block block=crop.getBlock();
        Material item=type==Material.WHEAT?Material.WHEAT_SEEDS:type==Material.CARROTS?Material.CARROT:Material.SWEET_BERRIES;
        if (harvest) {
            if (block.getBlockData() instanceof Ageable age && (type==Material.WHEAT
                    ? bag.addAll(java.util.List.of(new ItemStack(Material.WHEAT,1),new ItemStack(Material.WHEAT_SEEDS,1)))
                    : bag.add(new ItemStack(item,2)))) {
                age.setAge(type==Material.SWEET_BERRY_BUSH?1:0);
                block.setBlockData(age,false);
                state="harvested "+(type==Material.WHEAT?Material.WHEAT:item).name();
            } else state="harvest storage unavailable";
        } else {
            BoundingBox box=new BoundingBox(block.getX(),block.getY()-1,block.getZ(),
                    block.getX()+1,block.getY()+1,block.getZ()+1);
            if(body.getBoundingBox().overlaps(box)) { abandon(); return false; }
            for(var entity:body.getNearbyEntities(4,4,4))
                if(entity instanceof LivingEntity && entity.getBoundingBox().overlaps(box)) {
                    abandon(); return false;
                }
            if(!bag.consumePlain(item,1)) { abandon(); return false; }
            if(type==Material.CARROTS || type==Material.WHEAT) {
                Block soil=block.getRelative(0,-1,0);
                soil.setType(Material.FARMLAND,false);
                if(soil.getBlockData() instanceof Farmland data) {
                    data.setMoisture(data.getMaximumMoisture());
                    soil.setBlockData(data,false);
                }
            }
            block.setType(type,false);
            if(block.getBlockData() instanceof Ageable age) {
                age.setAge(0);
                block.setBlockData(age,false);
            }
            state="planted "+item.name();
            if(type==Material.WHEAT) wheat++; else if(type==Material.CARROTS) carrots++; else berries++;
        }
        nav.setWorkState(state);
        crop=null; stand=null; work=0; failures=0; cooldown=30;
        return true;
    }

    private void abandon() {
        deferred=crop; deferTicks=200;
        crop=null; stand=null; work=0; failures=0; cooldown=20;
        state="looking for accessible garden plot";
    }

    private boolean choose(Location home,Location here,WanderController nav,Backpack bag) {
        World w=home.getWorld();
        int hx=home.getBlockX(),hy=home.getBlockY(),hz=home.getBlockZ();
        berries=0; carrots=0; wheat=0;
        // Count plants from the real world, including after a restart.
        for(int dx=-RADIUS;dx<=RADIUS;dx++) for(int dz=-RADIUS;dz<=RADIUS;dz++) {
            if(Math.max(Math.abs(dx),Math.abs(dz))<3) continue;
            int x=hx+dx,z=hz+dz;
            if(!w.isChunkLoaded(x>>4,z>>4)) continue;
            for(int dy=-1;dy<=1;dy++) {
                int y=hy+dy;
                if(y<=w.getMinHeight() || y+1>=w.getMaxHeight()) continue;
                Material m=w.getBlockAt(x,y,z).getType();
                if(m==Material.CARROTS) carrots++;
                else if(m==Material.SWEET_BERRY_BUSH) berries++;
                else if(m==Material.WHEAT) wheat++;
            }
        }
        boolean plantCarrots=carrots<TARGET_PER_CROP && bag.count(Material.CARROT)>0;
        boolean plantBerries=berries<TARGET_PER_CROP && bag.count(Material.SWEET_BERRIES)>0;
        boolean plantWheat=wheat<TARGET_PER_CROP && bag.count(Material.WHEAT_SEEDS)>0;
        boolean gather=bag.foodReserve()<32;
        double best=Double.POSITIVE_INFINITY;
        for(int dx=-RADIUS;dx<=RADIUS;dx++) for(int dz=-RADIUS;dz<=RADIUS;dz++) {
            if(Math.max(Math.abs(dx),Math.abs(dz))<3) continue;
            // Keep the doorway and a path leading to it unobstructed.
            if(dx==0 && dz<0) continue;
            int x=hx+dx,z=hz+dz;
            if(!w.isChunkLoaded(x>>4,z>>4)) continue;
            for(int dy=-1;dy<=1;dy++) {
                int y=hy+dy;
                if(y<=w.getMinHeight() || y+1>=w.getMaxHeight()) continue;
                Block block=w.getBlockAt(x,y,z);
                Location target=block.getLocation();
                if(target.equals(deferred)) continue;
                Material current=block.getType();
                if(((gather && (current==Material.CARROTS || current==Material.SWEET_BERRY_BUSH))
                        || (current==Material.WHEAT && bag.count(Material.WHEAT)<12))
                        && valid(target,current,true)) {
                    best=consider(target,current,true,here,nav,best);
                } else if(current.isAir()) {
                    if(plantWheat && valid(target,Material.WHEAT,false))
                        best=consider(target,Material.WHEAT,false,here,nav,best);
                    if(plantCarrots && valid(target,Material.CARROTS,false))
                        best=consider(target,Material.CARROTS,false,here,nav,best);
                    if(plantBerries && valid(target,Material.SWEET_BERRY_BUSH,false))
                        best=consider(target,Material.SWEET_BERRY_BUSH,false,here,nav,best);
                }
            }
        }
        if(crop==null) state=(berries+carrots+wheat==0)?"waiting for seeds or suitable soil":"waiting for crop growth or supplies";
        return crop!=null;
    }

    private double consider(Location target,Material material,boolean harvesting,Location here,
                            WanderController nav,double best) {
        World w=target.getWorld();
        for(int[] d:SIDES) for(int h=-1;h<=1;h++) {
            Location next=target.clone().add(d[0]+.5,h,d[1]+.5);
            double score=here.distanceSquared(next)+(harvesting?0:12);
            if(score>=best || !nav.canStand(next) || !visible(next.clone().add(0,1.62,0),target)) continue;
            best=score; crop=target; stand=next; type=material; harvest=harvesting;
        }
        return best;
    }

    private static boolean valid(Location target,Material material,boolean harvesting) {
        World w=target.getWorld();
        int x=target.getBlockX(),y=target.getBlockY(),z=target.getBlockZ();
        if(y<=w.getMinHeight() || y+1>=w.getMaxHeight() || !w.isChunkLoaded(x>>4,z>>4)
                || !w.getWorldBorder().isInside(target.clone().add(.5,.5,.5))) return false;
        Block block=target.getBlock();
        if(harvesting) return block.getType()==material && block.getBlockData() instanceof Ageable age
                && age.getAge()==age.getMaximumAge();
        if(!block.getType().isAir() || !w.getBlockAt(x,y+1,z).getType().isAir()) return false;
        Material soil=w.getBlockAt(x,y-1,z).getType();
        if(material==Material.SWEET_BERRY_BUSH)
            return soil==Material.GRASS_BLOCK || soil==Material.DIRT || soil==Material.COARSE_DIRT || soil==Material.PODZOL;
        return (soil==Material.GRASS_BLOCK || soil==Material.DIRT || soil==Material.FARMLAND)
                && waterNearby(w,x,y-1,z);
    }

    private static boolean waterNearby(World w,int x,int y,int z) {
        for(int dx=-4;dx<=4;dx++) for(int dz=-4;dz<=4;dz++) {
            int a=x+dx,b=z+dz;
            if(!w.isChunkLoaded(a>>4,b>>4)) continue;
            if(w.getBlockAt(a,y,b).getType()==Material.WATER || w.getBlockAt(a,y+1,b).getType()==Material.WATER)
                return true;
        }
        return false;
    }

    private static boolean visible(Location eye,Location point) {
        World w=eye.getWorld();
        if(!w.equals(point.getWorld())) return false;
        Vector delta=point.clone().add(.5,.4,.5).toVector().subtract(eye.toVector());
        double distance=delta.length();
        if(distance<.01 || distance>3.0) return false;
        for(int x=Math.min(eye.getBlockX(),point.getBlockX())>>4;x<=Math.max(eye.getBlockX(),point.getBlockX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),point.getBlockZ())>>4;z<=Math.max(eye.getBlockZ(),point.getBlockZ())>>4;z++)
                if(!w.isChunkLoaded(x,z)) return false;
        var hit=w.rayTraceBlocks(eye,delta.normalize(),distance,FluidCollisionMode.NEVER,true);
        return hit==null || (hit.getHitBlock()!=null && hit.getHitBlock().getLocation().equals(point));
    }
}
