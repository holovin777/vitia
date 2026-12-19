package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Real dry-land survey, using the coastal walk planner and a bounded return radius. */
final class ShoreSurvey {
    static final int RADIUS=18, MAX_STOPS=8;
    private static final int[][] DIRECTIONS={{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};
    private final Location shore;
    private final Set<PirateLedger.Cell> tried=new HashSet<>(), arrived=new HashSet<>(), structures=new HashSet<>();
    private Location target;
    private int stops,failed,berries,players;
    private double farthest;
    private long nextObservation;
    private final Set<java.util.UUID> seenPlayers=new HashSet<>();

    ShoreSurvey(Location shore){this.shore=shore.clone();}
    static boolean withinRadius(double distanceSquared){return distanceSquared>=0&&distanceSquared<=RADIUS*RADIUS;}
    static boolean continueSurvey(int stops,int failed){return stops<MAX_STOPS&&failed<12;}
    static boolean ripeBerry(Material material,int age,int max){return material==Material.SWEET_BERRY_BUSH&&age==max&&max>0;}
    int stops(){return stops;}
    int failed(){return failed;}
    int berries(){return berries;}
    int structures(){return structures.size();}
    int players(){return players;}
    double farthest(){return farthest;}
    boolean inland(){return farthest>=6;}
    Location campCenter(Mannequin body){return body.getLocation().distanceSquared(shore)>=36?body.getLocation():null;}

    private void observe(Mannequin body,WanderController nav,Backpack bag,boolean harvest){
        long now=System.currentTimeMillis();if(now<nextObservation)return;nextObservation=now+1000;
        Location here=body.getLocation();World world=here.getWorld();
        for(var player:world.getPlayers())if(!player.isDead()&&player.getLocation().distanceSquared(here)<=144&&body.hasLineOfSight(player)&&seenPlayers.add(player.getUniqueId()))players++;
        // Recognize visible doors, beds and chests as structure hints, not ownership.
        boolean nearbyStructure=false;
        for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++)for(int dy=-1;dy<=2;dy++){
            Location p=here.clone().add(dx,dy,dz);
            if(!WarMemory.loaded(p))continue;
            Material type=p.getBlock().getType();
            if(type.name().endsWith("_DOOR")||type.name().endsWith("_BED")||type==Material.CHEST){
                nearbyStructure=true;
                if(PirateLedger.visible(body,p.getBlock().getLocation())&&structures.add(PirateLedger.Cell.of(p)))nav.rememberCoastalPoint(p,true);
            }
        }
        // Harvest only ripe berries away from structures, without breaking the bush.
        // Leave planted crops, livestock, containers and ordinary buildings alone.
        if(nearbyStructure||!harvest)return;
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-1;dy<=1;dy++){
            Location p=here.clone().add(dx,dy,dz);
            if(!WarMemory.loaded(p))continue;
            var block=p.getBlock();
            if(!(block.getBlockData() instanceof Ageable age)||!ripeBerry(block.getType(),age.getAge(),age.getMaximumAge())
                    ||!PirateLedger.visible(body,block.getLocation()))continue;
            List<ItemStack> drops=block.getDrops().stream().filter(i->i.getType()==Material.SWEET_BERRIES).toList();
            if(drops.isEmpty()||!bag.addAll(drops))continue;
            age.setAge(1);block.setBlockData(age,false);berries+=drops.stream().mapToInt(ItemStack::getAmount).sum();body.swingMainHand();return;
        }
    }

    boolean step(Mannequin body,WanderController nav,Backpack bag){return step(body,nav,bag,true);}
    boolean step(Mannequin body,WanderController nav,Backpack bag,boolean harvest){
        Location here=body.getLocation();
        farthest=Math.max(farthest,shore.distance(here));
        observe(body,nav,bag,harvest);
        if(!continueSurvey(stops,failed))return false;
        if(target!=null){
            if(here.distanceSquared(target)<=.12){
                if(arrived.add(PirateLedger.Cell.of(target))){stops++;nav.rememberCoastalPoint(target,false);}
                target=null;
                if(!continueSurvey(stops,failed))return false;
            }else if(nav.visitWalk(body,target))return true;
            else{failed++;target=null;}
        }
        List<Location> candidates=new ArrayList<>();
        for(int radius:new int[]{7,12,17})for(int[] dir:DIRECTIONS)for(int dy:new int[]{0,1,-1,2,-2,3,-3}){
            double length=Math.hypot(dir[0],dir[1]);
            Location p=shore.clone().add(Math.round(radius*dir[0]/length),dy,Math.round(radius*dir[1]/length));
            if(!withinRadius(p.distanceSquared(shore))||!WarMemory.loaded(p)||!nav.canStand(p)||tried.contains(PirateLedger.Cell.of(p)))continue;
            if(arrived.stream().anyMatch(c->c.at(here.getWorld()).distanceSquared(p)<16))continue;
            candidates.add(p);break;
        }
        // Start near the landing; then seek other directions instead of repeating one track.
        candidates.sort(Comparator.comparingDouble(p->here.distanceSquared(p)+Math.abs(p.distance(shore)-(stops==0?7:13))*4));
        for(Location p:candidates.stream().limit(3).toList()){
            tried.add(PirateLedger.Cell.of(p));
            if(here.distanceSquared(p)>.12&&nav.visitWalk(body,p)){target=p;return true;}
            failed++;
        }
        return !candidates.isEmpty()&&continueSurvey(stops,failed);
    }
}
