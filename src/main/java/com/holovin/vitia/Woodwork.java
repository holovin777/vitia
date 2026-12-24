package com.holovin.vitia;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/** Finish a connected natural log cluster and dismantle only our recorded temporary stairs. */
final class Woodwork {
    private static final int LIMIT=384, MAX_RISE=16;
    static final List<Material> LOG_TYPES=java.util.Arrays.stream(Material.values()).filter(Woodwork::log).toList();
    static final List<Material> BOARD_TYPES=java.util.Arrays.stream(Material.values()).filter(m->m.name().endsWith("_PLANKS")).toList();
    static Material carried(Backpack bag,List<Material> types){
        for(Material m:types)if(bag.count(m)>0)return m;
        return null;
    }
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private record Pos(UUID world,int x,int y,int z){
        static Pos of(Location p){return new Pos(p.getWorld().getUID(),p.getBlockX(),p.getBlockY(),p.getBlockZ());}
        Pos add(int dx,int dy,int dz){return new Pos(world,x+dx,y+dy,z+dz);}
        World w(){return Bukkit.getWorld(world);}
        boolean loaded(){World w=w();return w!=null&&y>=w.getMinHeight()&&y<w.getMaxHeight()&&w.isChunkLoaded(x>>4,z>>4);}
        Block block(){return w().getBlockAt(x,y,z);}
        Location cell(){return new Location(w(),x+.5,y,z+.5);}
        Location center(){return cell().add(0,.5,0);}
        String encode(){return world+","+x+","+y+","+z;}
        static Pos parse(String s){
            String[] a=s.split(",",-1);if(a.length!=4)throw new IllegalArgumentException("wood position");
            int x=Integer.parseInt(a[1]),y=Integer.parseInt(a[2]),z=Integer.parseInt(a[3]);
            if(Math.abs((long)x)>30_000_000||Math.abs((long)z)>30_000_000||Math.abs((long)y)>4096)throw new IllegalArgumentException("wood bounds");
            return new Pos(UUID.fromString(a[0]),x,y,z);
        }
    }
    private record Stair(Pos base,int dx,int dz,int rise){
        Pos stand(int n){return base.add(dx*n,n,dz*n);}
        Pos upper(int n){return stand(n).add(0,-1,0);}
        Pos lower(int n){return stand(n).add(0,-2,0);}
        String encode(){return base.encode()+","+dx+","+dz+","+rise;}
        static Stair parse(String s){
            String[] a=s.split(",",-1);if(a.length!=7)throw new IllegalArgumentException("stair record");
            int dx=Integer.parseInt(a[4]),dz=Integer.parseInt(a[5]),rise=Integer.parseInt(a[6]);
            if(Math.abs(dx)+Math.abs(dz)!=1||rise<1||rise>MAX_RISE)throw new IllegalArgumentException("stair shape");
            return new Stair(Pos.parse(String.join(",",a[0],a[1],a[2],a[3])),dx,dz,rise);
        }
    }
    private final Map<Pos,Material> logs=new LinkedHashMap<>(),supports=new LinkedHashMap<>(),supplyLogs=new LinkedHashMap<>();
    private int supplyHarvested,supplyProjects;
    private boolean supplyUnavailable;
    int supplyProjects(){return supplyProjects;}
    int supplyHarvested(){return supplyHarvested;}
    private Location supplyStand;
    private final java.util.Set<Pos> triedSupplyStands=new java.util.HashSet<>();
    private int supplyStandRejections;
    private long supplyStandDeadline,nextSupplyAccess;
    private int supplyAccessAttempts,supplyStandPlans,supplyStandEdits,supplyVisibleCuts,supplyRejectedTrees;
    private String supplyBlocker="not evaluated";
    private long nextGroundProbe;
    private int groundChecks,groundPlans,groundCuts,retainedCuts;
    private Pos groundTarget;
    private String cleanupBlocker="not evaluated";
    boolean committedTimber(){
        return supplyTarget!=null&&System.currentTimeMillis()<supplyDeadline
                &&(supplyLogs.containsKey(supplyTarget)||canSupplyRetainedTree()&&logs.containsKey(supplyTarget)&&supplyStand!=null);
    }
    private boolean canSupplyRetainedTree(){
        return !logs.isEmpty()&&constructionMaterial==null&&reclaimMaterial==null
                &&(stair==null&&supports.isEmpty()||recoveringStairs());
    }
    boolean supplyUnavailable(){return supplyUnavailable;}
    private final Map<Pos,Long> supplyDeferred=new LinkedHashMap<>();
    private void deferSupply(Pos p){if(supplyDeferred.size()>=384)supplyDeferred.remove(supplyDeferred.keySet().iterator().next());supplyDeferred.put(p,System.currentTimeMillis()+180000);}
    private long nextSupplyScan,supplyDeadline,lastSupplyScan;
    private Location supplyScanOrigin;
    private record SupplySector(UUID world,int x,int z){}
    private final Map<SupplySector,Long> supplySectors=new LinkedHashMap<>();
    private int supplyAreaDeferrals;
    private SupplySector supplySector(Pos p){return new SupplySector(p.world,Math.floorDiv(p.x,16),Math.floorDiv(p.z,16));}
    private boolean supplyAreaDeferred(Pos p,long now){return supplySectors.getOrDefault(supplySector(p),0L)>now;}
    void deferSupplyArea(Location here){
        long now=System.currentTimeMillis();Pos origin=Pos.of(here);
        supplySectors.values().removeIf(t->t<=now);
        for(Pos p:new ArrayList<>(supplyLogs.keySet())){
            if(!p.world.equals(origin.world))continue;
            if(supplySectors.size()>=64)supplySectors.remove(supplySectors.keySet().iterator().next());
            supplySectors.put(supplySector(p),now+900000);
        }
        if(supplySectors.size()>=64)supplySectors.remove(supplySectors.keySet().iterator().next());
        supplySectors.put(supplySector(origin),now+900000);
        supplyLogs.clear();supplyTarget=null;supplyStand=null;supplyUnavailable=true;dirty=true;save();interrupt();supplyAreaDeferrals++;
    }
    void deferCurrentSupply(){
        if(supplyTarget!=null){deferSupply(supplyTarget);supplyLogs.remove(supplyTarget);dirty=true;save();}
        supplyTarget=null;supplyStand=null;interrupt();nextSupplyScan=0;
    }
    private Pos supplyTarget;
    private double supplyDistance=Double.POSITIVE_INFINITY;
    private final Map<Pos,Long> deferred=new LinkedHashMap<>();
    private final Path file;
    private final Logger logger;
    private boolean readable=true,dirty,cleaning,started;
    private Stair stair;
    private Pos working,stairTarget;
    private Material activeAxe, constructionMaterial,reclaimMaterial;
    private String reclaimBlocker="not evaluated";
    private int pillarReclaimed;
    String reclaimBlocker(){return reclaimBlocker;}
    private int constructionPlaced;
    private int progress,harvested,trees,placed,reclaimed,retry;
    private long nextEdit,cleanupRetry;
    private int sideRecoveryAttempts,blockedStairRecoveries,alternateLogs,buriedSupports;
    private long nextAlternateTree;
    int projectProgress(){return harvested+trees+placed+reclaimed;}
    String projectPhase(){return state;}
    boolean constructionActive(){return readable&&(constructionMaterial!=null||reclaimMaterial!=null)&&stair!=null;}
    boolean recoveringStairs(){return readable&&cleaning&&stair!=null;}
    boolean cleanupDeferred(){return recoveringStairs()&&System.currentTimeMillis()<cleanupRetry;}
    private String state="idle";

