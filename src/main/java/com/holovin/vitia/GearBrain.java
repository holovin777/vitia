package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;
import java.util.Map;
import java.util.EnumMap;
import java.util.UUID;

/** Acquire actual resources for tools and bedding; no synthetic mob drops. */
final class GearBrain {
    private static final Material[] LOGS={Material.OAK_LOG,Material.SPRUCE_LOG,Material.BIRCH_LOG,Material.JUNGLE_LOG,
            Material.ACACIA_LOG,Material.DARK_OAK_LOG,Material.MANGROVE_LOG,Material.CHERRY_LOG,Material.PALE_OAK_LOG};
    private static final Material[] PLANKS={Material.OAK_PLANKS,Material.SPRUCE_PLANKS,Material.BIRCH_PLANKS,Material.JUNGLE_PLANKS,
            Material.ACACIA_PLANKS,Material.DARK_OAK_PLANKS,Material.MANGROVE_PLANKS,Material.CHERRY_PLANKS,Material.PALE_OAK_PLANKS};
    private LivingEntity target;
    private UUID attacking;
    private int retry,hitDelay,timeout;
    private long nextDefenseTick;
    private LivingEntity lastAttacker, nearbyThreat;
    private long attackerUntil, threatScanAt;
    private int hitsReceived, counterattacks, attackAttempts, playerHits, playerCounters;
    private Player attemptedPlayer;
    private long attemptUntil,lastPlayerHit;
    private UUID confirmedPlayer;
    private boolean playerRetaliated;
    private String defenseState="no attack recorded";
    private String state="idle";

    String describe(){return "Gear: "+state;}
    String defenseDescription(){return "Defense: "+defenseState+" | Attack attempts: "+attackAttempts+
            " | Received hits: "+hitsReceived+" | Counterattacks: "+counterattacks+" | Player counters: "+playerCounters;}
    void recordAttempt(Player player){
        attackAttempts++;attemptedPlayer=player;attemptUntil=System.currentTimeMillis()+4_000L;
        defenseState="player attack attempt";
    }
    private Player recentAttempt(Mannequin body){
        if(attemptedPlayer!=null&&(!attemptedPlayer.isOnline()||System.currentTimeMillis()>attemptUntil
                ||!valid(body,attemptedPlayer)))attemptedPlayer=null;
        return attemptedPlayer;
    }
    void recordAttack(LivingEntity attacker){
        long now=System.currentTimeMillis();
        lastAttacker=attacker;attackerUntil=now+12_000L;hitsReceived++;
        if(attacker instanceof Player p){
            if(!p.getUniqueId().equals(confirmedPlayer)||now-lastPlayerHit>8000){
                playerHits=0;
            }
            confirmedPlayer=p.getUniqueId();lastPlayerHit=now;playerHits++;playerRetaliated=false;
        }
        defenseState="attacked by "+attacker.getType().name();
    }
    private LivingEntity recentAttacker(Mannequin body){
        if(lastAttacker!=null && (System.currentTimeMillis()>attackerUntil||!valid(body,lastAttacker)))lastAttacker=null;
        return lastAttacker;
    }
    private boolean dangerous(Mannequin body,Monster mob){
        if(!mob.isValid()||mob.isDead())return false;
        if(mob.equals(recentAttacker(body)))return true;
        // A daylight spider not targeting Vitia is not an immediate threat.
        long time=body.getWorld().getTime();
        return !(mob instanceof Spider && time<13000 && !body.equals(mob.getTarget()));
    }
    Location threat(Mannequin body){
        LivingEntity attacker=recentAttacker(body);
        if(attacker!=null&&attacker.getLocation().distanceSquared(body.getLocation())<=144)return attacker.getLocation();
        Player attempt=recentAttempt(body);
        if(attempt!=null&&attempt.getLocation().distanceSquared(body.getLocation())<=64)return attempt.getLocation();
        long now=System.currentTimeMillis();
        if(now>=threatScanAt){
            threatScanAt=now+400L;nearbyThreat=null;double best=36;
            for(var e:body.getNearbyEntities(6,4,6))if(e instanceof Monster mob&&dangerous(body,mob)){
                double d=mob.getLocation().distanceSquared(body.getLocation());
                if(d<best){best=d;nearbyThreat=mob;}
            }
        }
        if(nearbyThreat instanceof Monster m && valid(body,m)&&dangerous(body,m)&&m.getLocation().distanceSquared(body.getLocation())<36)return m.getLocation();
        return null;
    }
    void retreat(){defenseState="retreating from threat";}
    void interrupt(){target=null;attacking=null;timeout=0;}
    void reset(){interrupt();retry=0;hitDelay=0;nextDefenseTick=0;state="idle";lastAttacker=null;nearbyThreat=null;attackerUntil=0;threatScanAt=0;hitsReceived=0;counterattacks=0;attackAttempts=0;playerHits=0;playerCounters=0;attemptedPlayer=null;confirmedPlayer=null;attemptUntil=0;lastPlayerHit=0;playerRetaliated=false;defenseState="no attack recorded";}

