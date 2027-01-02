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
    private UUID attacking,failedSpider;
    private long failedSpiderUntil;
    private Location webTarget,webStand;
    private int webWork;
    private long webProbe;
    private int websCollected,looseWoodCollected,bambooSticks,looseStringCollected;
    private long nextStringScan;
    private boolean seekString(Mannequin body,WanderController nav,Backpack bag){
        long now=System.currentTimeMillis();if(now<nextStringScan)return false;nextStringScan=now+3000;
        Location here=body.getLocation(),best=null;double score=Double.POSITIVE_INFINITY;
        for(var e:body.getNearbyEntities(6,3,6)){
            if(!(e instanceof org.bukkit.entity.Item item)||!item.isValid()||item.isDead()||item.getPickupDelay()>0
                    ||item.getOwner()!=null||item.getThrower()!=null||item.getItemStack().getType()!=Material.STRING||!body.hasLineOfSight(item))continue;
            Location p=item.getLocation();
            if(here.distanceSquared(p)<=4&&bag.add(item.getItemStack())){
                looseStringCollected+=item.getItemStack().getAmount();item.remove();state="collected loose string";nav.setWorkState(state);return true;
            }
            for(int[] d:new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}})for(int h=-1;h<=1;h++){
                Location q=new Location(here.getWorld(),p.getBlockX()+d[0]+.5,p.getBlockY()+h,p.getBlockZ()+d[1]+.5);
                double dist=here.distanceSquared(q);
                if(dist>=score||q.distanceSquared(p)>2.25||!nav.canStand(q)||nav.targetDeferred(q,false))continue;
                best=q;score=dist;
            }
        }
        if(best!=null&&nav.approach(body,best)){nextStringScan=now+500;state="walking to loose string";nav.setWorkState(state);return true;}
        return false;
    }
    boolean remembersEnemy(Player player){return enemies.containsKey(player.getUniqueId());}
    boolean repeatedEnemyHistory(){return enemies.values().stream().anyMatch(e->e.incidents()>=2);}
    boolean raidEnemy(UUID player){Enemy enemy=enemies.get(player);return enemy!=null&&PirateLedger.raidEligible(enemy.incidents(),enemy.truceUntil(),System.currentTimeMillis());}
    boolean rodReady(Backpack bag){return !bag.has(Material.FISHING_ROD)&&bag.count(Material.STRING)>=2&&bag.count(Material.STICK)>=3;}
    private int retry,hitDelay,timeout;
    private long nextDefenseTick;
    private UUID combatTarget, deferredCombat;
    private Location combatOrigin;
    private long combatUntil,combatDeferredUntil;
    private int combatStrikes,mobKills,mobLootItems,mobLootLeft,combatPursuits,combatAborts;
    private int mineEngagements,mineCombatApproaches;
    private long mineHoldSince;
    private long shieldReadyAt;
    // Social memory is independent of the temporary combat state and survives
    // both respawn and server restart. UUID works for Java and Floodgate users.
    private record Enemy(String name,int incidents,long lastAttack,long truceUntil){}
    private final Map<UUID,Enemy> enemies=new java.util.LinkedHashMap<>();
    private final Map<UUID,Long> playerAttemptTimes=new java.util.HashMap<>();
    private java.io.File enemyFile;
    private java.util.logging.Logger enemyLogger;
    private UUID enemyTarget,enemyDeferred;
    private Location enemyOrigin;
    private long enemyUntil,enemyRetryAt,nextEnemyScan;
    private int enemyNoDamage,enemyStrikes,enemyVictories;
    void loadEnemies(java.io.File file,java.util.logging.Logger logger){
        enemyFile=file;enemyLogger=logger;enemies.clear();
        var y=org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        var section=y.getConfigurationSection("enemies");
        if(section==null)return;
        for(String key:section.getKeys(false))try{
            UUID id=UUID.fromString(key);
            enemies.put(id,new Enemy(section.getString(key+".name",key),Math.max(1,section.getInt(key+".incidents",1)),
                    section.getLong(key+".lastAttack",0),section.getLong(key+".truceUntil",0)));
        }catch(IllegalArgumentException ex){logger.warning("Ignoring invalid enemy UUID: "+key);}
    }
    void saveEnemies(){
        if(enemyFile==null)return;
        var y=new org.bukkit.configuration.file.YamlConfiguration();
        for(var e:enemies.entrySet()){
            String key="enemies."+e.getKey();Enemy v=e.getValue();
            y.set(key+".name",v.name());y.set(key+".incidents",v.incidents());
            y.set(key+".lastAttack",v.lastAttack());y.set(key+".truceUntil",v.truceUntil());
        }
        try{y.save(enemyFile);}catch(java.io.IOException ex){if(enemyLogger!=null)enemyLogger.warning("Cannot save enemy memory: "+ex.getMessage());}
    }
    private static boolean playable(Player p){
        return p.isOnline()&&!p.isDead()&&(p.getGameMode()==org.bukkit.GameMode.SURVIVAL||p.getGameMode()==org.bukkit.GameMode.ADVENTURE);
    }
    void markEnemy(Player p){
        UUID id=p.getUniqueId();Enemy old=enemies.get(id);long now=System.currentTimeMillis();
        if(old!=null&&now-old.lastAttack()<1500&&old.truceUntil()==0)return;
        enemies.put(id,new Enemy(p.getName(),old==null?1:old.incidents()+1,now,0));
        if(id.equals(enemyDeferred)){enemyDeferred=null;enemyRetryAt=0;}
        nextEnemyScan=0;saveEnemies();
    }
    boolean forgiveEnemy(String name){
        UUID id=null;
        for(var e:enemies.entrySet())if(e.getValue().name().equalsIgnoreCase(name)||e.getKey().toString().equalsIgnoreCase(name)){id=e.getKey();break;}
        if(id==null)return false;
        enemies.remove(id);playerAttemptTimes.remove(id);
        if(id.equals(enemyTarget))clearEnemyCombat();
        if(id.equals(confirmedPlayer)){confirmedPlayer=null;playerHits=0;lastPlayerHit=0;}
        if(lastAttacker!=null&&id.equals(lastAttacker.getUniqueId()))lastAttacker=null;
        if(attemptedPlayer!=null&&id.equals(attemptedPlayer.getUniqueId()))attemptedPlayer=null;
        saveEnemies();return true;
    }
    String enemyDescription(){
        return "Remembered enemies: "+enemies.size()+" | "+enemies.values().stream().map(e->e.name()+" ("+e.incidents()+")").toList()
                +" | Enemy strikes: "+enemyStrikes+" | Enemy victories: "+enemyVictories
                +" | Active enemy: "+(enemyTarget==null?"none":enemies.containsKey(enemyTarget)?enemies.get(enemyTarget).name():enemyTarget.toString());
    }
    private void clearEnemyCombat(){enemyTarget=null;enemyOrigin=null;enemyUntil=0;enemyNoDamage=0;}
    private void deferEnemy(long delay){
        enemyDeferred=enemyTarget;enemyRetryAt=System.currentTimeMillis()+delay;clearEnemyCombat();
    }
    private void playerDefeated(Player p){
        Enemy old=enemies.get(p.getUniqueId());if(old==null)return;
        // Remain hostile in memory, but do not camp the respawn location.
        enemies.put(p.getUniqueId(),new Enemy(old.name(),old.incidents(),old.lastAttack(),System.currentTimeMillis()+120000));
        enemyVictories++;clearEnemyCombat();saveEnemies();
    }
    boolean engageEnemy(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,boolean pursuit){
        long now=System.currentTimeMillis();Location here=body.getLocation();
        pursuit=pursuit&&now>=respawnRecoveryUntil;
        if(enemies.isEmpty()||!body.getWorld().getPVP()||!DefensePolicy.canEngage(enemyTarget!=null,pursuit,needs.health(),needs.food())||sword(bag)==null||!nav.canStand(here)){
            if(enemyTarget!=null)deferEnemy(15000);return false;
        }
        if(enemyTarget!=null&&(enemyOrigin==null||!here.getWorld().equals(enemyOrigin.getWorld())
                ||here.distanceSquared(enemyOrigin)>144||now>=enemyUntil)){deferEnemy(15000);return false;}
        if(enemyTarget==null&&now<nextEnemyScan)return false;
        nextEnemyScan=now+400;
        Player foe=null;double best=Double.POSITIVE_INFINITY;
        for(var e:body.getNearbyEntities(10,4,10)){
            if(!(e instanceof Player p)||!playable(p)||!valid(body,p)||!body.hasLineOfSight(p))continue;
            Enemy memory=enemies.get(p.getUniqueId());double d=here.distanceSquared(p.getLocation());
            if(memory==null||now<memory.truceUntil()||d>100||!pursuit&&d>6.25
                    ||p.getUniqueId().equals(enemyDeferred)&&now<enemyRetryAt)continue;
            if(enemyTarget!=null&&!enemyTarget.equals(p.getUniqueId()))continue;
            if(d<best){best=d;foe=p;}
        }
        if(foe==null){if(enemyTarget!=null)deferEnemy(4000);return false;}
        if(enemyTarget==null){
            enemyTarget=foe.getUniqueId();enemyOrigin=here.clone();enemyUntil=now+30000;enemyNoDamage=0;
        }
        if(!near(body,foe)){
            if(!pursuit){deferEnemy(4000);return false;}
            Location p=foe.getLocation(),stand=null;int length=Integer.MAX_VALUE;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})for(int h=-1;h<=1;h++){
                Location q=new Location(here.getWorld(),p.getBlockX()+d[0]+.5,p.getBlockY()+h,p.getBlockZ()+d[1]+.5);
                if(q.distanceSquared(p)>6.25||q.distanceSquared(enemyOrigin)>144||q.distanceSquared(here)<.12||!nav.canStand(q))continue;
                int distance=nav.timberDistance(here,q);
                if(distance<length){length=distance;stand=q;}
            }
            if(stand!=null&&length<=12&&nav.approachSupply(body,stand)){
                state="fighting hostile: pursuing remembered player";defenseState="pursuing remembered enemy "+foe.getName();
                nav.setWorkState(state);combatPursuits++;return true;
            }
            deferEnemy(6000);return false;
        }
        var delta=foe.getEyeLocation().toVector().subtract(body.getEyeLocation().toVector());
        if(delta.lengthSquared()>.001){Location look=here.setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());}
        state="defending with sword";defenseState="attacking remembered enemy "+foe.getName();nav.setWorkState(state);
        long tick=body.getWorld().getFullTime();
        if(tick<nextDefenseTick&&nextDefenseTick-tick<=24)return true;
        nextDefenseTick=tick+16;double before=foe.getHealth()+foe.getAbsorptionAmount();
        body.swingMainHand();foe.damage(attackDamage(bag),body);enemyStrikes++;playerCounters++;combatStrikes++;
        // Normal server damage rules and other plugins remain authoritative.
        // Do not set player health directly or collect player death drops.
        if(foe.isDead()||foe.getHealth()<=0){playerDefeated(foe);return true;}
        if(foe.getHealth()+foe.getAbsorptionAmount()>=before-.001){
            if(++enemyNoDamage>=3){defenseState="player damage blocked or ineffective; deferring";deferEnemy(15000);}
        }else enemyNoDamage=0;
        return true;
    }
    private long respawnRecoveryUntil;
    void recoverAfterPlayerDeath(){respawnRecoveryUntil=System.currentTimeMillis()+20000;}
    private int shieldBlocks,reactiveShieldBlocks;
    int reactiveShieldBlocks(){return reactiveShieldBlocks;}
    int shieldBlocks(){return shieldBlocks;}
    // Mannequin defense approximation: frontal hits or a recent confirmed attacker,
    // actual carried shield durability, bounded cooldown, no PvP changes.
    boolean guardHit(Mannequin body,Backpack bag,LivingEntity attacker){
        if(!bag.has(Material.SHIELD)||!valid(body,attacker))return false;
        if(attacker instanceof Player p){if(!playable(p))return false;}
        else if(!(attacker instanceof Monster m)||m instanceof Creeper||!combatEligible(body,m))return false;
        long now=System.currentTimeMillis();if(now<shieldReadyAt||body.getLocation().distanceSquared(attacker.getLocation())>9||!body.hasLineOfSight(attacker))return false;
        var direction=body.getLocation().getDirection();direction.setY(0);
        var incoming=attacker.getLocation().toVector().subtract(body.getLocation().toVector());incoming.setY(0);
        if(direction.lengthSquared()<.001||incoming.lengthSquared()<.001)return false;
        double facing=direction.normalize().dot(incoming.normalize());
        boolean confirmed=attacker.equals(recentAttacker(body));
        if(!DefensePolicy.canGuard(facing,confirmed))return false;
        if(!bag.useTool(Material.SHIELD,null))return false;
        if(facing<.4){
            Location look=body.getLocation().setDirection(attacker.getEyeLocation().toVector().subtract(body.getEyeLocation().toVector()));
            body.setRotation(look.getYaw(),look.getPitch());
            reactiveShieldBlocks++;
        }
        shieldReadyAt=now+750;shieldBlocks++;return true;
    }
    boolean guardProjectile(Mannequin body,Backpack bag,LivingEntity attacker,org.bukkit.util.Vector velocity){
        if(!bag.has(Material.SHIELD)||attacker==null||!attacker.getWorld().equals(body.getWorld()))return false;
        if(attacker instanceof Player p&&(!playable(p)||!body.getWorld().getPVP()))return false;
        long now=System.currentTimeMillis();
        if(now<shieldReadyAt)return false;
        var facing=body.getLocation().getDirection();facing.setY(0);
        var incoming=velocity.clone().multiply(-1);incoming.setY(0);
        if(facing.lengthSquared()<.001||incoming.lengthSquared()<.001)return false;
        double dot=facing.normalize().dot(incoming.normalize());
        if(!DefensePolicy.canGuard(dot,attacker.equals(recentAttacker(body))))return false;
        if(!bag.useTool(Material.SHIELD,null))return false;
        shieldReadyAt=now+750;shieldBlocks++;
        if(dot<.4){reactiveShieldBlocks++;var look=body.getLocation().setDirection(incoming);body.setRotation(look.getYaw(),look.getPitch());}
        return true;
    }
    private String mineCombatDecision="not evaluated";
    private final Map<org.bukkit.entity.EntityType,Integer> killsByType=new EnumMap<>(org.bukkit.entity.EntityType.class);
    private LivingEntity lastAttacker, nearbyThreat;
    private long attackerUntil, threatScanAt;
    private int hitsReceived, counterattacks, attackAttempts, playerHits, playerCounters, mobTargets;
    private Player attemptedPlayer;
    private long attemptUntil,lastPlayerHit;
    private UUID confirmedPlayer;
    private boolean playerRetaliated;
    private String defenseState="no attack recorded";
    private String state="idle";

    String describe(){return "Gear: "+state+" | Cobwebs harvested: "+websCollected+" | Loose bamboo/sticks picked up: "+looseWoodCollected+" | Bamboo sticks crafted: "+bambooSticks+" | Loose string: "+looseStringCollected;}
    String defenseDescription(){return "Defense: "+defenseState+" | Attack attempts: "+attackAttempts+
            " | Received hits: "+hitsReceived+" | Counterattacks: "+counterattacks+" | Player counters: "+playerCounters+" | Mob target assignments: "+mobTargets+" | Combat strikes: "+combatStrikes+" | Hostile kills: "+mobKills+" | Loot items: "+mobLootItems+" | Loot left on ground: "+mobLootLeft+" | Pursuit steps: "+combatPursuits+" | Combat aborts: "+combatAborts+" | Kills by type: "+killsByType+" | Mine engagements: "+mineEngagements+" | Mine combat approaches: "+mineCombatApproaches+" | Shield blocks: "+shieldBlocks+" | Reactive shield blocks: "+reactiveShieldBlocks+" | Mine combat decision: "+mineCombatDecision+" | "+enemyDescription();}
    void recordAttempt(Player player){
        attackAttempts++;attemptedPlayer=player;attemptUntil=System.currentTimeMillis()+4_000L;
        defenseState="player attack attempt";
        if(playable(player)){
            long now=System.currentTimeMillis();playerAttemptTimes.entrySet().removeIf(e->now-e.getValue()>8000);
            playerAttemptTimes.put(player.getUniqueId(),now);
            // Attempts inform avoidance, but only confirmed damage creates a persistent enemy.
        }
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
            if(playable(p))markEnemy(p);
            if(!p.getUniqueId().equals(confirmedPlayer)||now-lastPlayerHit>8000){
                playerHits=0;
            }
            confirmedPlayer=p.getUniqueId();lastPlayerHit=now;playerHits++;playerRetaliated=false;
            if(playerHits==1)attackerUntil=now+3000L;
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
    void inviteHostileTargets(Mannequin body){
        if(body.getWorld().getDifficulty()==org.bukkit.Difficulty.PEACEFUL)return;
        for(var e:body.getNearbyEntities(12,6,12)){
            if(!(e instanceof Monster m)||!m.isValid()||m.isDead()||!m.hasAI()||m.getTarget()!=null)continue;
            boolean hostile=switch(m.getType().name()){
                case "ZOMBIE","HUSK","DROWNED","ZOMBIE_VILLAGER","SKELETON","STRAY","BOGGED","WITHER_SKELETON",
                     "CREEPER","PILLAGER","VINDICATOR","RAVAGER","WITCH"->true;
                case "SPIDER","CAVE_SPIDER"->body.getWorld().getTime()>=13000&&body.getWorld().getTime()<23000;
                default->false;
            };
            if(!hostile||m.getLocation().distanceSquared(body.getLocation())>144||!m.hasLineOfSight(body))continue;
            m.setTarget(body);
            if(body.equals(m.getTarget()))mobTargets++;
        }
    }
    // Detect a visible/actively pursuing creeper before it reaches fuse distance.
    private long creeperScanAt;
    private Creeper nearbyCreeper;
    Location creeperThreat(Mannequin body,boolean sheltered){
        long now=System.currentTimeMillis();
        if(now<creeperScanAt){
            Creeper c=nearbyCreeper;
            return c!=null&&valid(body,c)&&c.getLocation().distanceSquared(body.getLocation())<100&&(body.hasLineOfSight(c)||!sheltered&&body.equals(c.getTarget()))?c.getLocation():null;
        }
        creeperScanAt=now+200;nearbyCreeper=null;
        Location result=null;double best=100;
        for(var e:body.getNearbyEntities(10,6,10)){
            if(!(e instanceof Creeper c)||!c.isValid()||c.isDead())continue;
            double d=body.getLocation().distanceSquared(c.getLocation());
            boolean visible=body.hasLineOfSight(c);
            if(d<best&&(visible||!sheltered&&body.equals(c.getTarget()))){best=d;result=c.getLocation();nearbyCreeper=c;}
        }
        return result;
    }
    Location threat(Mannequin body,boolean sheltered){
        LivingEntity attacker=recentAttacker(body);
        if(attacker!=null&&attacker.getLocation().distanceSquared(body.getLocation())<=144&&(!sheltered||body.hasLineOfSight(attacker)))return attacker.getLocation();
        // Unconfirmed hits remain diagnostic only.
        long now=System.currentTimeMillis();
        if(now>=threatScanAt){
            threatScanAt=now+400L;nearbyThreat=null;double best=64;
            for(var e:body.getNearbyEntities(8,4,8))if(e instanceof Monster mob&&dangerous(body,mob)){
                double d=mob.getLocation().distanceSquared(body.getLocation());
                if(d<best&&(body.hasLineOfSight(mob)||!sheltered&&body.equals(mob.getTarget()))){best=d;nearbyThreat=mob;}
            }
        }
        if(nearbyThreat instanceof Monster m && valid(body,m)&&dangerous(body,m)&&m.getLocation().distanceSquared(body.getLocation())<64&&(body.hasLineOfSight(m)||!sheltered&&body.equals(m.getTarget())))return m.getLocation();
        return null;
    }
    void retreat(){defenseState="retreating from threat";if(combatTarget!=null)deferCombat();}
    private void clearCombat(){combatTarget=null;combatOrigin=null;combatUntil=0;mineHoldSince=0;}
    private void deferCombat(){
        if(combatTarget!=null){deferredCombat=combatTarget;combatDeferredUntil=System.currentTimeMillis()+15000;combatAborts++;}
        clearCombat();
    }
    void endCombat(){clearCombat();}
    void interrupt(){target=null;attacking=null;timeout=0;webTarget=null;webStand=null;webWork=0;}
    void reset(){clearEnemyCombat();enemyDeferred=null;enemyRetryAt=0;nextEnemyScan=0;respawnRecoveryUntil=0;playerAttemptTimes.clear();shieldReadyAt=0;shieldBlocks=0;reactiveShieldBlocks=0;interrupt();clearCombat();deferredCombat=null;combatDeferredUntil=0;combatStrikes=0;mobKills=0;mobLootItems=0;mobLootLeft=0;combatPursuits=0;combatAborts=0;mineEngagements=0;mineCombatApproaches=0;mineCombatDecision="not evaluated";killsByType.clear();failedSpider=null;failedSpiderUntil=0;webProbe=0;websCollected=0;looseWoodCollected=0;bambooSticks=0;retry=0;hitDelay=0;nextDefenseTick=0;state="idle";lastAttacker=null;nearbyThreat=null;attackerUntil=0;threatScanAt=0;hitsReceived=0;counterattacks=0;mobTargets=0;attackAttempts=0;playerHits=0;playerCounters=0;attemptedPlayer=null;confirmedPlayer=null;attemptUntil=0;lastPlayerHit=0;playerRetaliated=false;defenseState="no attack recorded";}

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
            if(e instanceof Spider s && s.isValid()&&!s.isDead()&&!spiderDeferred(s)){
                double d=s.getLocation().distanceSquared(body.getLocation());
                if(d<best){best=d;spider=s;}
            }
        }
        if(spider==null)return false;
        if(!spider.equals(target)){target=spider;timeout=300;}
        return fight(body,nav,bag,spider);
    }

    boolean tick(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork,boolean settled,SurvivalNeeds needs){
        if(!bag.has(Material.FISHING_ROD)){
            if(nav.storedSupply(Material.FISHING_ROD)>0&&nav.fetchSupply(body,bag,Material.FISHING_ROD,1))return true;
            if(rodReady(bag))return craft(body,nav,bag,Map.of(Material.STICK,3,Material.STRING,2),Material.FISHING_ROD,1);
            if(bag.count(Material.STRING)<2&&nav.storedSupply(Material.STRING)>0&&nav.fetchSupply(body,bag,Material.STRING,2))return true;
            if(bag.count(Material.STICK)<3&&nav.storedSupply(Material.STICK)>0&&nav.fetchSupply(body,bag,Material.STICK,3))return true;
        }
        if(!bag.has(Material.FISHING_ROD)&&bag.count(Material.STRING)<2&&seekString(body,nav,bag))return true;
        if(retry>0){retry--;return false;}
        if(!bag.has(Material.FISHING_ROD)&&bag.count(Material.STICK)<3&&bag.count(Material.BAMBOO)<6&&needs.food()>6){
            if(seekLooseWood(body,nav,bag))return true;
        }
        // Make basic protection early, but never block critical food seeking for it.
        if(sword(bag)==null && needs.food()>10 && (bag.has(Material.FISHING_ROD)||bag.count(Material.STRING)<2)){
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
                return craft(body,nav,bag,Map.of(Material.STICK,3,Material.STRING,2),Material.FISHING_ROD,1);
            }
            if(needs.health()<12){state="too injured to seek string";retry=25;return false;}
            if(target instanceof Spider s && valid(body,s)&&!spiderDeferred(s))return fight(body,nav,bag,s);
            target=null;
            // Seek real cobwebs when a sword is available. If absent or
            // inaccessible, fall back to the nearest non-deferred spider.
            if(gatherWeb(body,nav,bag))return true;
            double distance=81;
            for(var e:body.getNearbyEntities(9,5,9))if(e instanceof Spider s&&valid(body,s)&&!spiderDeferred(s)){
                double d=body.getLocation().distanceSquared(s.getLocation());
                if(d<distance){distance=d;target=s;}
            }
            if(target instanceof Spider s){timeout=300;return fight(body,nav,bag,s);}
            state="searching for spiders or cobwebs for string";retry=25;return false;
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
            return craft(body,nav,bag,Map.of(Material.IRON_INGOT,2),Material.SHEARS,1);
        boolean shear=bag.has(Material.SHEARS);
        if(!(target instanceof Sheep s)||!eligible(body,nav,s,shear,wool)){
            target=null;
            double best=144;
            for(var e:body.getNearbyEntities(12,5,12))if(e instanceof Sheep sheep&&eligible(body,nav,sheep,shear,wool)){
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

    // Only naturally dropped bamboo and sticks, not player-thrown or
    // owner-reserved items. A successful backpack commit precedes removal.
    private static boolean looseWood(org.bukkit.entity.Item item){
        if(!item.isValid()||item.isDead()||item.getPickupDelay()>0||
                item.getOwner()!=null||item.getThrower()!=null)return false;
        Material m=item.getItemStack().getType();
        return m==Material.BAMBOO||m==Material.STICK;
    }
    boolean collectLooseWood(Mannequin body,Backpack bag,Location site){
        if(site==null||!site.getWorld().equals(body.getWorld())||
                site.distanceSquared(body.getLocation())>24*24)return false;
        if(bag.count(Material.BAMBOO)>=32&&bag.count(Material.STICK)>=16)return false;
        for(var e:body.getNearbyEntities(2,2,2)){
            if(!(e instanceof org.bukkit.entity.Item item)||!looseWood(item)||
                    body.getLocation().distanceSquared(item.getLocation())>4||!body.hasLineOfSight(item))continue;
            Material m=item.getItemStack().getType();
            if(bag.count(m)>=(m==Material.BAMBOO?32:16))continue;
            if(bag.add(item.getItemStack())){
                looseWoodCollected+=item.getItemStack().getAmount();item.remove();return true;
            }
        }
        return false;
    }
    private boolean seekLooseWood(Mannequin body,WanderController nav,Backpack bag){
        Location here=body.getLocation(),best=null;double score=Double.POSITIVE_INFINITY;
        for(var e:body.getNearbyEntities(6,3,6)){
            if(!(e instanceof org.bukkit.entity.Item item)||!looseWood(item)||!body.hasLineOfSight(item))continue;
            Location p=item.getLocation();
            if(here.distanceSquared(p)<=4)continue; // periodic nearby pickup handles it
            for(int[] d:new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}})for(int h=-1;h<=1;h++){
                Location q=new Location(here.getWorld(),p.getBlockX()+d[0]+.5,p.getBlockY()+h,p.getBlockZ()+d[1]+.5);
                double dist=here.distanceSquared(q);
                if(dist>=score||q.distanceSquared(p)>2.25||!nav.canStand(q)||nav.targetDeferred(q,false))continue;
                best=q;score=dist;
            }
        }
        if(best!=null&&nav.approach(body,best)){state="collecting fallen bamboo or sticks";nav.setWorkState(state);return true;}
        return false;
    }

    private boolean spiderDeferred(Spider spider){
        return spider.getUniqueId().equals(failedSpider)&&System.currentTimeMillis()<failedSpiderUntil;
    }
    private boolean webVisible(Location eye,Location point){
        var w=eye.getWorld();
        if(!w.equals(point.getWorld()))return false;
        var delta=point.clone().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        for(int x=Math.min(eye.getBlockX(),point.getBlockX())>>4;x<=Math.max(eye.getBlockX(),point.getBlockX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),point.getBlockZ())>>4;z<=Math.max(eye.getBlockZ(),point.getBlockZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),org.bukkit.FluidCollisionMode.NEVER,true);
        return hit==null||hit.getHitBlock()!=null&&hit.getHitBlock().getLocation().equals(point);
    }
    private boolean gatherWeb(Mannequin body,WanderController nav,Backpack bag){
        Material weapon=sword(bag);
        if(weapon==null)return false;
        Location here=body.getLocation();var w=here.getWorld();
        long now=System.currentTimeMillis();
        if(webTarget!=null&&(!w.equals(webTarget.getWorld())||
                !w.isChunkLoaded(webTarget.getBlockX()>>4,webTarget.getBlockZ()>>4)||
                webTarget.getBlock().getType()!=Material.COBWEB||!nav.canStand(webStand))){
            webTarget=null;webStand=null;webWork=0;
        }
        if(webTarget==null){
            if(now<webProbe)return false;
            webProbe=now+5000;double best=Double.POSITIVE_INFINITY;
            for(int dx=-6;dx<=6;dx++)for(int dz=-6;dz<=6;dz++){
                int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
                if(!w.isChunkLoaded(x>>4,z>>4))continue;
                for(int dy=-2;dy<=2;dy++){
                    int y=here.getBlockY()+dy;
                    if(y<=w.getMinHeight()||y+1>=w.getMaxHeight())continue;
                    var block=w.getBlockAt(x,y,z);
                    if(block.getType()!=Material.COBWEB)continue;
                    for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})for(int h=-1;h<=1;h++){
                        Location stand=new Location(w,x+d[0]+.5,y+h,z+d[1]+.5);
                        double score=here.distanceSquared(stand);
                        if(score>=best||!nav.canStand(stand)||nav.targetDeferred(stand,false)||
                                !webVisible(stand.clone().add(0,1.62,0),block.getLocation()))continue;
                        best=score;webTarget=block.getLocation();webStand=stand;
                    }
                }
            }
        }
        if(webTarget==null)return false;
        if(here.distanceSquared(webStand)>.12){
            webWork=0;state="walking to cobweb for string";
            if(nav.approach(body,webStand)){nav.setWorkState(state);return true;}
            webTarget=null;webStand=null;webProbe=now+15_000;return false;
        }
        if(!webVisible(body.getEyeLocation(),webTarget)){
            webTarget=null;webStand=null;webWork=0;webProbe=now+15_000;return false;
        }
        var block=webTarget.getBlock();
        // Do not remove a web currently occupied by a living entity.
        var box=new org.bukkit.util.BoundingBox(block.getX(),block.getY(),block.getZ(),
                block.getX()+1,block.getY()+1,block.getZ()+1);
        for(var e:body.getNearbyEntities(4,4,4))
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){
                webTarget=null;webStand=null;webWork=0;webProbe=now+15_000;return false;
            }
        state="cutting cobweb for string";nav.setWorkState(state);
        if(++webWork<10)return true;
        // Use the real server loot result for an ordinary sword. No fabricated string.
        ItemStack string=null;
        for(ItemStack drop:block.getDrops(new ItemStack(weapon)))
            if(drop.getType()==Material.STRING&&drop.getAmount()>0){string=drop.clone();break;}
        if(string!=null&&bag.useTool(weapon,string)){
            block.setType(Material.AIR,true);body.swingMainHand();websCollected++;
            state="collected cobweb string";nav.setWorkState(state);
            webTarget=null;webStand=null;webWork=0;return true;
        }
        webTarget=null;webStand=null;webWork=0;webProbe=now+30_000;return false;
    }

    private boolean eligible(Mannequin body,WanderController nav,Sheep sheep,boolean shear,Material wool){
        return valid(body,sheep)&&sheep.isAdult()&&!sheep.isSheared()
                && (wool==null||wool.name().equals(sheep.getColor().name()+"_WOOL"))
                && (shear||(!nav.protectedHerd(sheep.getLocation())&&sheep.getLoveModeTicks()==0&&adultsNear(sheep)>=4));
    }

    private long adultsNear(Sheep sheep){
        return 1+sheep.getNearbyEntities(12,6,12).stream()
                .filter(e->e instanceof Sheep s&&s.isAdult()&&s.isValid()&&!s.isDead()).count();
    }

    private boolean fight(Mannequin body,WanderController nav,Backpack bag,LivingEntity prey){
        if(!valid(body,prey)||--timeout<=0||(prey instanceof Sheep sheep&&(nav.protectedHerd(sheep.getLocation())||adultsNear(sheep)<4||sheep.getLoveModeTicks()>0))){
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

    // Fight ordinary hostile mobs using real melee damage. Neutral mobs,
    // bosses, exploding mobs and players are never proactive hunt targets.
    private boolean combatEligible(Mannequin body,Monster m){
        if(!valid(body,m)||!dangerous(body,m)||m instanceof Creeper)return false;
        return switch(m.getType().name()){
            case "ZOMBIE","HUSK","DROWNED","ZOMBIE_VILLAGER","SKELETON","STRAY","BOGGED",
                 "SPIDER","CAVE_SPIDER","PILLAGER","SILVERFISH","ENDERMITE","PHANTOM" -> true;
            default -> false;
        };
    }
    boolean engageMineHostiles(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,MineBrain mine,Location home){
        return engageHostiles(body,nav,bag,needs,true,mine,home);
    }
    private boolean mineFightDenied(String why){
        mineCombatDecision="retreat: "+why;
        if(combatTarget!=null)deferCombat();
        return false;
    }
    private static boolean mineMelee(Monster m){
        return switch(m.getType().name()){
            case "ZOMBIE","HUSK","DROWNED","ZOMBIE_VILLAGER","SPIDER","SILVERFISH","ENDERMITE" -> true;
            default -> false;
        };
    }
    private static boolean mineRanged(Monster m){
        return switch(m.getType().name()){
            case "SKELETON","STRAY","BOGGED","PILLAGER" -> true;
            default -> false;
        };
    }
    boolean engageHostiles(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,boolean pursuit){
        return engageHostiles(body,nav,bag,needs,pursuit,null,null);
    }
    private boolean engageHostiles(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,boolean pursuit,MineBrain mine,Location home){
        boolean underground=mine!=null;
        if(recentAttacker(body) instanceof Player||recentAttempt(body)!=null){clearCombat();return false;}
        Material weapon=sword(bag);
        Location here=body.getLocation();
        long now=System.currentTimeMillis();
        boolean strong=weapon==Material.IRON_SWORD||weapon==Material.DIAMOND_SWORD||weapon==Material.NETHERITE_SWORD;
        if(underground){
            if(!strong||needs.health()<(combatTarget==null?16:12)||needs.food()<(combatTarget==null?13:10))
                return mineFightDenied("insufficient sword tier, health or hunger");
            ItemStack held=bag.tool(weapon);int left=weapon.getMaxDurability();
            if(held!=null&&held.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable damage)left-=damage.getDamage();
            if(held==null||left<12)return mineFightDenied("sword durability reserve");
            if(!nav.canStand(here))return mineFightDenied("no stable fighting position");
        }
        if(weapon==null||needs.health()<(combatTarget==null?14:10)||needs.food()<(combatTarget==null?10:7)
                ||!nav.canStand(here)){
            if(combatTarget!=null)deferCombat();return false;
        }
        if(combatTarget!=null&&(now>=combatUntil||combatOrigin==null||!here.getWorld().equals(combatOrigin.getWorld())
                ||here.distanceSquared(combatOrigin)>(underground?25:100))){if(underground)return mineFightDenied("combat time or distance limit");deferCombat();return false;}
        Monster foe=null;double best=Double.POSITIVE_INFINITY;int visible=0;
        for(var e:body.getNearbyEntities(8,4,8)){
            if(!(e instanceof Monster m)||!valid(body,m)||!dangerous(body,m)||!body.hasLineOfSight(m))continue;
            double d=here.distanceSquared(m.getLocation());
            if(d>64)continue;
            visible++;
            if(m instanceof Creeper){if(underground)return mineFightDenied("creeper nearby");if(combatTarget!=null)deferCombat();return false;}
            if(underground&&!mineMelee(m)&&!mineRanged(m))return mineFightDenied("high-risk mob "+m.getType().name());
            if(!combatEligible(body,m)||!pursuit&&d>6.25||m.getUniqueId().equals(deferredCombat)&&now<combatDeferredUntil)continue;
            double score=d-(m.getUniqueId().equals(combatTarget)?12:0)-(m.equals(recentAttacker(body))?5:0);
            if(score<best){best=score;foe=m;}
        }
        if(underground){
            if(foe==null)return mineFightDenied("no visible eligible target");
            int armor=0;
            for(Material m:new Material[]{Material.IRON_HELMET,Material.IRON_CHESTPLATE,Material.IRON_LEGGINGS,Material.IRON_BOOTS})if(bag.has(m))armor++;
            if(visible>1&&(!(weapon==Material.DIAMOND_SWORD||weapon==Material.NETHERITE_SWORD)||needs.health()<19||armor<2||mineRanged(foe)))
                return mineFightDenied("multiple hostiles");
            if(mineRanged(foe)&&(visible!=1||needs.health()<16||armor<1))return mineFightDenied("ranged threat without safe advantage");
        }
        if(foe==null||visible>(strong&&needs.health()>=18?2:1)){
            if(combatTarget!=null)deferCombat();return false;
        }
        if(!foe.getUniqueId().equals(combatTarget)){
            combatTarget=foe.getUniqueId();combatOrigin=here.clone();combatUntil=now+(underground?12000:18000);mineHoldSince=0;
            if(underground)mineEngagements++;
        }
        if(!near(body,foe)){
            if(underground){
                if(mine.combatStep(body,nav,home,foe.getLocation(),combatOrigin)){
                    mineCombatApproaches++;mineHoldSince=0;
                    mineCombatDecision="closing along verified corridor: "+foe.getType().name();
                    state="fighting hostile: closing distance";defenseState=state+" "+foe.getType().name();nav.setWorkState(state);return true;
                }
                if(visible==1&&mineMelee(foe)&&(body.equals(foe.getTarget())||foe.equals(recentAttacker(body)))&&here.distanceSquared(foe.getLocation())<=25){
                    if(mineHoldSince==0)mineHoldSince=now;
                    if(now-mineHoldSince<(bag.has(Material.SHIELD)?5000:3000)){
                        var delta=foe.getEyeLocation().toVector().subtract(body.getEyeLocation().toVector());
                        if(delta.lengthSquared()>.001){Location look=here.setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());}
                        mineCombatDecision="holding safe position for "+foe.getType().name();state="defending with sword";defenseState=mineCombatDecision;nav.setWorkState(state);return true;
                    }
                }
                return mineFightDenied("no safe corridor approach");
            }
            if(!pursuit){clearCombat();return false;}
            Location p=foe.getLocation(),stand=null;int length=Integer.MAX_VALUE;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})for(int h=-1;h<=1;h++){
                Location q=new Location(here.getWorld(),p.getBlockX()+d[0]+.5,p.getBlockY()+h,p.getBlockZ()+d[1]+.5);
                if(q.distanceSquared(p)>6.25||q.distanceSquared(combatOrigin)>100||q.distanceSquared(here)<.12
                        ||!nav.canStand(q)||nav.targetDeferred(q,false))continue;
                int distance=nav.timberDistance(here,q);
                if(distance<length){length=distance;stand=q;}
            }
            if(stand!=null&&length<=12&&nav.approachSupply(body,stand)){
                combatPursuits++;state="fighting hostile: closing distance";defenseState=state+" "+foe.getType().name();
                nav.setWorkState(state);return true;
            }
            deferCombat();return false;
        }
        if(underground){mineHoldSince=0;mineCombatDecision="fighting "+foe.getType().name()+" with "+weapon.name();}
        state="defending with sword";defenseState="fighting hostile "+foe.getType().name();nav.setWorkState(state);
        long tick=body.getWorld().getFullTime();
        var delta=foe.getEyeLocation().toVector().subtract(body.getEyeLocation().toVector());
        if(delta.lengthSquared()>.001){Location look=here.setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());}
        if(tick<nextDefenseTick&&nextDefenseTick-tick<=24)return true;
        nextDefenseTick=tick+20;attacking=foe.getUniqueId();
        try{body.swingMainHand();foe.damage(attackDamage(bag),body);combatStrikes++;counterattacks++;}finally{attacking=null;}
        if(foe.isDead()||!foe.isValid())clearCombat();
        return true;
    }

    LivingEntity coreDefenseTarget(Mannequin body,Backpack bag,SurvivalNeeds needs){
        if(!org.bukkit.Bukkit.isPrimaryThread()||body==null||!body.isValid()||body.isDead()||bag==null||needs==null)return null;
        if(creeperThreat(body,false)!=null)return null;
        var attacker=recentAttacker(body);
        if(attacker instanceof Player player){
            var memory=enemies.get(player.getUniqueId());long now=System.currentTimeMillis();
            boolean otherThreat=body.getNearbyEntities(5,4,5).stream().anyMatch(e->e instanceof Monster m&&dangerous(body,m));
            if(!com.holovin.vitia.runtime.ConfirmedDefense.playerCounter(
                    memory!=null&&now>=memory.truceUntil(),player.getUniqueId().equals(confirmedPlayer)&&now-lastPlayerHit<=12000,
                    body.getWorld().getPVP(),playable(player)&&valid(body,player),near(body,player),
                    needs.health(),needs.food(),sword(bag)!=null,otherThreat,
                    body.getWorld().getFullTime()>=nextDefenseTick))return null;
            return player;
        }
        if(recentAttempt(body)!=null)return null;
        if(needs.health()<8||sword(bag)==null)return null;
        if(body.getWorld().getFullTime()<nextDefenseTick)return null;
        Monster foe=null;double best=6.25;int nearby=0;
        for(var e:body.getNearbyEntities(5,4,5)){
            if(!(e instanceof Monster m)||!dangerous(body,m)||!body.hasLineOfSight(m))continue;
            nearby++;
            if(m instanceof Creeper)return null;
            double distance=body.getLocation().distanceSquared(m.getLocation());
            if(combatEligible(body,m)&&distance<best){best=distance;foe=m;}
        }
        return nearby==1?foe:null;
    }

    com.holovin.vitia.runtime.CoreTaskExecutor.Port coreDefensePort(Mannequin body,Backpack bag,SurvivalNeeds needs,LivingEntity foe){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return foe!=null&&foe.equals(coreDefenseTarget(body,bag,needs));}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe())return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                double before=foe.getHealth()+foe.getAbsorptionAmount();
                var delta=foe.getEyeLocation().toVector().subtract(body.getEyeLocation().toVector());
                if(delta.lengthSquared()>.001){var look=body.getLocation().setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());}
                nextDefenseTick=body.getWorld().getFullTime()+24;
                attacking=foe.getUniqueId();
                try{body.swingMainHand();foe.damage(attackDamage(bag),body);combatStrikes++;counterattacks++;}finally{attacking=null;}
                boolean verified=foe.isDead()||foe.getHealth()+foe.getAbsorptionAmount()<before;
                if(foe instanceof Player player&&verified){playerCounters++;enemyStrikes++;if(player.isDead())playerDefeated(player);}
                return verified?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
            }
            public void interrupt(){}
        };
    }

    /** Defensive melee fallback. Unarmed retaliation requires a real mob attacker. */
    boolean defend(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs){
        LivingEntity attacker=recentAttacker(body);
        if(attacker instanceof Player player)return defendPlayer(body,nav,bag,needs,player);
        if(recentAttempt(body)!=null)return false;
        Material weapon=sword(bag);
        if(needs.health()<(weapon==null?15:8))return false;
        if(weapon==null && !(attacker instanceof Monster))return false;
        Monster foe=null;int nearby=0;double best=6.25;
        for(var e:body.getNearbyEntities(5,4,5)){
            if(!(e instanceof Monster m)||!dangerous(body,m))continue;
            double distance=body.getLocation().distanceSquared(m.getLocation());
            if(distance>=25||!body.hasLineOfSight(m))continue;
            nearby++;
            if(m instanceof Creeper)return false;
            if(weapon==null&&!m.equals(attacker))continue;
            if(distance<best&&body.hasLineOfSight(m)){best=distance;foe=m;}
        }
        if(foe==null||nearby>(weapon!=null&&needs.health()>=16?2:1))return false;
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
        try{body.swingMainHand();foe.damage(attackDamage(bag),body);counterattacks++;combatStrikes++;}finally{attacking=null;}
        return true;
    }

    // Retaliate once per confirmed new hit, only against the actual repeated
    // attacker in melee range. Never chase, retaliate against a cancelled
    // attempt, bypass disabled PvP, or collect a player's death drops.
    private boolean defendPlayer(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,Player player){
        if(enemies.containsKey(player.getUniqueId()))return false; // handled by persistent enemy combat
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
        if(event.getEntity() instanceof Player)return;
        if(attacking==null||!attacking.equals(event.getEntity().getUniqueId()))return;
        boolean hostile=event.getEntity() instanceof Monster;
        if(hostile){mobKills++;killsByType.merge(event.getEntityType(),1,Integer::sum);}
        var it=event.getDrops().iterator();
        while(it.hasNext()){
            var drop=it.next();int amount=drop.getAmount();
            if(bag.add(drop)){it.remove();if(hostile)mobLootItems+=amount;}
            else if(hostile)mobLootLeft+=amount;
        }
        if(hostile){defenseState="defeated "+event.getEntityType().name()+"; collected available loot";clearCombat();}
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
            if(!nav.canStand(q)||nav.targetDeferred(q,false)||q.distanceSquared(p)>6.25)continue;
            double dist=here.distanceSquared(q);if(dist<score){score=dist;best=q;}
        }
        state=action;
        if(best!=null&&nav.approach(body,best)){nav.setWorkState(state);return true;}
        abandon();return false;
    }
    private void abandon(){if(target instanceof Spider s){failedSpider=s.getUniqueId();failedSpiderUntil=System.currentTimeMillis()+30_000L;}interrupt();retry=20;state="resource target inaccessible";}

    private boolean recipe(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork,int n,
                           Map<Material,Integer> extras,Material output,int amount){
        if(output==Material.STICK&&extras.isEmpty()&&bag.count(Material.BAMBOO)>=2){
            int sticks=Math.min(amount,bag.count(Material.BAMBOO)/2);
            boolean ok=craft(body,nav,bag,Map.of(Material.BAMBOO,sticks*2),Material.STICK,sticks);
            if(ok)bambooSticks+=sticks;
            return ok;
        }
        Map<Material,Integer> in=new EnumMap<>(Material.class);in.putAll(extras);
        for(Material p:PLANKS){
            int take=Math.min(n,bag.count(p));if(take>0)in.put(p,take);n-=take;if(n==0)break;
        }
        if(n==0)return craft(body,nav,bag,in,output,amount);
        for(int j=0;j<LOGS.length;j++)if(bag.count(LOGS[j])>0)
            return craft(body,nav,bag,Map.of(LOGS[j],1),PLANKS[j],4);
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
    private boolean craft(Mannequin body,WanderController nav,Backpack bag,Map<Material,Integer> in,Material out,int n){
        if(CraftingBrain.needsTable(out)){
            int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
        }
        boolean ok=bag.craft(in,new ItemStack(out,n));
        state=ok?"crafted "+out.name():"recipe unavailable";nav.setWorkState(state);retry=ok?8:30;
        return ok;
    }
}
