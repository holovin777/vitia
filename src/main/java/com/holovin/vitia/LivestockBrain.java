package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Animals;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Item;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.EnumMap;
import java.util.Map;

/** Local, sustainable livestock work; uses actual vanilla animals, not generated meat. */
final class LivestockBrain {
    private static final EntityType[] TYPES = {
        EntityType.PIG, EntityType.CHICKEN, EntityType.COW, EntityType.SHEEP
    };
    private static final int[][] SIDES = {{1,0},{-1,0},{0,1},{0,-1}};
    private Animals first, second;
    private UUID attacking;
    private int retry, hitCooldown, timeout;
    private boolean breeding;
    private String state="exploring";
    private int adults, young, pairsFed, eggsCollected;
    private Item egg;
    private long nextCensus;
    private final Map<EntityType,Long> homeAdults=new EnumMap<>(EntityType.class);
    private final Map<EntityType,Long> homeYoung=new EnumMap<>(EntityType.class);
    private static final int HOME_RADIUS=18, HERD_TARGET=8;

    String describe() {
        return "Livestock: "+state+" | Nearby adults: "+adults+" | Young: "+young+
                " | Home adults: "+homeAdults+" | Home young: "+homeYoung+
                " | Pairs fed: "+pairsFed+" | Eggs collected: "+eggsCollected;
    }

    void reset() {
        interrupt(); retry=0; hitCooldown=0; adults=0; young=0;
        state="exploring";homeAdults.clear();homeYoung.clear();nextCensus=0;pairsFed=0;eggsCollected=0;
    }

    void interrupt() {
        first=null; second=null; egg=null; attacking=null; timeout=0;
    }