    boolean hasBed(Backpack bag){
        for(org.bukkit.DyeColor color:org.bukkit.DyeColor.values())
            if(bag.has(Material.valueOf(color.name()+"_BED")))return true;
        return false;
    }

    boolean wants(Backpack bag,boolean settled){
        return !bag.has(Material.FISHING_ROD)||(settled&&!hasBed(bag));
    }

    // Only spiders are eligible for the deliberate resource-combat exception.
    boolean spiderThreat(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs){
        if(bag.has(Material.FISHING_ROD)||bag.count(Material.STRING)>=2||needs.health()<12||recentAttacker(body) instanceof Player||recentAttempt(body)!=null)return false;
        Spider spider=null;double best=25;
        for(var e:body.getNearbyEntities(5,4,5)){
            if(e instanceof Monster && !(e instanceof Spider) && e.isValid() && !e.isDead()
                    && e.getLocation().distanceSquared(body.getLocation())<25)return false;
            if(e instanceof Spider s && s.isValid()&&!s.isDead()){
                double d=s.getLocation().distanceSquared(body.getLocation());
                if(d<best){best=d;spider=s;}
            }
        }
        if(spider==null)return false;
        if(!spider.equals(target)){target=spider;timeout=300;}
        return fight(body,nav,bag,spider);
    }

