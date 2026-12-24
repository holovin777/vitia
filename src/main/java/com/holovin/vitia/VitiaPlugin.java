package com.holovin.vitia;

import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.FluidCollisionMode;
import org.bukkit.block.Block;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.Material;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class VitiaPlugin extends JavaPlugin implements Listener {
    private final boolean coreExclusive = Boolean.getBoolean("vitia.core.exclusive");
    private Mannequin vitia;
    private final NameTagVisibility nameTags = new NameTagVisibility();
    private WanderController wander;
    private Perception perception;
    private PerceptionOutbox intelligenceOutbox;
    private ActionLearning actionLearning;
    private GoalInbox intelligenceGoals;
    private final Map<String,Long> perceptionSightings=new HashMap<>();
    private long intelligenceScans, intelligenceHeartbeats, lastIntelligenceSnapshot;
    private boolean intelligenceSnapshotTaken;
    private record PendingImpact(UUID body,String type,double before,double expected){}
    private PendingImpact pendingImpact;
    private int observedDamageEvents;
    private void sampleIntelligenceSightings(){
        if(intelligenceOutbox==null||!intelligenceOutbox.enabled()||!isActive())return;
        intelligenceScans++;
        long now=System.nanoTime();
        perceptionSightings.entrySet().removeIf(e->now-e.getValue()>=30_000_000_000L);
        int checked=0;
        Location origin=vitia.getLocation();
        for(Entity e:vitia.getNearbyEntities(8,8,8)){
            if(++checked>64)break;
            if(!e.isValid()||e.isDead()||e instanceof Player p&&p.getGameMode()==GameMode.SPECTATOR
                    ||origin.distanceSquared(e.getLocation())>64||!vitia.hasLineOfSight(e))continue;
            observeIntelligence("entity",e.getType().name(),now);
            if(e instanceof Item item)observeIntelligence("item",item.getItemStack().getType().name(),now);
        }
        // Independent, low-rate snapshot, even if no entity is visible.
        if(intelligenceSnapshotTaken&&now-lastIntelligenceSnapshot<30_000_000_000L)return;
        intelligenceSnapshotTaken=true;lastIntelligenceSnapshot=now;
        if(intelligenceOutbox.observe("sensor","HEARTBEAT"))intelligenceHeartbeats++;
        observeIntelligence("body","HEALTH_"+needBand(vitia.getHealth()),now);
        if(needs!=null)observeIntelligence("body","FOOD_"+needBand(needs.food()),now);
        World world=origin.getWorld();
        sampleIntelligenceBlock(world,origin.getBlockX(),origin.getBlockY()-1,origin.getBlockZ(),now);
        // First non-air sample along the actual gaze; never inspect behind it
        // or request an unloaded chunk. This is a coarse local ray, not a map.
        Location eye=vitia.getEyeLocation();
        var direction=eye.getDirection();
        for(int step=0;step<=20;step++){
            Location point=eye.clone().add(direction.clone().multiply(step*.25));
            int x=point.getBlockX(),y=point.getBlockY(),z=point.getBlockZ();
            if(y<world.getMinHeight()||y>=world.getMaxHeight()||!world.isChunkLoaded(x>>4,z>>4))break;
            if(sampleIntelligenceBlock(world,x,y,z,now))break;
        }
        if(backpack!=null){
            int slots=0;
            for(ItemStack item:backpack.snapshot()){
                if(++slots>36)break;
                if(item!=null&&!item.getType().isAir())observeIntelligence("carried",item.getType().name(),now);
            }
        }
    }
    private static String needBand(double value){
        return value<=6?"LOW":value<=12?"MEDIUM":"HIGH";
    }
    private boolean sampleIntelligenceBlock(World world,int x,int y,int z,long now){
        if(y<world.getMinHeight()||y>=world.getMaxHeight()||!world.isChunkLoaded(x>>4,z>>4))return false;
        Material type=world.getBlockAt(x,y,z).getType();
        if(type.isAir())return false;
        observeIntelligence("block",type.name(),now);return true;
    }
    private void observeIntelligence(String category,String type,long now){
        String key=category+":"+type;
        if(perceptionSightings.size()<256&&!perceptionSightings.containsKey(key)
                &&intelligenceOutbox.observe(category,type))perceptionSightings.put(key,now);
    }
    private void settleIntelligenceImpact(){
        PendingImpact p=pendingImpact;
        int count=observedDamageEvents;
        pendingImpact=null;observedDamageEvents=0;
        if(p==null||count!=1||intelligenceOutbox==null||!intelligenceOutbox.enabled()
                ||vitia==null||!vitia.getUniqueId().equals(p.body()))return;
        double loss=p.before()-Math.max(0,vitia.getHealth());
        if(Double.isFinite(loss)&&loss>0&&Math.abs(loss-p.expected())<0.05)
            intelligenceOutbox.impact(p.type(),loss);
    }
    private WorldMemory memory;
    private TerrainMemory terrain;
    private EngineeringBrain engineering;
    private RepairBrain repair;
    private MineBrain mine;
    private int equipmentClock;
    private long equipmentRevision=-1;
    private PenBrain pen;
    private EstateBrain estate;
    private final HerdBrain herd=new HerdBrain();
    private String lastDeath="none this session", lastDamage="unknown", lastAttackerType="unknown", deathAttackerType="unknown";
    private int sessionDeaths;
    private UUID lastPlayerDamager,respawnAttacker;
    private int playerDeaths,guardedHitsSession,reactiveGuardsSession,respawnDetours,respawnWaits,playerDamageHits;
    private double playerDamageTaken,guardDamageReduced;
    private String respawnDecision="none";
    private final java.util.ArrayDeque<String> reportHistory=new java.util.ArrayDeque<>();
    private boolean reportWriting;
    private void sampleReport(){
        if(!isActive()||wander==null||needs==null)return;
        Location p=vitia.getLocation();
        if(pirates!=null&&pirates.secrets.reportLocationPrivate(p)){
            // Old samples may include the approach to a newly registered refuge.
            reportHistory.clear();return;
        }
        String line=java.time.Instant.now()+" pos="+p.getBlockX()+","+p.getBlockY()+","+p.getBlockZ()
                +" goal="+planner.active()+" | "+wander.state()+" | "+needs.describe()+" | "+repair.describe();
        if(reportHistory.size()>=20)reportHistory.removeFirst();
        reportHistory.addLast(line);
    }
    private void appendReportMap(StringBuilder out,Location home,String label){
        if(home==null||pirates!=null&&pirates.secrets.reportLocationPrivate(home))return;
        World w=home.getWorld();int x=home.getBlockX(),y=home.getBlockY(),z=home.getBlockZ();
        out.append('\n').append(label).append(" MAP: material at x,y,z (loaded cells only)\n");
        for(int dy=-3;dy<=3;dy++){
            out.append("Y=").append(y+dy).append('\n');
            if(y+dy<w.getMinHeight()||y+dy>=w.getMaxHeight())continue;
            for(int dz=-4;dz<=5;dz++){
                out.append("z=").append(z+dz).append(" x=").append(x-4).append("..").append(x+4).append(": ");
                for(int dx=-4;dx<=4;dx++){
                    if(!w.isChunkLoaded((x+dx)>>4,(z+dz)>>4)){out.append("UNLOADED ");continue;}
                    Block block=w.getBlockAt(x+dx,y+dy,z+dz);
                    out.append(block.getType());
                    if(block.getBlockData() instanceof org.bukkit.block.data.type.Door d)
                        out.append('(').append(d.getHalf()).append(',').append(d.getFacing()).append(',').append(d.isOpen()).append(')');
                    out.append(' ');
                }
                out.append('\n');
            }
        }
    }
    private void exportReport(CommandSender sender){
        if(reportWriting){sender.sendMessage("A report is already being written.");return;}
        sampleReport();
        StringBuilder out=new StringBuilder("Vitia report v").append(getDescription().getVersion()).append('\n').append(java.time.Instant.now()).append('\n');
        if(planner!=null&&planner.intelligenceOnly()&&wander!=null)out.append(wander.physicalOutcomes()).append('\n');
        if(brain!=null)out.append(brain.describe()).append('\n');
        if(intelligenceOutbox!=null)out.append("Intelligence sensor enabled: ").append(intelligenceOutbox.enabled())
                .append(" | Published events this session: ").append(intelligenceOutbox.published())
                .append(" | Queued measured action pairs: ").append(intelligenceOutbox.actionSamples())
                .append(" | Dropped events this session: ").append(intelligenceOutbox.dropped())
                .append(" | Outbox errors this session: ").append(intelligenceOutbox.errors())
                .append(" | Active sensor scans this session: ").append(intelligenceScans)
                .append(" | Queued heartbeats this session: ").append(intelligenceHeartbeats)
                .append(" | Queued events: ").append(intelligenceOutbox.queued())
                .append(" | Transport: ").append(intelligenceOutbox.transport().status())
                .append(" | Last batch sequence: ").append(intelligenceOutbox.transport().lastBatch())
                .append(" | Acknowledged sequence: ").append(intelligenceOutbox.transport().acknowledged())
                .append(" | Staged events: ").append(intelligenceOutbox.transport().staged())
                .append(" | Goal mailbox: ").append(intelligenceGoals==null?"NOT_READY":intelligenceGoals.status())
                .append(" | Available goal groups: ").append(intelligenceGoals==null?"NOT_READY":intelligenceGoals.capabilitiesStatus()).append('\n');
        out.append("Deaths this session: ").append(sessionDeaths).append(" | Last death: ").append(lastDeath).append(" | Death attacker: ").append(deathAttackerType).append(" | Last damage: ").append(lastDamage).append('\n');
        out.append(String.format(Locale.ROOT,"Combat session: Player damage hits: %d | Player damage taken: %.2f | Player-caused deaths: %d | Shield blocks across lives: %d | Reactive blocks across lives: %d | Shield damage reduced: %.2f | Safer respawns: %d | Unsafe spawn delays: %d | Respawn decision: %s%n",
                playerDamageHits,playerDamageTaken,playerDeaths,guardedHitsSession,reactiveGuardsSession,guardDamageReduced,respawnDetours,respawnWaits,respawnDecision));
        if(isActive())out.append("Combat rules: PvP enabled: ").append(vitia.getWorld().getPVP())
                .append(" | Armor pieces equipped: ").append(java.util.Arrays.stream(ARMOR_SLOTS)
                        .filter(slot->vitia.getEquipment()!=null&&vitia.getEquipment().getItem(slot)!=null
                                &&DefensePolicy.isArmor(slot,vitia.getEquipment().getItem(slot).getType())).count()).append('\n');
        out.append("Name tags: hidden | Scoreboards managed: ").append(nameTags.boardCount()).append('\n');
        if(wander!=null)out.append(wander.marineDescription(backpack)).append('\n');
        if(pirates!=null)out.append(pirates.describe()).append('\n');
        if(war!=null)out.append(war.describe()).append('\n');
        if(island!=null)out.append(island.fortificationDescription()).append('\n');
        if(terrain!=null)out.append(terrain.incidentReport()).append('\n');
        out.append("Mine corridor tickets: ").append(corridorTickets.size()).append("/").append(MINE_CHUNK_LIMIT).append('\n');
        out.append(backpack.describe()).append('\n').append(planner.describe()).append('\n');
        out.append("Social: ").append(socialDecision).append(" | Picked up/declined/discarded/chat: ")
                .append(socialAccepted).append('/').append(socialDeclined).append('/').append(socialDiscarded).append('/').append(socialMessages).append('\n');
        Location home=island==null?null:island.site();
        if(isActive()){
            out.append(needs.describe()).append(" | Food reserve: ").append(backpack.foodReserve()).append('\n')
               .append("World time: ").append(vitia.getWorld().getTime()).append(" | Paused: ").append(wander.isPaused()).append('\n')
               .append(wander.decisionDescription()).append('\n').append(wander.physicsDescription(vitia)).append('\n')
               .append(wander.nightDescription()).append('\n').append(wander.emergencyDescription()).append('\n')
               .append(wander.diagnostics()).append('\n').append(wander.rescueDescription(vitia.getLocation())).append('\n').append(wander.mineAccessDescription()).append('\n').append(wander.waterEscapeDescription()).append('\n').append(wander.dryRestDescription()).append('\n')
               .append(wander.surveyDescription()).append('\n').append(wander.engineeringDescription()).append('\n')
               .append(memory.describe(vitia.getLocation())).append('\n').append(gear.defenseDescription()).append('\n');
            if(vitia.getEquipment()!=null)out.append("Displayed main hand: ").append(vitia.getEquipment().getItemInMainHand().getType().name()).append('\n');
        }else out.append("Vitia inactive\n");
        if(island!=null)out.append(island.describe()).append('\n').append(island.repairSupplyDescription()).append('\n');
        if(wander!=null)out.append(wander.homeTravelDescription()).append('\n').append(wander.storageDescription()).append('\n');
        out.append(gear.describe()).append('\n');
        out.append(farming.describe()).append('\n').append(foraging.describe()).append('\n').append(woodwork.describe()).append('\n').append(mine.describe()).append('\n');
        if(pen!=null)out.append(pen.describe(home)).append('\n').append(herd.describe()).append('\n');
        if(wander!=null)out.append(wander.landscapeDescription()).append('\n').append(wander.furnaceDescription()).append('\n');
        out.append(crafting.equipmentDescription(backpack)).append('\n').append(repair.report(home,backpack)).append('\n');
        out.append(mine.loadoutDescription(backpack)).append('\n');
        if(wander!=null)out.append(wander.storageInventoryDescription(backpack)).append('\n');
        appendReportMap(out,home,"HOME");
        if(isActive())appendReportMap(out,vitia.getLocation(),"VITIA LOCAL");
        out.append("\nRECENT SAMPLES (normally 30s apart, max 20)\n");
        for(String line:reportHistory)out.append(line).append('\n');
        String snapshot=out.toString();
        java.nio.file.Path destination=getDataFolder().toPath().resolve("debug-report.txt").toAbsolutePath();
        reportWriting=true;
        getServer().getScheduler().runTaskAsynchronously(this,()->{
            String result;
            try{
                java.nio.file.Files.createDirectories(destination.getParent());
                writeReport(destination,snapshot);
                writeReport(destination.resolveSibling("public-report.txt"),PublicReport.fromPrivate(snapshot));
                result="Report saved: "+destination+" (public aggregate: public-report.txt)";
            }catch(java.io.IOException | RuntimeException ex){result="Cannot write report: "+ex.getClass().getSimpleName();}
            String message=result;
            getServer().getScheduler().runTask(this,()->{reportWriting=false;sender.sendMessage(message);});
        });
    }
    private static void writeReport(java.nio.file.Path destination,String snapshot) throws java.io.IOException {
        java.nio.file.Path temp=java.nio.file.Files.createTempFile(destination.getParent(),"report-",".tmp");
        try{
            java.nio.file.Files.writeString(temp,snapshot);
            java.nio.file.Files.move(temp,destination,java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }finally{java.nio.file.Files.deleteIfExists(temp);}
    }
    private LifePlanner planner;
    private BrainHost brain;
    private SurvivalNeeds needs;
    private Backpack backpack;
    private LifeStore lifeStore;
    private PirateLedger pirates;
    private WarMemory war;
    private LifeStore.State savedLife;
    private IslandBuilder island;
    private final ForagingBrain foraging = new ForagingBrain();
    private final GearBrain gear = new GearBrain();
    private final FarmingBrain farming = new FarmingBrain();
    private final CookingBrain cooking = new CookingBrain();
    private final LivestockBrain livestock = new LivestockBrain();
    private final RenewalBrain renewal = new RenewalBrain();
    private World ticketWorld;
    private int ticketX, ticketZ;
    private record ChunkPos(int x,int z){}
    private final java.util.Set<ChunkPos> corridorTickets=new java.util.LinkedHashSet<>();
    private final java.util.Set<ChunkPos> corridorWanted=new java.util.LinkedHashSet<>();
    private static final int MINE_CHUNK_LIMIT=10;
    private long nextCorridorRefresh;
    private void refreshMineCorridor(){
        if(!isActive()||island==null||mine==null||ticketWorld==null)return;
        long now=System.currentTimeMillis();if(now<nextCorridorRefresh)return;
        nextCorridorRefresh=now+1000;
        Location site=island.site(),here=vitia.getLocation();
        corridorWanted.clear();
        if(site!=null&&wander!=null&&ticketWorld.equals(here.getWorld())){
            for(Location p:wander.surfaceReturnCorridor(here,site)){
                ChunkPos q=new ChunkPos(p.getBlockX()>>4,p.getBlockZ()>>4);
                if(corridorWanted.size()>=MINE_CHUNK_LIMIT&&!corridorWanted.contains(q))continue;
                corridorWanted.add(q);
            }
        }
        if(site!=null&&ticketWorld.equals(here.getWorld())&&
                (mine.inMine(site,here)||mine.transitPending(site,here)||backpack.foodReserve()>=55&&here.distanceSquared(site)<=24*24)){
            for(Location p:mine.knownCorridor(site,here)){
                ChunkPos q=new ChunkPos(p.getBlockX()>>4,p.getBlockZ()>>4);
                if(corridorWanted.size()>=MINE_CHUNK_LIMIT&&!corridorWanted.contains(q))continue;
                corridorWanted.add(q);
            }
        }
        var it=corridorTickets.iterator();
        while(it.hasNext()){
            ChunkPos p=it.next();if(corridorWanted.contains(p))continue;
            ticketWorld.removePluginChunkTicket(p.x(),p.z(),this);it.remove();
        }
        int additions=0;
        for(ChunkPos p:corridorWanted){
            if(additions>=2||corridorTickets.size()>=MINE_CHUNK_LIMIT)break;
            if(p.x()==ticketX&&p.z()==ticketZ||corridorTickets.contains(p))continue;
            if(!ticketWorld.isChunkLoaded(p.x(),p.z())&&!ticketWorld.isChunkGenerated(p.x(),p.z()))continue;
            if(ticketWorld.addPluginChunkTicket(p.x(),p.z(),this)){corridorTickets.add(p);additions++;}
        }
    }
    private int respawnWait;
    private boolean respawnDirty;
    private Woodwork woodwork;
    private final CraftingBrain crafting = new CraftingBrain();
    private final Map<UUID, Long> droppedGifts = new HashMap<>();
    private long nextSocialChat,nextSocialDiscard;
    private int socialAccepted,socialDeclined,socialDiscarded,socialMessages;
    private String socialDecision="waiting for nearby dropped items";

    private com.holovin.vitia.runtime.NavigationIpcServer navigationIngress;
    private final java.util.List<WanderController> retiredNavigation=new java.util.ArrayList<>();
    private void drainRetiredNavigation(){
        retiredNavigation.removeIf(controller->{
            try{return controller.retireNavigation();}
            catch(RuntimeException failure){return false;}
        });
    }
    private String navigationInspection="WAITING";
    private long navigationInspected;
    private com.holovin.vitia.runtime.NavigationFeedback rejectedNavigation;
    private com.holovin.vitia.runtime.NavigationFeedbackPublisher rejectionPublisher;
    private long rejectionRetry;
    private final java.util.Map<java.util.UUID,Long> navigationSeen=new java.util.HashMap<>();
    private boolean flushNavigationRejection(){
        if(rejectedNavigation==null)return true;
        if(rejectionPublisher==null){
            String directory=System.getProperty("vitia.navigation.feedback.directory","");
            if(directory.isBlank())return false;
            rejectionPublisher=new com.holovin.vitia.runtime.NavigationFeedbackPublisher(java.nio.file.Path.of(directory));
        }
        switch(rejectionPublisher.status()){
            case IDLE -> {if(System.currentTimeMillis()>=rejectionRetry)rejectionPublisher.submit(rejectedNavigation);}
            case WRITING -> {}
            case PUBLISHED -> {if(rejectionPublisher.clear(rejectedNavigation))rejectedNavigation=null;}
            case FAILED -> {rejectionPublisher.clear(rejectedNavigation);rejectionRetry=System.currentTimeMillis()+5000;}
        }
        return rejectedNavigation==null;
    }
    private com.holovin.vitia.runtime.CraftFeedback craftReceipt;
    private com.holovin.vitia.runtime.CraftFeedbackPublisher craftPublisher;
    private long craftRetry;
    private boolean inspectCraftIngress(){
        if(craftReceipt!=null){
            switch(craftPublisher.status()){
                case IDLE -> {if(System.currentTimeMillis()>=craftRetry)craftPublisher.submit(craftReceipt);}
                case WRITING -> {}
                case PUBLISHED -> {if(craftPublisher.clear(craftReceipt))craftReceipt=null;}
                case FAILED -> {craftPublisher.clear(craftReceipt);craftRetry=System.currentTimeMillis()+5000;}
            }
            if(craftReceipt!=null)return false;
        }
        if(navigationIngress==null||!Boolean.getBoolean("vitia.craft.execute"))return false;
        String directory=System.getProperty("vitia.craft.feedback.directory","");
        if(directory.isBlank())return false;
        if(craftPublisher==null)craftPublisher=new com.holovin.vitia.runtime.CraftFeedbackPublisher(java.nio.file.Path.of(directory));
        var terminal=wander.takeCoreTaskReceipt();
        if(terminal!=null){craftReceipt=terminal;craftPublisher.submit(craftReceipt);return true;}
        var request=navigationIngress.pollCraft();
        if(request==null)return false;
        craftReceipt=wander.executeCraft(vitia,backpack,needs,island,gear,request);
        if(craftReceipt==null)return false;
        craftPublisher.submit(craftReceipt);
        return true;
    }
    private void inspectNavigationIngress(){
        if(!flushNavigationRejection())return;
        if(navigationIngress==null||!retiredNavigation.isEmpty())return;
        var command=navigationIngress.poll();
        if(command==null)return;
        long receivedAt=System.currentTimeMillis();
        navigationSeen.entrySet().removeIf(e->e.getValue()<=receivedAt);
        // Expired commands cannot move; do not generate conflicting receipts for old duplicates.
        if(navigationSeen.containsKey(command.id()))return;
        if(command.deadline()<=receivedAt||command.deadline()-receivedAt>3000)return;
        if(navigationSeen.size()>=4096)return;
        navigationSeen.put(command.id(),command.deadline());
        navigationInspected++;
        navigationInspection=isActive()&&wander!=null&&intelligenceGoals!=null
                ?(Boolean.getBoolean("vitia.navigation.execute")
                    ?wander.beginExternalNavigation(vitia,needs,backpack,island,gear,intelligenceGoals,command)
                    :wander.inspectNavigationCommand(vitia,command,intelligenceGoals)):"BODY_UNAVAILABLE";
        // Only definite pre-execution refusals qualify. Uncertain execution retains its reservation.
        if(Boolean.getBoolean("vitia.navigation.execute")&&java.util.Set.of(
                "DISABLED","BUSY","SAFETY","NO_CONTEXT","STALE","WRONG_SCOPE","WRONG_INTENT",
                "FORBIDDEN","UNVERIFIED","GEOMETRY_UNAVAILABLE","BODY_UNAVAILABLE").contains(navigationInspection)){
            long now=System.currentTimeMillis();
            if(now>=command.issued()){
                rejectedNavigation=com.holovin.vitia.runtime.NavigationFeedback.terminal(command,now,
                    com.holovin.vitia.runtime.NavigationFeedback.Outcome.REJECTED);
                flushNavigationRejection();
            }
        }
        if(navigationInspected==1||navigationInspected%100==0)
            getLogger().info("Navigation shadow inspection: "+navigationInspection+" count="+navigationInspected);
    }
    private void startNavigationIngress(){
        String socket=System.getProperty("vitia.navigation.socket","");
        if(socket.isBlank())return;
        try{
            navigationIngress=new com.holovin.vitia.runtime.NavigationIpcServer(java.nio.file.Path.of(socket));
            getLogger().info("Navigation ingress enabled in receive-only mode.");
        }catch(java.io.IOException|RuntimeException e){
            getLogger().warning("Navigation ingress unavailable: "+e.getClass().getSimpleName());
        }
    }
    private void stopNavigationIngress(){
        var ingress=navigationIngress;navigationIngress=null;
        if(ingress==null)return;
        // Shutdown can wait for an incomplete client; keep it outside the Paper thread.
        var logger=getLogger();
        var worker=new Thread(()->{
            try{ingress.close();}catch(java.io.IOException e){logger.warning("Navigation ingress close failed");}
        },"vitia-navigation-shutdown");
        worker.setDaemon(true);worker.start();
    }

    @Override
    public void onEnable() {
        startNavigationIngress();
        gear.loadEnemies(new java.io.File(getDataFolder(),"enemies.yml"),getLogger());
        backpack = new Backpack(getDataFolder().toPath().resolve("inventory.yml"), getLogger());
        woodwork = new Woodwork(getDataFolder().toPath().resolve("woodwork.yml"),getLogger());
        lifeStore = new LifeStore(getDataFolder().toPath().resolve("life.yml"), getLogger());
        pirates = new PirateLedger(getDataFolder().toPath().resolve("pirates.yml"), getLogger());
        war = new WarMemory(getDataFolder().toPath().resolve("war-memory.yml"),getLogger());
        pirates.attachWar(war);
        if(gear.repeatedEnemyHistory())war.requestFortification();
        savedLife = lifeStore.load();
        terrain = new TerrainMemory(getDataFolder().toPath().resolve("terrain.yml"), getLogger());
        engineering = new EngineeringBrain(getDataFolder().toPath().resolve("engineering.yml"),getLogger());
        memory = new WorldMemory(getDataFolder().toPath().resolve("memory.yml"), getLogger());
        repair = new RepairBrain(getDataFolder().toPath().resolve("repair.yml"), getLogger());
        mine = new MineBrain(getDataFolder().toPath().resolve("mine.yml"), getLogger());
        pen = new PenBrain(getDataFolder().toPath().resolve("pen.yml"), getLogger());
        estate = new EstateBrain(getDataFolder().toPath().resolve("estate.yml"),getLogger());
        planner = new LifePlanner(getDataFolder().toPath().resolve("experience.yml"), getLogger());
        if(coreExclusive||Boolean.getBoolean("vitia.intelligenceOnly")){
            planner.useIntelligenceOnly();
            getLogger().info("Intelligence-only mode enabled. Legacy Brain disabled.");
            if(coreExclusive)getLogger().info("Core exclusive mode: legacy decision loop disabled.");
        }else{
            brain = new BrainHost(getDataFolder().toPath().resolve("brains"));
            planner.attachBrain(brain);
        }
        intelligenceOutbox=new PerceptionOutbox(getDataFolder().toPath().resolve("intelligence"));
        intelligenceGoals=new GoalInbox(getDataFolder().toPath().resolve("intelligence"));
        planner.attachGoalInbox(intelligenceGoals);
        actionLearning=new ActionLearning(intelligenceOutbox);
        planner.attachActionLearning(actionLearning);
        getServer().getScheduler().runTaskTimerAsynchronously(this,intelligenceGoals::poll,20L,20L);
        getServer().getScheduler().runTaskTimerAsynchronously(this,intelligenceOutbox::poll,20L,20L);
        if(brain!=null){
            getServer().getScheduler().runTaskTimerAsynchronously(this, brain::poll, 1L, 100L);
            getServer().getScheduler().runTaskTimer(this, () -> {
                String result=brain.commitPending();
                if(result!=null)getLogger().info(result);
            }, 1L, 1L);
        }
        getServer().getPluginManager().registerEvents(this, this);
        refreshNameTags();
        getServer().getScheduler().runTaskTimer(this, this::refreshNameTags, 20L, 20L);
        getServer().getScheduler().runTaskTimer(this, () -> {
            drainRetiredNavigation();
            settleIntelligenceImpact();
            if (vitia != null && (vitia.isDead() || vitia.getHealth() <= 0)) {
                beginRespawn();
                return;
            }
            if (!isActive() && savedLife != null && savedLife.respawning()) {
                if (respawnWait > 0) respawnWait -= 2;
                else restoreLife();
                return;
            }
            if (isActive() && wander != null) {
                needs.syncHealth(vitia.getHealth());
                refreshMineCorridor();
                // Observation must continue even when a Core command owns the body.
                wander.sampleShadow(vitia,backpack,needs,island,gear,woodwork,memory);
                if(wander.serviceCoreTask(vitia,backpack,needs,island,gear)){
                    // The task owns this body tick; legacy decisions must not run.
                }else if(!wander.serviceNavigationTick(vitia,needs,backpack,island,gear,intelligenceGoals)){
                    var task=navigationIngress==null||craftReceipt!=null?null:navigationIngress.pollTask();
                    boolean started=task!=null&&wander.beginCoreTask(vitia,backpack,needs,island,gear,woodwork,task);
                    boolean crafted=started||inspectCraftIngress();
                    if(!crafted)inspectNavigationIngress();
                    if(!crafted&&!wander.serviceNavigationTick(vitia,needs,backpack,island,gear,intelligenceGoals)&&!coreExclusive)
                        wander.tick(vitia, perception, needs, woodwork, backpack, island, this::saveSite, foraging, farming, cooking, livestock, renewal, memory, planner, gear, crafting);
                }
                if(++equipmentClock%5==0||equipmentRevision!=backpack.revision()){
                    syncEquipment();equipmentRevision=backpack.revision();
                }
                keepChunk(vitia.getLocation());
            }
        }, 2L, 2L);
        getServer().getScheduler().runTaskTimer(this, () -> {
            if(isActive()&&wander!=null&&!wander.coreTaskBusy()){
                wander.serviceNavigationTick(vitia,needs,backpack,island,gear,intelligenceGoals);
                wander.advanceMotion(vitia);
                wander.serviceNavigationTick(vitia,needs,backpack,island,gear,intelligenceGoals);
            }
        },1L,1L);
        getServer().getScheduler().runTaskTimer(this, () -> {
            if (isActive()) {
                perception = Perception.scan(vitia);
                sampleIntelligenceSightings();
                memory.observe(vitia, perception, island == null ? null : island.site());
                farming.observe(island == null ? null : island.site());
                mine.observeGeometry(island==null?null:island.site(),wander);
            }
        }, 20L, 40L);
        getServer().getScheduler().runTaskTimer(this, () -> {
            if (isActive() && needs != null && wander != null) {
                String state = wander.state();
                needs.syncHealth(vitia.getHealth());
                boolean working=state.startsWith("mining ")||state.startsWith("harvesting ")
                        ||state.startsWith("building ")||state.startsWith("landscaping:")||state.equals("clearing path")||state.equals("gathering wood")
                        ||state.startsWith("hunting ")||state.startsWith("defending ")||state.startsWith("fighting ");
                // Feed from real carried food before starvation damage if
                // critically hungry. This timer is independent of every job.
                boolean fed=!coreExclusive&&needs.food()<=6&&feedSurvival();
                needs.tick(wander.consumeTravelEffort(),working);
                if(!coreExclusive&&!fed&&needs.shouldEat())feedSurvival();
                if (needs.health() < vitia.getHealth() && needs.food()<=0){lastDamage="STARVATION";lastPlayerDamager=null;}
                if (needs.health() != vitia.getHealth()) vitia.setHealth(needs.health());
                if (!isActive() || needs.health() <= 0) return;
                gear.inviteHostileTargets(vitia);
                if(!coreExclusive&&!wander.isPaused()){
                    collectGifts();
                    discardSocialSurplus();
                }
                if(!coreExclusive&&!wander.isPaused())gear.collectLooseWood(vitia,backpack,island==null?null:island.site());
            }
        }, 20L, 20L);
        getServer().getScheduler().runTaskLater(this, this::restoreLife, 20L);
        getServer().getScheduler().runTaskTimer(this, () -> {
            if (isActive()) saveLife();
            else if (savedLife != null) restoreLife();
            terrain.save();engineering.save();
            memory.save();
            planner.save();repair.save();mine.save();if(war!=null)war.flush();sampleReport();
        }, 600L, 600L);
        getLogger().info("Vitia "+getDescription().getVersion());
    }

    private boolean feedSurvival(){
        double before=needs.food();
        boolean fed=consumeSurvivalFood();
        if(fed&&actionLearning!=null)actionLearning.ate(needs.food()-before);
        return fed;
    }

    private boolean consumeSurvivalFood(){
        Location site=island==null?null:island.site();
        boolean urgent=needs.food()<=12||needs.recovering()||mine!=null
                &&(mine.returnCommitted(site,vitia.getLocation())||mine.inMine(site,vitia.getLocation()));
        if(urgent&&needs.food()<=16&&backpack.consumePlain(Material.BREAD,1)){needs.eat(5);return true;}
        int nutrition=backpack.eatOne(!urgent&&needs.food()>8,!urgent&&needs.food()>14&&wander.furnaceAvailable(backpack));
        if(nutrition==0&&urgent)nutrition=backpack.eatOne(false,false);
        if(nutrition>0){needs.eat(nutrition);return true;}
        if(backpack.foodReserve()==0&&(needs.health()<12&&needs.food()<18||needs.food()<=6)
                &&backpack.consumePlain(Material.ROTTEN_FLESH,1)){needs.eatEmergencyFlesh();return true;}
        return false;
    }

    private void refreshNameTags() {
        var scoreboards = getServer().getScoreboardManager();
        if (scoreboards != null) nameTags.refresh(scoreboards.getMainScoreboard(), getServer().getOnlinePlayers());
        if (isActive() && (vitia.customName() != null || vitia.isCustomNameVisible())) {
            vitia.customName(null);
            vitia.setCustomNameVisible(false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onNameTagJoin(PlayerJoinEvent event) {
        refreshNameTags();
    }

    @Override
    public void onDisable() {
        if(wander!=null)wander.cancelCoreTask();
        stopNavigationIngress();
        if(brain!=null)brain.close();
        if(war!=null)war.flush();
        nameTags.close();
        gear.saveEnemies();
        if (vitia != null && (vitia.isDead() || vitia.getHealth() <= 0)) beginRespawn();
        else if (isActive()) saveLife();
        if (respawnDirty && savedLife != null) lifeStore.save(savedLife);
        if (terrain != null) terrain.save();
        if(engineering!=null)engineering.save();
        if (memory != null) memory.save();
        if (planner != null) planner.save();
        if (repair != null) repair.save();
        if (mine != null) mine.close();
        if(woodwork!=null)woodwork.save();
        removeVitia();
    }

    private boolean isActive() {
        return vitia != null && vitia.isValid() && !vitia.isDead();
    }

    private void removeVitia() {
        if(wander!=null){
            try{if(!wander.retireNavigation())retiredNavigation.add(wander);}
            catch(RuntimeException failure){retiredNavigation.add(wander);}
        }
        if(wander!=null&&vitia!=null)wander.stopMarine(vitia);
        if (vitia != null && vitia.isValid()) vitia.remove();
        releaseChunk();
        vitia = null;
        respawnWait=0;
        respawnDirty=false;
        if(wander!=null)herd.interrupt(wander);
        wander = null;
        perception = null;
        needs = null;
        droppedGifts.clear();
        if(woodwork!=null)woodwork.interrupt();
        island = null;
        foraging.reset();
        gear.reset();
        farming.reset();
        cooking.reset();
        livestock.reset();
        renewal.reset();
        if (memory != null) memory.resetTrip();
        if (planner != null) planner.resetSession();
        if (repair != null) repair.interrupt();
    }

    private void releaseChunk() {
        if (ticketWorld != null) {
            ticketWorld.removePluginChunkTicket(ticketX, ticketZ, this);
            for(ChunkPos p:corridorTickets)ticketWorld.removePluginChunkTicket(p.x(),p.z(),this);
            corridorTickets.clear();corridorWanted.clear();nextCorridorRefresh=0;
            ticketWorld = null;
        }
    }

    private boolean keepChunk(Location location) {
        World world = location.getWorld();
        int x = location.getBlockX() >> 4, z = location.getBlockZ() >> 4;
        if (world.equals(ticketWorld) && x == ticketX && z == ticketZ) return true;
        // Never intentionally generate new terrain for Vitia.
        if (!world.isChunkLoaded(x, z) && !world.isChunkGenerated(x, z)) return false;
        if(ticketWorld!=null&&!world.equals(ticketWorld))releaseChunk();
        ChunkPos next=new ChunkPos(x,z);
        if(!corridorTickets.remove(next)&&!world.addPluginChunkTicket(x,z,this))return false;
        if(ticketWorld!=null){
            ChunkPos old=new ChunkPos(ticketX,ticketZ);
            if(corridorWanted.contains(old)&&corridorTickets.size()<MINE_CHUNK_LIMIT)corridorTickets.add(old);
            else ticketWorld.removePluginChunkTicket(ticketX,ticketZ,this);
        }
        ticketWorld = world;
        ticketX = x;
        ticketZ = z;
        return true;
    }

    private boolean saveLife() {
        if (!isActive() || needs == null || wander == null || savedLife == null) return false;
        needs.syncHealth(vitia.getHealth());
        if (needs.health() <= 0) return false;
        LifeStore.State current = new LifeStore.State(savedLife.home(),
                LifeStore.Point.of(wander.stableLocation(vitia)), needs.food(), needs.health(), wander.isPaused(), true, savedLife.site());
        if (!lifeStore.save(current)) return false;
        savedLife = current;
        return true;
    }

    private boolean saveSite(Location position) {
        if (savedLife == null || !isActive()) return false;
        needs.syncHealth(vitia.getHealth());
        if (needs.health() <= 0) return false;
        LifeStore.State next = new LifeStore.State(savedLife.home(),
                LifeStore.Point.of(vitia.getLocation()), needs.food(), needs.health(),
                wander.isPaused(), true, LifeStore.Point.of(position));
        if (!lifeStore.save(next)) return false;
        savedLife = next;
        return true;
    }

    private void beginRespawn() {
        if(wander!=null)wander.cancelCoreTask();
        if (vitia == null || savedLife == null) return;
        // Only a confirmed dead body reaches this method; admin removal is not death.
        settleIntelligenceImpact();
        if(intelligenceOutbox!=null)intelligenceOutbox.death();
        LifeStore.State next = new LifeStore.State(savedLife.home(),LifeStore.Point.of(vitia.getLocation()),
                20.0,20.0,false,true,savedLife.site(),true);
        boolean saved = lifeStore.save(next);
        if(terrain!=null)terrain.death(vitia.getLocation(),lastDamage);
        if(mine!=null)mine.recordDeath(vitia.getLocation(),lastDamage,lastAttackerType,gear.defenseDescription());
        respawnAttacker=lastPlayerDamager;
        if(respawnAttacker!=null)playerDeaths++;
        removeVitia();
        savedLife=next;
        respawnDecision="waiting after death";
        respawnDirty=!saved;
        respawnWait=100;
        sessionDeaths++;
        lastDeath=lastDamage;deathAttackerType=lastAttackerType;
        getLogger().info("Vitia died ("+lastDeath+"); safe respawn scheduled near the original arrival point.");
        terrain.save();
    }

    private Location saferRespawn(Location home,WanderController controller){
        Player attacker=respawnAttacker==null?null:getServer().getPlayer(respawnAttacker);
        if(attacker==null||attacker.isDead()||!canGive(attacker)||!attacker.getWorld().equals(home.getWorld())
                ||!DefensePolicy.spawnThreat(home.distanceSquared(attacker.getLocation())))return home;
        Location hostile=attacker.getLocation();
        // Search only loaded, already existing dry cells around the original
        // arrival. Never change the arrival point, generate terrain or move a living body.
        return DefensePolicy.saferSpawn(home,hostile,q->controller.contains(q)&&controller.canStand(q)
                &&q.getWorld().isChunkLoaded(q.getBlockX()>>4,q.getBlockZ()>>4)
                &&q.getWorld().getNearbyEntities(q,.8,1.3,.8).stream()
                    .noneMatch(e->e instanceof org.bukkit.entity.LivingEntity living&&living.isValid()&&!living.isDead()));
    }

    private void restoreLife() {
        if (savedLife == null || isActive() || respawnWait > 0) return;
        if (vitia != null && (vitia.isDead() || vitia.getHealth() <= 0)) { beginRespawn(); return; }
        if (respawnDirty) {
            if (!lifeStore.save(savedLife)) { respawnWait=100; return; }
            respawnDirty=false;
        }
        Location home = savedLife.home().resolve(getServer());
        Location last = savedLife.last().resolve(getServer());
        if (home == null) { if(savedLife.respawning())respawnWait=100; return; }
        boolean rebirth=savedLife.respawning();
        Location target = rebirth ? home : last;
        WanderController controller = new WanderController(home);
        boolean outpost=false;
        if(rebirth&&pirates!=null){
            Location camp=pirates.respawn(last,home,controller);
            if(camp!=null){target=camp;outpost=true;}
        }
        if(outpost&&(!keepChunk(target)||!controller.canStand(target))){target=home;outpost=false;}
        if (target == null || !controller.contains(target) || !keepChunk(target)
                || !(rebirth?controller.canStand(target):controller.canTravel(target))) {
            if (rebirth) {
                releaseChunk();respawnWait=100;
                getLogger().warning("Vitia's original spawn is obstructed; waiting for a safe respawn.");
                return;
            }
            target = home;
            if (!keepChunk(target) || !controller.canStand(target)) {
                releaseChunk();
                getLogger().warning("Vitia cannot restore safely; choose a safe /vitia sethome.");
                return;
            }
        }
        boolean detour=false;
        if(rebirth){
            Location spawnAnchor=target;
            Location safe=saferRespawn(spawnAnchor,controller);
            if(outpost&&(safe==null||!keepChunk(safe))){
                outpost=false;spawnAnchor=home;
                safe=keepChunk(home)&&controller.canStand(home)?saferRespawn(home,controller):null;
            }
            if(safe==null||!keepChunk(safe)){
                respawnDecision="waiting for safe ground away from attacker";
                respawnWaits++;releaseChunk();respawnWait=100;return;
            }
            detour=!safe.equals(spawnAnchor);target=safe;
        }
        try {
            spawnBody(home, target, savedLife.food(), savedLife.health(), savedLife.paused());
            if(rebirth){
                if(detour)respawnDetours++;
                if(outpost&&pirates!=null)pirates.respawned();
                respawnDecision=outpost?"respawned at expedition camp":detour?"respawned on safe nearby ground":"respawned at arrival";
                if(!coreExclusive&&respawnAttacker!=null)gear.recoverAfterPlayerDeath();
                respawnAttacker=null;
                saveLife();
            }
            getLogger().info((rebirth?"Vitia respawned at ":"Vitia restored at ") + target.getBlockX() + ", "
                    + target.getBlockY() + ", " + target.getBlockZ());
        } catch (RuntimeException ex) {
            removeVitia();
            if(rebirth)respawnWait=100;
            getLogger().warning("Vitia restore failed: " + ex);
        }
    }

    private void spawnBody(Location home, Location target, double food, double health, boolean paused) {
        vitia = target.getWorld().spawn(target, Mannequin.class, entity -> {
            entity.customName(null);
            entity.setCustomNameVisible(false);
            entity.setDescription(null);
            entity.setImmovable(false);
            entity.setGravity(!new WanderController(home).suspended(target));
            entity.setInvulnerable(false);
            entity.setMaxHealth(20.0);
            entity.setHealth(Math.max(0.01,Math.min(20.0,health)));
            entity.setCollidable(false);
            entity.setPersistent(false);
        });
        wander = new WanderController(home);
        wander.attachTerrain(terrain);
        wander.attachEngineering(engineering);
        wander.attachRepair(repair);
        wander.attachMine(mine);
        wander.attachPen(pen);
        wander.attachEstate(estate);
        wander.attachHerd(herd);
        wander.attachPirates(pirates);
        wander.attachWar(war);
        lastDamage="unknown";lastAttackerType="unknown";lastPlayerDamager=null;
        wander.setPaused(paused);
        island = new IslandBuilder(savedLife.site() == null ? null : savedLife.site().resolve(getServer()));
        needs = new SurvivalNeeds(food, health);
        perception = Perception.scan(vitia);
        syncEquipment();equipmentRevision=backpack.revision();equipmentClock=0;
    }

    private void chooseHome(Player player) {
        Location position = player.getLocation();
        position.setPitch(0);
        WanderController controller = new WanderController(position);
        if (!controller.canStand(position)) {
            player.sendMessage("Choose a safe, flat full-block floor with two blocks of headroom.");
            return;
        }
        double food = needs != null ? needs.food() : savedLife != null ? savedLife.food() : 20.0;
        double health = needs != null ? needs.health() : savedLife != null ? savedLife.health() : 20.0;
        LifeStore.Point point = LifeStore.Point.of(position);
        LifeStore.State next = new LifeStore.State(point, point, food, health, false, true, null);
        if (!lifeStore.save(next)) {
            player.sendMessage("Cannot save Vitia's home; check server logs.");
            return;
        }
        removeVitia();
        savedLife = next;
        restoreLife();
        player.sendMessage(isActive() ? "Vitia: I will find a place for my shelter." : "Arrival saved; Vitia could not spawn yet.");
    }

    // The descriptor protects normal dispatch; these entry-point checks
    // also protect direct executor calls and prevent unauthorized completions.
    static boolean privateCommandLabel(String label) {
        return "vitia".equalsIgnoreCase(label)||"vitia:vitia".equalsIgnoreCase(label);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void hidePrivateCommands(PlayerCommandSendEvent event) {
        event.getCommands().removeIf(VitiaPlugin::privateCommandLabel);
    }

    @Override
    public java.util.List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if(!consoleAccess(sender))return java.util.List.of();
        return super.onTabComplete(sender,command,alias,args);
    }

    private static boolean consoleAccess(CommandSender sender){
        return (sender instanceof org.bukkit.command.ConsoleCommandSender
                ||sender instanceof org.bukkit.command.RemoteConsoleCommandSender)&&sender.hasPermission("vitia.manage");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if(!consoleAccess(sender)){
            sender.sendMessage("Unknown command.");
            return true;
        }
        if (args.length == 0 || args.length > 3) return false;
        String action = args[0].toLowerCase(Locale.ROOT);
        if(action.equals("brain")){
            if(brain==null){
                sender.sendMessage("Intelligence-only mode. Legacy Brain disabled.");
                return true;
            }
            if(args.length==2&&args[1].equalsIgnoreCase("status")){
                sender.sendMessage(brain.describe());return true;
            }
            if(args.length==2&&args[1].equalsIgnoreCase("rollback")){
                if(!brain.beginRollback()){
                    sender.sendMessage("No previous brain or staging in progress.");return true;
                }
                getServer().getScheduler().runTaskAsynchronously(this,brain::stageRollback);
                sender.sendMessage("Brain rollback staging started; check vitia brain status.");return true;
            }
            if(args.length==3&&args[1].equalsIgnoreCase("apply")){
                String version=args[2];
                if(!brain.begin(version)){
                    sender.sendMessage("Invalid version, already active, or staging in progress.");return true;
                }
                getServer().getScheduler().runTaskAsynchronously(this,()->brain.stage(version));
                sender.sendMessage("Brain staging started; check vitia brain status or server log.");return true;
            }
            return false;
        }
        if(action.equals("raidstatus")){
            sender.sendMessage(pirates.describe());if(war!=null)sender.sendMessage(war.describe());return true;
        }
        if(action.equals("raidclear")){
            sender.sendMessage(pirates.clearPermits()?"All manual raid permits revoked. Forgive an enemy to stop autonomous actions against that player.":"Raid permit file not writable.");return true;
        }
        if(action.equals("raidpermit")){
            if(args.length!=3)return false;
            Player player=getServer().getPlayerExact(args[1]);
            if(player==null){sender.sendMessage("Player must be online and looking at the exact approved block.");return true;}
            PirateLedger.Mode mode;
            try{mode=PirateLedger.Mode.valueOf(args[2].toUpperCase(Locale.ROOT));}catch(IllegalArgumentException ex){return false;}
            Block block=player.getTargetBlockExact(5);
            if(block==null){sender.sendMessage("No target block in reach.");return true;}
            boolean ok=pirates.permit(player.getUniqueId(),block,mode);
            sender.sendMessage(ok?"Manual raid target saved. Observed confirmed enemy dwellings also allow autonomous raids.":"Raid permit not saved: target not allowed, already registered, or storage unavailable.");return true;
        }
        if(action.equals("enemies")||action.equals("enemy")||action.equals("forgive")){
            if(!sender.hasPermission("vitia.manage"))return true;
            if(action.equals("enemies")){sender.sendMessage(gear.enemyDescription());return true;}
            if(args.length!=2)return false;
            if(action.equals("forgive")){sender.sendMessage(gear.forgiveEnemy(args[1])?"Vitia: enemy forgiven.":"No remembered enemy with that name or UUID.");return true;}
            Player player=getServer().getPlayerExact(args[1]);
            if(player==null){sender.sendMessage("Player must be online (exact Java/Floodgate name).");return true;}
            gear.markEnemy(player);sender.sendMessage("Vitia: remembered enemy "+player.getName());return true;
        }
        boolean playerTarget=action.equals("spawn")||action.equals("sethome")||action.equals("island")||action.equals("markwood");
        if(args.length!=1&&!(playerTarget&&args.length==2))return false;
        if (action.equals("plan")) {
            if (!sender.hasPermission("vitia.manage")) {
                sender.sendMessage("You do not have permission to inspect Vitia's plan.");
                return true;
            }
            sender.sendMessage(planner.describe());
            return true;
        }
        if (action.equals("memory")) {
            if (!sender.hasPermission("vitia.manage")) {
                sender.sendMessage("You do not have permission to inspect Vitia's memory.");
                return true;
            }
            sender.sendMessage(memory.describe(isActive() ? vitia.getLocation() : null));
            return true;
        }
        if (action.equals("renewal")) {
            sender.sendMessage(isActive() ? renewal.describe() : "Vitia is not loaded.");
            return true;
        }
        if (action.equals("animals")) {
            sender.sendMessage(isActive() ? livestock.describe() : "Vitia is not loaded.");
            if(isActive()){sender.sendMessage(pen.describe(island==null?null:island.site()));sender.sendMessage(herd.describe());}
            return true;
        }
        if (action.equals("cook")) {
            sender.sendMessage(isActive() ? cooking.describe()+" | "+wander.furnaceDescription() : "Vitia is not loaded.");
            return true;
        }
        if (action.equals("farm")) {
            sender.sendMessage(isActive() ? farming.describe() : "Vitia is not loaded.");
            return true;
        }
        if (action.equals("gear")) {
            sender.sendMessage(isActive()?gear.describe()+" | Rod: "+backpack.has(org.bukkit.Material.FISHING_ROD)+" | Bed: "+gear.hasBed(backpack)+" | Iron: "+backpack.count(Material.IRON_INGOT)+" | Sword: "+GearBrain.sword(backpack):"Vitia is not loaded.");
            return true;
        }
        if (action.equals("food")) {
            sender.sendMessage(isActive() ? foraging.describe() + " | Reserve nutrition: " + backpack.foodReserve()
                    + " | " + needs.describe() : "Vitia is not loaded.");
            return true;
        }
        if (action.equals("where")) {
            if (!sender.hasPermission("vitia.manage")) {
                sender.sendMessage("You do not have permission to locate Vitia.");
                return true;
            }
            if (!isActive()) {
                sender.sendMessage("Vitia is not loaded.");
                return true;
            }
            Location pos = vitia.getLocation();
            LifeStore.Point arrival = savedLife.home();
            double distance = Math.hypot(pos.getX() - arrival.x(), pos.getZ() - arrival.z());
            sender.sendMessage(String.format(Locale.ROOT,
                    "Vitia: %s %.1f, %.1f, %.1f | Distance from arrival: %.1f blocks | Mode: %s",
                    pos.getWorld().getName(), pos.getX(), pos.getY(), pos.getZ(), distance,
                    "independent (no radius limit)"));
            return true;
        }
        if (action.equals("house")) {
            if (!sender.hasPermission("vitia.manage")) {
                sender.sendMessage("You do not have permission to inspect the settlement.");
                return true;
            }
            sender.sendMessage(island == null ? "Vitia is not loaded." : island.describe() + " | Planks ready: " + IslandBuilder.plankCount(backpack));
            if(island!=null)sender.sendMessage(estate.describe(island.site()));
            return true;
        }
        if (action.equals("spawnpoint")) {
            if (!sender.hasPermission("vitia.manage")) return true;
            if (savedLife == null) sender.sendMessage("No saved arrival. Use /vitia spawn.");
            else {
                LifeStore.Point spawn=savedLife.home();
                World world=getServer().getWorld(spawn.world());
                sender.sendMessage(String.format(Locale.ROOT,"Respawn point: %s %.1f, %.1f, %.1f",
                        world==null?spawn.world().toString():world.getName(),spawn.x(),spawn.y(),spawn.z()));
            }
            return true;
        }
        if (action.equals("home")) {
            if (!sender.hasPermission("vitia.manage")) {
                sender.sendMessage("You do not have permission to inspect Vitia's home.");
                return true;
            }
            if (savedLife == null) sender.sendMessage("No saved arrival. Use /vitia spawn.");
            else {
                LifeStore.Point home = savedLife.site() != null ? savedLife.site() : savedLife.home();
                World world = getServer().getWorld(home.world());
                sender.sendMessage(String.format(Locale.ROOT, savedLife.site() == null ? "Arrival: %s %.1f, %.1f, %.1f" : "Home: %s %.1f, %.1f, %.1f",
                        world == null ? home.world().toString() : world.getName(), home.x(), home.y(), home.z()));
            }
            return true;
        }
        if (action.equals("craft") || action.equals("crafton") || action.equals("craftoff")) {
            if (!sender.hasPermission("vitia.manage")) {
                sender.sendMessage("You do not have permission to manage crafting.");
                return true;
            }
            if (!action.equals("craft")) crafting.setEnabled(action.equals("crafton"));
            sender.sendMessage(crafting.describe());
            return true;
        }
        if (action.equals("markwood") || action.equals("clearwood") || action.equals("wood")) {
            if (!sender.hasPermission("vitia.manage")) {
                sender.sendMessage("You do not have permission to manage woodwork.");
                return true;
            }
            if (action.equals("wood")) {
                sender.sendMessage(woodwork.describe());
                return true;
            }
            if (action.equals("clearwood")) {
                woodwork.clear();
                sender.sendMessage("Tree task cancelled. Recorded temporary stairs will be dismantled.");
                return true;
            }
            Player player=args.length==2?getServer().getPlayerExact(args[1]):null;
            if (player==null || !isActive() || !player.getWorld().equals(vitia.getWorld())) {
                sender.sendMessage("Use vitia markwood <online-player> while that player aims at a tree.");
                return true;
            }
            Block block = player.getTargetBlockExact(5, FluidCollisionMode.NEVER);
            if (block == null || !woodwork.mark(block, wander)) {
                sender.sendMessage("Aim at an unstripped log in Vitia's world. A natural tree must be selected; finish the active tree first.");
                return true;
            }
            sender.sendMessage("Vitia: Tree selected. Pending work: " + woodwork.count());
            return true;
        }
        if (action.equals("inventory")) {
            sender.sendMessage(backpack.describe());
            return true;
        }
        if (action.equals("needs")) {
            sender.sendMessage(isActive() && needs != null ? needs.describe() : "Vitia is not loaded.");
            return true;
        }
        if (action.equals("look")) {
            if (!sender.hasPermission("vitia.manage")) {
                sender.sendMessage("You do not have permission to inspect Vitia.");
                return true;
            }
            sender.sendMessage(!isActive() ? "Vitia is not loaded." : perception == null
                    ? "Vitia is still observing." : perception.describe());
            return true;
        }
        if (action.equals("repair")) {
            if(!sender.hasPermission("vitia.manage"))return true;
            sender.sendMessage(repair.describe());return true;
        }
        if (action.equals("mine")) {
            if(!sender.hasPermission("vitia.manage"))return true;
            sender.sendMessage(mine.describe());return true;
        }
        if (action.equals("storage")) {
            if(!sender.hasPermission("vitia.manage"))return true;
            if(!isActive()){sender.sendMessage("Vitia is not loaded.");return true;}
            sender.sendMessage(wander.storageDescription());sender.sendMessage(estate.describe(island==null?null:island.site()));return true;
        }
        if (action.equals("workshop")) {
            if(!sender.hasPermission("vitia.manage"))return true;
            if(!isActive()){sender.sendMessage("Vitia is not loaded.");return true;}
            sender.sendMessage(wander.workshopDescription());sender.sendMessage(crafting.describe());
            sender.sendMessage(crafting.equipmentDescription(backpack));
            sender.sendMessage(wander.furnaceDescription());sender.sendMessage(wander.storageDescription());sender.sendMessage(estate.describe(island==null?null:island.site()));return true;
        }
        if (action.equals("landscape")) {
            if(!sender.hasPermission("vitia.manage"))return true;
            if(!isActive()){sender.sendMessage("Vitia is not loaded.");return true;}
            sender.sendMessage(wander.landscapeDescription());
            sender.sendMessage(gear.describe()+" | Bamboo: "+backpack.count(Material.BAMBOO)+" | Sticks: "+backpack.count(Material.STICK));return true;
        }
        if (action.equals("nav")) {
            if(!sender.hasPermission("vitia.manage"))return true;
            if(!isActive()){sender.sendMessage("Vitia is not loaded.");return true;}
            sender.sendMessage(wander.rescueDescription(vitia.getLocation()));
            sender.sendMessage(wander.decisionDescription());
            sender.sendMessage(wander.surveyDescription());
            sender.sendMessage(wander.pocketDescription());
            sender.sendMessage(repair.describe());
            sender.sendMessage(needs.describe()+" | Food reserve: "+backpack.foodReserve()+"/"+SurvivalNeeds.FOOD_RESERVE);
            return true;
        }
        if(action.equals("report")){
            if(!sender.hasPermission("vitia.manage"))return true;
            exportReport(sender);return true;
        }
        if (action.equals("debug")) {
            if(!sender.hasPermission("vitia.manage"))return true;
            if(!isActive()){sender.sendMessage("Vitia is not loaded.");return true;}
            sender.sendMessage(wander.decisionDescription());
            sender.sendMessage(wander.physicsDescription(vitia));
            sender.sendMessage(wander.nightDescription());
            sender.sendMessage(wander.emergencyDescription());
            sender.sendMessage("Life: deaths this session="+sessionDeaths+" | Last death="+lastDeath+" | Last damage="+lastDamage);
            sender.sendMessage(wander.diagnostics()+" | Goal: "+planner.active());
            sender.sendMessage(terrain.describe());
            sender.sendMessage("Deaths this session: "+sessionDeaths+" | Last recorded death cause: "+lastDeath);
            sender.sendMessage(needs.describe()+" | Food reserve: "+backpack.foodReserve()+"/"+SurvivalNeeds.FOOD_RESERVE);
            sender.sendMessage(foraging.describe()+" | "+gear.describe());
            sender.sendMessage(gear.defenseDescription());
            sender.sendMessage("Rod: "+backpack.has(Material.FISHING_ROD)+" | String: "+backpack.count(Material.STRING));
            sender.sendMessage(memory.describe(vitia.getLocation()));
            sender.sendMessage(wander.rescueDescription(vitia.getLocation()));
            return true;
        }
        if (action.equals("status")) {
            sender.sendMessage(isActive() ? "Vitia is present. State: " + wander.state() + " | " + needs.describe() : savedLife != null ? (savedLife.respawning() ? "Vitia died; waiting to respawn at the original arrival point." : "Vitia has a saved home; waiting for safe restoration.") : "Vitia is not loaded.");
            return true;
        }
        if (!action.equals("spawn") && !action.equals("remove")
                && !action.equals("pause") && !action.equals("resume") && !action.equals("sethome") && !action.equals("island")) {
            return false;
        }
        if (!sender.hasPermission("vitia.manage")) {
            sender.sendMessage("You do not have permission to manage Vitia.");
            return true;
        }
        if (action.equals("pause") || action.equals("resume")) {
            if (!isActive()) {
                sender.sendMessage("Vitia is not loaded.");
                return true;
            }
            boolean previous = wander.isPaused();
            wander.setPaused(action.equals("pause"));
            if (!saveLife()) {
                wander.setPaused(previous);
                sender.sendMessage("Cannot save pause state; check server logs.");
                return true;
            }
            woodwork.interrupt();
            foraging.interrupt();
            farming.interrupt();
            cooking.interrupt();
            livestock.interrupt();
            renewal.interrupt();
            memory.interrupt();
            sender.sendMessage("Vitia: " + (action.equals("pause") ? "I will stay here." : "I will explore."));
            return true;
        }
        if (action.equals("remove")) {
            if (!lifeStore.save(null)) {
                sender.sendMessage("Cannot disable auto-spawn; check server logs.");
                return true;
            }
            savedLife = null;
            removeVitia();
            sender.sendMessage("Vitia removed; automatic restoration disabled. Backpack kept.");
            return true;
        }
        Player player=args.length==2?getServer().getPlayerExact(args[1]):null;
        if(player==null&&(action.equals("island")||action.equals("sethome")||savedLife==null)){
            sender.sendMessage("Specify an online player: vitia "+action+" <player>.");
            return true;
        }
        if (action.equals("island")) {
            if (savedLife != null && savedLife.island()) {
                sender.sendMessage("Vitia already has a settlement. Use /vitia sethome to relocate him.");
                return true;
            }
            chooseHome(player);
            return true;
        }
        if (action.equals("sethome") || savedLife == null) {
            chooseHome(player);
            return true;
        }
        if (isActive()) {
            sender.sendMessage("Vitia is already present. Use /vitia sethome to relocate and start a new settlement.");
            return true;
        }
        restoreLife();
        sender.sendMessage(isActive() ? "Vitia restored." : "Cannot restore safely; use /vitia sethome.");
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLogBreak(BlockBreakEvent event) {
        woodwork.forget(event.getBlock());
        repair.forget(event.getBlock());
        if(war!=null)war.changed(event.getBlock());
        if(war!=null&&island!=null&&island.defensiveTerritory(event.getBlock().getLocation())&&gear.remembersEnemy(event.getPlayer())){
            war.attack();repair.capture(java.util.List.of(event.getBlock()),island.site());island.damageDetected();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLogPlace(BlockPlaceEvent event) {
        woodwork.forget(event.getBlockPlaced());
        repair.forget(event.getBlockPlaced());
        if(war!=null){war.changed(event.getBlockPlaced());observeEnemyBed(event.getPlayer(),event.getBlockPlaced());}
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onEnemyBed(org.bukkit.event.player.PlayerBedEnterEvent event){
        if(event.getBedEnterResult()==org.bukkit.event.player.PlayerBedEnterEvent.BedEnterResult.OK)observeEnemyBed(event.getPlayer(),event.getBed());
    }
    private void observeEnemyBed(Player player,Block block){
        if(war==null||!canGive(player)||!(block.getBlockData() instanceof org.bukkit.block.data.type.Bed))return;
        boolean intrusion=island!=null&&island.defensiveTerritory(block.getLocation());
        if(intrusion||near(player,16)&&vitia.hasLineOfSight(player))war.observeBed(player.getUniqueId(),block,intrusion,gear.raidEnemy(player.getUniqueId()));
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onCreeperExplosion(org.bukkit.event.entity.EntityExplodeEvent event){
        if(repair==null||savedLife==null||!(event.getEntity() instanceof org.bukkit.entity.Creeper))return;
        Location home=savedLife.site()!=null?savedLife.site().resolve(getServer()):savedLife.home().resolve(getServer());
        repair.capture(event.blockList().stream().filter(b->!woodwork.ownsSupport(b.getLocation())).toList(),home);
        if(mine!=null){
            boolean nearBody=isActive()&&vitia.getWorld().equals(event.getLocation().getWorld())
                    &&vitia.getLocation().distanceSquared(event.getLocation())<=24*24;
            if(mine.noteBlast(event.getLocation(),event.blockList(),home,nearBody)&&wander!=null)wander.invalidateBlastRoutes();
        }
        if(island!=null)island.damageDetected();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAnimalDeath(EntityDeathEvent event) {
        if(vitia!=null && event.getEntity().getUniqueId().equals(vitia.getUniqueId())) {
            // Backpack is the authoritative inventory; displayed equipment must not duplicate.
            event.getDrops().clear();
            event.setDroppedExp(0);
            return;
        }
        if (!coreExclusive && isActive()) {
            livestock.collectDeath(event, backpack);
            gear.collectDeath(event, backpack);
            foraging.collectDeath(event, backpack);
        }
    }

    private static final EquipmentSlot[] ARMOR_SLOTS={EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};

    private void syncEquipment(){
        if(!isActive()||vitia.getEquipment()==null)return;
        var eq=vitia.getEquipment();
        String state=wander.state();
        Material heldType=null;
        if(state.equals("clearing path"))heldType=wander.pathTool();
        else if(state.startsWith("landscaping:"))heldType=wander.landscapeTool();
        else if(state.equals("tilling garden soil"))heldType=CraftingBrain.bestTool(backpack,"HOE");
        else if(state.equals("gathering wood")||state.contains("forest")||state.equals("gathering independent charcoal timber")||state.contains("tree stairs")||state.equals("collected wood")||state.equals("approaching wood"))heldType=CraftingBrain.bestTool(backpack,"AXE");
        else if(state.startsWith("mining "))heldType=state.matches("mining (GRASS_BLOCK|DIRT|COARSE_DIRT|ROOTED_DIRT|PODZOL|MOSS_BLOCK|SAND|RED_SAND|GRAVEL|CLAY)")?CraftingBrain.bestTool(backpack,"SHOVEL"):CraftingBrain.bestTool(backpack,"PICKAXE");
        else if(state.startsWith("excavating horizontal tunnel")||state.startsWith("collecting visible cave ore")||state.startsWith("mined ")||state.contains("mine stair")||state.contains("deep route")||state.contains("deep exploration")||state.contains("underground area")||state.contains("underground branch")||state.equals("leaving mine")||state.contains("side passage")||state.contains("mine entrance"))
            heldType=CraftingBrain.bestTool(backpack,"PICKAXE");
        else if(state.equals("leveling garden soil")||state.contains("grade terrain"))heldType=CraftingBrain.bestTool(backpack,"SHOVEL");
        else if(state.startsWith("harvest"))heldType=CraftingBrain.bestTool(backpack,"HOE");
        else if(state.equals("fishing with rod"))heldType=Material.FISHING_ROD;
        else if(state.equals("defending with sword")||state.startsWith("fighting hostile:")||state.equals("fighting spider for string")||state.equals("hunting sheep for wool"))
            heldType=GearBrain.sword(backpack);
        // Keep a real carried tool visible between jobs rather than replacing
        // it with AIR on every walking/rest state. No synthetic equipment.
        if(heldType==null&&!state.equals("defending unarmed")&&!state.equals("paused")&&mine!=null&&island!=null&&mine.inMine(island.site(),vitia.getLocation()))heldType=CraftingBrain.bestTool(backpack,"PICKAXE");
        if(heldType==null&&!state.equals("defending unarmed")&&!state.equals("paused")){
            heldType=GearBrain.sword(backpack);
            if(heldType==null)heldType=CraftingBrain.bestTool(backpack,"PICKAXE");
            if(heldType==null)heldType=CraftingBrain.bestTool(backpack,"AXE");
        }
        Material lure=wander.herdFeed();
        if(state.startsWith("herding ")&&lure!=null&&backpack.count(lure)>0)heldType=lure;
        ItemStack held=heldType==null?null:state.startsWith("herding ")&&heldType==lure?new ItemStack(lure,1):backpack.tool(heldType);
        ItemStack desired=held==null?new ItemStack(Material.AIR):held;
        if(!desired.equals(eq.getItemInMainHand()))eq.setItemInMainHand(desired);
        ItemStack shield=backpack.tool(Material.SHIELD);
        ItemStack offhand=shield==null?new ItemStack(Material.AIR):shield;
        if(!offhand.equals(eq.getItemInOffHand()))eq.setItemInOffHand(offhand);
        for(EquipmentSlot slot:ARMOR_SLOTS){
            Material type=DefensePolicy.bestArmor(slot,backpack::has);
            ItemStack item=type==null?null:backpack.tool(type);
            ItemStack armor=item==null?new ItemStack(Material.AIR):item;
            if(!armor.equals(eq.getItem(slot)))eq.setItem(slot,armor);
        }
    }

    // Observe attack intent even if normal damage is cancelled. This is
    // diagnostic/flight only, and does not change the event or damage rules.
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=false)
    public void onVitiaAttackAttempt(io.papermc.paper.event.player.PrePlayerAttackEntityEvent event){
        if(vitia==null||!event.getAttacked().getUniqueId().equals(vitia.getUniqueId()))return;
        Player player=event.getPlayer();
        if(player.getGameMode()!=org.bukkit.GameMode.SPECTATOR&&near(player,4.0))gear.recordAttempt(player);
    }

    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void onVitiaGuard(org.bukkit.event.entity.EntityDamageByEntityEvent event){
        if(coreExclusive||!isActive()||wander==null||wander.isPaused()||!event.getEntity().getUniqueId().equals(vitia.getUniqueId())||event.getFinalDamage()<=0)return;
        if(event.getCause()!=EntityDamageEvent.DamageCause.ENTITY_ATTACK)return;
        if(event.getDamager() instanceof org.bukkit.entity.LivingEntity attacker){
            int reactiveBefore=gear.reactiveShieldBlocks();
            double before=event.getFinalDamage();
            if(gear.guardHit(vitia,backpack,attacker)){
                event.setDamage(event.getDamage()*DefensePolicy.SHIELD_DAMAGE_FACTOR);
                guardedHitsSession++;
                reactiveGuardsSession+=gear.reactiveShieldBlocks()-reactiveBefore;
                guardDamageReduced+=Math.max(0,before-event.getFinalDamage());
            }
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onVitiaDamage(EntityDamageEvent event){
        if(vitia==null||!event.getEntity().getUniqueId().equals(vitia.getUniqueId())||event.getFinalDamage()<=0)return;
        if(intelligenceOutbox!=null&&intelligenceOutbox.enabled()){
            observedDamageEvents++;
            if(observedDamageEvents>1)pendingImpact=null;
        }
        lastDamage=event.getCause().name();lastAttackerType="none";lastPlayerDamager=null;
        // The backpack is authoritative. Approximate wear: one point per positive combat hit.
        if(!(event instanceof org.bukkit.event.entity.EntityDamageByEntityEvent hit))return;
        Entity damager=hit.getDamager();
        if(damager instanceof org.bukkit.entity.Projectile projectile && projectile.getShooter() instanceof Entity shooter)damager=shooter;
        lastAttackerType=damager.getType().name();
        if(intelligenceOutbox!=null&&intelligenceOutbox.enabled()&&observedDamageEvents==1){
            double before=vitia.getHealth(),expected=Math.min(before,event.getFinalDamage());
            if(Double.isFinite(expected)&&expected>0&&before<=20)
                pendingImpact=new PendingImpact(vitia.getUniqueId(),lastAttackerType,before,expected);
        }
        if(damager instanceof Player player){
            lastPlayerDamager=player.getUniqueId();playerDamageHits++;playerDamageTaken+=event.getFinalDamage();
        }
        if(damager instanceof org.bukkit.entity.LivingEntity attacker && !attacker.getUniqueId().equals(vitia.getUniqueId()))gear.recordAttack(attacker);
        if(damager instanceof Player&&war!=null&&island!=null&&island.site()!=null&&vitia.getWorld().equals(island.site().getWorld())
                &&vitia.getLocation().distanceSquared(island.site())<=16*16)war.attack();
        var equipment=vitia.getEquipment();
        if(equipment!=null)for(EquipmentSlot slot:ARMOR_SLOTS){
            ItemStack equipped=equipment.getItem(slot);
            if(equipped==null)continue;
            Material worn=equipped.getType();
            if(DefensePolicy.isArmor(slot,worn)&&backpack.has(worn))backpack.useTool(worn,null);
        }
    }

    private boolean canGive(Player player) {
        return player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE;
    }

    private boolean near(Player player, double distance) {
        return isActive() && player.getWorld().equals(vitia.getWorld())
                && player.getLocation().distanceSquared(vitia.getLocation()) <= distance * distance;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGiftDrop(PlayerDropItemEvent event) {
        if(coreExclusive)return;
        Player player=event.getPlayer();
        if(!canGive(player)||!near(player,5.0)||droppedGifts.size()>=64)return;
        // An ordinary thrown item, not an instruction or forced gift.
        droppedGifts.put(event.getItemDrop().getUniqueId(),System.currentTimeMillis()+30_000);
    }

    private void socialChat(String message){
        long now=System.currentTimeMillis();
        if(!isActive()||now<nextSocialChat)return;
        boolean sent=false;
        for(Player player:vitia.getWorld().getPlayers())if(near(player,20)){
            player.sendMessage(Component.text("<Vitia> "+message));sent=true;
        }
        if(sent){nextSocialChat=now+25000;socialMessages++;}
    }

    private void collectGifts() {
        long now=System.currentTimeMillis();
        droppedGifts.values().removeIf(expiry->expiry<=now);
        if(droppedGifts.isEmpty())return;
        for(Entity entity:vitia.getNearbyEntities(1.5,1.5,1.5)){
            if(!(entity instanceof Item item)||!item.isValid()||item.isDead()
                    ||!droppedGifts.containsKey(item.getUniqueId())||item.getPickupDelay()>0
                    ||item.getLocation().distanceSquared(vitia.getLocation())>2.25
                    ||item.getOwner()!=null&&!item.getOwner().equals(vitia.getUniqueId())
                    ||!vitia.hasLineOfSight(item))continue;
            ItemStack stack=item.getItemStack();Material m=stack.getType();
            int nutrition=stack.hasItemMeta()?0:SurvivalNeeds.nutrition(m);
            int n=SocialPickupPolicy.desired(m.name(),nutrition,backpack.foodReserve(),backpack.count(m),
                    backpack.has(m),stack.getAmount(),backpack.usedSlots());
            // Only take a useful quantity; the remaining real items stay on the ground.
            if(n<=0){
                droppedGifts.remove(item.getUniqueId());socialDeclined++;
                socialDecision="left unnecessary "+m.name()+" on ground";
                socialChat("I don't need that right now.");continue;
            }
            ItemStack accepted=stack.clone();accepted.setAmount(n);
            if(!backpack.add(accepted)){
                droppedGifts.remove(item.getUniqueId());socialDeclined++;
                socialDecision="could not fit "+m.name()+"; left on ground";continue;
            }
            droppedGifts.remove(item.getUniqueId());
            if(n==stack.getAmount())item.remove();
            else{ItemStack remaining=stack.clone();remaining.setAmount(stack.getAmount()-n);item.setItemStack(remaining);}
            socialAccepted+=n;socialDecision="picked up "+m.name()+" x"+n;
            socialChat("Thanks, I can use that.");break;
        }
    }

    private void discardSocialSurplus(){
        long now=System.currentTimeMillis();
        if(now<nextSocialDiscard||backpack.usedSlots()<25||!wander.canStand(vitia.getLocation()))return;
        nextSocialDiscard=now+60000;
        for(ItemStack item:backpack.snapshot()){
            Material m=item.getType();
            if(item.hasItemMeta()||!SocialPickupPolicy.discard(m.name(),backpack.count(m),item.getAmount(),backpack.usedSlots()))continue;
            ItemStack removed=backpack.takeExact(item,item.getAmount());
            if(removed==null)return;
            Item dropped=vitia.getWorld().dropItemNaturally(vitia.getLocation(),removed);
            dropped.setPickupDelay(40);dropped.setThrower(vitia.getUniqueId());
            socialDiscarded+=removed.getAmount();socialDecision="discarded spare "+m.name()+" x"+removed.getAmount();
            socialChat("I need to make some room in my backpack.");return;
        }
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onNearbyChat(AsyncPlayerChatEvent event){
        if(coreExclusive)return;
        String message=event.getMessage().toLowerCase(Locale.ROOT);
        if(!message.contains("vitia")&&!message.contains("вітя")&&!message.contains("вітія"))return;
        UUID id=event.getPlayer().getUniqueId();
        getServer().getScheduler().runTask(this,()->{
            Player player=getServer().getPlayer(id);
            if(player!=null&&isActive()&&wander!=null&&!wander.isPaused()&&near(player,12)){
                socialChat(needs!=null&&needs.food()<12?"I'm looking for food.":"Hello! I'm busy with my work.");
            }
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        // No right-click feeding, inventory transfer, or hidden interaction UI.
        if(isActive()&&event.getRightClicked().getUniqueId().equals(vitia.getUniqueId()))event.setCancelled(true);
    }
}