    boolean tick(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,Location home) {
        Location here=body.getLocation();
        boolean settled=home!=null&&home.getWorld().equals(here.getWorld());
        if(settled&&System.currentTimeMillis()>=nextCensus){
            nextCensus=System.currentTimeMillis()+5000;
            if(here.distanceSquared(home)<=24*24&&home.getWorld().isChunkLoaded(home.getBlockX()>>4,home.getBlockZ()>>4)){
                List<Animals> herd=animals(home,HOME_RADIUS);
                for(EntityType t:TYPES){
                    long a=adultCount(herd,t);homeAdults.put(t,a);homeYoung.put(t,count(herd,t)-a);
                }
            }else{homeAdults.clear();homeYoung.clear();}
        }
        if(hitCooldown>0) hitCooldown--;
        if(retry>0) { retry--; return false; }
        if(egg!=null){
            if(--timeout<=0||!eligibleEgg(egg,home,here)||needs.food()<=14){abandon();return false;}
            Location target=egg.getLocation();
            if(here.distanceSquared(target)<=4&&body.hasLineOfSight(egg)){
                if(!bag.add(egg.getItemStack())){abandon();return false;}
                eggsCollected+=egg.getItemStack().getAmount();egg.remove();interrupt();
                state="collected real chicken egg";nav.setWorkState(state);retry=10;return true;
            }
            Location stand=standNear(here,target,null,nav);
            state="walking to chicken egg";
            if(stand!=null&&nav.approach(body,stand)){nav.setWorkState(state);return true;}
            abandon();return false;
        }
        if(first==null) {
            var nearby=animals(here);
            adults=(int)nearby.stream().filter(Animals::isAdult).count();
            young=nearby.size()-adults;
            boolean found=false;
            boolean shortage=SurvivalNeeds.wantsFood(bag.foodReserve());
            if(settled&&needs.food()>14&&!shortage){
                found=choosePair(nearby,home,bag);
                if(!found&&here.distanceSquared(home)<=20*20&&bag.count(Material.EGG)<8){
                    for(var e:here.getWorld().getNearbyEntities(here,8,4,8)){
                        if(e instanceof Item item&&eligibleEgg(item,home,here)){
                            egg=item;timeout=100;state="found chicken egg";nav.setWorkState(state);return true;
                        }
                    }
                }
            }
            if(!found&&shortage){
                for(Animals animal:nearby) {
                    if(!animal.isAdult()||animal.getLoveModeTicks()>0||nav.protectedHerd(animal.getLocation())||!mayHunt(animal,home))continue;
                    first=animal;breeding=false;found=true;break;
                }
            }
            if(!found&&settled&&needs.food()>14)found=choosePair(nearby,home,bag);
            if(!found) {
                state="looking for food, home breeding pairs or feed";
                retry=30; return false;
            }
            timeout=240;
        }
        if(--timeout<=0 || !valid(body,first) || (breeding && !valid(body,second))
                || (breeding && needs.food()<=14)
                || (!breeding && !SurvivalNeeds.wantsFood(bag.foodReserve()))) {
            abandon(); return false;
        }
        Location target=first.getLocation();
        if(breeding && (!ready(first) || !ready(second)||!nearHome(target,home)||!nearHome(second.getLocation(),home)
                || target.distanceSquared(second.getLocation())>25
                ||count(animals(target),first.getType())>=HERD_TARGET)) {
            abandon(); return false;
        }
        boolean near=here.distanceSquared(target)<=6.25 && body.hasLineOfSight(first)
                && (!breeding || (here.distanceSquared(second.getLocation())<=9
                && body.hasLineOfSight(second)));
        if(!near) {
            Location stand=standNear(here,target,breeding?second.getLocation():null,nav);
            state=breeding?"walking to breeding pair":"tracking animal";
            if(stand!=null && nav.approach(body,stand)) { nav.setWorkState(state); return true; }
            abandon(); return false;
        }
        Vector facing=first.getEyeLocation().toVector().subtract(body.getEyeLocation().toVector());
        if(facing.lengthSquared()>.001) {
            Location look=here.clone().setDirection(facing);
            body.setRotation(look.getYaw(),look.getPitch());
        }
        if(breeding) {
            Material feed=feed(first.getType());
            if(bag.count(feed)<feedReserve(feed)+2
                    ||(feed==Material.CARROT&&bag.foodReserve()-6<SurvivalNeeds.FOOD_RESERVE)
                    ||!bag.consumePlain(feed,2)) { abandon(); return false; }
            first.setLoveModeTicks(600);
            second.setLoveModeTicks(600);
            pairsFed++;body.swingMainHand();nextCensus=0;
            state="fed a home breeding pair of "+first.getType().name();
            nav.setWorkState(state);
            interrupt(); retry=100;
            return true;
        }
        // Recount at the prey, not just at the old search position. Leave two adults nearby.
        if(!first.isAdult() || first.getLoveModeTicks()>0 || nav.protectedHerd(first.getLocation()) || !mayHunt(first,home)) {
            abandon(); return false;
        }
        state="hunting "+first.getType().name();
        nav.setWorkState(state);
        if(hitCooldown>0) return true;
        Animals prey=first;
        attacking=prey.getUniqueId();
        try { prey.damage(3.0,body); }
        finally { attacking=null; }
        hitCooldown=12;
        if(prey.isDead() || !prey.isValid()) {
            state="hunt finished"; nav.setWorkState(state);
            interrupt(); retry=50;
        }
        return true;
    }

    // Only the synchronous death resulting from this brain's own attack is eligible.
    void collectDeath(EntityDeathEvent event,Backpack bag) {
        if(attacking==null || !attacking.equals(event.getEntity().getUniqueId())) return;
        var drops=event.getDrops().iterator();
        while(drops.hasNext()) {
            var item=drops.next();
            if(item.getAmount()>0 && bag.add(item)) drops.remove();
        }
    }

    private void abandon() {
        interrupt(); retry=25; state="searching for accessible livestock";
    }

    private static boolean ready(Animals a) {
        return a.isAdult() && a.canBreed() && a.getLoveModeTicks()==0;
    }

    private static boolean valid(Mannequin body,Animals a) {
        return a!=null && a.isValid() && !a.isDead() && a.isAdult()
                && a.getWorld().equals(body.getWorld())
                && a.getLocation().distanceSquared(body.getLocation())<=18*18;
    }

