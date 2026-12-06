package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Animals;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mannequin;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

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
    private int adults, young;

    String describe() {
        return "Livestock: "+state+" | Nearby adults: "+adults+" | Young: "+young;
    }

    void reset() {
        interrupt(); retry=0; hitCooldown=0; adults=0; young=0;
        state="exploring";
    }

    void interrupt() {
        first=null; second=null; attacking=null; timeout=0;
    }

    boolean tick(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,boolean settled) {
        if(hitCooldown>0) hitCooldown--;
        if(retry>0) { retry--; return false; }
        if(first==null) {
            var nearby=animals(body.getLocation());
            adults=(int)nearby.stream().filter(Animals::isAdult).count();
            young=nearby.size()-adults;
            boolean found=false;
            if(SurvivalNeeds.wantsFood(bag.foodReserve())) {
                for(Animals animal:nearby) {
                    if(!animal.isAdult() || adultCount(nearby,animal.getType())<3) continue;
                    if(animal.getLoveModeTicks()>0) continue;
                    first=animal; breeding=false; found=true; break;
                }
            }
            if(!found && settled && needs.food()>14) {
                for(Animals a:nearby) {
                    Material feed=feed(a.getType());
                    if(!ready(a) || bag.count(feed)<((feed==Material.CARROT || feed==Material.WHEAT_SEEDS)?3:2)
                            || count(nearby,a.getType())>=6) continue;
                    for(Animals b:nearby) {
                        if(a.equals(b) || a.getType()!=b.getType() || !ready(b)
                                || a.getLocation().distanceSquared(b.getLocation())>16) continue;
                        first=a; second=b; breeding=true; found=true; break;
                    }
                    if(found) break;
                }
            }
            if(!found) {
                state="looking for food, breeding pairs or feed";
                retry=30; return false;
            }
            timeout=240;
        }
        if(--timeout<=0 || !valid(body,first) || (breeding && !valid(body,second))
                || (breeding && needs.food()<=14)
                || (!breeding && !SurvivalNeeds.wantsFood(bag.foodReserve()))) {
            abandon(); return false;
        }
        Location here=body.getLocation();
        Location target=first.getLocation();
        if(breeding && (!ready(first) || !ready(second)
                || target.distanceSquared(second.getLocation())>25)) {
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
            if(((feed==Material.CARROT || feed==Material.WHEAT_SEEDS) && bag.count(feed)<3) || !bag.consumePlain(feed,2)) { abandon(); return false; }
            first.setLoveModeTicks(600);
            second.setLoveModeTicks(600);
            state="fed a breeding pair of "+first.getType().name();
            nav.setWorkState(state);
            interrupt(); retry=100;
            return true;
        }
        // Recount at the prey, not just at the old search position. Leave two adults nearby.
        if(!first.isAdult() || first.getLoveModeTicks()>0
                || adultCount(animals(target),first.getType())<3) {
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

    private static List<Animals> animals(Location here) {
        List<Animals> result=new ArrayList<>();
        for(var e:here.getWorld().getNearbyEntities(here,12,6,12)) {
            if(!(e instanceof Animals a) || !a.isValid() || a.isDead()) continue;
            for(EntityType t:TYPES) if(a.getType()==t) { result.add(a); break; }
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