    boolean tick(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork,boolean settled,SurvivalNeeds needs){
        if(retry>0){retry--;return false;}
        // Make basic protection early, but never block critical food seeking for it.
        if(sword(bag)==null && needs.food()>10){
            int planks=IslandBuilder.plankCount(bag);
            if(bag.count(Material.STICK)>0 && planks>=2)
                return recipe(body,nav,bag,woodwork,2,Map.of(Material.STICK,1),Material.WOODEN_SWORD,1);
            if(bag.count(Material.STICK)==0 && planks>=4)
                return recipe(body,nav,bag,woodwork,2,Map.of(),Material.STICK,4);
            if(settled && bag.has(Material.FISHING_ROD) && needs.food()>12)
                return bag.count(Material.STICK)==0
                        ?recipe(body,nav,bag,woodwork,2,Map.of(),Material.STICK,4)
                        :recipe(body,nav,bag,woodwork,2,Map.of(Material.STICK,1),Material.WOODEN_SWORD,1);
        }
        if(!bag.has(Material.FISHING_ROD)){
            // Prepare the wooden ingredients even before a spider is found, if not starving.
            if(needs.food()>10&&bag.count(Material.STICK)<3)
                if(recipe(body,nav,bag,woodwork,2,Map.of(),Material.STICK,4))return true;
            if(bag.count(Material.STRING)>=2){
                if(bag.count(Material.STICK)<3)
                    return recipe(body,nav,bag,woodwork,2,Map.of(),Material.STICK,4);
                return craft(nav,bag,Map.of(Material.STICK,3,Material.STRING,2),Material.FISHING_ROD,1);
            }
            if(target instanceof Spider s && valid(body,s))return fight(body,nav,bag,s);
            target=null;
            for(var e:body.getNearbyEntities(9,5,9))if(e instanceof Spider s&&valid(body,s)){
                target=s;timeout=300;return fight(body,nav,bag,s);
            }
            state="searching for spiders for string";retry=25;return false;
        }
        if(!settled||hasBed(bag)){interrupt();state="equipment ready";return false;}
        Material wool=null;
        int most=0;
        for(org.bukkit.DyeColor color:org.bukkit.DyeColor.values()){
            Material m=Material.valueOf(color.name()+"_WOOL");
            int n=bag.count(m);
            if(n>most){most=n;wool=m;}
        }
        if(most>=3){
            Material bed=Material.valueOf(wool.name().replace("_WOOL","_BED"));
            return recipe(body,nav,bag,woodwork,3,Map.of(wool,3),bed,1);
        }
        if(!bag.has(Material.SHEARS)&&bag.count(Material.IRON_INGOT)>=2)
            return craft(nav,bag,Map.of(Material.IRON_INGOT,2),Material.SHEARS,1);
        boolean shear=bag.has(Material.SHEARS);
        if(!(target instanceof Sheep s)||!eligible(body,s,shear,wool)){
            target=null;
            double best=144;
            for(var e:body.getNearbyEntities(12,5,12))if(e instanceof Sheep sheep&&eligible(body,sheep,shear,wool)){
                double d=body.getLocation().distanceSquared(sheep.getLocation());
                if(d<best){best=d;target=sheep;}
            }
            timeout=150;
        }
        if(!(target instanceof Sheep sheep)){state="searching for wool";retry=30;return false;}
        if(!shear)return fight(body,nav,bag,sheep);
        if(--timeout<=0){abandon();return false;}
        if(!near(body,sheep))return approach(body,nav,sheep,"walking to sheep");
        Material result=Material.valueOf(sheep.getColor().name()+"_WOOL");
        if(!sheep.isSheared()&&bag.useTool(Material.SHEARS,new ItemStack(result,1))){
            sheep.setSheared(true);
            state="sheared sheep";nav.setWorkState(state);interrupt();retry=20;return true;
        }
        abandon();return false;
    }

    private boolean eligible(Mannequin body,Sheep sheep,boolean shear,Material wool){
        return valid(body,sheep)&&sheep.isAdult()&&!sheep.isSheared()
                && (wool==null||wool.name().equals(sheep.getColor().name()+"_WOOL"))
                && (shear||adultsNear(sheep)>=3);
    }

    private long adultsNear(Sheep sheep){
        return 1+sheep.getNearbyEntities(12,6,12).stream()
                .filter(e->e instanceof Sheep s&&s.isAdult()&&s.isValid()&&!s.isDead()).count();
    }

