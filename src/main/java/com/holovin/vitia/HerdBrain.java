package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Animals;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mannequin;
import org.bukkit.block.data.type.Gate;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Search for actual wild livestock and guide one at a time with real carried feed. */
final class HerdBrain {
    private static final EntityType[] TYPES={EntityType.COW,EntityType.SHEEP,EntityType.PIG,EntityType.CHICKEN};
    private static final int[][] DIRECTIONS={{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};
    private final Map<EntityType,Integer> census=new EnumMap<>(EntityType.class);
    private Location penCenter,searchTarget;
    private Animals animal;
    private Material lure;
    private boolean returning,atGate;
    private long retryAt,nextCensus,nextPath,nextSearch,deadline;
    private int direction,ring,delivered,failed,expeditions;
    private String state="waiting for completed pen";
    String describe(){return "Herding: "+state+" | Pen animals: "+census+" | Expeditions: "+expeditions+" | Delivered: "+delivered+" | Failed trips: "+failed;}
    Material heldFeed(){return lure;}
    private static Material feed(EntityType type){return switch(type){case PIG->Material.CARROT;case CHICKEN->Material.WHEAT_SEEDS;default->Material.WHEAT;};}
    private static boolean inside(Location p,Location center){
        return center!=null&&center.getWorld().equals(p.getWorld())&&Math.abs(p.getX()-center.getX())<1.5
                &&Math.abs(p.getZ()-center.getZ())<1.5&&Math.abs(p.getY()-center.getY())<1.1;
    }
    private static boolean wild(Animals a){
        return a.isValid()&&!a.isDead()&&a.isAdult()&&a.hasAI()&&!a.isLeashed()&&a.customName()==null
                &&a.getLoveModeTicks()==0&&!a.isInsideVehicle()&&a.getPassengers().isEmpty();
    }
    private boolean wanted(EntityType t,Backpack bag){
        Material m=feed(t);
        return census.getOrDefault(t,0)<2&&bag.count(m)>=(m==Material.CARROT?2:1);
    }
    private int count(){return census.values().stream().mapToInt(Integer::intValue).sum();}
    private void scanPen(Location center){
        census.clear();
        for(var e:center.getWorld().getNearbyEntities(center,2,2,2))
            if(e instanceof Animals a&&inside(a.getLocation(),center))
                for(EntityType t:TYPES)if(a.getType()==t)census.merge(t,1,Integer::sum);
    }
    int priority(Mannequin body,PenBrain pen,Location home,Backpack bag,SurvivalNeeds needs){
        long now=System.currentTimeMillis();
        if(home==null||!home.getWorld().equals(body.getWorld())||now<retryAt||needs.health()<12||needs.food()<14)return 0;
        if(now>=nextCensus){
            nextCensus=now+2000;
            Location c=pen.completedCenter(home);
            if(c!=null){penCenter=c;scanPen(c);}
            else if(penCenter==null||body.getLocation().distanceSquared(penCenter)<20*20){penCenter=null;census.clear();}
        }
        if(penCenter==null||!penCenter.getWorld().equals(home.getWorld()))return 0;
        if(animal!=null||returning)return 108;
        if(searchTarget!=null)return 92;
        if(count()>=8)return 0;
        for(EntityType t:TYPES)if(wanted(t,bag))return 89;
        state="need wheat, seeds or carrots for expedition";return 0;
    }
    void suspend(WanderController nav){
        if(animal!=null&&animal.isValid())animal.getPathfinder().stopPathfinding();
        nav.releasePenGate();nextPath=0;
    }
    void interrupt(WanderController nav){
        suspend(nav);animal=null;lure=null;searchTarget=null;returning=false;atGate=false;
        penCenter=null;census.clear();deadline=0;nextCensus=0;retryAt=System.currentTimeMillis()+3000;state="expedition interrupted";
    }
    private boolean fail(WanderController nav,String reason){
        suspend(nav);animal=null;lure=null;atGate=false;returning=true;searchTarget=null;failed++;state=reason;
        deadline=System.currentTimeMillis()+45000;return false;
    }
    private boolean work(WanderController nav,String s){state=s;nav.setWorkState("herding "+s);return true;}
    private Location standNear(Location target,Location here,WanderController nav){
        Location best=null;double score=Double.POSITIVE_INFINITY;
        for(int[] d:DIRECTIONS)for(int dy=-1;dy<=1;dy++){
            Location p=new Location(here.getWorld(),target.getBlockX()+d[0]+.5,target.getBlockY()+dy,target.getBlockZ()+d[1]+.5);
            if(!nav.canStand(p)||nav.targetDeferred(p,false))continue;
            double n=here.distanceSquared(p);
            if(n<score){score=n;best=p;}
        }
        return best;
    }
    private Location waypoint(Location here,Location home,WanderController nav){
        int[] d=DIRECTIONS[direction];int distance=18+ring*10;
        Location dest=home.clone().add(d[0]*distance,0,d[1]*distance);
        // Travel in reachable local segments; never force-load a distant point.
        double best=Double.POSITIVE_INFINITY;Location chosen=null;
        for(int r:new int[]{4,8})for(int[] v:DIRECTIONS)for(int h=-2;h<=2;h++){
            Location p=new Location(here.getWorld(),here.getBlockX()+v[0]*r+.5,here.getBlockY()+h,here.getBlockZ()+v[1]*r+.5);
            if(!nav.canStand(p)||nav.targetDeferred(p,false)||p.distanceSquared(home)>58*58)continue;
            double n=p.distanceSquared(dest);
            if(n+4<here.distanceSquared(dest)&&n<best){best=n;chosen=p;}
        }
        if(chosen==null||here.distanceSquared(dest)<25){direction=(direction+1)%DIRECTIONS.length;if(direction==0)ring=(ring+1)%3;}
        return chosen;
    }
    boolean tick(Mannequin body,WanderController nav,PenBrain pen,Location home,Backpack bag,SurvivalNeeds needs){
        long now=System.currentTimeMillis();Location here=body.getLocation();
        if(priority(body,pen,home,bag,needs)==0)return false;
        if(returning){
            if(here.distanceSquared(home)<9||now>deadline){returning=false;retryAt=now+6000;deadline=0;return false;}
            if(nav.approach(body,home))return work(nav,"returning from expedition");
            returning=false;retryAt=now+6000;deadline=0;return false;
        }
        if(animal==null){
            if(deadline==0){deadline=now+90000;expeditions++;nextSearch=0;}
            if(now>deadline||here.distanceSquared(home)>58*58)return fail(nav,"search finished; returning");
            if(now>=nextSearch){
                nextSearch=now+1000;
                double best=144;
                for(var e:body.getNearbyEntities(12,5,12)){
                    if(!(e instanceof Animals a)||!wild(a)||inside(a.getLocation(),penCenter)||!wanted(a.getType(),bag)
                            ||!body.hasLineOfSight(a))continue;
                    boolean type=false;for(EntityType t:TYPES)if(t==a.getType())type=true;
                    if(!type)continue;
                    double n=here.distanceSquared(a.getLocation());if(n<best){best=n;animal=a;}
                }
                if(animal!=null){lure=feed(animal.getType());searchTarget=null;deadline=now+90000;atGate=false;nextPath=0;}
            }
            if(animal==null){
                if(searchTarget==null||here.distanceSquared(searchTarget)<.2)searchTarget=waypoint(here,home,nav);
                if(searchTarget!=null&&nav.approach(body,searchTarget))return work(nav,"exploring for livestock");
                searchTarget=null;retryAt=now+1000;return false;
            }
        }
        if(!wild(animal)||!animal.getWorld().equals(here.getWorld())||bag.count(lure)==0||now>deadline
                ||animal.getLocation().distanceSquared(here)>14*14)return fail(nav,"lost animal or ran out of feed");
        Location a=animal.getLocation();
        if(inside(a,penCenter)){
            animal.getPathfinder().stopPathfinding();delivered++;scanPen(penCenter);
            nav.releasePenGate();animal=null;lure=null;atGate=false;searchTarget=null;deadline=0;retryAt=now+3000;
            return work(nav,"animal delivered to pen");
        }
        Location gate=penCenter.clone().add(0,0,-2),outside=gate.clone().add(0,0,-1);
        boolean nearGate=here.distanceSquared(outside)<.25;
        if(!atGate&&nearGate&&a.distanceSquared(here)<=16)atGate=true;
        if(atGate){
            if(!nearGate||!nav.holdPenGate(body,gate))return fail(nav,"pen gate unavailable");
            if(now>=nextPath){nextPath=now+600;animal.getPathfinder().moveTo(penCenter,1.0);}
            return work(nav,"leading "+animal.getType().name()+" through gate");
        }
        double dist=a.distanceSquared(here);
        if(dist>16&&!body.hasLineOfSight(animal)){
            Location stand=standNear(a,here,nav);
            if(stand!=null&&nav.approach(body,stand))return work(nav,"approaching "+animal.getType().name());
            return fail(nav,"animal not reachable");
        }
        if(dist>25){
            Location stand=standNear(a,here,nav);
            if(stand!=null&&nav.approach(body,stand))return work(nav,"approaching "+animal.getType().name());
            return fail(nav,"animal approach blocked");
        }
        if(now>=nextPath){nextPath=now+600;animal.getPathfinder().moveTo(here,1.15);}
        if(dist>6.25)return work(nav,"waiting for "+animal.getType().name());
        if(nav.approach(body,outside))return work(nav,"leading "+animal.getType().name()+" home");
        if(nearGate)return work(nav,"waiting at pen gate");
        return fail(nav,"home route blocked");
    }
}