    Woodwork(Path file,Logger logger){this.file=file;this.logger=logger;load();}
    private static boolean log(Material m){return m.name().endsWith("_LOG")&&!m.name().startsWith("STRIPPED_");}
    private static boolean leaves(Block b){return Tag.LEAVES.isTagged(b.getType())&&b.getBlockData() instanceof Leaves l&&!l.isPersistent();}
    private static boolean supportMaterial(Material m){
        return m==Material.DIRT||m==Material.COARSE_DIRT||MaterialEconomy.stone(m)||m.name().endsWith("_PLANKS");
    }
    private static boolean floor(Block b){return b.getType().isOccluding()&&!b.getType().hasGravity()&&!b.isLiquid();}
    boolean ownsSupport(Location p){return supports.containsKey(Pos.of(p));}
    boolean isDeferred(Block b){return deferred.getOrDefault(Pos.of(b.getLocation()),0L)>System.currentTimeMillis();}
    private void defer(Pos p){if(deferred.size()>=256)deferred.remove(deferred.keySet().iterator().next());deferred.put(p,System.currentTimeMillis()+15000);}
    private static boolean editable(Pos p,WanderController nav){
        return p.loaded()&&p.w().getWorldBorder().isInside(p.center())&&nav.mineEditAllowed(p.block());
    }
    boolean mark(Block block,WanderController nav){return mark(block,nav,false);}
    boolean markSupply(Block block,WanderController nav){return mark(block,nav,true);}
    boolean supplyCandidate(Block block,Location here,WanderController nav){
        Pos p=Pos.of(block.getLocation());
        return !alreadyQueued(block)&&!isDeferred(block)&&!supplyAreaDeferred(p,System.currentTimeMillis())&&supplyDeferred.getOrDefault(p,0L)<=System.currentTimeMillis()
                &&editable(p,nav)&&(near(p,here.clone().add(0,1.62,0),false)||!supplyStands(p,here,nav).isEmpty());
    }
    boolean alreadyQueued(Block block){Pos p=Pos.of(block.getLocation());return logs.containsKey(p)||supplyLogs.containsKey(p);}
    private boolean mark(Block block,WanderController nav,boolean supply){
        Pos seed=Pos.of(block.getLocation());Material species=block.getType();
        if(!readable||!log(species)||!editable(seed,nav)||isDeferred(block))return false;
        if(supply&&(logs.containsKey(seed)||supplyAreaDeferred(seed,System.currentTimeMillis())||supplyDeferred.getOrDefault(seed,0L)>System.currentTimeMillis())||!supply&&supplyLogs.containsKey(seed))return false;
        Map<Pos,Material> target=supply?supplyLogs:logs;
        if(target.containsKey(seed))return true;
        if(supply&&!supplyLogs.isEmpty())return false;
        boolean alternate=cleaning&&stair!=null&&constructionMaterial==null&&logs.size()<32;
        if(!supply&&!alternate&&(!logs.isEmpty()||!supports.isEmpty()||stair!=null))return false;
        // Follow actual connected same-species logs, including diagonal branches.
        // Require natural leaves or a soil-rooted trunk, not an arbitrary wooden wall.
        ArrayDeque<Pos> queue=new ArrayDeque<>();Set<Pos> seen=new HashSet<>();
        Map<Pos,Material> found=new LinkedHashMap<>();queue.add(seed);seen.add(seed);
        boolean natural=false;
        while(!queue.isEmpty()&&found.size()<LIMIT){
            Pos p=queue.removeFirst();
            if(!editable(p,nav)||p.block().getType()!=species)continue;
            found.put(p,species);
            Pos below=p.add(0,-1,0);
            if(below.loaded()&&Set.of(Material.GRASS_BLOCK,Material.DIRT,Material.COARSE_DIRT,Material.PODZOL,Material.ROOTED_DIRT,Material.MOSS_BLOCK,Material.MUD).contains(below.block().getType()))natural=true;
            for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++){
                if(dx==0&&dy==0&&dz==0)continue;
                Pos q=p.add(dx,dy,dz);
                if(!q.loaded()||Math.abs(q.x-seed.x)>12||Math.abs(q.z-seed.z)>12||Math.abs(q.y-seed.y)>40)continue;
                if(leaves(q.block()))natural=true;
                if(q.block().getType()==species&&seen.add(q))queue.add(q);
            }
        }
        if(found.isEmpty()||!natural){if(supply)supplyRejectedTrees++;defer(seed);state="not a verified natural tree";return false;}
        var added=new ArrayList<Pos>();
        var ordered=new ArrayList<>(found.entrySet());
        if(supply)ordered.sort(Comparator.comparingInt(en->en.getKey().y));
        for(var en:ordered){
            if(target.size()>=(supply?64:LIMIT))break;
            if(!target.containsKey(en.getKey())&&!(supply?logs:supplyLogs).containsKey(en.getKey())){target.put(en.getKey(),en.getValue());added.add(en.getKey());}
        }
        if(added.isEmpty())return false;
        if(!alternate&&!supply)started=false;
        state=supply?"independent supply tree queued":alternate?"alternate natural tree queued":"tree selected";dirty=true;
        if(!save()){for(Pos q:added)target.remove(q);return false;}
        if(supply){supplyProjects++;supplyUnavailable=false;}return true;
    }
    void forget(Block b){
        Pos p=Pos.of(b.getLocation());
        if(logs.remove(p)!=null||supplyLogs.remove(p)!=null){dirty=true;if(p.equals(working))interrupt();}
        if(supports.remove(p)!=null){dirty=true;cleaning=true;}
        if(constructionMaterial!=null&&p.equals(stairTarget)){cleaning=true;dirty=true;}
        if(dirty)save();
    }
    // Explicit cancellation only. A scaffold is still dismantled instead of forgotten.
    void clear(){
        logs.clear();supplyLogs.clear();supplyTarget=null;supplyDeferred.clear();supplyUnavailable=false;deferred.clear();interrupt();retry=0;started=false;constructionMaterial=null;cleaning=stair!=null||!supports.isEmpty();dirty=true;save();
    }
    boolean localTo(Location home,int radius){
        if(home==null)return false;
        for(Pos p:logs.keySet())if(!p.world.equals(home.getWorld().getUID())||p.cell().distanceSquared(home)>radius*radius)return false;
        return stair==null||stair.base.world.equals(home.getWorld().getUID())&&stair.base.cell().distanceSquared(home)<=radius*radius;
    }
    int count(){return logs.size()+supports.size()+(stair!=null?1:0);}
    boolean finishing(){return started||stair!=null||!supports.isEmpty();}
    String describe(){return "Wood: "+state+" | Remaining tree logs: "+logs.size()+" | Harvested: "+harvested+" | Trees completed: "+trees+
            " | Temporary blocks: "+supports.size()+" | Placed/recovered: "+placed+"/"+reclaimed+" | Cleaning: "+cleaning+
            " | Scaffold placements: "+constructionPlaced+" | Pillar stair recoveries: "+pillarReclaimed+" | Pillar access: "+reclaimBlocker+" | Project: "+(reclaimMaterial!=null?"pillar recovery":constructionMaterial==null?"tree/cleanup":constructionMaterial.name())+" | Stair base: "+(stair==null?"none":stair.base.x+","+stair.base.y+","+stair.base.z)
            +" | Stair target: "+(stairTarget==null?"none":stairTarget.x+","+stairTarget.y+","+stairTarget.z)
            +" | Side recovery attempts: "+sideRecoveryAttempts+" | Blocked recoveries: "+blockedStairRecoveries
            +" | Buried supports retained: "+buriedSupports+" | Stair cleanup blocker: "+cleanupBlocker
            +" | Ground timber checks/plans/cuts: "+groundChecks+"/"+groundPlans+"/"+groundCuts
            +" | Retained tree supply cuts: "+retainedCuts
            +" | Supply projects: "+supplyProjects+" | Supply logs pending: "+supplyLogs.size()+" | Supply logs harvested: "+supplyHarvested+" | Supply area deferrals: "+supplyAreaDeferrals+" | Timber stand plans/edits/log cuts/rejected trees: "+supplyStandPlans+"/"+supplyStandEdits+"/"+supplyVisibleCuts+"/"+supplyRejectedTrees+" | Timber blocker: "+supplyBlocker+" | Supply stand: "+(supplyStand==null?"none":supplyStand.getBlockX()+","+supplyStand.getBlockY()+","+supplyStand.getBlockZ())+" | Timber stand rejections: "+supplyStandRejections+" | Alternate logs harvested: "+alternateLogs+" | Cleanup retry ms: "+Math.max(0,cleanupRetry-System.currentTimeMillis())
            +" | Work: "+(working==null?"none":working.x+","+working.y+","+working.z)+" | Axe: "+(activeAxe==null?"hand":activeAxe)+(readable?"":" | Journal unavailable");}
    void interrupt(){working=null;progress=0;activeAxe=null;}
    boolean onStair(Location here){
        if(stair==null||!stair.base.world.equals(here.getWorld().getUID()))return false;
        Pos p=Pos.of(here);
        for(int i=1;i<=stair.rise;i++)if(stair.stand(i).equals(p)&&supports.containsKey(stair.upper(i)))return true;
        return false;
    }
    private boolean near(Pos p,Location eye,boolean place){
        if(!p.loaded()||!p.world.equals(eye.getWorld().getUID()))return false;
        var d=p.center().toVector().subtract(eye.toVector());double dist=d.length();
        if(dist<.01||dist>3.1)return false;
        World w=eye.getWorld();
        for(int x=Math.min(p.x,eye.getBlockX())>>4;x<=Math.max(p.x,eye.getBlockX())>>4;x++)
            for(int z=Math.min(p.z,eye.getBlockZ())>>4;z<=Math.max(p.z,eye.getBlockZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,d.normalize(),dist,FluidCollisionMode.NEVER,true);
        return place?hit==null:hit!=null&&p.block().equals(hit.getHitBlock());
    }
    private static boolean occupied(Mannequin body,Pos p){
        BoundingBox box=new BoundingBox(p.x,p.y,p.z,p.x+1,p.y+2,p.z+1);
        if(body.getBoundingBox().overlaps(box))return true;
        for(var e:p.w().getNearbyEntities(p.center(),1,2,1))
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return true;
        return false;
    }
    record TimberJob(Location log,Location stand,Material expected){}
    int harvestedLogs(){return harvested;}
    private boolean naturalSegment(Pos p){
        // A stricter local version of the tree journal's root/leaf check.
        for(int dy=0;dy>=-4;dy--){
            Pos trunk=p.add(0,dy,0),below=trunk.add(0,-1,0);
            if(!trunk.loaded()||trunk.block().getType()!=p.block().getType()||!below.loaded())break;
            if(Set.of(Material.GRASS_BLOCK,Material.DIRT,Material.COARSE_DIRT,Material.PODZOL,
                    Material.ROOTED_DIRT,Material.MOSS_BLOCK,Material.MUD).contains(below.block().getType()))return true;
        }
        for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++){
            Pos q=p.add(x,y,z);
            if(q.loaded()&&leaves(q.block()))return true;
        }
        return false;
    }
    private boolean directorLog(Pos p,WanderController nav,long now){
        if(!readable||!editable(p,nav)||!nav.localWorkCell(p.cell())||!log(p.block().getType())
                ||isDeferred(p.block())||supplyAreaDeferred(p,now)||supplyDeferred.getOrDefault(p,0L)>now)return false;
        if(logs.containsKey(p))return canSupplyRetainedTree()&&logs.get(p)==p.block().getType();
        if(supplyLogs.containsKey(p))return supplyLogs.get(p)==p.block().getType();
        return naturalSegment(p);
    }
    TimberJob probeTimber(Mannequin body,WanderController nav,WorldMemory memory){
        Location here=body.getLocation();
        var options=new java.util.LinkedHashSet<Pos>();
        for(Location loc:memory.localTimber(here))options.add(Pos.of(loc));
        for(var journal:List.of(supplyLogs,logs))
            journal.keySet().stream().filter(q->q.world.equals(here.getWorld().getUID())&&q.loaded()
                &&q.center().distanceSquared(here)<=24*24).limit(16).forEach(options::add);
        if(options.isEmpty())return null;
        long now=System.currentTimeMillis();
        var stands=nav.projectStands(here);
        for(Pos q:options){
            if(!directorLog(q,nav,now)||occupied(body,q))continue;
            for(Location stand:stands){
                if(!TimberAccess.withinReach(q.x-stand.getBlockX(),q.y-stand.getBlockY(),q.z-stand.getBlockZ())
                    ||!nav.localWorkCell(stand)||ownsSupport(stand.clone().subtract(0,1,0))
                    ||nav.targetDeferred(stand,false)||!nav.canStand(stand)||!near(q,stand.clone().add(0,1.62,0),false))continue;
                return new TimberJob(q.cell(),stand,q.block().getType());
            }
        }
        return null;
    }
    /** One explicitly selected log; no autonomous retargeting or construction. */
    com.holovin.vitia.runtime.CoreTaskExecutor.Port coreTimberPort(
            Mannequin body, WanderController nav, Backpack bag, TimberJob job,
            java.util.function.BooleanSupplier permitted) {
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port() {
            private final Pos target=Pos.of(job.log());
            private final int before=bag.count(job.expected());
            public boolean safe(){
                return Bukkit.isPrimaryThread() && permitted.getAsBoolean() && body.isValid()
                    && !body.isDead() && target.loaded() && body.getWorld().getUID().equals(target.world())
                    && directorLog(target,nav,System.currentTimeMillis())
                    && target.block().getType()==job.expected() && !occupied(body,target);
            }
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                boolean worked=gather(body,nav,bag,job);
                boolean gained=bag.count(job.expected())>before;
                boolean removed=target.loaded() && target.block().getType().isAir();
                if(gained || removed) return gained && removed
                    ? com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED
                    : com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
                return worked ? com.holovin.vitia.runtime.CoreTaskExecutor.State.RUNNING
                    : com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
            }
            public void interrupt(){Woodwork.this.interrupt();}
        };
    }
    boolean gather(Mannequin body,WanderController nav,Backpack bag,TimberJob job){
        Pos p=Pos.of(job.log());
        if(bag.usedSlots()>=26||!directorLog(p,nav,System.currentTimeMillis())||p.block().getType()!=job.expected()
                ||!nav.canStand(job.stand())||!nav.localWorkCell(job.stand()))return false;
        if(body.getLocation().distanceSquared(job.stand())>.12)return nav.approachProject(body,job.stand());
        if(logs.containsKey(p))return cutLog(body,nav,bag,p,false);
        if(supplyLogs.containsKey(p))return cutLog(body,nav,bag,p,true);
        // Keep unrelated scaffolds and supply journals intact for single-log orders.
        return cutLog(body,nav,bag,p,true,new LinkedHashMap<>(Map.of(p,job.expected())));
    }
    private boolean cutLog(Mannequin body,WanderController nav,Backpack bag,Pos p){return cutLog(body,nav,bag,p,false);}
    private boolean cutLog(Mannequin body,WanderController nav,Backpack bag,Pos p,boolean supply){
        return cutLog(body,nav,bag,p,supply,supply?supplyLogs:logs);
    }
    private boolean cutLog(Mannequin body,WanderController nav,Backpack bag,Pos p,boolean supply,Map<Pos,Material> target){
        if(!editable(p,nav)||p.block().getType()!=target.get(p)||!near(p,body.getEyeLocation(),false))return false;
        if(occupied(body,p)){if(supply)supplyBlocker="log occupied";defer(p);interrupt();return false;}
        Material axe=CraftingBrain.bestTool(bag,"AXE");
        if(!p.equals(working)||axe!=activeAxe){working=p;progress=0;activeAxe=axe;}
        var delta=p.center().toVector().subtract(body.getEyeLocation().toVector());
        if(delta.lengthSquared()>.001){Location look=body.getLocation().setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());}
        state="cutting tree";nav.setWorkState("gathering wood");
        if(progress%6==0)body.swingMainHand();
        if(++progress<(axe==null?35:axe==Material.WOODEN_AXE?20:axe==Material.STONE_AXE?15:10))return true;
        var drops=new ArrayList<>(axe==null?p.block().getDrops():p.block().getDrops(bag.tool(axe)));
        if(drops.isEmpty()||!(axe==null?bag.addAll(drops):bag.useToolAll(axe,drops))){
            interrupt();retry=20;state="need backpack space or axe";return false;
        }
        p.block().setType(Material.AIR,true);target.remove(p);if(supply){supplyHarvested++;supplyVisibleCuts++;supplyBlocker="real log collected";}else started=true;harvested++;dirty=true;save();
        body.swingMainHand();nav.penTerrainChanged();interrupt();nav.setWorkState("collected wood");
        if(!supply&&logs.isEmpty()){trees++;cleaning=stair!=null||!supports.isEmpty();started=false;dirty=true;save();}
        return true;
    }
    private boolean spare(Backpack bag,Material m){return bag.count(m)>(m==constructionMaterial?1:0);}
    private Material buildingMaterial(Backpack bag){
        for(Material m:new Material[]{Material.DIRT,Material.COARSE_DIRT})if(spare(bag,m))return m;
        for(Material m:MaterialEconomy.STONE)
            if(spare(bag,m)&&CraftingBrain.bestTool(bag,"PICKAXE")!=null)return m;
        for(Material m:Material.values())if(m.name().endsWith("_PLANKS")&&spare(bag,m))return m;
        return null;
    }
    private boolean makeBlocks(Backpack bag){
        for(Material m:Material.values())if(log(m)&&bag.count(m)>0){
            Material p=Material.matchMaterial(m.name().replace("_LOG","_PLANKS"));
            if(p!=null&&bag.craft(Map.of(m,1),new ItemStack(p,4)))return true;
        }
        return false;
    }
    private boolean space(Pos p,WanderController nav){
        return editable(p,nav)&&(p.block().getType().isAir()||leaves(p.block()));
    }
    // Construction projects share the same journal and stairs. The requested
    // permanent block is reserved and never counted as a recoverable support.
    boolean requestPlacement(Mannequin body,WanderController nav,Backpack bag,Block block,Material material){
        Pos p=Pos.of(block.getLocation());
        if(!readable||stair!=null||!supports.isEmpty()||!supportMaterial(material)
                ||material.hasGravity()||bag.count(material)==0||!p.loaded()||!block.getType().isAir()
                ||deferred.getOrDefault(p,0L)>System.currentTimeMillis()||!block.getWorld().equals(body.getWorld())
                ||!block.getWorld().getWorldBorder().isInside(p.center()))return false;
        if(!permanentAnchor(p))return false;
        constructionMaterial=material;
        Stair s=chooseStair(body,nav,p);
        if(s==null){constructionMaterial=null;defer(p);return false;}
        stair=s;stairTarget=p;cleaning=false;dirty=true;
        if(!save()){stair=null;stairTarget=null;constructionMaterial=null;return false;}
        state="planned temporary construction stairs";nav.setWorkState(state);return true;
    }
    boolean requestReclaim(Mannequin body,WanderController nav,Backpack bag,Block block){
        if(!readable)return false;
        // Reachable owned tops do not require a second scaffold or discarding a tree journal.
        if(!onStair(body.getLocation())&&!ownsSupport(block.getLocation())&&nav.reclaimPillarFromStair(body,bag,block)){
            pillarReclaimed++;reclaimBlocker="recovered directly from independent safe stand";return true;
        }
        if(stair!=null||!supports.isEmpty()){
            reclaimBlocker="another journaled stair must finish first for new ascent";return false;
        }
        Pos p=Pos.of(block.getLocation());
        if(!p.loaded()||!p.world.equals(body.getWorld().getUID())||!nav.canReclaimPillar(block)
                ||deferred.getOrDefault(p,0L)>System.currentTimeMillis()){
            reclaimBlocker="target not verified or deferred";return false;
        }
        reclaimMaterial=block.getType();
        Stair plan=chooseStair(body,nav,p);
        if(plan==null){reclaimMaterial=null;defer(p);reclaimBlocker="no reversible stair from reachable ground within "+MAX_RISE+" rises";return false;}
        int missing=0;for(int n=1;n<=plan.rise;n++){
            if(!floor(plan.lower(n).block()))missing++;
            missing++;
        }
        int available=bag.count(Material.DIRT)+bag.count(Material.COARSE_DIRT)+MaterialEconomy.supportCount(bag)
                +IslandBuilder.plankCount(bag);
        if(!MaterialEconomy.canSpend(available,missing,8)){
            reclaimMaterial=null;reclaimBlocker="need "+missing+" temporary blocks plus 8 emergency reserve; carried="+available;return false;
        }
        stair=plan;stairTarget=p;cleaning=false;dirty=true;
        if(!save()){stair=null;stairTarget=null;reclaimMaterial=null;reclaimBlocker="cannot journal safe ascent";return false;}
        reclaimBlocker="journaled staircase planned";return act(body,nav,"planned temporary pillar recovery stairs");
    }
    private boolean permanentAnchor(Pos p){
        for(int[] d:new int[][]{{0,-1,0},{0,1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}}){
            Pos q=p.add(d[0],d[1],d[2]);
            if(q.loaded()&&!supports.containsKey(q)&&floor(q.block()))return true;
        }
        return false;
    }
    private boolean projectPlacement(Mannequin body,WanderController nav,Backpack bag){
        Pos p=stairTarget;Material m=constructionMaterial;
        if(p==null||m==null||!p.loaded()||!p.block().getType().isAir()
                ||!near(p,body.getEyeLocation(),true)||occupied(body,p))return false;
        // The target may be a roof block without support underneath, but it
        // must be adjacent to permanent solid structure, not our scaffolding.
        if(!permanentAnchor(p)||!bag.consumePlain(m,1))return false;
        p.block().setType(m,true);constructionPlaced++;cleaning=true;dirty=true;save();
        nav.scaffoldPlacementDone(p.block(),m);body.swingMainHand();nav.penTerrainChanged();
        nextEdit=System.currentTimeMillis()+400;
        return act(body,nav,"placed permanent construction block");
    }
    private Stair chooseStair(Mannequin body,WanderController nav,Pos target){
        Stair best=null;double score=Double.POSITIVE_INFINITY;Location here=body.getLocation();
        for(int[] offset:SIDES)for(int distance=1;distance<=(constructionMaterial==null?2:3);distance++)for(int[] d:SIDES)
            for(int rise=1;rise<=MAX_RISE;rise++){
                Pos top=target.add(offset[0]*distance,-1,offset[1]*distance);
                Stair s=new Stair(top.add(-d[0]*rise,-rise,-d[1]*rise),d[0],d[1],rise);
                if(Math.abs(s.base.y-here.getBlockY())>4||!s.base.loaded()||!nav.canStand(s.base.cell())||nav.targetDeferred(s.base.cell(),false))continue;
                double n=here.distanceSquared(s.base.cell())+rise*12;
                if(n>=score)continue;
                if(reclaimMaterial!=null&&nav.timberDistance(here,s.base.cell())==Integer.MAX_VALUE)continue;
                boolean ok=true;
                for(int i=1;i<=rise&&ok;i++){
                    Pos lo=s.lower(i),up=s.upper(i),stand=s.stand(i);
                    if(!lo.loaded()||!(floor(lo.block())||space(lo,nav))||!space(up,nav)||lo.equals(target)||up.equals(target))ok=false;
                    if((constructionMaterial!=null||reclaimMaterial!=null)&&stand.x==target.x&&stand.z==target.z&&target.y>=lo.y)ok=false;
                    for(int h=0;h<=2&&ok;h++)if(!space(stand.add(0,h,0),nav))ok=false;
                }
                if(ok&&space(s.base.add(0,2,0),nav)){score=n;best=s;}
            }
        return best;
    }
    private boolean act(Mannequin body,WanderController nav,String s){state=s;nav.setWorkState(s);return true;}
    private boolean clearLeaf(Mannequin body,WanderController nav,Backpack bag,Pos p){
        if(!editable(p,nav)||!leaves(p.block())||!near(p,body.getEyeLocation(),false)||occupied(body,p))return false;
        var drops=new ArrayList<>(p.block().getDrops());
        // Keep real drops where possible. If the bag is full, leave them in the world.
        if(!drops.isEmpty()&&!bag.addAll(drops))for(ItemStack drop:drops)p.w().dropItemNaturally(p.center(),drop);
        p.block().setType(Material.AIR,true);body.swingMainHand();nav.penTerrainChanged();nextEdit=System.currentTimeMillis()+400;
        return act(body,nav,"clearing leaves for temporary stairs");
    }
    private boolean place(Mannequin body,WanderController nav,Backpack bag,Pos p){
        if(reclaimMaterial!=null&&bag.count(Material.DIRT)+bag.count(Material.COARSE_DIRT)+MaterialEconomy.supportCount(bag)+IslandBuilder.plankCount(bag)<=8)return false;
        if(!editable(p,nav)||!p.block().getType().isAir()||!near(p,body.getEyeLocation(),true)||occupied(body,p))return false;
        Material m=buildingMaterial(bag);
        if(m==null){
            if(makeBlocks(bag))return act(body,nav,"crafting temporary stair materials");
            state="need recoverable stair blocks";return false;
        }
        if(!bag.consumePlain(m,1))return false;
        p.block().setType(m,false);supports.put(p,m);placed++;dirty=true;save();
        body.swingMainHand();nav.penTerrainChanged();nextEdit=System.currentTimeMillis()+400;
        return act(body,nav,"building temporary tree stairs");
    }
    private boolean dismantle(Mannequin body,WanderController nav,Backpack bag,Pos p){
        Material m=supports.get(p);
        if(m==null||!p.loaded()){cleanupBlocker="unloaded or unrecorded support";return false;}
        if(p.block().getType()!=m){supports.remove(p);dirty=true;save();return true;}
        if(!near(p,body.getEyeLocation(),false)){cleanupBlocker="support out of reach or sight";return false;}
        if(occupied(body,p)){cleanupBlocker="support occupied";return false;}
        // Never remove a support beneath a later foreign structure.
        Pos above=p.add(0,1,0);
        if(!above.loaded()){cleanupBlocker="unloaded space above support";return false;}
        if(!above.block().getType().isAir()){cleanupBlocker="covered by "+above.block().getType();return false;}
        Material tool=MaterialEconomy.stone(m)?CraftingBrain.bestTool(bag,"PICKAXE"):
                m.name().endsWith("_PLANKS")?CraftingBrain.bestTool(bag,"AXE"):CraftingBrain.bestTool(bag,"SHOVEL");
        if(MaterialEconomy.stone(m)&&tool==null){cleanupBlocker="need pickaxe";return false;}
        var drops=new ArrayList<>(tool==null?p.block().getDrops():p.block().getDrops(bag.tool(tool)));
        if(drops.isEmpty()){cleanupBlocker="no recoverable drops";return false;}
        if(!(tool==null?bag.addAll(drops):bag.useToolAll(tool,drops))){cleanupBlocker="tool or backpack transaction failed";return false;}
        cleanupBlocker="none";
        p.block().setType(Material.AIR,true);supports.remove(p);reclaimed++;dirty=true;save();
        body.swingMainHand();nav.penTerrainChanged();nextEdit=System.currentTimeMillis()+400;
        return act(body,nav,"recovering temporary tree stairs");
    }
    private int highest(){
        if(stair==null)return 0;
        int n=0;
        for(int i=1;i<=stair.rise;i++){
            Pos p=stair.upper(i);if(!p.loaded()||!supports.containsKey(p)||p.block().getType()!=supports.get(p))break;n=i;
        }
        return n;
    }
    private int position(Mannequin body){
        Pos p=Pos.of(body.getLocation());
        for(int n=0;n<=stair.rise;n++)if(stair.stand(n).equals(p))return n;
        return -1;
    }
    boolean leaveStair(Mannequin body,WanderController nav){
        if(!onStair(body.getLocation()))return false;
        int at=position(body);
        if(at<=0)return false;
        if(nav.treeStep(body,stair.stand(at-1).cell()))return act(body,nav,"descending temporary stairs for safety");
        return false;
    }
    // If an explosion or terrain change cuts off the original staircase,
    // use a real reachable side position rather than abandoning its journal.
    private boolean recoverFromSide(Mannequin body,WanderController nav,Backpack bag,Pos p){
        if(p==null||!p.loaded()||!supports.containsKey(p)){cleanupBlocker="unloaded or unrecorded support";return false;}
        sideRecoveryAttempts++;
        if(dismantle(body,nav,bag,p))return true;
        Pos above=p.add(0,1,0);
        if(!above.loaded()){cleanupBlocker="unloaded space above support";return false;}
        boolean covered=!above.block().getType().isAir();
        if(covered){
            cleanupBlocker="covered by "+above.block().getType();
            // The original staircase builder can clear natural foliage.
            // Never remove a foreign block or a player-placed leaf to recover a step.
            if(!leaves(above.block())||!editable(above,nav))return false;
            if(clearLeaf(body,nav,bag,above))return true;
        }else if(near(p,body.getEyeLocation(),false)&&!occupied(body,p))return false;
        Pos target=covered?above:p;
        Location here=body.getLocation();
        List<Location> stands=new ArrayList<>();
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)for(int dy=-4;dy<=1;dy++){
            if(!TimberAccess.withinReach(dx,-dy,dz))continue;
            Pos q=target.add(dx,dy,dz);
            if(!q.loaded()||q.equals(Pos.of(here))||supports.containsKey(q.add(0,-1,0))
                    ||!nav.canStand(q.cell())||nav.targetDeferred(q.cell(),false)
                    ||!near(target,q.cell().add(0,1.62,0),false))continue;
            stands.add(q.cell());
        }
        // Try the ordinary graph first. A side stand may be just outside its
        // 18-block window, so allow at most two bounded, reversible detours.
        stands.sort(Comparator.comparingInt((Location stand)->nav.timberDistance(here,stand))
                .thenComparingDouble(here::distanceSquared));
        int detours=0;
        for(Location stand:stands.stream().limit(4).toList()){
            boolean local=nav.timberDistance(here,stand)!=Integer.MAX_VALUE;
            if(!local&&detours++>=2)break;
            if(local?nav.approachProject(body,stand):nav.approachMineAccess(body,stand)){
                cleanupBlocker="approaching verified side";
                return act(body,nav,"approaching temporary blocks from verified side");
            }
        }
        cleanupBlocker=stands.isEmpty()?"no dry visible side stand":"side stands unreachable";
        return false;
    }
    private boolean cleanupBlocked(Mannequin body,WanderController nav){
        blockedStairRecoveries++;cleanupRetry=System.currentTimeMillis()+Math.min(900000L,120000L*(1L<<Math.min(3,blockedStairRecoveries-1)));
        state="temporary stairs retained; "+cleanupBlocker;
        return leaveStair(body,nav);
    }
    // A final step buried under grass has become part of the ground. Hand it
    // over in place, without digging, creating drops or counting a recovery.
    private boolean settleBuriedStep(Mannequin body){
        if(!recoveringStairs()||supports.size()!=1||constructionMaterial!=null||reclaimMaterial!=null
                ||System.currentTimeMillis()<cleanupRetry||!stair.base.world.equals(body.getWorld().getUID()))return false;
        Pos p=supports.keySet().iterator().next(),above=p.add(0,1,0);
        if(!p.loaded()||!above.loaded()||onStair(body.getLocation()))return false;
        return settleTreeJournal(p.block().getType(),above.block().getType());
    }

    // Only the last support of a verified tree plan can be relinquished.
    // The regular and supply tree journals must both survive the transition.
    boolean settleTreeJournal(Material observed,Material cover){
        if(!recoveringStairs()||constructionMaterial!=null||reclaimMaterial!=null
                ||supports.size()!=1||cover!=Material.GRASS_BLOCK)return false;
        Pos p=supports.keySet().iterator().next();
        if(observed==null||supports.get(p)!=observed)return false;
        Stair plan=stair;
        Pos target=stairTarget;
        supports.remove(p);stair=null;stairTarget=null;cleaning=false;dirty=true;
        if(!save()){
            supports.put(p,observed);stair=plan;stairTarget=target;cleaning=true;
            cleanupBlocker="could not save buried support handoff";
            cleanupRetry=System.currentTimeMillis()+120000;
            return false;
        }
        buriedSupports++;cleanupBlocker="none";cleanupRetry=0;retry=0;
        reclaimBlocker="no active staircase";
        state="left final buried support in place";
        return true;
    }

    private boolean finishStair(Mannequin body,WanderController nav,Backpack bag){
        if(stair==null)return false;
        if(!stair.base.world.equals(body.getWorld().getUID()))return false;
        if(!stair.base.loaded()){
            if(nav.approachTree(body,stair.base.cell()))return act(body,nav,"returning to temporary stairs");
            return false;
        }
        if(System.currentTimeMillis()<nextEdit)return act(body,nav,"recovering temporary tree stairs");
        int top=highest(),at=position(body);
        // Descend one cell below the last built support, then dismantle from there.
        int last=0;
        for(int i=1;i<=stair.rise;i++)if(supports.containsKey(stair.upper(i))||supports.containsKey(stair.lower(i)))last=i;
        if(last==0){
            stair=null;stairTarget=null;constructionMaterial=null;reclaimMaterial=null;cleaning=false;dirty=true;save();
            cleanupBlocker="none";cleanupRetry=0;
            state=logs.isEmpty()?"tree work complete; stairs recovered":"continuing tree";return false;
        }
        int workAt=last-1;
        Pos up=stair.upper(last),lo=stair.lower(last);
        Pos target=supports.containsKey(up)?up:lo;
        if(at<0){
            // Try the intended work position directly, including intact
            // stairs reached from an alternate side of the terrain.
            Pos stand=stair.stand(workAt);
            if(stand.loaded()&&nav.canStand(stand.cell())&&nav.approachTree(body,stand.cell()))
                return act(body,nav,"returning to recover stairs");
            if(recoverFromSide(body,nav,bag,target))return true;
            return cleanupBlocked(body,nav);
        }
        if(at!=workAt){
            int next=at+Integer.signum(workAt-at);
            if(next<=top&&nav.treeStep(body,stair.stand(next).cell()))return act(body,nav,"descending or approaching temporary stairs");
            if(recoverFromSide(body,nav,bag,target))return true;
            return cleanupBlocked(body,nav);
        }
        if(dismantle(body,nav,bag,target))return true;
        if(recoverFromSide(body,nav,bag,target))return true;
        return cleanupBlocked(body,nav);
    }
    private void deferUnbuiltStair(){
        if(stair==null||!supports.isEmpty())return;
        if(stairTarget!=null)defer(stairTarget);
        stair=null;stairTarget=null;constructionMaterial=null;reclaimMaterial=null;cleaning=false;
        dirty=true;save();state="unreachable unbuilt stairs; retry another approach";
    }
    private boolean buildStair(Mannequin body,WanderController nav,Backpack bag){
        if(stair==null)return false;
        if(stairTarget!=null&&stairTarget.loaded()&&logs.containsKey(stairTarget)&&stairTarget.block().getType()!=logs.get(stairTarget)){logs.remove(stairTarget);dirty=true;save();}
        if(stairTarget==null||(reclaimMaterial!=null?stairTarget.loaded()&&stairTarget.block().getType()!=reclaimMaterial:
                constructionMaterial==null?!logs.containsKey(stairTarget):stairTarget.loaded()&&!stairTarget.block().getType().isAir())){
            cleaning=true;dirty=true;save();return finishStair(body,nav,bag);
        }
        if(!stair.base.world.equals(body.getWorld().getUID()))return false;
        if(!stair.base.loaded()){
            if(nav.approachTree(body,stair.base.cell()))return true;
            return false;
        }
        int top=highest(),at=position(body);
        if(at<0){
            if(nav.approachTree(body,stair.base.cell()))return act(body,nav,"walking to tree stairs");
            if(supports.isEmpty()){deferUnbuiltStair();return false;}
            // The original approach failed. Recover the installed material
            // before selecting another route to the still-recorded tree.
            cleaning=true;if(stairTarget!=null)defer(stairTarget);dirty=true;save();
            return finishStair(body,nav,bag);
        }
        if(System.currentTimeMillis()<nextEdit)return act(body,nav,"building temporary tree stairs");
        if(reclaimMaterial!=null){
            if(!stairTarget.loaded()||!nav.canReclaimPillar(stairTarget.block())){
                reclaimBlocker="pillar changed or protected; recovering stairs";cleaning=true;dirty=true;save();return finishStair(body,nav,bag);
            }
            if(nav.reclaimPillarFromStair(body,bag,stairTarget.block())){
                pillarReclaimed++;reclaimBlocker="top recovered; dismantling owned staircase";cleaning=true;dirty=true;save();
                nextEdit=System.currentTimeMillis()+700;return act(body,nav,"recovered abandoned pillar block");
            }
        }
        if(constructionMaterial!=null){
            if(bag.count(constructionMaterial)==0||!permanentAnchor(stairTarget)){cleaning=true;dirty=true;save();return finishStair(body,nav,bag);}
            if(projectPlacement(body,nav,bag))return true;
        }
        // Finish reachable logs without ever removing the step supporting the body.
        if(constructionMaterial==null&&reclaimMaterial==null)for(Pos p:new ArrayList<>(logs.keySet()))if(p.loaded()&&p.block().getType()==logs.get(p)&&near(p,body.getEyeLocation(),false)
                &&!occupied(body,p)&&!isDeferred(p.block()))return cutLog(body,nav,bag,p);
        if(at<top){if(nav.treeStep(body,stair.stand(at+1).cell()))return act(body,nav,"climbing temporary stairs");return false;}
        if(top>=stair.rise){
            Location eye=body.getEyeLocation();var delta=stairTarget.center().toVector().subtract(eye.toVector());
            if(delta.lengthSquared()>.01&&delta.lengthSquared()<=9.61){
                var hit=body.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
                if(hit!=null&&hit.getHitBlock()!=null&&leaves(hit.getHitBlock())&&clearLeaf(body,nav,bag,Pos.of(hit.getHitBlock().getLocation())))return true;
            }
            defer(stairTarget);cleaning=true;dirty=true;save();return finishStair(body,nav,bag);
        }
        int n=top+1;Pos stand=stair.stand(n),lo=stair.lower(n),up=stair.upper(n);
        List<Pos> clear=List.of(stair.stand(top).add(0,2,0),lo,up,stand,stand.add(0,1,0),stand.add(0,2,0));
        for(Pos p:clear)if(p.loaded()&&leaves(p.block())&&near(p,body.getEyeLocation(),false))return clearLeaf(body,nav,bag,p);
        if(!lo.loaded()||!up.loaded()){cleaning=true;return false;}
        if(!floor(lo.block())){
            if(place(body,nav,bag,lo))return true;
            defer(stairTarget);cleaning=true;dirty=true;save();return false;
        }
        if(up.block().getType().isAir()){
            if(place(body,nav,bag,up))return true;
            defer(stairTarget);cleaning=true;dirty=true;save();return false;
        }
        if(supports.containsKey(up)&&nav.treeStep(body,stand.cell()))return act(body,nav,"climbing temporary stairs");
        defer(stairTarget);cleaning=true;dirty=true;save();return false;
    }
    private void beginTimberTarget(Pos q,long now){
        if(q.equals(supplyTarget)&&supplyDeadline!=0)return;
        supplyTarget=q;supplyStand=null;groundTarget=null;supplyDeadline=now+90000;
        supplyAccessAttempts=0;nextSupplyAccess=0;triedSupplyStands.clear();supplyStandPlans++;
    }
    private boolean harvestForSupply(Mannequin body,WanderController nav,Backpack bag,Pos q,boolean retained){
        int before=harvested;
        if(!cutLog(body,nav,bag,q,!retained))return false;
        if(harvested>before){
            if(q.equals(groundTarget))groundCuts++;
            if(retained){supplyHarvested++;supplyVisibleCuts++;retainedCuts++;alternateLogs++;}
            supplyBlocker="real log collected";supplyUnavailable=false;
            supplyTarget=null;groundTarget=null;supplyStand=null;nextGroundProbe=0;
        }
        state=retained?"gathering reachable timber from retained tree":"independent timber work";
        return true;
    }
    // Use one existing reversible graph, rather than doing a route search per
    // log. No construction or transfer between persistent journals here.
    private boolean groundTimber(Mannequin body,WanderController nav,Backpack bag,List<Pos> candidates,boolean retained,long now){
        if(candidates.isEmpty())return false;
        Location here=body.getLocation();
        if(working!=null&&candidates.remove(working))candidates.addFirst(working);
        for(Pos q:candidates)if(near(q,body.getEyeLocation(),false)&&!occupied(body,q)){
            beginTimberTarget(q,now);
            if(harvestForSupply(body,nav,bag,q,retained))return true;
            if(retry>0)return false;
        }
        if(supplyTarget!=null&&candidates.remove(supplyTarget)){
            candidates.addFirst(supplyTarget);
            if(now>=supplyDeadline){
                deferSupply(supplyTarget);candidates.removeFirst();supplyTarget=null;groundTarget=null;supplyStand=null;interrupt();
            }else if(supplyStand!=null){
                if(now<supplyStandDeadline&&nav.canStand(supplyStand)&&here.distanceSquared(supplyStand)>.12
                        &&nav.approachTimberStand(body,supplyStand))
                    return act(body,nav,"walking to committed timber stand");
                if(triedSupplyStands.add(Pos.of(supplyStand)))supplyStandRejections++;
                supplyStand=null;groundTarget=null;nextGroundProbe=0;
            }
        }
        if(candidates.isEmpty()||now<nextGroundProbe)return false;
        nextGroundProbe=now+1000;groundChecks++;
        var choice=TimberAccess.choose(candidates,nav.projectStands(here),
                (q,s)->TimberAccess.withinReach(q.x-s.getBlockX(),q.y-s.getBlockY(),q.z-s.getBlockZ()),
                (q,s)->SupplyPolicy.retryTimberStand(q.equals(supplyTarget)&&triedSupplyStands.contains(Pos.of(s)),here.distanceSquared(s))
                        &&!ownsSupport(s.clone().subtract(0,1,0))&&!nav.targetDeferred(s,false)&&nav.canStand(s)
                        &&editable(q,nav)&&!occupied(body,q)&&near(q,s.clone().add(0,1.62,0),false));
        if(choice==null)return false;
        beginTimberTarget(choice.log(),now);
        if(!nav.approachTimberStand(body,choice.stand())){
            if(triedSupplyStands.add(Pos.of(choice.stand())))supplyStandRejections++;
            return false;
        }
        groundTarget=choice.log();supplyStand=choice.stand();groundPlans++;
        supplyStandDeadline=Math.min(supplyDeadline,now+45000);
        return act(body,nav,"walking to verified ground timber stand");
    }
    // A blocked scaffold must not monopolize all timber work. Keep its
    // persistent journal and harvest only from verified dry positions.
    // Independent ground-accessible timber task. Never borrows or replaces the old scaffold.
    boolean supplyTimber(Mannequin body,WanderController nav,Backpack bag){
        if(!readable||bag.usedSlots()>=26)return false;
        long now=System.currentTimeMillis();Location here=body.getLocation();
        if(!nav.canStand(here))return false;
        deferred.values().removeIf(t->t<=now);
        for(var it=supplyLogs.entrySet().iterator();it.hasNext();){
            var en=it.next();Pos q=en.getKey();
            if(q.loaded()&&q.block().getType()!=en.getValue()){it.remove();dirty=true;}
        }
        if(dirty)save();
        supplyDeferred.values().removeIf(t->t<=now);
        settleBuriedStep(body);
        // Scanning for a new tree deliberately excludes the original tree.
        // Its reachable logs can still supply the workshop after cleanup.
        if(supplyLogs.isEmpty()&&canSupplyRetainedTree()&&!onStair(here)
                &&(committedTimber()||working!=null||now>=nextGroundProbe)){
            List<Pos> retained=new ArrayList<>();
            for(var entry:logs.entrySet()){
                Pos q=entry.getKey();
                if(!q.world.equals(here.getWorld().getUID())||q.center().distanceSquared(here)>144
                        ||supplyDeferred.containsKey(q)||supplyAreaDeferred(q,now)||!editable(q,nav)
                        ||q.block().getType()!=entry.getValue()||isDeferred(q.block()))continue;
                retained.add(q);
            }
            retained.sort(Comparator.comparingDouble(q->here.distanceSquared(q.center())));
            if(groundTimber(body,nav,bag,retained,true,now))return true;
            if(supplyTarget!=null&&logs.containsKey(supplyTarget)){supplyTarget=null;groundTarget=null;supplyStand=null;}
        }
        if(supplyLogs.isEmpty()){
            double moved=supplyScanOrigin==null||!here.getWorld().equals(supplyScanOrigin.getWorld())
                    ?Double.POSITIVE_INFINITY:here.distanceSquared(supplyScanOrigin);
            if(!SupplyPolicy.retryScan(now,nextSupplyScan,lastSupplyScan,moved))return false;
            lastSupplyScan=now;supplyScanOrigin=here.clone();
            nextSupplyScan=now+5000;
            Pos origin=Pos.of(here);List<Pos> seeds=new ArrayList<>();
            for(int dx=-10;dx<=10;dx++)for(int dz=-10;dz<=10;dz++)for(int dy=-5;dy<=5;dy++){
                Pos q=origin.add(dx,dy,dz);
                if(!q.loaded()||!log(q.block().getType()))continue;
                seeds.add(q);
            }
            seeds.sort(Comparator.comparingDouble(q->here.distanceSquared(q.center())+Math.max(0,q.y-here.getBlockY())*4));
            // Bound expensive stand and reachability checks in dense forests.
            int checked=0;Pos blocked=null;
            for(Pos q:seeds){
                if(isDeferred(q.block())||alreadyQueued(q.block())||supplyDeferred.containsKey(q))continue;
                if(++checked>24)break;
                if(!supplyCandidate(q.block(),here,nav)){
                    if(blocked==null&&editable(q,nav)&&!supplyAreaDeferred(q,now)
                            &&Math.abs(q.y-here.getBlockY())<=5&&q.center().distanceSquared(here)<=144)blocked=q;
                    continue;
                }
                if(markSupply(q.block(),nav))break;
            }
            if(supplyLogs.isEmpty())nav.queueSupplyWood(here,this);
            if(supplyLogs.isEmpty()&&blocked!=null)markSupply(blocked.block(),nav);
            if(supplyLogs.isEmpty()){nextSupplyScan=now+8000;supplyUnavailable=true;state="no independent timber site; retry delayed";supplyBlocker="scanned "+seeds.size()+" natural-log candidates; no accepted tree";return false;}
        }
        List<Pos> candidates=new ArrayList<>();
        for(Pos q:supplyLogs.keySet())if(q.loaded()&&q.world.equals(here.getWorld().getUID())&&!isDeferred(q.block())
                &&supplyDeferred.getOrDefault(q,0L)<=now&&!supplyAreaDeferred(q,now)&&q.center().distanceSquared(here)<=24*24)candidates.add(q);
        candidates.sort(Comparator.comparingDouble(q->here.distanceSquared(q.center())+Math.max(0,q.y-here.getBlockY())*18));
        if(groundTimber(body,nav,bag,candidates,false,now))return true;
        // Only after checking the whole short list try a longer detour or an edit.
        for(Pos q:candidates.stream().limit(TimberAccess.LOG_LIMIT).toList()){
            double d=here.distanceSquared(q.center());
            beginTimberTarget(q,now);
            for(Location stand:supplyStands(q,here,nav).stream()
                    .filter(s->SupplyPolicy.retryTimberStand(triedSupplyStands.contains(Pos.of(s)),here.distanceSquared(s)))
                    .limit(4).toList()){
                if(nav.approachTimberStand(body,stand)){
                    supplyStand=stand;supplyStandDeadline=Math.min(supplyDeadline,now+45000);
                    state="walking to independent timber";nav.setWorkState(state);return true;
                }
                if(triedSupplyStands.add(Pos.of(stand)))supplyStandRejections++;
            }
            if(Math.abs(q.y-here.getBlockY())<=5&&d<=144&&supplyAccessAttempts<12){
                if(MaterialEconomy.supportCount(bag)<12&&nav.storedBuildingStone()>0&&nav.fetchBuildingStone(body,bag,24)){state="fetching owned stone for timber access";return true;}
                if(now<nextSupplyAccess){nav.setWorkState("waiting to recheck committed timber access");return true;}
                supplyAccessAttempts++;nextSupplyAccess=now+1000;
                int before=nav.timberStandEdits();
                if(nav.prepareTimberStand(body,q.center())||nav.repairTimberAccess(body,q.center())){
                    supplyStandEdits+=nav.timberStandEdits()-before;supplyBlocker="engineering work position";
                    state="engineering access to committed timber";return true;
                }
                supplyBlocker="no visible dry work stand for "+q.encode()+" attempt "+supplyAccessAttempts;
                nav.setWorkState("checking alternate timber approach");return true;
            }
            deferSupply(q);supplyTarget=null;supplyStand=null;
        }
        // Unreachable crowns stay in the world; release this supply plan so
        // another naturally rooted tree can be selected. Old logs/stairs remain intact.
        for(Pos q:supplyLogs.keySet())if(q.loaded())deferSupply(q);
        supplyUnavailable=true;
        supplyLogs.clear();supplyTarget=null;supplyStand=null;dirty=true;save();nextSupplyScan=now+5000;
        state="independent timber inaccessible; trying another tree later";return false;
    }
    private List<Location> supplyStands(Pos q,Location here,WanderController nav){
        List<Location> stands=new ArrayList<>();
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-3;dy<=1;dy++){
            if(dx==0&&dz==0||dx*dx+dz*dz>5)continue;
            Pos s=q.add(dx,dy,dz);
            if(s.loaded()&&nav.canStand(s.cell())&&near(q,s.cell().add(0,1.62,0),false)
                    &&nav.timberStandDistance(here,s.cell())!=Integer.MAX_VALUE)stands.add(s.cell());
        }
        stands.sort(Comparator.comparingInt(s->nav.timberStandDistance(here,s)));return stands;
    }
    private boolean alternateTimber(Mannequin body,WanderController nav,Backpack bag){
        if(constructionMaterial!=null||onStair(body.getLocation())||bag.usedSlots()>=26)return false;
        Location here=body.getLocation();World w=here.getWorld();
        if(!nav.canStand(here))return false;
        var candidates=new ArrayList<Pos>();
        for(Pos q:logs.keySet())if(q.loaded()&&q.world.equals(w.getUID())
                &&q.block().getType()==logs.get(q)&&q.center().distanceSquared(here)<=64
                &&!isDeferred(q.block()))candidates.add(q);
        candidates.sort(Comparator.comparingDouble(q->q.center().distanceSquared(here)));
        if(working!=null&&candidates.remove(working))candidates.addFirst(working);
        for(Pos q:candidates)if(near(q,body.getEyeLocation(),false)&&!occupied(body,q)){
            int before=harvested;
            if(cutLog(body,nav,bag,q)){alternateLogs+=harvested-before;return true;}
        }
        for(Pos q:candidates.stream().limit(4).toList()){
            for(int[] d:SIDES)for(int dy=-1;dy<=1;dy++){
                Pos stand=q.add(d[0],dy,d[1]);
                if(!stand.loaded()||!nav.canStand(stand.cell())||nav.targetDeferred(stand.cell(),false)
                        ||!near(q,stand.cell().add(0,1.62,0),false))continue;
                if(nav.approachTree(body,stand.cell()))return act(body,nav,"approaching reachable timber during scaffold retry");
            }
        }
        if(System.currentTimeMillis()<nextAlternateTree||logs.size()>=32)return false;
        nextAlternateTree=System.currentTimeMillis()+20000;
        // Nearby new trunks only; use mark's normal natural-tree validation.
        var trunks=new ArrayList<Pos>();
        Pos origin=Pos.of(here);
        for(int dx=-8;dx<=8;dx++)for(int dz=-8;dz<=8;dz++)for(int dy=-2;dy<=2;dy++){
            Pos q=origin.add(dx,dy,dz);
            if(!q.loaded()||logs.containsKey(q)||!log(q.block().getType())||isDeferred(q.block())||!editable(q,nav))continue;
            boolean reachable=false;
            for(int[] d:SIDES){
                Pos stand=q.add(d[0],0,d[1]);
                if(stand.loaded()&&nav.canStand(stand.cell())&&!nav.targetDeferred(stand.cell(),false)&&near(q,stand.cell().add(0,1.62,0),false)){reachable=true;break;}
            }
            if(reachable)trunks.add(q);
        }
        trunks.sort(Comparator.comparingDouble(q->q.center().distanceSquared(here)));
        for(Pos q:trunks.stream().limit(3).toList())if(mark(q.block(),nav))return act(body,nav,"queued alternate reachable tree");
        return false;
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag){
        if(!readable)return false;
        deferred.values().removeIf(t->t<=System.currentTimeMillis());
        if(retry>0){retry--;return false;}
        if(stair!=null){
            boolean changed=false;
            for(var it=supports.entrySet().iterator();it.hasNext();){
                var en=it.next();Pos p=en.getKey();
                if(p.loaded()&&p.block().getType()!=en.getValue()){it.remove();changed=true;}
            }
            if(changed){cleaning=true;dirty=true;save();}
            if(System.currentTimeMillis()<cleanupRetry){
                if(leaveStair(body,nav))return true;
                if(onStair(body.getLocation()))return false;
                if(cleaning&&IslandBuilder.plankCount(bag)<16)return supplyTimber(body,nav,bag);
                return false;
            }
            if(settleBuriedStep(body))return act(body,nav,state);
            if(System.currentTimeMillis()<cleanupRetry)return false;
            // Prefer useful nearby logs even when the old scaffold cooldown expires.
            if(cleaning&&constructionMaterial==null&&reclaimMaterial==null&&!onStair(body.getLocation())&&alternateTimber(body,nav,bag))return true;
            boolean ok=cleaning?finishStair(body,nav,bag):buildStair(body,nav,bag);
            if(!ok&&stair!=null)retry=10;
            return ok;
        }
        if(!supports.isEmpty()){state="temporary block journal needs original stair plan";return false;}
        if(logs.isEmpty()){interrupt();return false;}
        Location here=body.getLocation();
        List<Pos> candidates=new ArrayList<>();
        for(var it=logs.entrySet().iterator();it.hasNext();){
            var en=it.next();Pos p=en.getKey();
            if(!p.world.equals(here.getWorld().getUID()))continue;
            if(p.loaded()&&p.block().getType()!=en.getValue()){it.remove();dirty=true;continue;}
            if(!deferred.containsKey(p))candidates.add(p);
        }
        if(dirty)save();
        if(logs.isEmpty()){started=false;trees++;state="tree complete";dirty=true;save();return false;}
        candidates.sort(Comparator.comparingDouble(p->here.distanceSquared(p.center())));
        if(working!=null&&candidates.remove(working))candidates.addFirst(working);
        for(Pos p:candidates)if(p.loaded()&&near(p,body.getEyeLocation(),false)&&!occupied(body,p)){
            if(cutLog(body,nav,bag,p))return true;
            if(retry>0)return false;
        }
        // Look for a real standing cell next to the log, before making stairs.
        for(Pos p:candidates.stream().limit(8).toList()){
            if(!p.loaded()){
                if(nav.approachTree(body,p.cell()))return act(body,nav,"returning to unfinished tree");
                continue;
            }
            List<Location> stands=new ArrayList<>();
            for(int[] d:SIDES)for(int r=1;r<=2;r++)for(int h=-2;h<=1;h++){
                Pos q=p.add(d[0]*r,h,d[1]*r);
                if(q.loaded()&&nav.canStand(q.cell())&&near(p,q.cell().add(0,1.62,0),false))stands.add(q.cell());
            }
            stands.sort(Comparator.comparingDouble(here::distanceSquared));
            for(Location stand:stands)if(nav.approachTree(body,stand))return act(body,nav,"approaching unfinished tree");
            Stair s=chooseStair(body,nav,p);
            if(s!=null){
                stair=s;stairTarget=p;cleaning=false;started=true;dirty=true;
                if(!save()){stair=null;return false;}
                return act(body,nav,"planned temporary tree stairs");
            }
            defer(p);
        }
        state="unfinished tree; retrying accessible logs";retry=20;return false;
    }
    private void readMap(List<String> rows,Map<Pos,Material> into,boolean support){
        if(rows.size()>(support?MAX_RISE*2:LIMIT))throw new IllegalArgumentException("wood journal size");
        for(String row:rows){
            int cut=row.lastIndexOf(',');if(cut<0)throw new IllegalArgumentException("wood entry");
            Pos p=Pos.parse(row.substring(0,cut));Material m=Material.valueOf(row.substring(cut+1));
            if(support?!supportMaterial(m):!log(m))throw new IllegalArgumentException("wood material");
            into.put(p,m);
        }
    }
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());if(y.getInt("format",-1)!=1)throw new IllegalArgumentException("wood format");
            readMap(y.getStringList("logs"),logs,false);readMap(y.getStringList("supports"),supports,true);
            readMap(y.getStringList("supplyLogs"),supplyLogs,false);if(supplyLogs.size()>64)throw new IllegalArgumentException("supply journal size");
            String s=y.getString("stair");if(s!=null)stair=Stair.parse(s);
            String t=y.getString("target");if(t!=null)stairTarget=Pos.parse(t);
            String mat=y.getString("construction");if(mat!=null){constructionMaterial=Material.valueOf(mat);if(!supportMaterial(constructionMaterial)||stair==null||stairTarget==null)throw new IllegalArgumentException("construction journal");}
            String reclaim=y.getString("pillarReclaim");if(reclaim!=null){reclaimMaterial=Material.valueOf(reclaim);if((reclaimMaterial!=Material.COBBLESTONE&&reclaimMaterial!=Material.COBBLED_DEEPSLATE)||stair==null||stairTarget==null||constructionMaterial!=null)throw new IllegalArgumentException("pillar reclaim journal");}
            if(!supports.isEmpty()&&stair==null)throw new IllegalArgumentException("missing stair plan");
            if(stair!=null)for(Pos p:supports.keySet()){
                boolean match=false;for(int n=1;n<=stair.rise;n++)if(p.equals(stair.upper(n))||p.equals(stair.lower(n)))match=true;
                if(!match)throw new IllegalArgumentException("foreign support");
            }
            cleaning=y.getBoolean("cleaning");started=y.getBoolean("started");
        }catch(Exception e){logs.clear();supports.clear();supplyLogs.clear();stair=null;readable=false;logger.warning("Cannot read wood journal; original preserved: "+e);}
    }
    boolean save(){
        if(!readable)return false;if(!dirty)return true;
        Path temp=null;
        try{
            YamlConfiguration y=new YamlConfiguration();y.set("format",1);y.set("cleaning",cleaning);y.set("started",started);
            y.set("logs",logs.entrySet().stream().map(e->e.getKey().encode()+","+e.getValue().name()).toList());
            y.set("supports",supports.entrySet().stream().map(e->e.getKey().encode()+","+e.getValue().name()).toList());
            y.set("supplyLogs",supplyLogs.entrySet().stream().map(e->e.getKey().encode()+","+e.getValue().name()).toList());
            if(stair!=null)y.set("stair",stair.encode());if(stairTarget!=null)y.set("target",stairTarget.encode());if(constructionMaterial!=null)y.set("construction",constructionMaterial.name());if(reclaimMaterial!=null)y.set("pillarReclaim",reclaimMaterial.name());
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"wood-",".tmp");
            Files.writeString(temp,y.saveToString());Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);dirty=false;return true;
        }catch(Exception e){logger.warning("Cannot save wood journal: "+e);return false;}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
}