    private boolean fight(Mannequin body,WanderController nav,Backpack bag,LivingEntity prey){
        if(!valid(body,prey)||--timeout<=0||(prey instanceof Sheep sheep&&adultsNear(sheep)<3)){
            abandon();return false;
        }
        if(!near(body,prey))return approach(body,nav,prey,"tracking "+prey.getType().name());
        var delta=prey.getEyeLocation().toVector().subtract(body.getEyeLocation().toVector());
        if(delta.lengthSquared()>.001){
            Location look=body.getLocation().setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());
        }
        state=prey instanceof Spider?"fighting spider for string":"hunting sheep for wool";
        nav.setWorkState(state);
        if(hitDelay>0){hitDelay--;return true;}
        attacking=prey.getUniqueId();
        try{prey.damage(attackDamage(bag),body);}finally{attacking=null;}
        hitDelay=12;
        if(prey.isDead()||!prey.isValid()){interrupt();retry=15;}
        return true;
    }

    static Material sword(Backpack bag){
        for(Material m:new Material[]{Material.NETHERITE_SWORD,Material.DIAMOND_SWORD,Material.IRON_SWORD,Material.STONE_SWORD,Material.WOODEN_SWORD})
            if(bag.has(m))return m;
        return null;
    }

    private static double attackDamage(Backpack bag){
        Material weapon=sword(bag);
        if(weapon==null||!bag.useTool(weapon,null))return 1.0;
        return switch(weapon){
            case NETHERITE_SWORD -> 8;
            case DIAMOND_SWORD -> 7;
            case IRON_SWORD -> 6;
            case STONE_SWORD -> 5;
            default -> 4;
        };
    }

    /** Defensive melee only. Unarmed retaliation requires a real mob attacker. */
    boolean defend(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs){
        LivingEntity attacker=recentAttacker(body);
        if(attacker instanceof Player player)return defendPlayer(body,nav,bag,needs,player);
        if(recentAttempt(body)!=null)return false;
        Material weapon=sword(bag);
        if(needs.health()<(weapon==null?15:10))return false;
        if(weapon==null && !(attacker instanceof Monster))return false;
        Monster foe=null;int nearby=0;double best=6.25;
        for(var e:body.getNearbyEntities(5,4,5)){
            if(!(e instanceof Monster m)||!dangerous(body,m))continue;
            double distance=body.getLocation().distanceSquared(m.getLocation());
            if(distance>=25)continue;
            nearby++;
            if(m instanceof Creeper)return false;
            if(weapon==null&&!m.equals(attacker))continue;
            if(distance<best&&body.hasLineOfSight(m)){best=distance;foe=m;}
        }
        if(nearby!=1||foe==null)return false;
        state=weapon==null?"defending unarmed":"defending with sword";
        defenseState=state+" against "+foe.getType().name();
        nav.setWorkState(state);
        long now=body.getWorld().getFullTime();
        if(now<nextDefenseTick && nextDefenseTick-now<=24)return true;
        var delta=foe.getEyeLocation().toVector().subtract(body.getEyeLocation().toVector());
        if(delta.lengthSquared()>.001){
            Location look=body.getLocation().setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());
        }
        nextDefenseTick=now+24;
        attacking=foe.getUniqueId();
        try{body.swingMainHand();foe.damage(attackDamage(bag),body);counterattacks++;}finally{attacking=null;}
        return true;
    }

    // Retaliate once per confirmed new hit, only against the actual repeated
    // attacker in melee range. Never chase, retaliate against a cancelled
    // attempt, bypass disabled PvP, or collect a player's death drops.
    private boolean defendPlayer(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,Player player){
        if(playerRetaliated||playerHits<2||!player.getUniqueId().equals(confirmedPlayer)
                ||System.currentTimeMillis()-lastPlayerHit>3000||!player.isOnline()
                ||!body.getWorld().getPVP()||!valid(body,player)||!nav.canStand(body.getLocation()))return false;
        if(player.getGameMode()!=org.bukkit.GameMode.SURVIVAL&&player.getGameMode()!=org.bukkit.GameMode.ADVENTURE)return false;
        Material weapon=sword(bag);
        if(needs.health()<(weapon==null?16:12)||needs.food()<6
                ||body.getLocation().distanceSquared(player.getLocation())>6.25||!body.hasLineOfSight(player))return false;
        for(var e:body.getNearbyEntities(5,4,5))
            if(e instanceof Monster m&&dangerous(body,m)&&m.getLocation().distanceSquared(body.getLocation())<25)return false;
        long now=body.getWorld().getFullTime();
        if(now<nextDefenseTick&&nextDefenseTick-now<=24)return false;
        var delta=player.getEyeLocation().toVector().subtract(body.getEyeLocation().toVector());
        if(delta.lengthSquared()>.001){
            Location look=body.getLocation().setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());
        }
        nextDefenseTick=now+24;playerRetaliated=true;
        state=weapon==null?"defending unarmed":"defending with sword";
        defenseState=state+" against repeated player attack";nav.setWorkState(state);
        body.swingMainHand();
        player.damage(attackDamage(bag),body);
        counterattacks++;playerCounters++;
        return true;
    }

    void collectDeath(EntityDeathEvent event,Backpack bag){
        if(attacking==null||!attacking.equals(event.getEntity().getUniqueId()))return;
        var it=event.getDrops().iterator();
        while(it.hasNext()){var drop=it.next();if(bag.add(drop))it.remove();}
    }

    private static boolean valid(Mannequin body,LivingEntity e){
        return e.isValid()&&!e.isDead()&&e.getWorld().equals(body.getWorld())
                &&e.getLocation().distanceSquared(body.getLocation())<=18*18;
    }
    private static boolean near(Mannequin body,LivingEntity e){
        return body.getLocation().distanceSquared(e.getLocation())<=6.25&&body.hasLineOfSight(e);
    }
    private boolean approach(Mannequin body,WanderController nav,LivingEntity e,String action){
        Location here=body.getLocation(),p=e.getLocation(),best=null;double score=Double.POSITIVE_INFINITY;
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})for(int h=-1;h<=1;h++){
            Location q=new Location(here.getWorld(),p.getBlockX()+d[0]+.5,p.getBlockY()+h,p.getBlockZ()+d[1]+.5);
            if(!nav.canStand(q)||q.distanceSquared(p)>6.25)continue;
            double dist=here.distanceSquared(q);if(dist<score){score=dist;best=q;}
        }
        state=action;
        if(best!=null&&nav.approach(body,best)){nav.setWorkState(state);return true;}
        abandon();return false;
    }
    private void abandon(){interrupt();retry=20;state="resource target inaccessible";}

    private boolean recipe(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork,int n,
                           Map<Material,Integer> extras,Material output,int amount){
        Map<Material,Integer> in=new EnumMap<>(Material.class);in.putAll(extras);
        for(Material p:PLANKS){
            int take=Math.min(n,bag.count(p));if(take>0)in.put(p,take);n-=take;if(n==0)break;
        }
        if(n==0)return craft(nav,bag,in,output,amount);
        for(int j=0;j<LOGS.length;j++)if(bag.count(LOGS[j])>0)
            return craft(nav,bag,Map.of(LOGS[j],1),PLANKS[j],4);
        if(woodwork.count()==0){
            Location here=body.getLocation();var w=here.getWorld();
            org.bukkit.block.Block best=null;double dist=Double.POSITIVE_INFINITY;
            for(int dx=-6;dx<=6;dx++)for(int dz=-6;dz<=6;dz++){
                int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
                if(!w.isChunkLoaded(x>>4,z>>4))continue;
                for(int h=0;h<=3;h++){
                    int y=here.getBlockY()+h;if(y>=w.getMaxHeight())continue;
                    var block=w.getBlockAt(x,y,z);
                    boolean log=false;for(Material m:LOGS)if(block.getType()==m){log=true;break;}
                    if(!log||woodwork.isDeferred(block))continue;
                    double d=here.distanceSquared(block.getLocation().add(.5,.5,.5));
                    if(d<dist){dist=d;best=block;}
                }
            }
            if(best!=null)woodwork.mark(best,nav);
            else nav.queueRememberedWood(here,woodwork);
        }
        if(woodwork.tick(body,nav,bag))return true;
        retry=20;state="searching for tool wood";return false;
    }
    private boolean craft(WanderController nav,Backpack bag,Map<Material,Integer> in,Material out,int n){
        boolean ok=bag.craft(in,new ItemStack(out,n));
        state=ok?"crafted "+out.name():"recipe unavailable";nav.setWorkState(state);retry=ok?8:30;
        return ok;
    }
}