    private static Material feed(EntityType type) {
        return switch(type) {
            case PIG -> Material.CARROT;
            case CHICKEN -> Material.WHEAT_SEEDS;
            default -> Material.WHEAT;
        };
    }

    private static boolean nearHome(Location p,Location home){
        return home!=null&&home.getWorld().equals(p.getWorld())&&p.distanceSquared(home)<=HOME_RADIUS*HOME_RADIUS;
    }

    private static int feedReserve(Material feed){
        return switch(feed){case WHEAT_SEEDS->6;case CARROT->3;default->2;};
    }

    private boolean choosePair(List<Animals> nearby,Location home,Backpack bag){
        for(Animals a:nearby){
            Material feed=feed(a.getType());
            if(!nearHome(a.getLocation(),home)||!ready(a)||bag.count(feed)<feedReserve(feed)+2
                    ||(feed==Material.CARROT&&bag.foodReserve()-6<SurvivalNeeds.FOOD_RESERVE)
                    ||homeAdults.getOrDefault(a.getType(),0L)+homeYoung.getOrDefault(a.getType(),0L)>=HERD_TARGET)continue;
            for(Animals b:nearby){
                if(a.equals(b)||a.getType()!=b.getType()||!ready(b)||!nearHome(b.getLocation(),home)
                        ||a.getLocation().distanceSquared(b.getLocation())>16)continue;
                first=a;second=b;breeding=true;return true;
            }
        }
        return false;
    }

    private static boolean mayHunt(Animals a,Location home){
        Location p=a.getLocation();
        boolean managed=nearHome(p,home);
        // Keep three adults around the settlement, two in the wild. Count the actual local group.
        long adults=animals(p).stream().filter(b->b.getType()==a.getType()&&b.isAdult()
                &&(!managed||nearHome(b.getLocation(),home))).count();
        return adults>=(managed?4:3);
    }

    private static boolean eligibleEgg(Item item,Location home,Location here){
        if(!item.isValid()||item.isDead()||item.getPickupDelay()>0||item.getOwner()!=null||item.getThrower()!=null
                ||item.getItemStack().getType()!=Material.EGG||item.getItemStack().hasItemMeta()
                ||!item.getWorld().equals(here.getWorld())||!nearHome(item.getLocation(),home)
                ||item.getLocation().distanceSquared(here)>8*8)return false;
        return item.getNearbyEntities(5,3,5).stream().anyMatch(e->e.getType()==EntityType.CHICKEN);
    }

    private static List<Animals> animals(Location here){return animals(here,12);}
    private static List<Animals> animals(Location here,int radius) {
        List<Animals> result=new ArrayList<>();
        for(var e:here.getWorld().getNearbyEntities(here,radius,6,radius)) {
            if(!(e instanceof Animals a) || !a.isValid() || a.isDead()) continue;
            for(EntityType t:TYPES) if(a.getType()==t&&a.getLocation().distanceSquared(here)<=radius*radius) { result.add(a); break; }
        }
        result.sort(Comparator.comparingDouble(a->a.getLocation().distanceSquared(here)));
        return result;
    }

    private static long adultCount(List<Animals> animals,EntityType type) {
        return animals.stream().filter(a->a.getType()==type && a.isAdult()).count();
    }

    private static long count(List<Animals> animals,EntityType type) {
        return animals.stream().filter(a->a.getType()==type).count();
    }

    private static Location standNear(Location here,Location target,Location other,WanderController nav) {
        Location best=null; double score=Double.POSITIVE_INFINITY;
        for(int[] d:SIDES) for(int h=-1;h<=1;h++) {
            Location p=new Location(here.getWorld(),target.getBlockX()+d[0]+.5,
                    target.getBlockY()+h,target.getBlockZ()+d[1]+.5);
            if(!nav.canStand(p) || p.distanceSquared(target)>6.25
                    || (other!=null && p.distanceSquared(other)>9)) continue;
            double s=p.distanceSquared(here);
            if(s<score) { score=s; best=p; }
        }
        return best;
    }
}
