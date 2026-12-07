package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.FluidCollisionMode;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Fish;
import org.bukkit.event.entity.EntityDeathEvent;
import java.util.UUID;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/** Renewable foraging and simulated shore fishing. No player inventory access. */
final class ForagingBrain {
    private static final int SEARCH_RADIUS=7;
    private static final int FISH_TICKS=150; // controller runs every two ticks
    private Location source;
    private Fish fish;
    private UUID attacking,failedFish;
    private long failedFishUntil;
    private int hitDelay,fishTimeout;
    private Location stand;
    private Material kind;
    private int progress;
    private int retry;
    private int foodTarget=SurvivalNeeds.FOOD_RESERVE,fishCaught,rodCatches;
    private long nextFishScan;
    void foodTarget(int target){foodTarget=Math.max(SurvivalNeeds.FOOD_RESERVE,target);}
    private Location deferred;
    private int deferTicks;
    private String state="idle";

    String describe() { return "Food activity: "+state+" | Real fish caught: "+fishCaught+" | Simulated rod catches: "+rodCatches; }

    void reset() {
        source=null; stand=null; kind=null; progress=0; retry=0;fishCaught=0;rodCatches=0;nextFishScan=0;
        deferred=null; deferTicks=0; state="idle"; fish=null;attacking=null;failedFish=null;failedFishUntil=0;hitDelay=0;fishTimeout=0;
    }

    void interrupt() { progress=0;fish=null;fishTimeout=0; }

    boolean tick(Mannequin body, WanderController wander, Backpack bag, SurvivalNeeds needs) {
        if (deferTicks>0 && --deferTicks==0) deferred=null;
        if (bag.foodReserve()>=foodTarget) {
            source=null; stand=null; progress=0; fish=null; state="enough food";
            return false;
        }
        if (retry>0) { retry--; return false; }
        Location here=body.getLocation();
        if(fish!=null&&!bag.has(Material.FISHING_ROD)&&huntFish(body,wander,bag))return true;
        if (source==null || !valid(source,kind) || (kind==Material.WATER&&!bag.has(Material.FISHING_ROD)) || !wander.canStand(stand)) {
            source=null; stand=null; progress=0;
            if (!find(here,wander,bag.has(Material.FISHING_ROD))) {
                if(!bag.has(Material.FISHING_ROD)&&huntFish(body,wander,bag))return true;
                state=bag.has(Material.FISHING_ROD)?"searching for food":"no rod; searching for wild food or reachable fish"; retry=20; return false;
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
        if(kind==Material.MELON){
            for(var e:body.getNearbyEntities(4,4,4)){
                Location feet=e.getLocation();
                if(e instanceof org.bukkit.entity.LivingEntity && feet.getBlockX()==block.getX()&&feet.getBlockZ()==block.getZ()&&Math.abs(feet.getY()-block.getY()-1)<.25){postpone();return false;}
            }
        }
        Material result;
        int amount;
        if (kind==Material.WATER) {
            result=ThreadLocalRandom.current().nextBoolean()?Material.COD:Material.SALMON;
            amount=1;
        } else if(kind==Material.MELON){
            result=Material.MELON_SLICE;amount=3;
        } else {
            result=kind==Material.CARROTS?Material.CARROT:Material.SWEET_BERRIES;
            amount=2;
        }
        if (!(kind==Material.WATER ? bag.useTool(Material.FISHING_ROD,new ItemStack(result,amount)) : bag.add(new ItemStack(result,amount)))) {
            state="food storage unavailable"; postpone(); return false;
        }
        if(kind==Material.WATER)rodCatches++;
        if(kind==Material.MELON)block.setType(Material.AIR,true);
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

    // No rod: strike only a real edible fish that is already within reach of land.
    // No artificial fish spawning, water entry or guaranteed synthetic loot.
    private boolean huntFish(Mannequin body,WanderController nav,Backpack bag){
        if(fish!=null&&fishTimeout<=1){failedFish=fish.getUniqueId();failedFishUntil=System.currentTimeMillis()+45000;fish=null;}
        if(fish==null||!fish.isValid()||fish.isDead()||!fish.getWorld().equals(body.getWorld())||
                fish.getLocation().distanceSquared(body.getLocation())>144||--fishTimeout<=0){
            fish=null;
            long now=System.currentTimeMillis();if(now<nextFishScan)return false;nextFishScan=now+4000;
            double best=144;
            for(var e:body.getNearbyEntities(12,5,12)){
                if(!(e instanceof Fish candidate)||!candidate.isValid()||candidate.isDead())continue;
                if(candidate.getType()!=org.bukkit.entity.EntityType.COD&&candidate.getType()!=org.bukkit.entity.EntityType.SALMON)continue;
                if(candidate.getUniqueId().equals(failedFish)&&System.currentTimeMillis()<failedFishUntil)continue;
                double d=candidate.getLocation().distanceSquared(body.getLocation());
                if(d<best&&(d<=6.25&&body.hasLineOfSight(candidate)||fishStand(body.getLocation(),candidate.getLocation(),nav)!=null)){fish=candidate;best=d;}
            }
            fishTimeout=100;
        }
        if(fish==null)return false;
        Location here=body.getLocation(),p=fish.getLocation();
        if(here.distanceSquared(p)>6.25||!body.hasLineOfSight(fish)){
            Location best=fishStand(here,p,nav);
            if(best!=null&&nav.approach(body,best)){state="walking to real fish";nav.setWorkState(state);return true;}
            failedFish=fish.getUniqueId();failedFishUntil=System.currentTimeMillis()+15_000L;
            fish=null;return false;
        }
        state="hunting real fish";nav.setWorkState(state);
        if(hitDelay>0){hitDelay--;return true;}
        Fish prey=fish;
        attacking=prey.getUniqueId();
        try{prey.damage(2,body);}finally{attacking=null;}
        hitDelay=12;
        if(prey.isDead()||!prey.isValid()){fish=null;retry=5;}
        return true;
    }

    private Location fishStand(Location here,Location p,WanderController nav){
        Location best=null;double score=Double.POSITIVE_INFINITY;
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int h=0;h<=3;h++){
            Location q=new Location(here.getWorld(),p.getBlockX()+dx+.5,p.getBlockY()+h,p.getBlockZ()+dz+.5);
            if(q.distanceSquared(p)>5||!nav.canStand(q)||nav.targetDeferred(q,false))continue;
            double d=here.distanceSquared(q);
            if(d<score){score=d;best=q;}
        }
        return best;
    }
    boolean surfaceFish(Mannequin body,WanderController nav,Backpack bag){
        if(bag.has(Material.FISHING_ROD)||!SurvivalNeeds.wantsFood(bag.foodReserve()))return false;
        Fish prey=null;double best=6.25;
        for(var e:body.getNearbyEntities(3,3,3)){
            if(!(e instanceof Fish candidate)||!candidate.isValid()||candidate.isDead())continue;
            if(candidate.getType()!=org.bukkit.entity.EntityType.COD&&candidate.getType()!=org.bukkit.entity.EntityType.SALMON)continue;
            double d=body.getLocation().distanceSquared(candidate.getLocation());
            if(d<best&&body.hasLineOfSight(candidate)){best=d;prey=candidate;}
        }
        if(prey==null)return false;
        state="hunting real fish at surface";nav.setWorkState(state);
        if(hitDelay>0){hitDelay--;return true;}
        attacking=prey.getUniqueId();
        try{body.swingMainHand();prey.damage(2,body);}finally{attacking=null;}
        hitDelay=12;return true;
    }

    void collectDeath(EntityDeathEvent event,Backpack bag){
        if(attacking==null||!attacking.equals(event.getEntity().getUniqueId()))return;
        fishCaught++;
        var it=event.getDrops().iterator();
        while(it.hasNext()){var drop=it.next();if(bag.add(drop))it.remove();}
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
                if(m!=Material.SWEET_BERRY_BUSH && m!=Material.CARROTS && m!=Material.MELON && !(m==Material.WATER&&rod)) continue;
                Location candidate=block.getLocation();
                if(candidate.equals(deferred) || !valid(candidate,m)) continue;
                if(m==Material.MELON&&y<here.getBlockY())continue;
                double lower=here.distanceSquared(candidate.clone().add(.5,.5,.5))+(m==Material.WATER?16:0);
                if(lower>best+12) continue;
                for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) for(int h=-1;h<=1;h++) {
                    Location next=new Location(w,x+d[0]+.5,y+h,z+d[1]+.5);
                    if(!wander.canStand(next) || wander.targetDeferred(next,false) || !visible(next.clone().add(0,1.62,0),candidate,m)) continue;
                    if(m==Material.MELON&&next.getBlockY()>y)continue;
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
        if(type==Material.MELON)return true;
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
