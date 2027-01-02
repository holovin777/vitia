package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/** Material-backed reversible mine: migrate the old horizontal gallery, then descend in steps. */
final class MineBrain {
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private record Shaft(UUID world,int hx,int hy,int hz,int x,int y,int z,int dx,int dz,int slope) {
        boolean matches(Location h){return h!=null&&world.equals(h.getWorld().getUID())&&hx==h.getBlockX()&&hy==h.getBlockY()&&hz==h.getBlockZ();}
        Location cell(World w,int n){return new Location(w,x+dx*n+.5,y-slope*n,z+dz*n+.5);}
        int limit(World w){return slope==0?64:Math.max(0,y-w.getMinHeight()-2);}
        String encode(){return world+","+hx+","+hy+","+hz+","+x+","+y+","+z+","+dx+","+dz+","+slope;}
    }
    private final Path file;
    private final Logger logger;
    private Shaft shaft;
    private final List<Shaft> retired=new ArrayList<>();
    private final Map<Shaft,Long> blockedShafts=new java.util.HashMap<>();
    private static final long BLOCKED_SHAFT_RETRY=5*60_000L;
    private static final int MAX_OPEN_ENTRANCES=5;
    private final java.util.Set<Shaft> sealed=new java.util.HashSet<>();
    private int sealedEntrances,filledEntranceBlocks,reinforcedRoofs,entranceRoofBlocks;
    private long nextEntranceRoof;
    private String entranceRoofState="idle";
    private String portalState="not inspected";
    private int portalBlocks,portalCleared,portalLights;
    private long nextPortalWork,nextSurfaceReturnAttempt,portalWorkSince;
    private Location portalWorkPosition,portalWorkTarget;
    private int portalReady,portalTotal,portalSupplyRequests;
    private long nextPortalApproach;
    private int portalApproachRepairs;
    private boolean oldShaftProtected(Location p){
        for(Shaft old:retired)if(!sealed.contains(old)&&routeOf(old,p,old.limit(p.getWorld())))return true;
        return false;
    }
    private Location portalStand(Mannequin body,WanderController nav,Block block,boolean cut){
        Location here=body.getLocation(),best=null;double score=Double.POSITIVE_INFINITY;
        for(Location stand:nav.gardenReachable(here)){
            if(!nav.repairStandSafe(stand,block)||stand.getBlockX()==block.getX()&&stand.getBlockZ()==block.getZ())continue;
            Location eye=stand.clone().add(0,1.62,0);
            if(!(cut?visible(eye,block):nav.roofPlacementVisible(eye,block)))continue;
            double d=stand.distanceSquared(here);if(d<score){score=d;best=stand;}
        }
        return best;
    }
    private boolean portalEdit(Mannequin body,WanderController nav,Backpack bag,Block block,Material material,boolean cut){
        if(!nav.entranceEditAllowed(block)||oldShaftProtected(block.getLocation())||!block.getWorld().getWorldBorder().isInside(block.getLocation().add(.5,.5,.5)))return false;
        Location stand=portalStand(body,nav,block,cut);
        if(stand==null){portalState="no visible portal work position";return false;}
        if(body.getLocation().distanceSquared(stand)>.12){
            long now=System.currentTimeMillis();Location here=body.getLocation();
            if(portalWorkPosition==null||!CaveCell.of(here).equals(CaveCell.of(portalWorkPosition))||!block.getLocation().equals(portalWorkTarget)){portalWorkSince=now;portalWorkPosition=here;portalWorkTarget=block.getLocation();}
            if(now-portalWorkSince>=12000){nextPortalWork=now+30000;portalWorkPosition=null;portalState="portal stand stalled; deferred";return false;}
            if(nav.approachProject(body,stand)){portalState="walking to portal construction";nav.setWorkState(portalState);return true;}
            return false;
        }
        portalWorkPosition=null;
        if(caveOccupied(body,block)||!nav.mineBudgetAvailable())return false;
        if(cut){
            Material m=block.getType(),t=tool(bag,m);
            if(!safeCut(block,nav,bag)||!visible(body.getEyeLocation(),block)||t==null)return false;
            if(!bag.useToolAll(t,new ArrayList<>(block.getDrops(bag.tool(t)))))return false;
            block.setType(Material.AIR,true);portalCleared++;
        }else{
            if(!block.getType().isAir()||!nav.roofPlacementVisible(body.getEyeLocation(),block)||!roofSupport(block)||!bag.consumePlain(material,1))return false;
            block.setType(material,false);if(material==Material.TORCH)portalLights++;else portalBlocks++;
        }
        nav.countMineEdit();nav.groundsEdited(block);nav.penTerrainChanged();body.swingMainHand();nextSurvey=0;
        portalState=cut?"cleared obstruction from known entrance":"built mine entrance "+material.name();nav.setWorkState(portalState);return true;
    }
    // Preserve the actual shaft walking envelope. Decorative stone is added
    // only at the two side columns and over the clear three-block passage.
    boolean renovateEntrance(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(home==null||shaft==null||!shaft.matches(home)||frontier<3||inMine(home,body.getLocation()))return false;
        long now=System.currentTimeMillis();if(now<nextPortalWork)return false;
        nextPortalWork=now+1200;
        World w=home.getWorld();Location entry=shaft.cell(w,0),here=body.getLocation();
        if(here.distanceSquared(home)>24*24||!loaded(w,entry.getBlockX(),entry.getBlockY(),entry.getBlockZ()))return false;
        // Remove only loose earth/stone obstacles inside the known first
        // three shaft cells, never furniture, glass, fences or player chests.
        for(int n=0;n<=2;n++){
            Location p=shaft.cell(w,n);
            for(int h=(shaft.slope()==0?1:2);h>=0;h--){
                Block b=p.clone().add(0,h,0).getBlock();
                Material m=b.getType();
                if(open(b))continue;
                if(m!=Material.COBBLESTONE&&m!=Material.COBBLED_DEEPSLATE&&m!=Material.DIRT&&m!=Material.SANDSTONE&&m!=Material.STONE){
                    portalState="preserving non-portal obstruction "+m;return false;
                }
                if(portalEdit(body,nav,bag,b,null,true))return true;
                portalState="entrance obstruction not safely reachable";return false;
            }
        }
        if(!nav.canStand(entry)||!readyStep(shaft,1,w,nav)||!nav.mineEdge(entry,shaft.cell(w,1))){
            portalState="entrance walking geometry requires repair";return false;
        }
        // Never block the only surface exit. An exterior dry neighbor must
        // remain outside the two side columns.
        boolean exterior=false;
        for(int dy:new int[]{0,1,-1}){
            Location outside=entry.clone().add(-shaft.dx(),dy,-shaft.dz());
            if(nav.mineEdge(entry,outside))exterior=true;
        }
        List<Block> frame=new ArrayList<>();
        int height=shaft.slope()==0?2:3;
        for(int sign:new int[]{-1,1})for(int h=0;h<=height;h++)
            frame.add(entry.clone().add(-shaft.dz()*sign,h,shaft.dx()*sign).getBlock());
        frame.add(entry.clone().add(0,height,0).getBlock());
        portalReady=0;portalTotal=frame.size();
        for(Block b:frame)if(solid(b))portalReady++;
        boolean connected=nav.mineCommuteDistance(home,entry)!=Integer.MAX_VALUE;
        // A verified side approach is preferable to endless straightening.
        if(portalReady==portalTotal&&connected)exterior=true;
        Material stone=bag.count(Material.COBBLED_DEEPSLATE)>8?Material.COBBLED_DEEPSLATE:bag.count(Material.COBBLESTONE)>8?Material.COBBLESTONE:null;
        if(stone==null&&(!exterior||portalReady<portalTotal)){
            for(Material m:new Material[]{Material.COBBLED_DEEPSLATE,Material.COBBLESTONE}){
                if(nav.storedSupply(m)==0||bag.count(m)+nav.storedSupply(m)<=8)continue;
                long before=bag.revision();
                if(nav.fetchSupply(body,bag,m,Math.min(24,bag.count(m)+nav.storedSupply(m)))){
                    if(bag.revision()!=before)portalSupplyRequests++;
                    portalState="collecting stored portal stone";return true;
                }
            }
            portalState="waiting for reachable portal stone reserve";return false;
        }
        if(!exterior){
            if(now<nextPortalApproach)return false;
            nextPortalApproach=now+8000;
            // One grounded approach step where the existing bank has a
            // two-block rise. Preserve a clear route around the excavation.
            for(int dy:new int[]{1,0,-1}){
                Location q=entry.clone().add(-shaft.dx(),dy,-shaft.dz());
                if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ()))continue;
                boolean onward=false;
                for(int h:new int[]{0,1,-1})if(nav.canStand(q.clone().add(-shaft.dx(),h,-shaft.dz())))onward=true;
                if(!onward)continue;
                Block floor=q.getBlock().getRelative(0,-1,0);
                if(floor.getType().isAir()&&solid(floor.getRelative(0,-1,0))&&open(q.getBlock())&&open(q.getBlock().getRelative(0,1,0))
                        &&portalEdit(body,nav,bag,floor,stone,false)){nextPortalApproach=now+1200;portalApproachRepairs++;return true;}
                if(solid(floor)){
                    for(int h=1;h>=0;h--){
                        Block b=q.clone().add(0,h,0).getBlock();
                        Material m=b.getType();
                        if(m==Material.COBBLESTONE||m==Material.COBBLED_DEEPSLATE||m==Material.DIRT||m==Material.STONE||m==Material.SANDSTONE)
                            if(portalEdit(body,nav,bag,b,null,true)){nextPortalApproach=now+1200;portalApproachRepairs++;return true;}
                    }
                }
            }
            portalState="preserving side access; no safe straight approach";return false;
        }
        for(Block b:frame){
            if(solid(b))continue;
            if(!b.getType().isAir()||!roofSupport(b)||!nav.entranceEditAllowed(b.getLocation().getBlock()))continue;
            if(portalEdit(body,nav,bag,b,stone,false))return true;
        }
        if(portalReady<portalTotal){portalState="partial frame; safe work positions pending";return false;}
        int existingLights=0;
        for(int sign:new int[]{-1,1}){
            Block torch=entry.clone().add(-shaft.dz()*sign,height+1,shaft.dx()*sign).getBlock();
            if(torch.getType()==Material.TORCH)existingLights++;
            if(torch.getType()==Material.TORCH||!torch.getType().isAir()||bag.count(Material.TORCH)<=requiredTorches())continue;
            if(portalEdit(body,nav,bag,torch,Material.TORCH,false))return true;
        }
        portalState=existingLights==2?(connected?"stone portal complete; lit verified home approach":"stone portal complete; lit reversible staircase"):"stone frame complete; lighting pending "+existingLights+"/2";return false;
    }
    private long nextClosure,closureDeadline;
    private Shaft closureTarget;
    private String closureState="idle";
    private int shaftSwitches;
    private boolean readable=true,dirty,returning,replaceAfterExit;
    private static final int MIN_LIGHT=8;
    private int mined,lit,work,frontier,tripCuts,faceFailures,siteCursor;
    private int wallOres,prospectCuts,prospectBays,adequateLightCells,minObservedLight=-1;
    private long nextLightCheck;
    private int cachedLightAt=-1;
    private int cachedLightFrontier=-1;
    private long nextRetry,nextEdit,nextSurvey,starterUntil,nextRetiredScan;
    private int restoredShafts,maxVerifiedFrontier;
    private final Map<Shaft,Integer> inspectedThrough=new java.util.HashMap<>();
    private int inspectedSteps,reviewOreCuts,reviewVisits,entryFailures;
    private long nextReviewSelection,entryCommitUntil,floorRetryUntil;
    private static final int CAVE_RANGE=16, TUNNEL_RANGE=6;
    private record Portal(Shaft shaft,int step,int sign){
        String encode(){return shaft.encode()+"|"+step+"|"+sign;}
    }
    private final java.util.Set<Portal> surveyedPortals=new java.util.HashSet<>();
    private final Map<Portal,Long> portalRetry=new java.util.HashMap<>();
    private final Map<Portal,List<CaveCell>> mappedPassages=new java.util.LinkedHashMap<>();
    // Historical high-water mark, independent of route selection.
    private int deepestReachedY=Integer.MAX_VALUE;
    private int accessRecoveryAttempts;
    private String accessRecoveryState="idle";
    private void rememberDepth(int y){if(y<deepestReachedY){deepestReachedY=y;dirty=true;}}
    private static int routeDepth(List<CaveCell> route){return route.stream().mapToInt(CaveCell::y).min().orElse(Integer.MAX_VALUE);}
    private int deepestRememberedY(){return mappedPassages.values().stream().mapToInt(MineBrain::routeDepth).min().orElse(Integer.MAX_VALUE);}
    private static String depthLabel(int y){return y==Integer.MAX_VALUE?"unknown":Integer.toString(y);}
    private record CaveCell(int x,int y,int z){
        static CaveCell of(Location p){return new CaveCell(p.getBlockX(),p.getBlockY(),p.getBlockZ());}
        Location at(World w){return new Location(w,x+.5,y,z+.5);}
        String encode(){return x+","+y+","+z;}
    }
    private Portal cavePortal;
    private final List<CaveCell> cavePath=new ArrayList<>();
    private boolean caveReturning,caveDig,caveComplete,caveExtending;
    private int caveVisits,caveSteps,caveOreCuts,caveTunnelCuts,caveLights,caveMeals,caveTrips;
    private String caveState="waiting for side survey";
    private static final int DEEP_FOOD=55, PREFERRED_FOOD=65, DEEP_TORCHES=12, DEEP_FREE=6, DEEP_PICK_LIFE=72;
    private static final int EXTENDED_RANGE=24, PROJECT_RANGE=32, PROJECT_INCREMENT=6;
    private static final int DEEP_ROUTE_LIMIT=160, DEEP_VISIT_LIMIT=1536, DEEP_SHIFT_VISITS=384;
    private final Map<Portal,java.util.LinkedHashSet<CaveCell>> deepVisited=new java.util.LinkedHashMap<>();
    private final java.util.Set<Portal> deepDone=new java.util.HashSet<>(),surveyLimited=new java.util.HashSet<>();
    private final Map<Portal,Long> surveyReviewAfter=new java.util.HashMap<>();
    private static final long SURVEY_REVIEW_DELAY=30*60_000L;
    private boolean deepLimitSeen;
    private Portal committedSurveyPortal;
    private long committedSurveyUntil;
    private int committedWorkToken;
    private int surveyStartCuts,surveyStartSteps,surveyStartLights,emptySurveyTrips,productiveSurveyTrips,frontierDeferrals;
    private record TravelCell(UUID world,CaveCell cell){}
    private final MineTravel<TravelCell> mineTravel=new MineTravel<>();
    private long surveyStartNovel;
    private enum SpatialKind { FRONTIER, ORE, BRIDGE, LIGHT, OUTPOST, WIDEN, SCOUT, VEIN, SAMPLE }
    private boolean committedScout;
    private CaveCell scoutOrigin;
    private int lookoutPlans,lookoutArrivals,samplePlans,sampleCuts,prospectSteps,veinPlans,veinCuts,veinHarvests;
    private final SpatialTargets<TravelCell> emptyLookouts=new SpatialTargets<>();
    private int lookoutFaceChecks,lookoutFaceMatches,lookoutDeferrals;
    private int laneChecks,laneRejects,prospectAborts;
    private record VeinKey(UUID world,Portal portal,CaveCell stand,CaveCell ore){}
    private record VeinCandidate(VeinKey key,int score,long rank){}
    private record VeinMemo(Set<CaveCell> exit,VeinRoute.Memo memo){}
    private final VeinRoute.Rotation<VeinKey> veinRotation=new VeinRoute.Rotation<>();
    private final VeinRoute.Retry<TravelCell,CaveCell> veinRetry=new VeinRoute.Retry<>();
    private int veinCooldownSkips,veinTargetCooldownSkips;
    private boolean veinRetryReady(VeinKey key,long now){
        var target=new TravelCell(key.world(),key.ore());
        if(!veinRetry.targetReady(target,now)){veinTargetCooldownSkips++;return false;}
        if(!veinRetry.ready(target,key.stand(),now)){veinCooldownSkips++;return false;}
        return true;
    }
    private final java.util.LinkedHashMap<VeinKey,VeinMemo> veinMemory=new java.util.LinkedHashMap<>(16,.75f,true);
    private int veinScheduled,veinMemoRechecks,veinMemoInvalidations;
    private int veinHeightPlans,veinAscents,veinDescents,veinBuildPlans,veinSupports,veinCrossings,veinBuildMisses;
    private int veinGapRejects,veinSightRejects,veinClearanceRejects;
    private int veinDanger,veinTool,veinUnsafe,veinNoRoute,veinBudgetStops,veinWalks,veinTurns;
    private final Map<VeinRoute.Tile,Integer> veinBlocked=new java.util.EnumMap<>(VeinRoute.Tile.class);
    private final java.util.ArrayDeque<String> veinAttemptJournal=new java.util.ArrayDeque<>();
    private final java.util.LinkedHashSet<CaveCell> veinAttemptTargets=new java.util.LinkedHashSet<>();
    private final Map<String,Integer> veinRejectDetails=new java.util.TreeMap<>();
    private final Map<Material,Integer> minedOreTypes=new java.util.EnumMap<>(Material.class);
    private int galleryOreGuidedChoices;
    private void noteVeinAttempt(Portal portal,Location stand,Block oreBlock,String outcome,int probes,Map<String,Integer> detail){
        if(veinAttemptTargets.size()<4096)veinAttemptTargets.add(CaveCell.of(oreBlock.getLocation()));
        if(veinAttemptJournal.size()>=24)veinAttemptJournal.removeFirst();
        veinAttemptJournal.addLast("step="+portal.step()+" stand="+CaveCell.of(stand).encode()
                +" ore="+oreBlock.getType()+"@"+CaveCell.of(oreBlock.getLocation()).encode()
                +" outcome="+outcome+" probes="+probes+" blockers="+detail);
        detail.forEach((key,count)->veinRejectDetails.merge(key,count,Integer::sum));
    }
    private static VeinRoute.Tile rejectVeinTile(VeinRoute.Tile tile,String detail,Map<String,Integer> trace){
        if(trace!=null)trace.merge(detail,1,Integer::sum);
        return tile;
    }
    private String prospectState="no survey sample yet";
    private record SpatialGoal(SpatialKind kind,CaveCell stand,CaveCell target,List<VeinRoute.Step> approach){
        SpatialGoal(SpatialKind kind,CaveCell stand,CaveCell target){this(kind,stand,target,List.of());}
    }
    private record SpatialKey(UUID world,SpatialKind kind,CaveCell target){}
    private final SpatialTargets<SpatialKey> spatialRetries=new SpatialTargets<>();
    private SpatialGoal spatialGoal;
    private int cacheScans,cachePlans,cacheOffset,widenPlans,widenCuts,adaptivePlans,darkPlans;
    private long nextCacheSearch;
    private boolean adaptiveSurvey(){return UndergroundSurveyPolicy.adapt(emptySurveyStreak);}
    private boolean cacheRange(CaveCell c){
        CaveCell origin=outpost.stand();
        return UndergroundSurveyPolicy.inCacheRange(c.x()-origin.x(),c.y()-origin.y(),c.z()-origin.z());
    }
    private final SpatialTargets<SpatialTargets.Approach<TravelCell>> missedLights=new SpatialTargets<>();
    private int standLights,lightMisses,lightReplans,surveyStartFixtures;
    private boolean lightBlocked(Location from,Location to){
        return to.getBlock().getLightFromBlocks()<MIN_LIGHT
                &&!missedLights.ready(new SpatialTargets.Approach<>(travelCell(from),travelCell(to)),System.currentTimeMillis());
    }
    private void missLight(Location from,Location to){
        missedLights.defer(new SpatialTargets.Approach<>(travelCell(from),travelCell(to)),System.currentTimeMillis());
        lightMisses++;
    }
    private final java.util.ArrayDeque<CaveCell> localSurveyRoute=new java.util.ArrayDeque<>();
    private CaveCell localSurveyTarget;
    private long nextLocalSurvey,nextDiscoveryScan;
    private int localSurveyPlans,localSurveyMoves,localSurveyArrivals,localSurveyFailures;
    private String localSurveyState="waiting for open branch";
    private final Map<TravelCell,String> undergroundDiscoveries=new java.util.LinkedHashMap<>();
    // Persist only actual observations and paid, placed equipment. The
    // outpost does not replace the home or the verified shaft return.
    private final Map<TravelCell,String> undergroundHazards=new java.util.LinkedHashMap<>();
    private record Outpost(UUID world,CaveCell stand,CaveCell chest,CaveCell furnace){}
    private Outpost outpost;
    private long nextOutpostProbe,nextHazardScan,nextOutpostPack,outpostHoldUntil,outpostKitDeadline;
    private int outpostExcavated,outpostWallCandidates;
    private String outpostBuildDetail="no wall selected";
    private int outpostPlaced,outpostFoodDeposits,outpostFoodWithdrawals,outpostCandidates,outpostHazardRejects;
    private String outpostState="seeking a lit side alcove",outpostPackState="optional equipment not packed";
    private static String encodeOutpostCell(CaveCell c){return c==null?"-":c.encode();}
    private static CaveCell decodeOutpostCell(String row){
        if(row.equals("-"))return null;
        String[] v=row.split(",");if(v.length!=3)throw new IllegalArgumentException("outpost cell");
        return new CaveCell(Integer.parseInt(v[0]),Integer.parseInt(v[1]),Integer.parseInt(v[2]));
    }
    private int spatialPlans,spatialArrivals,spatialFailures,spatialNoTarget,spatialOreCuts,spatialBridges;
    private final CaveBridge bridges=new CaveBridge();
    private int bridgePlans,bridgeCrossings,bridgeFailures,bridgeSightRejects,bridgeDeadEnds,bridgeFallbacks;
    private boolean bridgeFallback,bridgeShift;
    private String lastTargetFailure="none";
    private String spatialState="waiting for verified target";
    private boolean spatialReady(World w,SpatialKind kind,CaveCell c){
        return spatialRetries.ready(new SpatialKey(w.getUID(),kind,c),System.currentTimeMillis());
    }
    private void deferSpatial(World w,SpatialKind kind,CaveCell c){
        spatialRetries.defer(new SpatialKey(w.getUID(),kind,c),System.currentTimeMillis());dirty=true;
    }
    private boolean globallyKnown(Location q){return mineTravel.known(travelCell(q));}
    private int emptySurveyStreak, productiveGalleryStarts, productiveGalleryCuts;
    private long nextProductiveGallery;
    private int galleryFollowups,galleryFollowupStarts,galleryReloadReturns;
    private boolean productiveGalleryFollowup;
    private Portal productiveGalleryPortal;
    private List<CaveCell> productiveGalleryResume=List.of();
    private final VeinRoute.Rotation<Portal> galleryResumeRotation=new VeinRoute.Rotation<>();
    private int galleryResumeChecks,galleryResumeStarts;
    private int galleryExitRejects,galleryRangeSkips,galleryFaceMisses;
    private int gallerySpurChecks,gallerySpurStarts,gallerySpurCuts;
    private final Map<Portal,Integer> gallerySpurOffsets=new java.util.HashMap<>();
    private CaveCell plannedSpurFace,activeSpurFace;
    private boolean productiveGallery;
    private String productiveGalleryState="waiting for empty survey threshold";
    private int galleryFacesChecked,galleryFacesMapped,galleryFacesAnchorRejected,galleryFacesUnsafe;
    private final java.util.ArrayDeque<String> blastJournal=new java.util.ArrayDeque<>();
    private final java.util.LinkedHashSet<TravelCell> blastFloors=new java.util.LinkedHashSet<>();
    private int observedBlasts,blastRouteHits,blastFloorRepairs,lowYieldDeferrals;
    private final SurveyRest surveyRest=new SurveyRest();
    private boolean nearBlast(Location center,CaveCell c,int radius){
        return Math.abs((long)c.x()-center.getBlockX())<=radius&&Math.abs((long)c.y()-center.getBlockY())<=radius
                &&Math.abs((long)c.z()-center.getBlockZ())<=radius;
    }
    private void inspectBlastCell(Location center,CaveCell c,java.util.Set<CaveCell> destroyed,java.util.Set<CaveCell> hits){
        if(!nearBlast(center,c,12))return;
        for(int dy=-1;dy<=2;dy++){
            CaveCell q=new CaveCell(c.x(),c.y()+dy,c.z());
            if(!destroyed.contains(q))continue;
            hits.add(q);
            if(dy==-1&&blastFloors.size()<128)blastFloors.add(new TravelCell(center.getWorld().getUID(),c));
        }
    }
    // Called at MONITOR, before actual block destruction. Keep recorded
    // coordinates but never assume damage until checked against live geometry.
    boolean noteBlast(Location center,List<Block> blocks,Location home,boolean nearBody){
        if(home==null||!home.getWorld().equals(center.getWorld()))return false;
        boolean nearby=nearBody||center.distanceSquared(home)<=48*48;
        boolean mineNearby=false;
        var destroyed=new java.util.HashSet<CaveCell>();
        for(Block b:blocks)if(b.getWorld().equals(center.getWorld())&&destroyed.size()<512)
            destroyed.add(CaveCell.of(b.getLocation()));
        var hits=new java.util.HashSet<CaveCell>();
        boolean activeHit=false;
        if(shaft!=null&&shaft.world().equals(center.getWorld().getUID())){
            World world=center.getWorld();
            int length=Math.min(shaft.limit(world),Math.max(frontier,maxVerifiedFrontier));
            for(int n=0;n<=length;n++){
                CaveCell c=CaveCell.of(shaft.cell(world,n));
                if(nearBlast(center,c,24))mineNearby=true;
                inspectBlastCell(center,c,destroyed,hits);
            }
            int shaftHits=hits.size();
            for(CaveCell c:cavePath){
                if(nearBlast(center,c,24))mineNearby=true;
                inspectBlastCell(center,c,destroyed,hits);
            }
            activeHit=hits.size()>shaftHits;
            for(var e:mappedPassages.entrySet()){
                if(!e.getKey().shaft().equals(shaft))continue;
                for(CaveCell c:e.getValue()){
                    if(nearBlast(center,c,24))mineNearby=true;
                    inspectBlastCell(center,c,destroyed,hits);
                }
            }
        }
        if(!nearby&&!mineNearby)return false;
        observedBlasts++;blastRouteHits+=hits.size();
        if(blastJournal.size()>=16)blastJournal.removeFirst();
        blastJournal.addLast(java.time.Instant.now()+" world="+center.getWorld().getUID()+" at="+CaveCell.of(center).encode()
                +" blocks="+blocks.size()+" route blocks="+hits.size()+" near Vitia="+nearBody);
        if(!hits.isEmpty()){
            nextSurvey=0;nextLightCheck=0;nextGeometryCheck=0;
            if(activeHit&&deepMode&&!returning){deepUncertain=true;caveComplete=false;caveReturning=true;interrupt();}
        }
        dirty=true;save();return nearby||!hits.isEmpty();
    }
    private boolean repairRecordedBlastFloor(Mannequin body,WanderController nav,Backpack bag,Location next){
        TravelCell key=travelCell(next);
        if(!blastFloors.contains(key)||!loaded(next.getWorld(),next.getBlockX(),next.getBlockY()-1,next.getBlockZ()))return false;
        if(nav.canStand(next)){blastFloors.remove(key);dirty=true;return false;}
        if(body.getLocation().distanceSquared(next)>9)return false;
        if(repairFloor(body,nav,bag,next)){blastFloors.remove(key);blastFloorRepairs++;dirty=true;return true;}
        return false;
    }
    private String blastDescription(){
        return " | Creeper blasts this session: "+observedBlasts+" | Blast route blocks recorded: "+blastRouteHits
                +" | Pending blast floor checks: "+blastFloors.size()+" | Blast floors repaired: "+blastFloorRepairs
                +" | Recent blast journal: "+blastJournal+" | Low-yield survey deferrals: "+lowYieldDeferrals
                +" | Spatial target plans/arrivals/failures/no-target: "+spatialPlans+"/"+spatialArrivals+"/"+spatialFailures+"/"+spatialNoTarget
                +" | Spatial ore cuts/bridges: "+spatialOreCuts+"/"+spatialBridges+" | Spatial deferred targets: "+spatialRetries.size(System.currentTimeMillis())+" | Spatial objective: "+spatialState
                +" | Bridge plans/placements/crossings/failures: "+bridgePlans+"/"+spatialBridges+"/"+bridgeCrossings+"/"+bridgeFailures
                +" | Bridge preview sight/dead ends: "+bridgeSightRejects+"/"+bridgeDeadEnds
                +" | Bridge local retries/pauses: "+bridgeFallbacks+"/"+bridges.pauses()+" | Bridge pause ms: "+bridges.remaining(System.currentTimeMillis())
                +" | Last failed objective: "+lastTargetFailure
                +" | Productive gallery starts/cuts: "+productiveGalleryStarts+"/"+productiveGalleryCuts+" | Empty survey streak: "+emptySurveyStreak+" | Productive gallery: "+productiveGalleryState
                +" | Gallery faces checked/mapped/anchor rejected/unsafe: "+galleryFacesChecked+"/"+galleryFacesMapped+"/"+galleryFacesAnchorRejected+"/"+galleryFacesUnsafe
                +" | Gallery continuation checks/starts: "+galleryResumeChecks+"/"+galleryResumeStarts
                +" | Gallery tip skips exit/range/no face: "+galleryExitRejects+"/"+galleryRangeSkips+"/"+galleryFaceMisses
                +" | Gallery spur checks/starts/cuts: "+gallerySpurChecks+"/"+gallerySpurStarts+"/"+gallerySpurCuts
                +" | Gallery follow-up credits/starts: "+galleryFollowups+"/"+galleryFollowupStarts
                +" | Gallery reload returns: "+galleryReloadReturns
                +" | Empty survey settlement breaks: "+surveyRest.breaks()+" | Settlement break ms: "+surveyRest.remaining(System.currentTimeMillis());
    }
    private int surveyStartOreCuts;
    private TravelCell travelCell(Location p){return new TravelCell(p.getWorld().getUID(),CaveCell.of(p));}
    private int surveyWorkToken(){return mined+lit+supportedFloors+caveBerries+outpostPlaced;}
    private void seedTravelMemory(){
        for(var e:mappedPassages.entrySet())for(CaveCell c:e.getValue())mineTravel.seed(new TravelCell(e.getKey().shaft().world(),c));
        for(var e:deepVisited.entrySet())for(CaveCell c:e.getValue())mineTravel.seed(new TravelCell(e.getKey().shaft().world(),c));
    }
    // Called only from the navigation controller's successful finishMove.
    // Cooldown, centering and failed route attempts are not transitions.
    void noteMineMove(Location home,Location from,Location to,String action){
        if(shaft==null||home==null||!shaft.matches(home)||!from.getWorld().getUID().equals(shaft.world())
                ||!from.getWorld().equals(to.getWorld()))return;
        boolean cave=cavePortal!=null;
        if(!cave&&!inMine(home,from)&&!inMine(home,to))return;
        MineTravel.Phase phase=!cave?MineTravel.Phase.SHAFT:
                returning||caveReturning||action.equals("walking verified cave return")||action.equals("running from danger")
                        ?MineTravel.Phase.RETURN:MineTravel.Phase.SURVEY;
        long now=System.currentTimeMillis();mineTravel.work(now,surveyWorkToken());
        mineTravel.move(travelCell(from),travelCell(to),phase,now);
        if(cave&&caveLeads.remove(travelCell(to))!=null){leadArrivals++;dirty=true;}
    }
    private final Map<Portal,Map<CaveCell,Long>> deferredFrontierCells=new java.util.HashMap<>();
    private boolean frontierDeferred(Portal p,CaveCell cell){
        return deferredFrontierCells.getOrDefault(p,Map.of()).getOrDefault(cell,0L)>System.currentTimeMillis();
    }
    private void deferFrontier(Portal p,CaveCell cell){
        if(deferredFrontierCells.size()>=128&&!deferredFrontierCells.containsKey(p))deferredFrontierCells.clear();
        var cells=deferredFrontierCells.computeIfAbsent(p,k->new java.util.HashMap<>());
        cells.values().removeIf(until->until<=System.currentTimeMillis());
        if(cells.size()>=128)cells.clear();
        cells.put(cell,System.currentTimeMillis()+600000);frontierDeferrals++;
    }
    private boolean surveyCommitted(){
        return committedSurveyPortal!=null&&shaft!=null&&committedSurveyPortal.shaft().equals(shaft)
                &&committedSurveyPortal.step()<=frontier&&committedSurveyUntil>System.currentTimeMillis();
    }
    private int deepVisitStart,surveyRevisits,surveyBudgetReturns,surveyFrontierPlans;
    private String surveyFrontierState="not selected";
    private boolean surveyDeferred(Portal p){return surveyLimited.contains(p);}
    private Portal reviewPortal(){
        if(shaft==null)return null;
        long now=System.currentTimeMillis();
        return mappedPassages.keySet().stream().filter(p->p.shaft().equals(shaft)&&p.step()<=frontier
                &&(deepDone.contains(p)||surveyLimited.contains(p))
                &&surveyReviewAfter.getOrDefault(p,0L)<=now&&portalRetry.getOrDefault(p,0L)<=now&&!fatalMappedRoute(p))
                .min(java.util.Comparator.<Portal>comparingLong(p->surveyReviewAfter.getOrDefault(p,0L))
                        .thenComparingInt(p->-knownOreCount(p)).thenComparingInt(p->deepLandmarks.containsKey(p)?0:1)
                        .thenComparingInt(Portal::step)).orElse(null);
    }
    private void beginSurveyReview(Portal p){
        if(!deepDone.contains(p)&&!surveyLimited.contains(p))return;
        if(hasOreRetry(p))oreRetryAttempted.add(p);
        deepDone.remove(p);surveyLimited.remove(p);
        surveyReviewAfter.put(p,System.currentTimeMillis()+SURVEY_REVIEW_DELAY);
        surveyRevisits++;dirty=true;save();
    }
    // A work limit is not geological evidence of a dead end.
    private void markSurveyLimit(Portal p,boolean shiftOnly){
        if(!surveyLimited.contains(p))surveyBudgetReturns++;
        deepDone.remove(p);surveyLimited.add(p);
        surveyReviewAfter.put(p,System.currentTimeMillis()+(shiftOnly?120000:SURVEY_REVIEW_DELAY));
        deepLimitSeen=true;dirty=true;
    }
    private final Map<Portal,CaveCell> deepLandmarks=new java.util.LinkedHashMap<>();
    private long nextLandmarkScan,nextDistantOreScan;
    private int distantOresSeen,oreApproachSteps,naturalAccessSteps,protectedSurveySteps;
    private String undergroundPolicy="seeking natural access";
    private static final int ORE_MEMORY_LIMIT=128, ORE_MEMORY_VERSION=1;
    private final Map<Portal,java.util.LinkedHashSet<CaveCell>> rememberedOres=new java.util.LinkedHashMap<>();
    private int floorOreCuts,ceilingOreCuts,caveBerries,oreResurveys;
    private final java.util.Set<Portal> oreRetryAttempted=new java.util.HashSet<>();
    private final VeinRoute.Rotation<Portal> orePortalRotation=new VeinRoute.Rotation<>();
    private int orePortalSelections;
    private String oreState="looking for exposed ores";
    private final Map<Shaft,java.util.LinkedHashSet<CaveCell>> shaftOreMemory=new java.util.LinkedHashMap<>();
    private final Map<CaveCell,Long> supplyOreRetry=new java.util.HashMap<>();
    private int supplyFrontierSteps,supplyFrontierLights,directedProspects,observedShaftOres;
    private String supplyTargetState="no observed target";
    private int supplyOreCandidates,supplyOreInvisible,supplyOreToolBlocked,supplyOreUnsafe;
    private void rememberOre(Block b){
        if(cavePortal==null){
            if(shaft!=null&&shaft.world().equals(b.getWorld().getUID())){
                var cells=shaftOreMemory.computeIfAbsent(shaft,s->new java.util.LinkedHashSet<>());
                if(cells.size()<256&&cells.add(CaveCell.of(b.getLocation()))){observedShaftOres++;dirty=true;}
            }
            return;
        }
        var cells=rememberedOres.computeIfAbsent(cavePortal,p->new java.util.LinkedHashSet<>());
        if(cells.size()<ORE_MEMORY_LIMIT&&cells.add(CaveCell.of(b.getLocation())))dirty=true;
    }
    private void forgetOre(Block b){
        CaveCell c=CaveCell.of(b.getLocation());
        for(var e:rememberedOres.entrySet())if(e.getKey().shaft().world().equals(b.getWorld().getUID())&&e.getValue().remove(c))dirty=true;
        for(var e:shaftOreMemory.entrySet())if(e.getKey().world().equals(b.getWorld().getUID())&&e.getValue().remove(c))dirty=true;
        supplyOreRetry.remove(c);
    }
    private int rememberedOreCount(){return rememberedOres.values().stream().mapToInt(java.util.Set::size).sum();}
    private int orePresent,oreUnloaded,oreStale,oreWorkPlans,oreDetours,oreStandChecks,oreSightMisses,oreUnsafe;
    private long nextOreWalk,nextLocalVeinProbe;
    private int localVeinChecks,localVeinPlans;
    private CaveCell walkOre;
    private java.util.Set<CaveCell> activeOreCells(Portal portal){
        var cells=new java.util.LinkedHashSet<CaveCell>();
        var local=rememberedOres.get(portal);
        if(local!=null)cells.addAll(local);
        var stairs=shaftOreMemory.get(portal.shaft());
        if(stairs!=null)cells.addAll(stairs);
        for(var e:rememberedOres.entrySet()){
            if(!e.getKey().shaft().equals(portal.shaft()))continue;
            for(CaveCell c:e.getValue()){
                if(cells.size()>=OreSurvey.MEMORY_LIMIT)return cells;
                cells.add(c);
            }
        }
        return cells;
    }
    private java.util.Set<CaveCell> checkOreMemory(Portal portal,World w){
        var index=OreSurvey.check(activeOreCells(portal),c->{
            if(!loaded(w,c.x(),c.y(),c.z()))return OreSurvey.State.UNLOADED;
            return ore(w.getBlockAt(c.x(),c.y(),c.z()).getType())?OreSurvey.State.PRESENT:OreSurvey.State.MISSING;
        });
        orePresent=index.present().size();oreUnloaded=index.unloaded();
        if(!index.missing().isEmpty()){
            for(var e:rememberedOres.entrySet())if(e.getKey().shaft().equals(portal.shaft()))
                e.getValue().removeIf(index.missing()::contains);
            var stairs=shaftOreMemory.get(portal.shaft());
            if(stairs!=null)stairs.removeIf(index.missing()::contains);
            oreStale+=index.missing().size();dirty=true;
        }
        return index.present();
    }
    private Material oreSupport(Backpack bag){return MaterialEconomy.support(bag,4);}
    // A solid ore exchanged directly for a solid support never opens a hole.
    // Preserve route floors/ceilings and do not mine occupied columns.
    private boolean replaceableOre(Block b,Mannequin body,WanderController nav,Backpack bag){
        return exchangeAllowed(b,nav,bag)&&!oreBlockOccupied(body,b)&&visible(body.getEyeLocation(),b);
    }
    private boolean exchangeAllowed(Block b,WanderController nav,Backpack bag){
        if(!ore(b.getType())||pick(bag,b.getType())==null||oreSupport(bag)==null||!nav.mineEditAllowed(b)
                ||!b.getWorld().getWorldBorder().isInside(b.getLocation().add(.5,.5,.5))||!dry(b)||!b.getType().isOccluding())return false;
        for(int[] d:new int[][]{{0,1,0},{0,-1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}}){
            int x=b.getX()+d[0],y=b.getY()+d[1],z=b.getZ()+d[2];
            if(!loaded(b.getWorld(),x,y,z))return false;
            Block neighbor=b.getWorld().getBlockAt(x,y,z);
            // Atomic ore exchange keeps a water bank closed; never open lava.
            if(!dry(neighbor)&&neighbor.getType()!=Material.WATER)return false;
        }
        // Never substitute a block that supports a falling stack, crop or furniture.
        Material above=b.getRelative(0,1,0).getType();
        return !above.hasGravity()&&(above.isAir()||above==Material.TORCH||above==Material.WALL_TORCH
                ||above==Material.CAVE_VINES||above==Material.CAVE_VINES_PLANT||soil(above)||rock(above));
    }
    private boolean oreBlockOccupied(Mannequin body,Block b){
        BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return true;
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return true;
        return false;
    }
    private boolean needsOreSupport(Mannequin body,Block b){return needsOreSupport(body.getLocation(),b);}
    private boolean needsOreSupport(Location stand,Block b){
        if(b.getY()<stand.getBlockY()||caveProtected(b.getLocation())||protectRoute(b.getLocation())
                ||nearLandmark(b.getLocation())||structureAdjacent(b))return true;
        for(int[] d:new int[][]{{0,1,0},{0,-1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}}){
            int x=b.getX()+d[0],y=b.getY()+d[1],z=b.getZ()+d[2];
            if(loaded(b.getWorld(),x,y,z)&&b.getWorld().getBlockAt(x,y,z).getType()==Material.WATER)return true;
        }
        return false;
    }
    // Test the proposed work position, then recheck the actual eye, occupants and inventory on arrival.
    private boolean oreStand(Location stand,Block b,WanderController nav,Backpack bag){
        oreStandChecks++;
        if(!visible(stand.clone().add(0,1.62,0),b)){oreSightMisses++;return false;}
        if(!fatalNearby(b.getLocation())&&pick(bag,b.getType())!=null
                &&(needsOreSupport(stand,b)?exchangeAllowed(b,nav,bag):safeCut(b,nav,bag)))return true;
        oreUnsafe++;return false;
    }
    private boolean canHarvestOre(Mannequin body,WanderController nav,Backpack bag,Block b){
        if(needsOreSupport(body,b))return replaceableOre(b,body,nav,bag);
        return safeCut(b,nav,bag)&&!caveOccupied(body,b)&&visible(body.getEyeLocation(),b);
    }
    private boolean berryVisible(Location eye,Block b){
        var delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        World w=eye.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit==null||b.equals(hit.getHitBlock());
    }
    private boolean harvestCaveBerries(Mannequin body,WanderController nav,Backpack bag){
        if(bag.count(Material.GLOW_BERRIES)>=16)return false;
        Location here=body.getLocation();World w=here.getWorld();
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=0;dy<=2;dy++){
            int x=here.getBlockX()+dx,y=here.getBlockY()+dy,z=here.getBlockZ()+dz;
            if(!loaded(w,x,y,z))continue;
            Block b=w.getBlockAt(x,y,z);
            if(!(b.getBlockData() instanceof org.bukkit.block.data.type.CaveVinesPlant vines)||!vines.isBerries()
                    ||!nav.mineEditAllowed(b)||!berryVisible(body.getEyeLocation(),b))continue;
            if(System.currentTimeMillis()<nextEdit)return true;
            if(!bag.add(new ItemStack(Material.GLOW_BERRIES,1)))return false;
            vines.setBerries(false);b.setBlockData(vines,false);caveBerries++;body.swingMainHand();
            nextEdit=System.currentTimeMillis()+700;caveMessage(nav,"harvesting glow berries without cutting vines");return true;
        }
        return false;
    }
    private static final int BOTTOM_SIGN=2, LAST_BOTTOM_SIGN=4, BOTTOM_START=48;
    private static boolean bottomPortalKey(Portal p){return p.sign()>=BOTTOM_SIGN&&p.sign()<=LAST_BOTTOM_SIGN;}
    private static final int BOTTOM_MAX_CUTS=48;
    private int faceDiversions;
    private String blockedFaceCell="none";
    private Portal alternativeBottomPortal(){
        if(shaft==null||shaft.slope()!=1||frontier<BOTTOM_START||shaftWorld()==null)return null;
        long now=System.currentTimeMillis();
        for(int n=frontier;n>=Math.max(BOTTOM_START,frontier-12);n--){
            Portal p=new Portal(shaft,n,BOTTOM_SIGN);
            if(!deepDone.contains(p)&&!surveyDeferred(p)&&!mappedPassages.containsKey(p)&&portalRetry.getOrDefault(p,0L)<=now)return p;
        }
        return null;
    }
    private Location bottomTarget;
    private final Map<CaveCell,Long> bottomDeferred=new java.util.HashMap<>();
    private int bottomCuts,bottomSupports,bottomSteps,bottomLandings,bottomTripCuts;
    private String bottomState="waiting for deep staircase";
    private Portal bottomPortal(){
        if(shaft==null||shaft.slope()!=1||frontier<BOTTOM_START||shaftWorld()==null)return null;
        if(restoringKnownAccess())return null;
        boolean mappedTarget=hasMappedTargetAccess();
        if(!mappedTarget&&System.currentTimeMillis()<floorRetryUntil){Portal alternate=alternativeBottomPortal();if(alternate!=null)return alternate;}
        // A separate reserved portal preserves the engineered entrance, even
        // when an ordinary side passage at the same stair was marked surveyed.
        long now=System.currentTimeMillis();
        Portal original=mappedPassages.keySet().stream().filter(k->k.shaft().equals(shaft)&&k.sign()==BOTTOM_SIGN&&k.step()<=frontier)
                .max(java.util.Comparator.<Portal>comparingInt(p->mappedPassages.get(p).stream().anyMatch(c->c.y()<=SupplyPolicy.mineFloor(shaftWorld().getMinHeight()))?10000:0)
                        .thenComparingInt(p->mappedPassages.get(p).size()).thenComparingInt(Portal::step)).orElse(new Portal(shaft,frontier,BOTTOM_SIGN));
        for(int sign=BOTTOM_SIGN;sign<=LAST_BOTTOM_SIGN;sign++){
            Portal p=new Portal(shaft,original.step(),sign);
            if((deepDone.contains(p)||surveyDeferred(p))&&!hasOreRetry(p)||portalRetry.getOrDefault(p,0L)>now||fatalMappedRoute(p))continue;
            if(sign>BOTTOM_SIGN&&(!(deepDone.contains(original)||surveyDeferred(original))||mappedPassages.getOrDefault(original,List.of()).size()<40))continue;
            return p;
        }
        Portal deeper=new Portal(shaft,frontier,BOTTOM_SIGN);
        return !mappedTarget&&frontier>original.step()&&!deepDone.contains(deeper)&&!surveyDeferred(deeper)&&portalRetry.getOrDefault(deeper,0L)<=now?deeper:null;
    }
    private boolean bottomMode(){return cavePortal!=null&&bottomPortalKey(cavePortal);}
    private boolean deepMode,deepUncertain;
    private int deepBacktrack=-1,deepSteps,deepBacktracks,deepOreCuts,diamondOreCuts;
    private String deepObjective="seeking deepest known open passage";
    private int descentTarget(){
        World w=shaft==null?null:shaftWorld();return w==null?0:Math.min(shaft.slope()==0?64:Math.max(3,shaft.y()-SupplyPolicy.mineFloor(w.getMinHeight())),shaft.limit(w));
    }
    private World shaftWorld(){return org.bukkit.Bukkit.getWorld(shaft.world());}
    private boolean deepRegion(Portal p){return p.shaft().slope()==1&&p.step()>=24&&(p.step()>=frontier-24||p.shaft().y()-p.step()<=8);}
    private java.util.LinkedHashSet<CaveCell> visitedDeep(Portal p){
        return deepVisited.computeIfAbsent(p,k->new java.util.LinkedHashSet<>());
    }
    private boolean explorationRegion(Portal p){return p.shaft().slope()==1&&p.step()>=3;}
    private boolean waitingDeepPassage(){
        return shaft!=null&&mappedPassages.entrySet().stream().anyMatch(e->e.getKey().shaft().equals(shaft)
                &&e.getKey().step()<=frontier&&explorationRegion(e.getKey())&&e.getValue().size()>1);
    }
    private boolean hasMappedTargetAccess(){
        World w=shaft==null?null:shaftWorld();if(w==null)return false;
        int target=SupplyPolicy.mineFloor(w.getMinHeight());
        return mappedPassages.entrySet().stream().anyMatch(e->e.getKey().shaft().equals(shaft)
                &&e.getKey().step()<=frontier&&routeDepth(e.getValue())<=target);
    }
    // Historical access can exist beyond the currently verified staircase.
    private int rememberedAccessStep(){
        World w=shaft==null?null:shaftWorld();if(w==null||hasMappedTargetAccess())return -1;
        int target=SupplyPolicy.mineFloor(w.getMinHeight());
        return mappedPassages.entrySet().stream().filter(e->e.getKey().shaft().equals(shaft)
                &&e.getKey().step()>frontier&&e.getKey().step()<=shaft.limit(w)&&routeDepth(e.getValue())<=target)
                .mapToInt(e->e.getKey().step()).min().orElse(-1);
    }
    private boolean restoringKnownAccess(){
        return SupplyPolicy.restoreKnownAccess(frontier,rememberedAccessStep(),System.currentTimeMillis(),floorRetryUntil);
    }
    private boolean descentPending(){return shaft!=null&&shaft.slope()==1&&shaftWorld()!=null&&frontier<descentTarget()
            &&!hasMappedTargetAccess()&&System.currentTimeMillis()>=floorRetryUntil;}
    private final java.util.Set<Portal> finishedProjects=new java.util.HashSet<>();
    private boolean caveProject;
    private int projectStartLength,projectLimit,projectRevisitSteps,projectNewCells,projectCompleted;
    private String projectState="selecting next gallery";
    private final java.util.Set<Portal> extendedPassages=new java.util.HashSet<>();
    private boolean expeditionPacked,accessRepairExpedition;
    private long accessRepairDeadline;
    private int accessRepairDepartures;
    private static final int ACCESS_REPAIR_TORCHES=12;
    private long nextPack,packUntil,nextLateCount;
    private int bestPackingDeficit=Integer.MAX_VALUE,packStalls;
    private int nightPackActions,packingTimeouts;
    private int packedTrips,packActions,lateDeparturesPrevented,extendedTrips;
    private String packState="waiting",returnReason="none";
    static int pickLife(Backpack bag){
        int total=0;
        for(ItemStack item:bag.snapshot()){
            Material t=item.getType();
            if(t!=Material.STONE_PICKAXE&&t!=Material.IRON_PICKAXE&&t!=Material.DIAMOND_PICKAXE&&t!=Material.NETHERITE_PICKAXE)continue;
            int left=t.getMaxDurability();
            if(item.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable d)left-=d.getDamage();
            total+=Math.max(0,left);
        }
        return total;
    }
    private boolean deep(){return shaft!=null&&Math.max(frontier,inspectedThrough.getOrDefault(shaft,0))>=16;}
    int torchSupplyTarget(){return shaft==null?4:requiredTorches();}
    private int requiredTorches(){return deep()?16:DEEP_TORCHES;}
    int directedMined(){return mined;}
    PhysicalCapabilities.Reason directedReason(Location home,Location here,Backpack bag,SurvivalNeeds needs){
        var ready=PhysicalCapabilities.Reason.READY;
        if(!wantsPreparation(home))return PhysicalCapabilities.Reason.NO_MINE_WORK;
        if(!here.getWorld().equals(home.getWorld())||inMine(home,here))return PhysicalCapabilities.Reason.OUTSIDE_LOCAL_AREA;
        if(needs.health()<16)return PhysicalCapabilities.Reason.LOW_HEALTH;
        if(needs.food()<16)return PhysicalCapabilities.Reason.FOOD_WINDOW;
        if(!travelStock)return PhysicalCapabilities.Reason.LOW_RESERVE;
        if(!enoughDay(home.getWorld()))return PhysicalCapabilities.Reason.NIGHT;
        long now=System.currentTimeMillis();
        if(now<nextRetry||now<nextPack)return PhysicalCapabilities.Reason.RECOVERY;
        return ready;
    }
    boolean directedOpportunity(Location home,Location here,Backpack bag,SurvivalNeeds needs){
        return directedReason(home,here,bag,needs)==PhysicalCapabilities.Reason.READY;
    }
    boolean wantsPreparation(Location home){return readable&&home!=null&&shaft!=null&&shaft.matches(home)&&deep()&&deepWork()&&!returning&&!dangerDeferred()&&!surveyRest.cooling(System.currentTimeMillis());}
    int foodTarget(Location home){return wantsPreparation(home)?PREFERRED_FOOD:0;}
    boolean waitingForMorning(Location home,Backpack bag,SurvivalNeeds needs){return wantsPreparation(home)&&packed(bag,needs)&&!enoughDay(home.getWorld());}
    boolean reserveLoadout(Location home){return wantsPreparation(home);}
    boolean canSpareTorch(Backpack bag){return bag.count(Material.TORCH)>requiredTorches();}
    private boolean packed(Backpack bag,SurvivalNeeds needs){
        return bag.foodReserve()>=DEEP_FOOD&&needs.food()>=16&&needs.health()>=16&&bag.count(Material.TORCH)>=(accessRepairExpedition?ACCESS_REPAIR_TORCHES:requiredTorches())
                &&bag.usedSlots()<=27-DEEP_FREE&&pickLife(bag)>=DEEP_PICK_LIFE&&MaterialEconomy.supportCount(bag)>=MineProspecting.RESERVE;
    }
    // Ordinary departures may start throughout daylight; curfew dispatch
    // separately verifies the night commute. Do not impose a morning-only shift.
    private boolean enoughDay(World w){
        long time=w.getTime();
        return time<13000||time>=23000;
    }
    // Dedicated daylight maintenance trip: no cave exploration on the reduced kit.
    boolean prepareAccessRepair(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs,IslandBuilder island,Woodwork woodwork){
        long now=System.currentTimeMillis();
        if(home==null||!readable||!travelStock||shaft==null||!shaft.matches(home)||returning||supply.active()||cavePortal!=null
                ||dangerDeferred()||now<nextRetry||inMine(home,body.getLocation())||!mainAccessReady(home,nav))return false;
        if(!accessRepairExpedition){
            long day=home.getWorld().getTime();
            if(day>=8500&&day<23000||bag.count(Material.TORCH)>=requiredTorches()||!restoringKnownAccess()
                    ||!SupplyPolicy.repairLightKit(bag.count(Material.TORCH),frontier,rememberedAccessStep(),adequateLightCells,minObservedLight,geometryKnown))return false;
            accessRepairExpedition=true;
            if(!packed(bag,needs)){accessRepairExpedition=false;return false;}
            expeditionPacked=true;packedTrips++;accessRepairDepartures++;packUntil=0;tripCuts=0;
            accessRepairDeadline=now+180000;packState="short lit-shaft maintenance expedition";
        }
        if(now>=accessRepairDeadline||!restoringKnownAccess()||!packed(bag,needs)){
            accessRepairExpedition=false;expeditionPacked=false;entryCommitUntil=0;return false;
        }
        return tick(body,nav,bag,home,needs,island,woodwork);
    }
    // At the deepest verified staircase, schedule a safe horizontal job even
    // without failed surveys. Existing mapped galleries and retry limits remain.
    private boolean horizonDue(){
        return shaft!=null&&shaft.slope()==1&&frontier>=24&&shaftWorld()!=null
                &&(frontier>=descentTarget()||hasMappedTargetAccess()||System.currentTimeMillis()<floorRetryUntil);
    }
    private int galleryDemand(){return horizonDue()?Math.max(3,emptySurveyStreak):emptySurveyStreak;}
    private boolean galleryDue(){
        return shaft!=null&&shaft.slope()==1&&frontier>=24&&SupplyPolicy.galleryWorkDue(galleryDemand(),galleryFollowups,System.currentTimeMillis(),nextProductiveGallery);
    }
    private static boolean naturalGalleryRock(Block b){
        return switch(b.getType()){case STONE,DEEPSLATE,TUFF,ANDESITE,DIORITE,GRANITE -> true;default -> false;};
    }
    private boolean freshGalleryFace(Portal p,WanderController nav,Backpack bag){
        World world=shaftWorld();if(world==null)return false;
        return naturalGalleryFace(firstSide(p,world),nav,bag);
    }
    private boolean naturalGalleryFace(Location q,WanderController nav,Backpack bag){
        World world=q.getWorld();
        if(!loaded(world,q.getBlockX(),q.getBlockY(),q.getBlockZ())||fatalNearby(q)||nearLandmark(q)
                ||globallyKnown(q)||protectRoute(q)||!tunnelCandidate(q,nav,bag))return false;
        Block foot=q.getBlock(),head=foot.getRelative(0,1,0);
        if(!naturalGalleryRock(foot)&&!naturalGalleryRock(head))return false;
        for(Block b:new Block[]{foot,head})
            if(!open(b)&&(!naturalGalleryRock(b)||structureAdjacent(b)||protectRoute(b.getLocation())))return false;
        return true;
    }
    // Never use a stand beyond a changed, unlit or non-level edge.
    private boolean galleryStep(List<CaveCell> path,int i,World w,WanderController nav){
        CaveCell cell=path.get(i);Location q=cell.at(w);
        return cell.y()==path.getFirst().y()&&!path.subList(0,i).contains(cell)
                &&!fatalNearby(q)&&!nearLandmark(q)&&caveStand(q,nav)
                &&q.getBlock().getLightFromBlocks()>=MIN_LIGHT
                &&(i==0||nav.mineEdge(path.get(i-1).at(w),q));
    }
    private CaveCell galleryFace(List<CaveCell> path,int i,World w,WanderController nav,Backpack bag){
        CaveCell last=path.get(i),before=path.get(i-1);
        for(int[] d:SupplyPolicy.galleryDirections(last.x()-before.x(),last.z()-before.z())){
            Location q=last.at(w).add(d[0],0,d[1]);
            if(!path.contains(CaveCell.of(q))&&naturalGalleryFace(q,nav,bag))return CaveCell.of(q);
        }
        return null;
    }
    private boolean galleryContinuation(Portal portal,List<CaveCell> path,World w,WanderController nav,Backpack bag){
        if(!SupplyPolicy.galleryExtensionAllowed(path.size()-1,PROJECT_RANGE)
                ||!path.getFirst().equals(CaveCell.of(shaft.cell(w,portal.step()))))return false;
        List<CaveCell> saved=mappedPassages.get(portal);
        if(saved==null||saved.size()<path.size()||!saved.subList(0,path.size()).equals(path))return false;
        for(int i=0;i<path.size();i++)if(!galleryStep(path,i,w,nav))return false;
        if(plannedSpurFace!=null){
            CaveCell stand=path.getLast();
            return plannedSpurFace.y()==stand.y()&&Math.abs(plannedSpurFace.x()-stand.x())+Math.abs(plannedSpurFace.z()-stand.z())==1
                    &&!saved.contains(plannedSpurFace)&&naturalGalleryFace(plannedSpurFace.at(w),nav,bag);
        }
        return galleryFace(path,path.size()-1,w,nav,bag)!=null;
    }
    private Portal selectGalleryContinuation(World w,WanderController nav,Backpack bag,long now){
        var candidates=mappedPassages.keySet().stream().filter(p->p.shaft().equals(shaft)&&p.step()>=12&&p.step()<=frontier
                &&(p.sign()==1||p.sign()==-1)&&!deepLandmarks.containsKey(p)&&portalRetry.getOrDefault(p,0L)<=now
                &&mappedPassages.get(p).size()>1)
                .sorted(galleryResumeRotation.priority(Portal::step)).limit(24).toList();
        var alternatives=new java.util.LinkedHashMap<Portal,GallerySearch>();
        for(Portal p:candidates){
            galleryResumeRotation.attempted(p);galleryResumeChecks++;
            List<CaveCell> path=mappedPassages.get(p);
            if(!path.getFirst().equals(CaveCell.of(shaft.cell(w,p.step())))){galleryExitRejects++;continue;}
            GallerySearch search=GallerySearch.inspect(path.size()-1,PROJECT_RANGE,i->galleryStep(path,i,w,nav));
            if(search.tip()>0){
                if(galleryFace(path,search.tip(),w,nav,bag)!=null){
                    productiveGalleryResume=List.copyOf(path);productiveGalleryState="selected verified gallery continuation";return p;
                }
                galleryFaceMisses++;
            }else if(search.lastSpur()==PROJECT_RANGE-1)galleryRangeSkips++;
            else galleryExitRejects++;
            if(search.lastSpur()>0)alternatives.put(p,search);
        }
        // Give every tip in this batch priority. Only then inspect a bounded
        // rotating pair of earlier stands, never the unverified tail itself.
        gallerySpurOffsets.keySet().retainAll(mappedPassages.keySet());
        for(var entry:alternatives.entrySet()){
            Portal p=entry.getKey();GallerySearch search=entry.getValue();
            List<CaveCell> path=mappedPassages.get(p);
            int offset=gallerySpurOffsets.getOrDefault(p,0);
            for(int n=0;n<GallerySearch.SPURS_PER_ROUTE;n++){
                int i=search.spur(offset,n);if(i<1)break;
                gallerySpurOffsets.put(p,(offset+n+1)%search.lastSpur());gallerySpurChecks++;
                CaveCell face=galleryFace(path,i,w,nav,bag);
                if(face==null)continue;
                plannedSpurFace=face;productiveGalleryResume=List.copyOf(path.subList(0,i+1));
                productiveGalleryState="selected natural face beside verified gallery";return p;
            }
        }
        return null;
    }
    private Portal selectProductiveGallery(World w,WanderController nav,Backpack bag,long now){
        if(!galleryDue()||bag.foodReserve()<DEEP_FOOD||bag.count(Material.TORCH)<requiredTorches()||bag.usedSlots()>21||pickLife(bag)<DEEP_PICK_LIFE)return null;
        // A recently productive route gets a bounded follow-up before
        // returning to old, repeatedly rejected ore jobs.
        if(galleryFollowups>0){
            Portal continuation=selectGalleryContinuation(w,nav,bag,now);
            if(continuation!=null)return continuation;
        }
        // New enclosed rock faces only, on a verified stair. Never turn a mapped city passage into a tunnel.
        // In a mature shaft the deepest 37 steps can all touch mapped
        // caverns. Search the remaining verified stair as well, but never
        // open a known passage or sacrifice its support.
        for(int step:SupplyPolicy.gallerySearchSteps(frontier))for(int sign:new int[]{1,-1}){
            Portal p=new Portal(shaft,step,sign);galleryFacesChecked++;
            if(mappedPassages.containsKey(p)||deepLandmarks.containsKey(p)||portalRetry.getOrDefault(p,0L)>now){galleryFacesMapped++;continue;}
            Location anchor=shaft.cell(w,step);
            if(!loaded(w,anchor.getBlockX(),anchor.getBlockY(),anchor.getBlockZ())||!nav.canStand(anchor)
                    ||anchor.getBlock().getLightFromBlocks()<MIN_LIGHT||fatalNearby(anchor)||nearLandmark(anchor)){galleryFacesAnchorRejected++;continue;}
            if(freshGalleryFace(p,nav,bag)){productiveGalleryState="selected natural side face";return p;}
            galleryFacesUnsafe++;
        }
        if(galleryFollowups==0){
            Portal continuation=selectGalleryContinuation(w,nav,bag,now);
            if(continuation!=null)return continuation;
        }
        galleryFollowups=0;
        nextProductiveGallery=now+120000;productiveGalleryState="no verified natural face or gallery continuation; preserve known routes";return null;
    }
    private int departureChecks,departureSkips,departureScouts;
    private long nextDepartureProbe;
    private Portal selectSurveyPortal(World w,WanderController nav,Backpack bag,SurvivalNeeds needs,long now){
        productiveGalleryPortal=null;productiveGalleryResume=List.of();plannedSpurFace=null;
        // A remembered ore is not a productive job by itself. After three
        // empty shifts give a fresh verified rock face a turn before old ores.
        // The surface preview occurs before expeditionPacked is latched.
        boolean readyForNew=SupplyPolicy.galleryWorkReady(galleryDemand(),galleryFollowups,packed(bag,needs),needs.health(),needs.food());
        if(readyForNew&&galleryDue()){
            productiveGalleryPortal=selectProductiveGallery(w,nav,bag,now);
            if(productiveGalleryPortal!=null)return productiveGalleryPortal;
        }else if(galleryDue()&&!readyForNew)productiveGalleryState="waiting for safe expedition loadout";
        Portal ore=rememberedOrePortal();
        if(ore!=null){orePortalRotation.attempted(ore);orePortalSelections++;return ore;}
        if((expeditionPacked||packed(bag,needs))&&needs.health()>=18&&needs.food()>=16){
            Portal lead=adaptiveSurvey()?pendingLeadPortal(w,now):null;
            if(lead==null)lead=cachePortal(w,bag,now);
            if(lead==null&&!adaptiveSurvey())lead=pendingLeadPortal(w,now);
            if(lead!=null)return lead;
        }
        Portal portal=bottomPortal();
        if(portal==null)portal=nextExtension();
        if(portal==null)portal=nextPortal();
        if(portal==null)portal=reviewPortal();
        if(portal==null&&galleryDue())nextProductiveGallery=now+120000;
        return portal;
    }
    private void commitSurvey(Portal portal,long now){
        committedSurveyPortal=portal;committedSurveyUntil=now+120000;committedWorkToken=surveyWorkToken();committedScout=false;
    }
    // Both day and night commuters need a job before leaving. Probe one portal
    // per interval, without recording a trip, moving the bot or editing terrain.
    private boolean departureReady(World w,WanderController nav,Backpack bag,SurvivalNeeds needs,long now){
        if(!deep()||shaft.slope()!=1||starterTrip||accessRepairExpedition||supply.active()||cavePortal!=null
                ||returning||surveyCommitted()||restoringKnownAccess()||lightNeeded(w,now)>=0)return true;
        if(now<nextDepartureProbe)return false;
        Portal p=selectSurveyPortal(w,nav,bag,needs,now);
        if(p==null&&descentPending())return true;
        departureChecks++;
        if(p!=null){
            Location anchor=shaft.cell(w,p.step());
            List<CaveCell> path=mappedPassages.get(p);
            boolean lookout=false;
            boolean incomplete=!loaded(w,anchor.getBlockX(),anchor.getBlockY(),anchor.getBlockZ());
            boolean verified=p.equals(productiveGalleryPortal)||bottomPortalKey(p)&&(path==null||!hasMappedTargetAccess());
            if(!verified&&!incomplete){
                Location side=firstSide(p,w);
                incomplete=!bottomPortalKey(p)&&!loaded(w,side.getBlockX(),side.getBlockY(),side.getBlockZ());
                if(!incomplete){
                    SurveyPlan plan=surveyFrontierRoute(p,w,nav,bag,anchor,path,true,surveyRest.scoutReady(now));
                    lookout=plan!=null&&plan.goal().kind()==SpatialKind.SCOUT;
                    verified=plan!=null&&!lookout;
                }
                if(!verified&&!incomplete){
                    incomplete=path!=null&&path.stream().anyMatch(c->!loaded(w,c.x(),c.y(),c.z()));
                    var local=rememberedOres.get(p);
                    if(local!=null&&!incomplete)incomplete=local.stream().anyMatch(c->!loaded(w,c.x(),c.y(),c.z()));
                }
            }
            if(surveyRest.canDepart(verified,incomplete||lookout,now)){
                commitSurvey(p,now);committedScout=!verified;
                if(committedScout)departureScouts++;
                return true;
            }
            portalRetry.merge(p,now+(incomplete?60000:600000),Math::max);
            productiveGalleryPortal=null;
        }
        departureSkips++;entryCommitUntil=0;nextDepartureProbe=now+(p==null?30000:5000);
        eligibility="no verified survey work at candidate entrance";return false;
    }
    private boolean deepWork(){
        return galleryDue()||surveyCommitted()||rememberedOrePortal()!=null||bottomPortal()!=null||descentPending()||pendingSideSurvey()||nextExtension()!=null||reviewPortal()!=null
                ||shaft!=null&&shaft.slope()==0&&(frontier<64||inspectedThrough.getOrDefault(shaft,0)<frontier)||cavePortal!=null;
    }
    private boolean travelStock=true;
    void travelStock(boolean ready){travelStock=ready;}

    private long supportDeadline,nextSupportAttempt;
    private boolean topUpSupport(Mannequin body,WanderController nav,Backpack bag,Location home,long now){
        if(now<nextSupportAttempt||!enoughDay(home.getWorld())||verifiedNightShift||entryCommitUntil>now
                ||surveyCommitted()||accessRepairExpedition||body.getLocation().distanceSquared(home)>24*24)return false;
        int carried=MaterialEconomy.supportCount(bag);
        if(carried>=MineProspecting.PREFERRED){supportDeadline=0;return false;}
        if(!MineProspecting.topUp(carried,nav.storedBuildingStone(),27-bag.usedSlots(),DEEP_FREE))return false;
        // A missing stack, blocked chest or timeout must never become a hard departure requirement.
        if(supportDeadline==0)supportDeadline=now+MineProspecting.TOP_UP_MS;
        if(now<supportDeadline&&nav.fetchExpeditionStone(body,bag,home,MineProspecting.PREFERRED,DEEP_FREE)){
            if(MaterialEconomy.supportCount(bag)>carried)packActions++;
            packState="collecting extra stone for cave crossings";return true;
        }
        supportDeadline=0;nextSupportAttempt=now+MineProspecting.TOP_UP_RETRY_MS;
        return false;
    }
    boolean prepareExpedition(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs,IslandBuilder island,Woodwork woodwork){
        long now=System.currentTimeMillis();
        if(home==null||!deep()||!deepWork()||returning||dangerDeferred()||inMine(home,body.getLocation())||entryCommitUntil>now||expeditionPacked||now<nextPack||surveyRest.cooling(now))return false;
        if(!travelStock){packUntil=0;packState="replenishing settlement food before packing";return false;}
        if(!enoughDay(home.getWorld())){
            packUntil=0;bestPackingDeficit=Integer.MAX_VALUE;
            if(now>=nextLateCount){lateDeparturesPrevented++;nextLateCount=now+60000;}
            // Night preparation has its own secure-home path.
            return false;
        }
        if(needs.health()<16||needs.food()<12){packUntil=0;bestPackingDeficit=Integer.MAX_VALUE;return false;}
        if(packed(bag,needs)){
            if(topUpSupport(body,nav,bag,home,now))return true;
            if(prepareOutpostKit(body,nav,bag,home,woodwork))return true;
            expeditionPacked=true;packedTrips++;packUntil=0;packState="expedition ready";return true;
        }
        int deficit=Math.max(0,DEEP_FOOD-bag.foodReserve())+5*Math.max(0,requiredTorches()-bag.count(Material.TORCH))+5*Math.max(0,bag.usedSlots()-(27-DEEP_FREE))+Math.max(0,DEEP_PICK_LIFE-pickLife(bag))+Math.max(0,MineProspecting.RESERVE-MaterialEconomy.supportCount(bag));
        if(packUntil==0||deficit<bestPackingDeficit){bestPackingDeficit=deficit;packUntil=now+90000;}
        if(now>=packUntil){packingTimeouts++;packStalls++;packUntil=0;bestPackingDeficit=Integer.MAX_VALUE;nextPack=now+60000;packState="no loadout improvement; yielding to survival and settlement";return false;}
        // Convert carried fuel before enforcing free expedition slots: crafting can free a slot.
        if(craftTorchBatch(bag)){packActions++;packState="crafted expedition torches before unloading";return true;}
        long before=bag.revision();
        if(nav.packMineStorage(body,bag,home,PREFERRED_FOOD,requiredTorches(),DEEP_FREE,DEEP_PICK_LIFE,false)){if(bag.revision()!=before)packActions++;packState="collecting equipment / unloading at storage";return true;}
        if(bag.foodReserve()<DEEP_FOOD){packState="need food from garden or pantry";nextPack=now+3000;return false;}
        if(bag.usedSlots()>27-DEEP_FREE){packState="need six free slots";nextPack=now+5000;return false;}
        if(pickLife(bag)<DEEP_PICK_LIFE){
            int recovered=nav.restoreStoredTool(body,bag,Material.STONE_PICKAXE,false);if(recovered!=0)return recovered>0;
            int access=nav.workshopAccess(body,bag);
            if(access==1){packState="walking to make spare pickaxe";return true;}
            if(access==2&&bag.craft(Map.of(Material.COBBLESTONE,3,Material.STICK,2),new ItemStack(Material.STONE_PICKAXE))){packActions++;packState="crafted spare stone pickaxe";return true;}
            packState="need durable pickaxe and crafting materials";nextPack=now+5000;return false;
        }
        if(bag.count(Material.TORCH)<requiredTorches()){
            Material fuel=bag.count(Material.COAL)>0?Material.COAL:Material.CHARCOAL;
            if(bag.count(fuel)>0&&bag.count(Material.STICK)>0&&bag.craft(Map.of(fuel,1,Material.STICK,1),new ItemStack(Material.TORCH,4))){packActions++;packState="crafted expedition torches";return true;}
            if(makeLight(body,nav,bag,island,woodwork)){packActions++;packState="preparing charcoal and light";return true;}
            packState="need torch materials";nextPack=now+5000;return false;
        }
        if(MaterialEconomy.supportCount(bag)<MineProspecting.RESERVE){
            if(nav.fetchExpeditionStone(body,bag,home,MineProspecting.PREFERRED,DEEP_FREE)){packState="fetching compatible owned support blocks";return true;}
            packState="need support blocks "+MaterialEconomy.supportCount(bag)+"/16; owned stock="+nav.storedBuildingStone();
        }else packState="waiting for health or food";
        nextPack=now+5000;return false;
    }
    // At night, only work in the existing secure home and its owned chest.
    // Do not invoke the exterior furnace, timber gathering or warehouse travel.
    boolean prepareNightExpedition(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs){
        if(!wantsPreparation(home)||!body.getWorld().equals(home.getWorld())||body.getLocation().distanceSquared(home)>.12||inMine(home,body.getLocation()))return false;
        if(accessRepairExpedition){accessRepairExpedition=false;expeditionPacked=false;entryCommitUntil=0;}
        if(packed(bag,needs)){if(!expeditionPacked){expeditionPacked=true;packedTrips++;}packState="ready for verified night or day departure";return false;}
        expeditionPacked=false;
        if(craftTorchBatch(bag)){nightPackActions++;packState="crafted night expedition torches before unloading";body.swingMainHand();nav.setWorkState(packState);return true;}
        if(nav.packMineStorage(body,bag,home,PREFERRED_FOOD,requiredTorches(),DEEP_FREE,DEEP_PICK_LIFE,true)){
            nightPackActions++;packState="night expedition storage";return true;
        }
        if(bag.foodReserve()<DEEP_FOOD&&bag.count(Material.WHEAT)<3){packState="night food reserve first";return false;}
        if(!nav.installedWorkbench())return false;
        if(pickLife(bag)<DEEP_PICK_LIFE&&nav.restoreStoredTool(body,bag,Material.STONE_PICKAXE,true)>0){nightPackActions++;return true;}
        Material fuel=bag.count(Material.COAL)>0?Material.COAL:Material.CHARCOAL;
        boolean made=bag.foodReserve()<PREFERRED_FOOD&&bag.count(Material.WHEAT)>=3&&bag.craft(Map.of(Material.WHEAT,3),new ItemStack(Material.BREAD))
                ||bag.count(Material.TORCH)<requiredTorches()&&bag.count(fuel)>0&&bag.count(Material.STICK)>0&&bag.craft(Map.of(fuel,1,Material.STICK,1),new ItemStack(Material.TORCH,4))
                ||pickLife(bag)<DEEP_PICK_LIFE&&bag.craft(Map.of(Material.COBBLESTONE,3,Material.STICK,2),new ItemStack(Material.STONE_PICKAXE));
        if(made){nightPackActions++;packState="crafted night expedition supplies";body.swingMainHand();nav.setWorkState(packState);return true;}
        return false;
    }
    String loadoutDescription(Backpack bag){
        return "Mine loadout: nutrition="+bag.foodReserve()+"/"+DEEP_FOOD+" | torches="+bag.count(Material.TORCH)+"/"+requiredTorches()
                +" | free slots="+(27-bag.usedSlots())+"/"+DEEP_FREE+" | pick durability="+pickLife(bag)+"/"+DEEP_PICK_LIFE
                +" | compatible support="+MaterialEconomy.supportCount(bag)+"/"+MineProspecting.RESERVE
                +" | preferred support="+MineProspecting.PREFERRED+" | packing="+packState;
    }
    boolean readyDeparture(Location home,Location here,Backpack bag,SurvivalNeeds needs){
        if(!travelStock||!expeditionPacked||home==null||!deep()||returning||dangerDeferred()||inMine(home,here)||entryCommitUntil>System.currentTimeMillis()||surveyRest.cooling(System.currentTimeMillis()))return false;
        if(!packed(bag,needs)){expeditionPacked=false;packState="loadout changed; repacking";return false;}
        if(!enoughDay(home.getWorld())){packState="packed; awaiting verified night commute";return false;}
        return deepWork()&&System.currentTimeMillis()>=nextRetry;
    }
    private int knownOreCount(Portal p){
        var known=rememberedOres.get(p);
        return known==null?0:known.size();
    }
    private boolean hasOreRetry(Portal p){return !oreRetryAttempted.contains(p)&&knownOreCount(p)>0;}
    private boolean fatalMappedRoute(Portal p){
        World w=shaft==null?null:shaftWorld();return w!=null&&fatalCell!=null&&System.currentTimeMillis()<fatalUntil
                &&mappedPassages.getOrDefault(p,List.of()).stream().anyMatch(c->fatalNearby(c.at(w)));
    }
    private Portal rememberedOrePortal(){
        if(shaft==null||shaftWorld()==null)return null;long now=System.currentTimeMillis();
        return mappedPassages.keySet().stream().filter(p->p.shaft().equals(shaft)&&p.step()<=frontier&&explorationRegion(p)&&hasOreRetry(p)
                &&portalRetry.getOrDefault(p,0L)<=now&&!fatalMappedRoute(p))
                .min(orePortalRotation.priority(this::knownOreCount)
                        .thenComparingInt(Portal::step).thenComparingInt(Portal::sign)).orElse(null);
    }
    private Portal nextExtension(){
        if(shaft==null)return null;
        long now=System.currentTimeMillis();
        // Reopen deep remembered routes even if the old gallery algorithm
        // marked them finished. Prefer longer discovered passages, then depth.
        return mappedPassages.entrySet().stream().filter(e->e.getKey().shaft().equals(shaft)
                &&!bottomPortalKey(e.getKey())&&e.getKey().step()<=frontier&&explorationRegion(e.getKey())&&(!(deepDone.contains(e.getKey())||surveyDeferred(e.getKey()))||hasOreRetry(e.getKey()))
                &&e.getValue().size()>1&&e.getValue().size()<=DEEP_ROUTE_LIMIT+1
                &&portalRetry.getOrDefault(e.getKey(),0L)<=now&&!fatalMappedRoute(e.getKey()))
                .max(java.util.Comparator.<Map.Entry<Portal,List<CaveCell>>>comparingInt(e->(hasOreRetry(e.getKey())?20000:0)+(deepLandmarks.containsKey(e.getKey())?10000:0)+e.getValue().size()*2+e.getKey().step()))
                .map(Map.Entry::getKey).orElse(null);
    }
    private int entryTrips,entryArrivals,entryTimeouts,returnRouteFailures,floorDeferrals;
    private String transitState="idle";
    private String inspectionState="waiting for verified shaft";
    private boolean deferAfterExit;
    private int starterTrips;
    private boolean starterTrip;
    private Location workBlock,searchHome;
    private Material workType;
    private Shaft bestSite;
    private double bestScore=Double.POSITIVE_INFINITY;
    private String state="waiting for supplies", eligibility="not checked", lastBlocker="none";
    private final MineSnapshotWriter writer;
    MineBrain(Path file,Logger logger){
        this.file=file;this.logger=logger;
        writer=new MineSnapshotWriter(file,logger);
        load();seedTravelMemory();
    }
    void close(){
        save();
        writer.close();
    }
    void interrupt(){work=0;workBlock=null;workType=null;}
    private static boolean soil(Material m){
        return switch(m){case GRASS_BLOCK,DIRT,COARSE_DIRT,ROOTED_DIRT,PODZOL,MOSS_BLOCK,SAND,RED_SAND,GRAVEL,CLAY->true;default->false;};
    }
    private static int required(Material m){
        return switch(m){
            case DIAMOND_ORE,DEEPSLATE_DIAMOND_ORE,GOLD_ORE,DEEPSLATE_GOLD_ORE,REDSTONE_ORE,DEEPSLATE_REDSTONE_ORE,EMERALD_ORE,DEEPSLATE_EMERALD_ORE->3;
            case IRON_ORE,DEEPSLATE_IRON_ORE,COPPER_ORE,DEEPSLATE_COPPER_ORE,LAPIS_ORE,DEEPSLATE_LAPIS_ORE->2;
            default->1;
        };
    }
    private static boolean ore(Material m){return m.name().endsWith("_ORE")&&rock(m);}
    private static boolean rock(Material m){
        return switch(m){case STONE,ANDESITE,DIORITE,GRANITE,DEEPSLATE,TUFF,COBBLESTONE,COBBLED_DEEPSLATE,
                COAL_ORE,DEEPSLATE_COAL_ORE,IRON_ORE,DEEPSLATE_IRON_ORE,SANDSTONE,RED_SANDSTONE,
                COPPER_ORE,DEEPSLATE_COPPER_ORE,GOLD_ORE,DEEPSLATE_GOLD_ORE,
                DIAMOND_ORE,DEEPSLATE_DIAMOND_ORE,REDSTONE_ORE,DEEPSLATE_REDSTONE_ORE,
                LAPIS_ORE,DEEPSLATE_LAPIS_ORE,EMERALD_ORE,DEEPSLATE_EMERALD_ORE->true;default->false;};
    }
    private static Material pick(Backpack b,Material rock){
        int need=required(rock);
        Material[] picks={Material.NETHERITE_PICKAXE,Material.DIAMOND_PICKAXE,Material.IRON_PICKAXE,Material.STONE_PICKAXE,Material.WOODEN_PICKAXE};
        int[] levels={5,4,3,2,1};
        for(int i=0;i<picks.length;i++)if(levels[i]>=need&&b.has(picks[i]))return picks[i];
        return null;
    }
    private static Material tool(Backpack b,Material m){return rock(m)?pick(b,m):CraftingBrain.bestTool(b,"SHOVEL");}
    private static boolean loaded(World w,int x,int y,int z){return y>w.getMinHeight()&&y+4<w.getMaxHeight()&&w.isChunkLoaded(x>>4,z>>4);}
    private static boolean solid(Block b){Material m=b.getType();return (rock(m)||soil(m))&&m.isOccluding()&&!m.hasGravity();}
    private static boolean open(Block b){return b.getType().isAir()||b.getType()==Material.TORCH||b.getType()==Material.WALL_TORCH;}
    private static boolean dry(Block b){return !b.isLiquid()&&b.getType()!=Material.BUBBLE_COLUMN&&
            !(b.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged());}
    private static boolean visible(Location eye,Block b){return visibleWithin(eye,b,3);}
    private static boolean visibleWithin(Location eye,Block b,double range){
        var delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        boolean centre=delta.lengthSquared()<=range*range;
        if(delta.lengthSquared()<.001||!centre&&(!ore(b.getType())
                ||!OreSurvey.inRange(delta.getX(),delta.getY(),delta.getZ(),range)))return false;
        World w=eye.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=centre?w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true):null;
        if(hit!=null&&b.equals(hit.getHitBlock()))return true;
        if(!ore(b.getType()))return false;
        for(int[] face:new int[][]{{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}){
            int x=b.getX()+face[0],y=b.getY()+face[1],z=b.getZ()+face[2];
            if(!loaded(w,x,y,z)||!w.getBlockAt(x,y,z).isPassable())continue;
            var ray=b.getLocation().add(.5+face[0]*.49,.5+face[1]*.49,.5+face[2]*.49).toVector().subtract(eye.toVector());
            if(ray.lengthSquared()<.001||ray.lengthSquared()>range*range)continue;
            var result=w.rayTraceBlocks(eye,ray.clone().normalize(),ray.length(),FluidCollisionMode.NEVER,true);
            if(result!=null&&b.equals(result.getHitBlock()))return true;
        }
        return false;
    }
    private boolean safeCut(Block b,WanderController nav,Backpack bag){
        Material m=b.getType();World w=b.getWorld();
        if(!loaded(w,b.getX(),b.getY(),b.getZ())||(!soil(m)&&!rock(m))||rock(m)&&pick(bag,m)==null
                ||!nav.mineEditAllowed(b)||!ore(m)&&(nearLandmark(b.getLocation())||structureAdjacent(b)))return false;
        Block above=b.getRelative(0,1,0);
        if(above.getType().hasGravity()||!dry(above))return false;
        // Don't undermine a crop, furniture, or other non-natural block.
        if(!open(above)&&!soil(above.getType())&&!rock(above.getType()))return false;
        if(!dry(b.getRelative(0,-1,0)))return false;
        for(int[] d:SIDES){
            int x=b.getX()+d[0],z=b.getZ()+d[1];
            if(!w.isChunkLoaded(x>>4,z>>4)||!dry(w.getBlockAt(x,b.getY(),z)))return false;
        }
        return true;
    }
    private boolean stepSafe(Shaft s,int n,World w,WanderController nav,Backpack bag,boolean requireTools){
        return stepBlocker(s,n,w,nav,bag,requireTools)==null;
    }
    private String stepBlocker(Shaft s,int n,World w,WanderController nav,Backpack bag,boolean requireTools){
        Location p=s.cell(w,n);int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(!loaded(w,x,y,z)||!w.getWorldBorder().isInside(p))return "outside loaded mine area";
        Block floor=w.getBlockAt(x,y-1,z);
        if(!solid(floor))return "unstable floor "+floor.getType();
        int height=s.slope()==0?2:3;
        for(int h=0;h<height;h++){
            Block b=w.getBlockAt(x,y+h,z);Material m=b.getType();
            if(open(b))continue;
            if(!soil(m)&&!rock(m))return "non-natural face "+m;
            if(!nav.mineEditAllowed(b))return "protected face "+m;
            if(requireTools&&rock(m)&&pick(bag,m)==null)return "tool unavailable for "+m;
            if(!dry(b.getRelative(0,1,0))||!dry(b.getRelative(0,-1,0)))return "fluid above or below face";
            for(int[] d:SIDES){Block side=b.getRelative(d[0],0,d[1]);if(!w.isChunkLoaded(side.getX()>>4,side.getZ()>>4))return "unloaded neighboring column";if(!dry(side))return "fluid beside face";}
        }
        Block roof=w.getBlockAt(x,y+height,z);
        return roof.getType().hasGravity()?"falling roof "+roof.getType():!dry(roof)?"fluid above roof":null;
    }
    private boolean readyStep(Shaft s,int n,World w,WanderController nav){
        Location p=s.cell(w,n);
        if(!loaded(w,p.getBlockX(),p.getBlockY(),p.getBlockZ())||!nav.canStand(p)||!solid(p.clone().add(0,-1,0).getBlock()))return false;
        for(int h=0;h<(s.slope()==0?2:3);h++)if(!open(p.clone().add(0,h,0).getBlock()))return false;
        return true;
    }
    private boolean lighting(Backpack b){return b.count(Material.TORCH)>0||b.count(Material.STICK)>0&&(b.count(Material.COAL)>0||b.count(Material.CHARCOAL)>0);}
    private boolean demand(Backpack b){return b.count(Material.COBBLESTONE)+b.count(Material.COBBLED_DEEPSLATE)<32||
            b.count(Material.COAL)+b.count(Material.CHARCOAL)<8||b.count(Material.RAW_IRON)+b.count(Material.IRON_INGOT)<12||b.count(Material.DIAMOND)<3;}
    private int stairIndex(Location here,Location home){
        if(shaft==null||!shaft.matches(home)||!here.getWorld().getUID().equals(shaft.world()))return 0;
        int x=here.getBlockX()-shaft.x(),z=here.getBlockZ()-shaft.z(),n=x*shaft.dx()+z*shaft.dz();
        return n>0&&n<=shaft.limit(here.getWorld())&&x==n*shaft.dx()&&z==n*shaft.dz()
                &&here.getBlockY()==shaft.y()-shaft.slope()*n?n:0;
    }
    private int branchIndex(Location here){
        if(cavePortal==null||shaft==null||!cavePortal.shaft().equals(shaft)||!shaft.world().equals(here.getWorld().getUID()))return -1;
        return cavePath.indexOf(CaveCell.of(here));
    }
    private int inside(Location here,Location home){
        int n=stairIndex(here,home);
        if(n>0)return n;
        int b=branchIndex(here);
        return b>0&&shaft.matches(home)?cavePortal.step():0;
    }
    boolean inMine(Location home,Location here){return home!=null&&inside(here,home)>0;}
    // Stay on the known reversible exit route; no blind cave pursuit.
    boolean combatStep(Mannequin body,WanderController nav,Location home,Location foe,Location origin){
        Location here=body.getLocation();
        if(home==null||shaft==null||returning||caveReturning||!shaft.matches(home)
                ||!here.getWorld().equals(foe.getWorld())||!here.getWorld().equals(origin.getWorld()))return false;
        int n=stairIndex(here,home),b=branchIndex(here);World w=here.getWorld();
        java.util.List<Location> choices=new java.util.ArrayList<>();
        if(b>0){
            choices.add(cavePath.get(b-1).at(w));
            if(b+1<cavePath.size())choices.add(cavePath.get(b+1).at(w));
        }else if(n>0){
            if(n>1&&readyStep(shaft,n-1,w,nav))choices.add(shaft.cell(w,n-1));
            if(n<frontier&&readyStep(shaft,n+1,w,nav))choices.add(shaft.cell(w,n+1));
            if(b==0&&cavePath.size()>1)choices.add(cavePath.get(1).at(w));
        }
        Location best=null;double score=here.distanceSquared(foe);
        for(Location q:choices){
            if(q.distanceSquared(origin)>25||!caveStand(q,nav)||q.getBlock().getLightFromBlocks()<MIN_LIGHT)continue;
            double d=q.distanceSquared(foe);
            if(d+0.5<score){score=d;best=q;}
        }
        return best!=null&&nav.mineStep(body,best);
    }
    void noteCombat(){progress.pause(System.currentTimeMillis());}
    private final MineProgress progress=new MineProgress();
    private long detourAt,unsafePortalUntil;
    private final Map<Shaft,Long> dangerShafts=new java.util.HashMap<>();
    private String lastThreatCell="none";
    private int dangerRetreats;
    private String lastFatalCombat="none";
    private CaveCell fatalCell;
    private UUID fatalWorld;
    private long fatalUntil,localRecoveryUntil,localRecoveryRetry;
    private int localRecoveryActions;
    void recordDeath(Location location,String cause,String attacker,String combat){
        endSupply("death");nextResourceRun=System.currentTimeMillis()+180000;
        lastFatalCombat=java.time.Instant.now()+" | "+cause+" | attacker="+attacker+" | "+location.getBlockX()+","+location.getBlockY()+","+location.getBlockZ()+" | "+combat;
        long now=System.currentTimeMillis();
        if(shaft!=null&&shaft.world().equals(location.getWorld().getUID())&&(cavePortal!=null||returning||location.getBlockY()<shaft.y()-8)){
            fatalCell=CaveCell.of(location);fatalWorld=location.getWorld().getUID();fatalUntil=now+600000;
            dangerShafts.put(shaft,now+180000);
        }
        // Respawn is a new physical position, not a continuation of a dead
        // body's return commitment. Preserve durable knowledge and ore maps.
        returning=false;
        if(cavePortal!=null){Portal lost=cavePortal;deepUncertain=true;caveComplete=false;finishCave(false);portalRetry.merge(lost,now+600000,Math::max);}
        clearCaveReturn();
        committedSurveyPortal=null;committedSurveyUntil=0;entryCommitUntil=0;expeditionPacked=false;accessRepairExpedition=false;
        replaceAfterExit=false;deferAfterExit=false;starterTrip=false;starterUntil=0;tripCuts=0;packUntil=0;
        nextSurfaceReturnAttempt=0;surfaceReturnFailures=0;nextRetry=now+60000;returnBlocker="none";
        progress.reset();interrupt();dirty=true;save();
    }
    private boolean fatalNearby(Location q){return fatalCell!=null&&q.getWorld().getUID().equals(fatalWorld)&&System.currentTimeMillis()<fatalUntil&&fatalCell.at(q.getWorld()).distanceSquared(q)<36;}
    // Short rest only on a lit, already mapped cell, with no detected threat.
    // Do not wall in the NPC, alter a structure or block the exit route.
    boolean recoverLocally(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs){
        long now=System.currentTimeMillis();Location here=body.getLocation();
        if((returning&&!returnReason.equals("retreat from underground threat"))||(caveReturning&&!returning)||needs.health()<12||needs.health()>=18||needs.food()<17||bag.foodReserve()<30
                ||here.getBlock().getLightFromBlocks()<MIN_LIGHT||!nav.canStand(here)||fatalNearby(here)){
            localRecoveryUntil=0;return false;
        }
        if(localRecoveryUntil==0){if(now<localRecoveryRetry)return false;localRecoveryUntil=now+12000;localRecoveryRetry=now+60000;}
        if(now>=localRecoveryUntil){localRecoveryUntil=0;return false;}
        localRecoveryActions++;progress.pause(now);nav.setWorkState("recovering on lit underground route");return true;
    }
    private boolean dangerDeferred(){return shaft!=null&&dangerShafts.getOrDefault(shaft,0L)>System.currentTimeMillis();}
    int projectProgress(){return portalBlocks+portalCleared+portalLights+entranceRoofBlocks+filledEntranceBlocks;}
    String projectPhase(){return entranceRoofState;}
    private int stallRetreats,supportedFloors;
    // Count only new forward depth, retreat depth or actual construction.
    // Repeated movement between two adjacent cells is not progress.
    boolean checkMineSafety(Mannequin body,WanderController nav,Backpack bag,Location home,Location threat){
        Location here=body.getLocation();
        if(!inMine(home,here)){progress.reset();return false;}
        long now=System.currentTimeMillis();
        int n=stairIndex(here,home),b=branchIndex(here);
        int depth=b>0?cavePortal.step()+b:n;
        int edits=mined+lit+supportedFloors+deepSteps+deepBacktracks+entranceRoofBlocks;
        int targetStair=supply.active()&&resourcePortal!=null&&cavePortal==null?resourcePortal.step():
                cavePortal==null&&surveyCommitted()?committedSurveyPortal.step():0;
        boolean backtracking=MineProgress.backtracking(returning,caveReturning||deepMode&&deepBacktrack>=0,resourceBranchReturning,n,targetStair);
        long stalled=progress.stalledFor(now,depth,edits,backtracking);
        mineTravel.work(now,surveyWorkToken());
        boolean loop=deepMode&&cavePortal!=null&&!returning&&!caveReturning&&mineTravel.looping(now);
        if(!returning&&(stalled>=25000||threat!=null||pickLife(bag)<12||loop)){
            if(threat!=null){
                returnReason="retreat from underground threat";dangerRetreats++;
                lastThreatCell=threat.getBlockX()+","+threat.getBlockY()+","+threat.getBlockZ();
                dangerShafts.put(shaft,now+300000);
                if(cavePortal!=null)portalRetry.merge(cavePortal,now+600000,Math::max);
                dirty=true;
            }else if(loop){
                mineTravel.loopRetreat();deepUncertain=true;caveComplete=false;
                portalRetry.merge(cavePortal,now+600000,Math::max);
                returnReason="repeated cave edges without new cells or work";dirty=true;
            }else if(stalled>=25000){stallRetreats++;returnReason="mine progress watchdog";}
            else returnReason="preserving last pickaxe durability";
            returning=true;caveReturning=cavePortal!=null;unsafePortalUntil=now+600000;entryCommitUntil=0;
            if(threat!=null)save();
            interrupt();progress.reset();stalled=0;
        }
        if(!returning)return false;
        endSupply(returnReason);
        if(reconcileCaveExit(home,here,nav))b=-1;
        Location next=b>0?cavePath.get(b-1).at(body.getWorld()):n>0?shaft.cell(body.getWorld(),n-1):null;
        // Never knowingly walk toward a nearby visible threat. The defense
        // controller still handles close combat and creepers in this case.
        if(threat!=null&&(next==null||next.distanceSquared(threat)<here.distanceSquared(threat)-.5))return false;
        if(next!=null&&repairRecordedBlastFloor(body,nav,bag,next))return true;
        if(next!=null&&!nav.canStand(next)&&repairFloor(body,nav,bag,next))return true;
        // A cave return owns its detour until arrival, not just for one tick.
        // Leave threat evasion to the existing safety controller.
        if(b>0){
            if(threat==null)return returnCave(body,nav,caveComplete);
            // Do not initiate or follow a detour toward a visible threat.
            // A direct reversible step away remains available; otherwise
            // release control to the threat/creeper defense routine.
            if(next!=null&&caveStand(next,nav)&&nav.mineReturnStep(body,next)){
                caveReturnRoute.clear();caveReturnGoal=-1;caveReturnRetry=0;
                caveMessage(nav,"retreating along cave route away from danger");return true;
            }
            return false;
        }
        if(threat==null&&n>0&&nav.mineReturnStep(body,shaft.cell(body.getWorld(),n-1))){
            if(stairIndex(body.getLocation(),home)<n){returnStairSteps++;nextRetry=0;}
            nav.setWorkState("leaving mine along verified return edge");return true;
        }
        if(stalled>=25000&&now>=detourAt){
            detourAt=now+3000;
            for(int j=2;j<=6;j++){
                Location target=b>=j?cavePath.get(b-j).at(body.getWorld()):b<=0&&n>=j?shaft.cell(body.getWorld(),n-j):null;
                if(target!=null&&nav.canStand(target)&&nav.timberDistance(here,target)!=Integer.MAX_VALUE
                        &&(threat==null||target.distanceSquared(threat)>=here.distanceSquared(threat))
                        &&nav.approachMineAccess(body,target)){caveMessage(nav,"recovering stalled mine exit via verified detour");return true;}
            }
        }
        if(retreat(body,nav,home))return true;
        if(next!=null&&nav.canStand(next)&&nav.timberDistance(here,next)!=Integer.MAX_VALUE&&nav.approachMineAccess(body,next))return true;
        return false;
    }
    private int faceSupports,facePreparationCuts;
    private int waterPlugs,waterPlugsThisTrip;
    private String waterControl="not needed";
    private static final int[][] FLUID_NEIGHBORS={{0,1,0},{0,-1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}};
    private static boolean dryOrWater(Block b){return dry(b)||b.getType()==Material.WATER;}
    // Plug only exposed ordinary water adjacent to an intended excavation.
    // No remote edits, no replacement of waterlogged objects, no lava edits.
    private boolean waterPlugVisible(Location eye,Block b){
        if(!eye.getWorld().equals(b.getWorld())||b.getType()!=Material.WATER)return false;
        World w=b.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        for(double h:new double[]{.25,.5,.75})for(double a:new double[]{.2,.5,.8})for(double c:new double[]{.2,.5,.8}){
            var delta=b.getLocation().add(a,h,c).toVector().subtract(eye.toVector());
            double len=delta.length();if(len<.01||len>4)continue;
            if(w.rayTraceBlocks(eye,delta.clone().normalize(),len,FluidCollisionMode.NEVER,true)==null)return true;
        }
        return false;
    }
    private boolean waterPlugAllowed(Block water,Block cut,WanderController nav,Backpack bag){
        World w=water.getWorld();
        if(waterPlugsThisTrip>=12||oreSupport(bag)==null||!loaded(w,water.getX(),water.getY(),water.getZ())
                ||!w.getWorldBorder().isInside(water.getLocation().add(.5,.5,.5))||!nav.mineWaterPlugAllowed(water)
                ||caveProtected(water.getLocation())||protectRoute(water.getLocation()))return false;
        boolean anchor=false;
        for(int[] d:FLUID_NEIGHBORS){
            int x=water.getX()+d[0],y=water.getY()+d[1],z=water.getZ()+d[2];
            if(!loaded(w,x,y,z))return false;
            Block neighbor=w.getBlockAt(x,y,z);
            if(neighbor.getType()==Material.LAVA||neighbor.getType()==Material.BUBBLE_COLUMN)return false;
            if(!neighbor.equals(cut)&&solid(neighbor))anchor=true;
        }
        return anchor;
    }
    private boolean plugAdjacentWater(Mannequin body,WanderController nav,Backpack bag,Block cut){
        World w=cut.getWorld();boolean found=false;
        for(int[] d:FLUID_NEIGHBORS){
            int x=cut.getX()+d[0],y=cut.getY()+d[1],z=cut.getZ()+d[2];
            if(!loaded(w,x,y,z))continue;
            Block water=w.getBlockAt(x,y,z);if(water.getType()!=Material.WATER)continue;
            found=true;
            if(!waterPlugAllowed(water,cut,nav,bag)||!waterPlugVisible(body.getEyeLocation(),water)||caveOccupied(body,water))continue;
            if(System.currentTimeMillis()<nextEdit)return true;
            Material material=oreSupport(bag);if(material==null||!bag.consumePlain(material,1))return false;
            water.setType(material,true);waterPlugs++;waterPlugsThisTrip++;nav.groundsEdited(water);
            nextSurvey=0;nextEdit=System.currentTimeMillis()+700;interrupt();body.swingMainHand();
            waterControl="sealed water at "+x+","+y+","+z;caveMessage(nav,waterControl);return true;
        }
        if(found)waterControl="water near work face; no reachable unprotected plug or limit reached";
        return false;
    }
    private String faceEngineering="idle";
    private boolean supportVisible(Location eye,Block b){
        if(!eye.getWorld().equals(b.getWorld())||!b.getType().isAir())return false;
        World w=b.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        for(double h:new double[]{.85,.5})for(double a:new double[]{.2,.5,.8})for(double c:new double[]{.2,.5,.8}){
            var delta=b.getLocation().add(a,h,c).toVector().subtract(eye.toVector());
            double length=delta.length();
            if(length<.01||length>4.0)continue;
            if(w.rayTraceBlocks(eye,delta.clone().normalize(),length,FluidCollisionMode.NEVER,true)==null)return true;
        }
        return false;
    }
    private boolean faceSupportPossible(Block b,WanderController nav,Backpack bag){
        World w=b.getWorld();
        if(!loaded(w,b.getX(),b.getY(),b.getZ())||!loaded(w,b.getX(),b.getY()-1,b.getZ())
                ||!w.getWorldBorder().isInside(b.getLocation().add(.5,.5,.5))
                ||!accessSupportPossible(b,nav,bag)||!dry(b.getRelative(0,1,0)))return false;
        for(Shaft old:retired)if(!sealed.contains(old)&&routeOf(old,b.getLocation(),old.limit(w)))return false;
        return true;
    }
    private boolean placeFaceSupport(Mannequin body,WanderController nav,Backpack bag,Block b){
        if(!faceSupportPossible(b,nav,bag)||!supportVisible(body.getEyeLocation(),b)||caveOccupied(body,b))return false;
        if(System.currentTimeMillis()<nextEdit)return true;
        Material m=oreSupport(bag);
        if(m==null||!bag.consumePlain(m,1))return false;
        b.setType(m,false);supportedFloors++;faceSupports++;nav.groundsEdited(b);nextSurvey=0;
        nextEdit=System.currentTimeMillis()+700;faceEngineering="placed anchored foundation at "+b.getX()+","+b.getY()+","+b.getZ();
        body.swingMainHand();caveMessage(nav,faceEngineering);return true;
    }
    private Block facePreparation(Mannequin body,WanderController nav,Backpack bag,Location face){
        Block floor=face.getBlock().getRelative(0,-1,0),base=floor.getRelative(0,-1,0);
        if(!floor.getType().isAir()||!nav.mineEditAllowed(floor)||!dry(floor)
                ||(!faceSupportPossible(floor,nav,bag)&&!faceSupportPossible(base,nav,bag)))return null;
        int height=shaft.slope()==0?2:3;
        Block roof=face.getBlock().getRelative(0,height,0);
        if(!dry(roof)||roof.getType().hasGravity())return null;
        for(int h=height-1;h>=0;h--){
            Block b=face.getBlock().getRelative(0,h,0);
            if(open(b))continue;
            // Do not open the actual foot cell over an unsupported void.
            if(h==0||!safeCut(b,nav,bag)||!visible(body.getEyeLocation(),b)||caveOccupied(body,b))return null;
            return b;
        }
        return null;
    }
    private boolean repairFloor(Mannequin body,WanderController nav,Backpack bag,Location cell){
        Block b=cell.getBlock().getRelative(0,-1,0);World w=b.getWorld();
        if(!loaded(w,b.getX(),b.getY(),b.getZ())||!b.getType().isAir()||!nav.mineEditAllowed(b)||!dry(b)
                ||!open(cell.getBlock())||!open(cell.getBlock().getRelative(0,1,0))||!nav.roofPlacementVisible(body.getEyeLocation(),b)||caveOccupied(body,b))return false;
        boolean support=solid(b.getRelative(0,-1,0));
        for(int[] d:SIDES){Block side=b.getRelative(d[0],0,d[1]);if(!loaded(w,side.getX(),side.getY(),side.getZ())||!dry(side))return false;if(solid(side))support=true;}
        return support&&installFloor(body,nav,bag,b,0);
    }
    private boolean installFloor(Mannequin body,WanderController nav,Backpack bag,Block b,int reserve){
        if(System.currentTimeMillis()<nextEdit)return false;
        Material material=MaterialEconomy.support(bag,reserve);
        if(material==null||!bag.consumePlain(material,1))return false;
        b.setType(material,false);supportedFloors++;nav.groundsEdited(b);nextSurvey=0;nextEdit=System.currentTimeMillis()+700;
        body.swingMainHand();caveMessage(nav,"bridged dangerous mine floor opening");return true;
    }
    private int caveExitHandoffs,alternateShaftReturns,surfaceReturnFailures;
    // A cave journal owns only the underground portion of a trip. If the
    // body has actually reached the main shaft or its mouth, never send it
    // back into the old gallery to satisfy an obsolete return index.
    boolean reconcileCaveExit(Location home,Location here,WanderController nav){
        if(cavePortal==null||shaft==null||!shaft.matches(home)||!here.getWorld().getUID().equals(shaft.world())
                ||!cavePortal.shaft().equals(shaft))return false;
        World world=here.getWorld();CaveCell cell=CaveCell.of(here);
        boolean surface=cell.equals(CaveCell.of(shaft.cell(world,0)))||cell.equals(CaveCell.of(home));
        if(!surface&&stairIndex(here,home)==0&&(returning||caveReturning)
                &&surfaceApproaches.getOrDefault(shaft,new java.util.LinkedHashSet<>()).contains(cell))
            surface=nav.mineCommuteDistance(here,home)!=Integer.MAX_VALUE;
        int n=stairIndex(here,home);
        // A normal branch survey may finish at its own anchor and continue
        // working in the shaft. Only a committed exit or earlier stair is
        // a reason to hand the whole trip back to the homeward planner.
        boolean exit=returning||caveReturning&&n<cavePortal.step();
        if(!SupplyPolicy.caveExitHandoff(exit,surface,n,cavePortal.step(),nav.canStand(here)))return false;
        boolean reachedAnchor=n==cavePortal.step()&&branchIndex(here)==0;
        returning=true;endSupply("verified cave exit reached");
        if(!reachedAnchor){deepUncertain=true;caveComplete=false;}
        finishCave(reachedAnchor&&caveComplete);
        caveExitHandoffs++;returnBlocker="none";transitState="verified cave exit handed to shaft/home return";
        dirty=true;save();return true;
    }
    boolean surfaceReturnStalled(Location home,Location here){
        return returnCommitted(home,here)&&cavePortal==null&&!inMine(home,here)&&surfaceReturnFailures>=3;
    }
    boolean recoverCaveRoute(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(cavePortal==null||home==null||shaft==null||!shaft.matches(home)||!body.getWorld().equals(home.getWorld())||cavePath.isEmpty())return false;
        Location here=body.getLocation(),anchor=shaft.cell(body.getWorld(),cavePortal.step());
        if(reconcileCaveExit(home,here,nav))return retreat(body,nav,home);
        int branch=branchIndex(here);
        if(branch>=0){
            // Preserve a productive supply branch's own normal return.
            if(!returning&&(!caveReturning||supply.active()))return false;
            if(branch>0){
                Location next=cavePath.get(branch-1).at(body.getWorld());
                if(!nav.canStand(next)&&repairFloor(body,nav,bag,next))return true;
            }
            return returnCave(body,nav,caveComplete);
        }
        if(stairIndex(here,home)>0&&caveReturnRoute.isEmpty())return false;
        if(here.getBlockY()>=home.getBlockY()-2||here.getBlockY()>anchor.getBlockY()+DEEP_ROUTE_LIMIT
                ||here.distanceSquared(anchor)>(DEEP_ROUTE_LIMIT+4)*(DEEP_ROUTE_LIMIT+4))return false;
        // If displaced from a branch, abort optional mining, not the saved exit.
        endSupply("returning from displaced cave route");
        returning=true;caveReturning=true;
        return returnCave(body,nav,false);
    }
    private int returnDepth(Location here,int n){return n+Math.max(0,branchIndex(here));}
    private boolean pendingSideSurvey(){return nextPortal()!=null;}
    private Portal nextPortal(){
        if(shaft==null||shaft.slope()==0||frontier<3)return null;
        World w=shaftWorld();if(w==null)return null;
        long now=System.currentTimeMillis();
        // Open passages only. Do not start horizontal tunnels on every old
        // layer; inspect the shaft ores on the way down instead.
        for(int n=frontier;n>=3;n--)for(int sign:n==frontier?new int[]{0,1,-1}:new int[]{1,-1}){
            Portal key=new Portal(shaft,n,sign);
            if(!explorationRegion(key)||((deepDone.contains(key)||surveyDeferred(key))&&!hasOreRetry(key))||mappedPassages.containsKey(key)||portalRetry.getOrDefault(key,0L)>now)continue;
            if(sideOpening(key,w,null)!=null)return key;
        }
        return null;
    }
    boolean transitPending(Location home,Location here){
        long now=System.currentTimeMillis();
        return readable&&shaft!=null&&shaft.matches(home)&&here.getWorld().equals(home.getWorld())
                &&now>=nextRetry&&(returning||supply.active()||entryCommitUntil>now);
    }
    // Known shaft cells are candidates only; Core rechecks loaded geometry and
    // concrete mining work from the projected stand before publishing an edge.
    List<Location> coreMineStands(Location home,Location here){
        if(home==null||shaft==null||!shaft.matches(home)||!home.getWorld().equals(here.getWorld()))return List.of();
        World world=here.getWorld();
        var result=new ArrayList<Location>();
        int depth=Math.min(shaft.limit(world),Math.max(frontier,maxVerifiedFrontier));
        for(int n=0;n<=depth;n++){
            Location stand=shaft.cell(world,n);
            if(here.distanceSquared(stand)<=24*24&&world.isChunkLoaded(stand.getBlockX()>>4,stand.getBlockZ()>>4))result.add(stand);
        }
        return List.copyOf(result);
    }
    /** Preserve original registered indices even when local probe cells are
     * outside the scan window or unloaded. The physical graph rejects them. */
    List<Location> coreMinePrefix(Location home,Location here){
        if(!readable||home==null||shaft==null||!shaft.matches(home)||!home.getWorld().equals(here.getWorld()))return List.of();
        var result=new ArrayList<Location>();
        int depth=Math.min(shaft.limit(here.getWorld()),Math.max(frontier,maxVerifiedFrontier));
        for(int n=0;n<=depth;n++){
            var stand=shaft.cell(here.getWorld(),n);
            if(stand.distanceSquared(home)>com.holovin.vitia.runtime.MineTransit.SHAFT_RADIUS*com.holovin.vitia.runtime.MineTransit.SHAFT_RADIUS)break;
            result.add(stand);
        }
        return List.copyOf(result);
    }
    // Ledger identity is a candidate, not permission to move. The adapter
    // still checks every live bidirectional edge and complete return route.
    boolean coreRegisteredStand(Location home,Location p){
        if(!readable||home==null||shaft==null||!shaft.matches(home)||!home.getWorld().equals(p.getWorld()))return false;
        int n=(p.getBlockX()-shaft.x())*shaft.dx()+(p.getBlockZ()-shaft.z())*shaft.dz();
        return com.holovin.vitia.runtime.MineTransit.shaftStand(n,
            Math.min(shaft.limit(p.getWorld()),Math.max(frontier,maxVerifiedFrontier)),(long)Math.ceil(p.distanceSquared(home)))
            &&CaveCell.of(shaft.cell(p.getWorld(),n)).equals(CaveCell.of(p));
    }
    int coreRegisteredStep(Location home,Location p){
        if(!coreRegisteredStand(home,p))return -1;
        return (p.getBlockX()-shaft.x())*shaft.dx()+(p.getBlockZ()-shaft.z())*shaft.dz();
    }
    Location coreTerminalStand(Location home){
        if(!readable||home==null||shaft==null||!shaft.matches(home))return null;
        int n=Math.min(shaft.limit(home.getWorld()),Math.max(frontier,maxVerifiedFrontier));
        var end=shaft.cell(home.getWorld(),n);
        return n>0&&coreRegisteredStand(home,end)?end:null;
    }
    Location coreNextRegisteredStand(Location home,Location p){
        int n=coreRegisteredStep(home,p);
        if(n<0||n>=Math.min(shaft.limit(p.getWorld()),Math.max(frontier,maxVerifiedFrontier)))return null;
        return shaft.cell(p.getWorld(),n+1);
    }
    Location corePreviousRegisteredStand(Location home,Location p){
        int n=coreRegisteredStep(home,p);
        return n>0?shaft.cell(p.getWorld(),n-1):null;
    }
    // A cached read-only set of remembered passages is a candidate index,
    // never a movement or excavation authorization.
    private Shaft coreMappedShaft;
    private Set<CaveCell> coreMappedCells=Set.of();
    private long coreMappedRefresh;
    void refreshCoreMappedStands(Location home){
        if(!readable||home==null||shaft==null||!shaft.matches(home)){
            coreMappedShaft=null;coreMappedCells=Set.of();return;
        }
        long now=System.nanoTime();
        if(shaft.equals(coreMappedShaft)&&now-coreMappedRefresh<5_000_000_000L)return;
        var cells=new java.util.LinkedHashSet<CaveCell>();
        for(var e:mappedPassages.entrySet()){
            if(!e.getKey().shaft().equals(shaft))continue;
            for(var c:e.getValue()){
                if(c.at(home.getWorld()).distanceSquared(home)<=64*64)cells.add(c);
                if(cells.size()>=8192)break;
            }
            if(cells.size()>=8192)break;
        }
        coreMappedCells=Set.copyOf(cells);coreMappedShaft=shaft;coreMappedRefresh=now;
    }
    boolean coreRegisteredMappedStand(Location home,Location p){
        return readable&&home!=null&&shaft!=null&&shaft.equals(coreMappedShaft)&&shaft.matches(home)
            &&home.getWorld().equals(p.getWorld())&&p.distanceSquared(home)<=64*64&&coreMappedCells.contains(CaveCell.of(p));
    }
    List<Location> coreMappedWorkStands(Location home,Location here){
        if(home==null||!home.getWorld().equals(here.getWorld())||shaft==null||!shaft.equals(coreMappedShaft))return List.of();
        World w=here.getWorld();
        return coreMappedCells.stream().map(c->c.at(w)).filter(p->here.distanceSquared(p)<=24*24)
            .filter(p->w.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))
            .sorted(java.util.Comparator.comparingDouble(here::distanceSquared)).limit(24).toList();
    }
    boolean coreRegisteredSideStand(Location home,Location p){
        if(!readable||home==null||shaft==null||!shaft.matches(home)||!home.getWorld().equals(p.getWorld()))return false;
        int dx=p.getBlockX()-shaft.x(),dz=p.getBlockZ()-shaft.z();
        int n=dx*shaft.dx()+dz*shaft.dz();
        return com.holovin.vitia.runtime.MineTransit.sideStand(n,
            Math.min(shaft.limit(p.getWorld()),Math.max(frontier,maxVerifiedFrontier)),(long)Math.ceil(p.distanceSquared(home)),
            dx*shaft.dz()-dz*shaft.dx(),p.getBlockY()-(shaft.y()-shaft.slope()*n));
    }
    boolean coreRegisteredAccess(Location home,Location p){
        if(coreRegisteredStand(home,p))return true;
        if(!readable||home==null||shaft==null||!shaft.matches(home)||!home.getWorld().equals(p.getWorld())
                ||p.distanceSquared(home)>24*24)return false;
        return surfaceApproaches.getOrDefault(shaft,new java.util.LinkedHashSet<>()).contains(CaveCell.of(p))
            ||com.holovin.vitia.runtime.MineTransit.connector(p.getBlockX()-shaft.x(),p.getBlockY()-shaft.y(),p.getBlockZ()-shaft.z());
    }
    String coreEntranceRegistration(Location home){
        if(!readable)return "LEDGER_UNREADABLE";
        if(shaft==null)return "NO_REGISTERED_SHAFT";
        if(!shaft.matches(home))return "HOME_BINDING_MISMATCH";
        return "REGISTERED";
    }
    Location entrance(Location home){return home!=null&&shaft!=null&&shaft.matches(home)?shaft.cell(home.getWorld(),0):null;}
    List<Location> knownCorridor(Location home,Location here){
        if(home==null||shaft==null||!shaft.matches(home)||!here.getWorld().equals(home.getWorld()))return List.of();
        World w=home.getWorld();int length=Math.max(maxVerifiedFrontier,Math.max(frontier,inspectedThrough.getOrDefault(shaft,0)));
        for(Portal p:mappedPassages.keySet())if(p.shaft().equals(shaft))length=Math.max(length,p.step());
        List<Location> route=new ArrayList<>();
        for(int i=0;i<=Math.min(shaft.limit(w),length);i++)route.add(shaft.cell(w,i));
        List<CaveCell> branch=cavePortal!=null&&!cavePath.isEmpty()?cavePath:null;
        if(branch==null){
            for(var e:mappedPassages.entrySet())if(e.getKey().shaft().equals(shaft)&&bottomPortalKey(e.getKey())&&(branch==null||e.getValue().size()>branch.size()))branch=e.getValue();
        }
        if(branch!=null){
            List<Location> cells=new ArrayList<>();
            for(CaveCell c:branch)cells.add(c.at(w));
            cells.sort(java.util.Comparator.comparingDouble(p->p.distanceSquared(here)));
            route.addAll(cells);
        }
        return route;
    }
    boolean surveyingEntrance(){return shaft==null&&siteCursor>0;}
    private boolean routeOf(Shaft s,Location p,int limit){
        if(s==null||!s.world().equals(p.getWorld().getUID()))return false;
        int dx=p.getBlockX()-s.x(),dz=p.getBlockZ()-s.z();int n=dx*s.dx()+dz*s.dz();
        if(n<0||n>Math.min(s.limit(p.getWorld()),limit)||dx!=n*s.dx()||dz!=n*s.dz())return false;
        int y=s.y()-s.slope()*n;return p.getBlockY()>=y-1&&p.getBlockY()<=y+3;
    }
    private final Map<Shaft,java.util.LinkedHashSet<CaveCell>> surfaceApproaches=new java.util.HashMap<>();
    boolean isMainEntrance(Location home,Location entry){
        return shaft!=null&&shaft.matches(home)&&entry.getWorld().equals(home.getWorld())&&entry.distanceSquared(shaft.cell(home.getWorld(),0))<.01;
    }
    boolean workingMineApproach(Location home,Location here,WanderController nav){
        if(home==null||shaft==null||!shaft.matches(home)||!here.getWorld().equals(home.getWorld())||!nav.canStand(here))return false;
        // A live remembered mouth remains a valid passage between jobs.
        // Do not call generic burial recovery merely because entry commitment expired.
        Location entry=shaft.cell(here.getWorld(),0);
        if(here.distanceSquared(entry)>100)return false;
        CellCheck: {
            if(CaveCell.of(here).equals(CaveCell.of(entry)))break CellCheck;
            if(surfaceApproaches.getOrDefault(shaft,new java.util.LinkedHashSet<>()).contains(CaveCell.of(here)))break CellCheck;
            if(nav.mineCommuteDistance(here,entry)!=Integer.MAX_VALUE)break CellCheck;
            return false;
        }
        return nav.canStand(entry)&&nav.mineEdge(entry,shaft.cell(here.getWorld(),1))
                &&(CaveCell.of(here).equals(CaveCell.of(entry))
                ||surfaceApproaches.getOrDefault(shaft,new java.util.LinkedHashSet<>()).contains(CaveCell.of(here))
                &&nav.mineCommuteDistance(here,entry)!=Integer.MAX_VALUE
                ||(returning||supply.active()||entryCommitUntil>System.currentTimeMillis())&&nav.mineCommuteDistance(here,entry)!=Integer.MAX_VALUE);
    }
    boolean mainAccessReady(Location home,WanderController nav){
        if(home==null||shaft==null||!shaft.matches(home)||frontier<3)return false;
        Location entry=shaft.cell(home.getWorld(),0);
        return nav.canStand(entry)&&nav.mineCommuteDistance(home,entry)!=Integer.MAX_VALUE;
    }
    boolean approachConstructionProtected(Location p){
        // Protect actual stair geometry and all known passage routes, not
        // the decorative lateral portal columns which can obstruct access.
        if(routeOf(shaft,p,Math.max(3,Math.max(frontier,maxVerifiedFrontier)+2)))return true;
        for(Shaft old:retired)if(routeOf(old,p,old.limit(p.getWorld())))return true;
        for(var e:mappedPassages.entrySet())if(e.getKey().shaft().world().equals(p.getWorld().getUID()))
            for(CaveCell c:e.getValue())if(c.x()==p.getBlockX()&&c.z()==p.getBlockZ()&&p.getBlockY()>=c.y()-1&&p.getBlockY()<=c.y()+2)return true;
        return false;
    }
    void rememberSurfaceApproach(Location entry,List<Location> traversed){
        if(!readable||shaft==null||!shaft.world().equals(entry.getWorld().getUID())||entry.distanceSquared(shaft.cell(entry.getWorld(),0))>.01)return;
        var cells=surfaceApproaches.computeIfAbsent(shaft,s->new java.util.LinkedHashSet<>());
        boolean changed=false;
        for(Location q:traversed)if(q.getWorld().equals(entry.getWorld())&&q.distanceSquared(entry)<=100&&cells.size()<128)
            changed|=cells.add(CaveCell.of(q));
        if(changed){dirty=true;save();}
    }
    boolean protectRoute(Location p){
        for(var e:surfaceApproaches.entrySet())if(e.getKey().world().equals(p.getWorld().getUID()))
            for(CaveCell c:e.getValue())if(c.x()==p.getBlockX()&&c.z()==p.getBlockZ()&&p.getBlockY()>=c.y()-1&&p.getBlockY()<=c.y()+2)return true;
        if(activeRouteProtected(p))return true;
        for(Shaft old:retired)if(routeOf(old,p,old.limit(p.getWorld())))return true;
        for(var e:mappedPassages.entrySet())if(retired.contains(e.getKey().shaft())&&e.getKey().shaft().world().equals(p.getWorld().getUID()))
            for(CaveCell c:e.getValue())if(c.x()==p.getBlockX()&&c.z()==p.getBlockZ()&&p.getBlockY()>=c.y()-1&&p.getBlockY()<=c.y()+2)return true;
        return false;
    }
    // Only an already opened, illuminated and covered mine is a night workplace.
    // Do not start a new surface excavation after sunset.
    private String nightBlocker="not checked";
    private boolean verifiedNightShift;
    boolean tickNight(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs,IslandBuilder island,Woodwork woodwork){
        // Caller has verified the illuminated commute or is already underground.
        boolean old=verifiedNightShift;verifiedNightShift=true;
        try{return tick(body,nav,bag,home,needs,island,woodwork);}finally{verifiedNightShift=old;}
    }
    boolean nightReady(Location home,Location here,Backpack bag,SurvivalNeeds needs,WanderController nav){
        if(home==null||shaft==null||!shaft.matches(home)||!home.getWorld().equals(here.getWorld())){nightBlocker="no verified mine entrance";return false;}
        boolean alreadyInside=inMine(home,here);
        if(alreadyInside&&supply.active()&&!returning){nightBlocker="continuing mapped resource expedition";return true;}
        if(!alreadyInside&&(!lighting(bag)||needs.food()<16||needs.health()<16||bag.foodReserve()<20||bag.usedSlots()>=24)){nightBlocker="need food, health, light or backpack space";return false;}
        int workPriority;boolean old=verifiedNightShift;verifiedNightShift=true;
        try{workPriority=priority(home,here,bag,needs);}finally{verifiedNightShift=old;}
        if(workPriority==0||workPriority>=240||returning){nightBlocker="mine not eligible: "+eligibility;return false;}
        // Once underground, the normal mining survival and defense rules
        // govern the shift; darkness at a new frontier is a lighting job.
        if(alreadyInside){nightBlocker="continuing active underground shift";return true;}
        World w=home.getWorld();
        if(shaft.limit(w)<3||!nav.canStand(shaft.cell(w,0))){nightBlocker="entrance blocked";return false;}
        int checked=Math.max(3,frontier);
        if(checked>shaft.limit(w)){nightBlocker="shaft too short";return false;}
        for(int n=1;n<=checked;n++){
            Location p=shaft.cell(w,n);
            if(!readyStep(shaft,n,w,nav)){nightBlocker="shaft step "+n+" not traversable";return false;}
            if(p.getBlock().getLightFromBlocks()<MIN_LIGHT){nightBlocker="shaft step "+n+" too dark";return false;}
            Block roof=p.clone().add(0,shaft.slope()==0?2:3,0).getBlock();
            if(!solid(roof)&&!(n>8&&roof.getType().isAir()&&p.getBlock().getLightFromSky()==0)){nightBlocker="shaft step "+n+" roof "+roof.getType();return false;}
        }
        if(!departureReady(w,nav,bag,needs,System.currentTimeMillis())){
            nightBlocker="no verified underground work before departure";return false;
        }
        nightBlocker="ready; commute checked separately";return true;
    }
    // Cover open cells of the existing entrance without changing the walking envelope.
    private boolean roofSupport(Block b){
        World w=b.getWorld();
        for(int[] d:new int[][]{{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,-1,0}}){
            int x=b.getX()+d[0],y=b.getY()+d[1],z=b.getZ()+d[2];
            if(loaded(w,x,y,z)&&solid(w.getBlockAt(x,y,z)))return true;
        }
        return false;
    }
    private Block roofPier(Block roof,WanderController nav){
        World w=roof.getWorld();
        for(int sign:new int[]{-1,1}){
            Block top=roof.getRelative(-shaft.dz()*sign,0,shaft.dx()*sign);
            // Build from existing ground up, outside every remembered route.
            for(int depth=0;depth<=3;depth++){
                Block b=top.getRelative(0,-depth,0);
                if(!loaded(w,b.getX(),b.getY(),b.getZ())||!b.getType().isAir()||!nav.gardenEditAllowed(b.getLocation())
                        ||!w.getWorldBorder().isInside(b.getLocation().add(.5,.5,.5)))break;
                if(solid(b.getRelative(0,-1,0)))return b;
            }
        }
        return null;
    }
    boolean prepareEntranceRoof(Mannequin body,WanderController nav,Backpack bag,Location home){
        long now=System.currentTimeMillis();
        if(now<nextEntranceRoof||shaft==null||!shaft.matches(home)||frontier<3||inMine(home,body.getLocation()))return false;
        nextEntranceRoof=now+1200;
        World world=home.getWorld();Location here=body.getLocation();
        Material roofMaterial=bag.count(Material.COBBLESTONE)>8?Material.COBBLESTONE:bag.count(Material.COBBLED_DEEPSLATE)>8?Material.COBBLED_DEEPSLATE:null;
        if(roofMaterial==null){entranceRoofState="reserve stone for tools";return false;}
        for(int n=1;n<=Math.min(frontier,8);n++){
            Location p=shaft.cell(world,n);
            if(!readyStep(shaft,n,world,nav))return false;
            Block roof=p.clone().add(0,shaft.slope()==0?2:3,0).getBlock();
            if(solid(roof))continue;
            if(!roof.getType().isAir()||!nav.mineEditAllowed(roof)||!world.getWorldBorder().isInside(roof.getLocation().add(.5,.5,.5))){entranceRoofState="roof obstruction "+roof.getType();return false;}
            boolean pier=false;
            if(!roofSupport(roof)){Block support=roofPier(roof,nav);if(support==null){entranceRoofState="no safe foundation for roof support";return false;}roof=support;pier=true;}
            for(Shaft old:retired)if(!sealed.contains(old)&&routeOf(old,roof.getLocation(),old.limit(world))){entranceRoofState="overlapping remembered shaft";return false;}
            Location best=null;double score=Double.POSITIVE_INFINITY;
            for(Location stand:nav.gardenReachable(here)){
                if(routeOf(shaft,stand,frontier)||!nav.repairStandSafe(stand,roof)||!nav.roofPlacementVisible(stand.clone().add(0,1.62,0),roof))continue;
                double d=stand.distanceSquared(here);if(d<score){score=d;best=stand;}
            }
            if(best==null){entranceRoofState="no reachable roof work stand";return false;}
            if(here.distanceSquared(best)>.12){
                if(nav.approachSupply(body,best)){nextEntranceRoof=now+100;entranceRoofState="approaching entrance roof";nav.setWorkState(entranceRoofState);return true;}
                return false;
            }
            if(!nav.roofPlacementVisible(body.getEyeLocation(),roof))return false;
            BoundingBox area=new BoundingBox(roof.getX(),roof.getY(),roof.getZ(),roof.getX()+1,roof.getY()+1,roof.getZ()+1);
            if(body.getBoundingBox().overlaps(area))return false;
            for(var entity:body.getNearbyEntities(4,4,4))if(entity instanceof LivingEntity&&entity.getBoundingBox().overlaps(area))return false;
            if(!nav.mineBudgetAvailable()||!bag.consumePlain(roofMaterial,1))return false;
            roof.setType(roofMaterial,false);nav.countMineEdit();nav.gardenEdited(roof);nav.penTerrainChanged();body.swingMainHand();entranceRoofBlocks++;entranceRoofState=pier?"built grounded entrance roof support":"covered existing entrance step "+n;nav.setWorkState(entranceRoofState);return true;
        }
        entranceRoofState="first eight steps covered";return false;
    }
    private boolean coverShaftFromInside(Mannequin body,WanderController nav,Backpack bag,int step){
        if(step<=0||step>frontier||verifiedNightShift||System.currentTimeMillis()<nextEdit)return false;
        World w=body.getWorld();Location p=shaft.cell(w,step);
        if(!readyStep(shaft,step,w,nav)||body.getLocation().distanceSquared(p)>.12)return false;
        // A neighboring verified stair may provide a better placement angle.
        for(int candidate:new int[]{step,step-1,step+1}){
            if(candidate<=0||candidate>frontier||!readyStep(shaft,candidate,w,nav))continue;
            if(coverVerifiedRoof(body,nav,bag,candidate))return true;
        }
        return false;
    }
    private boolean coverVerifiedRoof(Mannequin body,WanderController nav,Backpack bag,int step){
        World w=body.getWorld();Location p=shaft.cell(w,step);
        Block roof=p.clone().add(0,shaft.slope()==0?2:3,0).getBlock();
        if(!roof.getType().isAir()||!nav.mineEditAllowed(roof)||!roofSupport(roof)||!nav.roofPlacementVisible(body.getEyeLocation(),roof)||caveOccupied(body,roof))return false;
        for(Shaft old:retired)if(!sealed.contains(old)&&routeOf(old,roof.getLocation(),old.limit(w)))return false;
        Material m=bag.count(Material.COBBLESTONE)>8?Material.COBBLESTONE:bag.count(Material.COBBLED_DEEPSLATE)>8?Material.COBBLED_DEEPSLATE:null;
        if(m==null||!nav.mineBudgetAvailable()||!bag.consumePlain(m,1))return false;
        roof.setType(m,false);nav.countMineEdit();nav.gardenEdited(roof);nav.penTerrainChanged();body.swingMainHand();entranceRoofBlocks++;
        nextEdit=System.currentTimeMillis()+700;entranceRoofState="covered shaft from inside at step "+step;nav.setWorkState(entranceRoofState);return true;
    }
    boolean leaveAtNight(Mannequin body,WanderController nav,Location home){
        if(!inMine(home,body.getLocation()))return false;
        if(!returning)returnReason="dusk / night workplace unsafe: "+nightBlocker;
        returning=true;return retreat(body,nav,home);
    }
    private final SupplyRun supply=new SupplyRun();
    private long resourceRunUntil,nextResourceRun,preflightUntil;
    private int resourceRunLimit,resourceCoalGoal;
    private boolean resourceNeedsCoal,resourceNeedsIron;
    private Portal resourcePortal;
    private final Map<Portal,Long> resourceSurveyRetry=new java.util.HashMap<>();
    private final Map<Portal,Long> barrenSupplyUntil=new java.util.HashMap<>();
    private final Map<Portal,Integer> barrenSupplyMask=new java.util.HashMap<>();
    private int supplyDemandMask,resourceBranchStartLength,resourceBranchGains,resourceFrontierThisTrip;
    private long nextShaftOreReview;
    private int resourceProspects,resourcePathSteps,upperCoalCuts;
    private int sessionProspects,resourceIronGoal;
    private boolean resourceBranchReturning;
    private Shaft exhaustedSupplyShaft;
    private int exhaustedLength;
    private long nextShaftSweep;
    private final java.util.Set<CaveCell> resourceProspected=new java.util.HashSet<>();
    private static boolean requestedOre(Material m,boolean iron,boolean coal){
        return iron&&(m==Material.IRON_ORE||m==Material.DEEPSLATE_IRON_ORE)
                ||coal&&(m==Material.COAL_ORE||m==Material.DEEPSLATE_COAL_ORE);
    }

    private Portal chooseResourcePortal(World w,WanderController nav,Backpack bag,int current){
        long now=System.currentTimeMillis();
        resourceSurveyRetry.entrySet().removeIf(e->e.getValue()<=now||!mappedPassages.containsKey(e.getKey()));
        portalRetry.values().removeIf(t->t<=now);
        dangerShafts.values().removeIf(t->t<=now);
        boolean iron=carriedIron(bag)<resourceIronGoal,coal=fuelCount(bag)<resourceCoalGoal;
        Portal best=null;
        int cost=Integer.MAX_VALUE,checks=0;
        for(var e:mappedPassages.entrySet()){
            Portal p=e.getKey();
            List<CaveCell> path=e.getValue();
            if(!p.shaft().equals(shaft)||p.step()>resourceRunLimit||p.step()<1||path.size()<2||resourceSurveyRetry.containsKey(p)
                    ||portalRetry.getOrDefault(p,0L)>now||fatalMappedRoute(p)||!path.getFirst().equals(CaveCell.of(shaft.cell(w,p.step()))))continue;
            // Revalidate only recorded observations in loaded chunks. Unknown
            // and stale entries do not give a passage an ore bonus.
            boolean found=false;
            var ores=rememberedOres.get(p);
            if(ores!=null)for(CaveCell c:ores){
                if(checks>=128)break;
                checks++;
                if(!loaded(w,c.x(),c.y(),c.z()))continue;
                Material m=w.getBlockAt(c.x(),c.y(),c.z()).getType();
                if(requestedOre(m,iron,coal)&&pick(bag,m)!=null){found=true;break;}
            }
            if(!found&&barrenSupplyUntil.getOrDefault(p,0L)>now
                    &&(barrenSupplyMask.getOrDefault(p,0)&supplyDemandMask)==supplyDemandMask)continue;
            int candidate=SupplyPolicy.passageCost(p.step(),current,path.size(),found,
                    1,1);
            if(candidate>=cost)continue;
            Location a=path.getFirst().at(w),b=path.get(1).at(w);
            if(caveStand(b,nav)&&nav.mineEdge(a,b)){best=p;cost=candidate;}
        }
        return best;
    }
    private String resourceRunState="idle";
    private int carriedIron(Backpack b){return b.count(Material.RAW_IRON)+b.count(Material.IRON_INGOT);}
    private int fuelCount(Backpack b){return b.count(Material.COAL)+b.count(Material.CHARCOAL);}
    private boolean loadSupplyKit(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(bag.count(Material.TORCH)<requiredTorches()){
            if(fuelCount(bag)>0&&bag.count(Material.STICK)>0){
                Material fuel=bag.count(Material.COAL)>0?Material.COAL:Material.CHARCOAL;
                if(bag.craft(Map.of(fuel,1,Material.STICK,1),new ItemStack(Material.TORCH,4))){
                    resourceRunState="crafted torches before supply trip";nav.setWorkState(resourceRunState);return true;
                }
            }
            if(nav.furnacePending()){
                if(nav.collectFurnace(body,bag))return true;
                if(nav.furnacePending()){nav.setWorkState("waiting briefly for furnace output");return true;}
            }
            if(fuelCount(bag)==0&&nav.installedFurnace()){
                Material log=Woodwork.carried(bag,Woodwork.LOG_TYPES);
                Material board=Woodwork.carried(bag,Woodwork.BOARD_TYPES);
                if(log!=null&&board!=null&&nav.smelt(body,bag,log,board,Material.CHARCOAL))return true;
            }
        }
        if(!nav.packMineStorage(body,bag,home,PREFERRED_FOOD,requiredTorches(),4,32,false))return false;
        resourceRunState="packing owned supplies";return true;
    }
    boolean supplyRun(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs){
        long now=System.currentTimeMillis();Location here=body.getLocation();
        if(supply.active())return resourceRunTick(body,nav,bag,home,needs);
        if(accessRepairExpedition)return false;
        if(home==null||shaft==null||!shaft.matches(home)||!deep()||returning||cavePortal!=null||dangerDeferred()
                ||now<nextRetry||now<nextResourceRun||supply.remaining(now)>0||!enoughDay(home.getWorld())||home.getWorld().getTime()>10500&&home.getWorld().getTime()<23000
                ||!home.getWorld().equals(here.getWorld())||here.distanceSquared(home)>24*24||needs.health()<18||needs.food()<16
                ||bag.foodReserve()<40||bag.usedSlots()>23||pickLife(bag)<32)return false;
        if(!travelStock){preflightUntil=0;resourceRunState="replenishing settlement food before supply trip";return false;}
        // Recompute stock only between packing attempts. A project may require several steps.
        if(preflightUntil>now&&loadSupplyKit(body,nav,bag,home))return true;
        int iron=carriedIron(bag);
        boolean bucket=bag.has(Material.BUCKET)||bag.has(Material.WATER_BUCKET)||nav.storedSupply(Material.BUCKET)>0||nav.storedSupply(Material.WATER_BUCKET)>0;
        resourceCoalGoal=SupplyPolicy.fuelGoal(bag.count(Material.TORCH)+nav.storedSupply(Material.TORCH),
                requiredTorches(),nav.storedSupply(Material.COAL)+nav.storedSupply(Material.CHARCOAL));
        resourceNeedsCoal=fuelCount(bag)<resourceCoalGoal;
        resourceIronGoal=SupplyPolicy.ironGoal(iron,nav.storedSupply(Material.IRON_INGOT)+nav.storedSupply(Material.RAW_IRON),bucket);
        resourceNeedsIron=iron<resourceIronGoal;
        supplyDemandMask=(resourceNeedsCoal?1:0)|(resourceNeedsIron?2:0);
        if(!resourceNeedsCoal&&!resourceNeedsIron){preflightUntil=0;nextResourceRun=now+5000;return false;}
        // Try owned stock before departure, but never let an unreachable chest trap the planner.
        if(preflightUntil==0){
            preflightUntil=now+15000;
            if(loadSupplyKit(body,nav,bag,home))return true;
        }
        preflightUntil=0;
        World w=home.getWorld();Location entry=shaft.cell(w,0);
        if(!nav.canStand(entry)||nav.mineCommuteDistance(here,entry)==Integer.MAX_VALUE){
            if(nav.repairSupplyCommute(body,home,entry)){resourceRunState="restoring access to lit supply corridor";return true;}
            nextResourceRun=now+5000;resourceRunState="no reachable supply entrance; bounded repair retry";return false;
        }
        resourceRunLimit=0;
        for(int n=1;n<=frontier;n++){
            Location q=shaft.cell(w,n);
            if(!readyStep(shaft,n,w,nav)||!nav.mineEdge(shaft.cell(w,n-1),q)||q.getBlock().getLightFromBlocks()<MIN_LIGHT)break;
            resourceRunLimit=n;
        }
        if(resourceRunLimit<3){nextResourceRun=now+120000;resourceRunState="no verified lit supply corridor";return false;}
        resourcePortal=chooseResourcePortal(w,nav,bag,0);resourceBranchReturning=false;resourceProspects=0;resourceFrontierThisTrip=0;
        // After repeated misses, make a complete upper-to-lower shaft sweep
        // before selecting yet another distant saved branch.
        if(supply.missStreak()>=2&&now>=nextShaftOreReview){
            resourcePortal=null;nextShaftOreReview=now+1200000;
        }
        if(resourcePortal==null&&shaft.equals(exhaustedSupplyShaft)&&resourceRunLimit<=exhaustedLength&&now<nextShaftSweep){
            nextResourceRun=Math.min(nextShaftSweep,now+60000);
            resourceRunState="waiting for a new passage or the next shaft survey";return false;
        }
        interrupt();supply.start();resourceRunUntil=now+420000;tripCuts=0;
        resourceProspected.clear();
        entryCommitUntil=now+45000;resourceRunState=resourcePortal==null?"surveying full lit shaft for supplies":"targeting mapped supply passage at step "+resourcePortal.step();
        return resourceRunTick(body,nav,bag,home,needs);
    }
    private void endSupply(String reason){
        if(!supply.active())return;
        long now=System.currentTimeMillis();
        supply.finish(now);
        if(resourcePortal!=null&&resourcePortal.equals(cavePortal))
            resourceSurveyRetry.put(resourcePortal,now+supply.branchDelay(resourceBranchReturning));
        resourceBranchReturning=false;
        resourcePortal=null;
        resourceRunState=reason;
        entryCommitUntil=0;
        interrupt();
    }
    private boolean finishResourceRun(Mannequin body,WanderController nav,Location home,String reason){
        endSupply(reason);
        returning=true;returnReason=reason;dirty=true;save();
        return retreat(body,nav,home);
    }
    private static boolean naturalProspect(Block b){
        return switch(b.getType()){case STONE,DEEPSLATE,TUFF -> true;default -> false;};
    }
    // Expose an enclosed natural side wall from an already lit stair.
    // No hidden-ore targeting, no floor/roof cuts, no entrance into an
    // unverified cave. The real drop and tool wear use the normal mining path.
    private boolean upperCoalProspect(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,int n){
        if(!SupplyPolicy.upperCoalProspect(n,resourceProspects,bag.count(Material.TORCH),bag.foodReserve(),needs.food(),needs.health())
                ||pickLife(bag)<96||supply.missStreak()==0||cavePortal!=null||nearLandmark(body.getLocation()))return false;
        World w=body.getWorld();Location p=shaft.cell(w,n);
        if(body.getLocation().distanceSquared(p)>.12||p.getBlock().getLightFromBlocks()<MIN_LIGHT)return false;
        for(int sign:new int[]{1,-1}){
            int dx=-shaft.dz()*sign,dz=shaft.dx()*sign;
            for(int h=0;h<=1;h++){
                Block b=p.clone().add(dx,h,dz).getBlock();
                if(!loaded(w,b.getX(),b.getY(),b.getZ())||!naturalProspect(b)||resourceProspected.contains(CaveCell.of(b.getLocation()))
                        ||approachConstructionProtected(b.getLocation())||protectRoute(b.getLocation())||caveProtected(b.getLocation())
                        ||!safeCut(b,nav,bag)||!visible(body.getEyeLocation(),b)||caveOccupied(body,b))continue;
                // Keep the outside, lower support, and overhead solid.
                // Never enter the recess even if the next wall is ore.
                if(!loaded(w,b.getX()+dx,b.getY(),b.getZ()+dz)||!solid(b.getRelative(dx,0,dz))
                        ||!solid(b.getRelative(0,-1,0))||!solid(b.getRelative(0,1,0)))continue;
                int before=mined;
                if(supplyProspect(body,nav,bag,b)){
                    if(mined>before)upperCoalCuts++;
                    resourceRunState="bounded upper shaft side-wall prospect";supplyTargetState=resourceRunState;
                    return true;
                }
            }
        }
        return false;
    }
    private boolean directedSupplyProspect(Mannequin body,WanderController nav,Backpack bag,Block ore){
        if(resourceProspects>=6||pickLife(bag)<32||bag.foodReserve()<40||bag.count(Material.TORCH)<5)return false;
        Location here=body.getLocation();
        for(int[] d:SIDES){
            Block candidate=ore.getRelative(d[0],0,d[1]);
            if(candidate.getY()<here.getBlockY()||!loaded(candidate.getWorld(),candidate.getX(),candidate.getY(),candidate.getZ())
                    ||!naturalProspect(candidate)||resourceProspected.contains(CaveCell.of(candidate.getLocation()))
                    ||protectRoute(candidate.getLocation())||caveProtected(candidate.getLocation())
                    ||!safeCut(candidate,nav,bag)||!visible(body.getEyeLocation(),candidate)||caveOccupied(body,candidate))continue;
            int before=mined;
            if(supplyProspect(body,nav,bag,candidate)){
                if(mined>before)directedProspects++;
                supplyTargetState="opening visible side of observed ore deposit";return true;
            }
        }
        return false;
    }
    private boolean supplyProspect(Mannequin body,WanderController nav,Backpack bag,Block candidate){
        int before=mined;
        if(!caveCut(body,nav,bag,candidate,true))return false;
        if(mined>before){
            resourceProspects++;sessionProspects++;
            resourceProspected.add(CaveCell.of(candidate.getLocation()));
        }
        return true;
    }
    private boolean supplyCut(Mannequin body,WanderController nav,Backpack bag,Block ore){
        int before=mined, fuel=fuelCount(bag), iron=carriedIron(bag);
        if(!caveCut(body,nav,bag,ore,false))return false;
        if(mined>before){
            int gained=SupplyPolicy.gain(fuel,fuelCount(bag),resourceCoalGoal)
                    +SupplyPolicy.gain(iron,carriedIron(bag),resourceIronGoal);
            supply.oreCut(gained);
        }
        resourceRunState="collecting visible supply ore";return true;
    }
    // Take at most one reversible step off a mapped passage for a visible
    // requested ore. Only the active exit path changes. The saved route stays intact.
    private boolean approachSupplyOre(Mannequin body,WanderController nav,Block ore,int branch){
        Location here=body.getLocation();
        for(int[] d:SIDES)for(int dy:new int[]{0,-1,1}){
            Location q=here.getBlock().getLocation().add(d[0]+.5,dy,d[1]+.5);
            CaveCell cell=CaveCell.of(q);
            if(cavePath.contains(cell)||routeOf(shaft,q,frontier)||fatalNearby(q)
                    ||!caveStand(q,nav)||q.getBlock().getLightFromBlocks()<MIN_LIGHT||caveOccupied(body,q.getBlock())
                    ||!nav.mineEdge(here,q)||!visible(q.clone().add(0,1.62,0),ore))continue;
            if(!nav.mineStep(body,q))continue;
            if(cell.equals(CaveCell.of(body.getLocation()))){
                cavePath.subList(branch+1,cavePath.size()).clear();
                cavePath.add(cell);supply.reachedSideStand();
                dirty=true;save();
                resourceRunState="approached visible supply ore";nav.setWorkState(resourceRunState);
            }
            return true;
        }
        return false;
    }

    private boolean resumeSupplyRoute(Mannequin body,WanderController nav,Location home,int branch){
        List<CaveCell> original=mappedPassages.get(cavePortal);
        if(branch<1||branch!=cavePath.size()-1||original==null||original.size()<branch
                ||!original.get(branch-1).equals(cavePath.get(branch-1)))
            return finishResourceRun(body,nav,home,"supply approach route changed");
        CaveCell anchor=original.get(branch-1);
        Location previous=anchor.at(body.getWorld());
        if(!caveStand(previous,nav)||!nav.mineStep(body,previous))
            return finishResourceRun(body,nav,home,"supply approach exit obstructed");
        if(anchor.equals(CaveCell.of(body.getLocation()))){
            cavePath.clear();cavePath.addAll(original);
            supply.backOnRoute();dirty=true;save();
        }
        return true;
    }

    private boolean extendSupplyFrontier(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,int branch){
        if(!SupplyPolicy.supplyFrontierAllowed(bag.count(Material.TORCH),needs.food(),needs.health(),bag.foodReserve(),resourceFrontierThisTrip)
                ||branch<1||branch!=cavePath.size()-1||cavePath.size()>=DEEP_ROUTE_LIMIT||supply.onSideStand())return false;
        Location here=body.getLocation();World w=here.getWorld();
        for(int[] d:SIDES)for(int dy:new int[]{0,-1,1}){
            Location q=here.getBlock().getLocation().add(d[0]+.5,dy,d[1]+.5);
            CaveCell c=CaveCell.of(q);
            if(cavePath.contains(c)||routeOf(shaft,q,frontier)||fatalNearby(q)||!caveStand(q,nav)||!nav.mineEdge(here,q)
                    ||caveOccupied(body,q.getBlock()))continue;
            if(q.getBlock().getLightFromBlocks()<MIN_LIGHT){
                int before=bag.count(Material.TORCH);
                if(caveLight(body,nav,bag,q)){if(bag.count(Material.TORCH)<before)supplyFrontierLights++;return true;}
                continue;
            }
            if(nav.mineReturnStep(body,q)){
                if(c.equals(CaveCell.of(body.getLocation()))){
                    cavePath.add(c);resourceFrontierThisTrip++;supplyFrontierSteps++;
                    // Keep the longer known path and do not claim survey completion.
                    if(cavePath.size()>mappedPassages.getOrDefault(cavePortal,List.of()).size()){
                        rememberPassage(cavePortal);surveyedPortals.add(cavePortal);
                        deepDone.remove(cavePortal);surveyLimited.add(cavePortal);
                        surveyReviewAfter.put(cavePortal,System.currentTimeMillis()+120000);
                    }
                    dirty=true;save();
                }
                resourceRunState="surveying new reversible lit supply frontier";nav.setWorkState(resourceRunState);return true;
            }
        }
        return false;
    }
    private boolean resourceRunTick(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs){
        if(!supply.active())return false;
        Location here=body.getLocation();World w=here.getWorld();long now=System.currentTimeMillis();
        if(home==null||shaft==null||!shaft.matches(home)||!w.equals(home.getWorld())){endSupply("supply home changed");return false;}
        int n=stairIndex(here,home);
        if((n>0||branchIndex(here)>0)&&needs.food()<=15&&bag.count(Material.BREAD)>0&&bag.consumePlain(Material.BREAD,1)){needs.eat(5);caveMeals++;}
        if(returning||now>=resourceRunUntil||needs.health()<12||needs.food()<10||bag.foodReserve()<25||bag.usedSlots()>=25||pickLife(bag)<16
                ||supply.cuts()>=16||(!resourceNeedsCoal||fuelCount(bag)>=resourceCoalGoal)&&(!resourceNeedsIron||carriedIron(bag)>=resourceIronGoal))
            return finishResourceRun(body,nav,home,returning?returnReason:"supply target reached or survival/shift limit");
        int branch=branchIndex(here);
        if(resourceBranchReturning&&cavePortal!=null){
            if(branch<0)return finishResourceRun(body,nav,home,"mapped supply return displaced");
            if(branch>0)return returnCave(body,nav,false);
            boolean barren=supply.targetItems()==resourceBranchGains;
            if(resourcePortal!=null&&barren&&cavePath.size()<=resourceBranchStartLength){
                barrenSupplyUntil.put(resourcePortal,now+3600000);
                barrenSupplyMask.put(resourcePortal,supplyDemandMask);dirty=true;
            }
            finishCave(false);resourceBranchReturning=false;
            if(resourcePortal!=null)resourceSurveyRetry.put(resourcePortal,now+supply.branchDelay(true));
            if(!supply.seekAnotherBranch()){
                // Continue along the already lit shaft instead of ending every
                // empty trip at the same first mapped passage.
                resourcePortal=null;
                resourceRunState="empty branch inspected; checking remaining lit shaft";
                return true;
            }
            resourcePortal=chooseResourcePortal(w,nav,bag,n);
            if(resourcePortal==null&&supply.cuts()>0)return finishResourceRun(body,nav,home,"bringing recovered resources home");
            return true;
        }
        if(cavePortal!=null&&branch<0)return finishResourceRun(body,nav,home,"mapped supply route displaced");
        Location entry=shaft.cell(w,0);
        if(branch<0&&n==0&&here.distanceSquared(entry)>.12){
            if(now>=entryCommitUntil||!nav.approachMineAccess(body,entry)){
                endSupply("supply entrance approach failed");return false;
            }
            nav.setWorkState("walking to lit mine supply corridor");return true;
        }
        if(branch<0&&n==0&&here.distanceSquared(entry)>.0001)return nav.treeStep(body,entry);
        if((n>0||branch>0)&&here.getBlock().getLightFromBlocks()<MIN_LIGHT)return finishResourceRun(body,nav,home,"supply corridor light changed");
        // Reuse a working target between swings. caveCut revalidates the
        // actual block, reach, tool, occupants and support on every edit.
        if(workBlock!=null&&w.equals(workBlock.getWorld())&&workType!=null&&ore(workType)
                &&loaded(w,workBlock.getBlockX(),workBlock.getBlockY(),workBlock.getBlockZ())
                &&workBlock.getBlock().getType()==workType&&supplyCut(body,nav,bag,workBlock.getBlock()))return true;
        // A wider observation radius never increases the three-block working reach.
        Location eye=body.getEyeLocation();
        boolean needIron=carriedIron(bag)<resourceIronGoal,needCoal=fuelCount(bag)<resourceCoalGoal;
        boolean lookAhead=supply.canApproach()&&branch>0
                &&SupplyPolicy.approachOre(needs.health(),needs.food(),bag.foodReserve(),branch,DEEP_ROUTE_LIMIT);
        int radius=lookAhead?3:2;
        Block best=null,nearby=null;
        double score=Double.POSITIVE_INFINITY,closest=Double.POSITIVE_INFINITY;
        for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++)for(int h=-1;h<=3;h++){
            int x=here.getBlockX()+dx,y=here.getBlockY()+h,z=here.getBlockZ()+dz;
            if(!loaded(w,x,y,z))continue;
            Block b=w.getBlockAt(x,y,z);Material m=b.getType();
            if(!requestedOre(m,needIron,needCoal))continue;
            supplyOreCandidates++;
            if(pick(bag,m)==null){supplyOreToolBlocked++;continue;}
            boolean requested=true;
            if(!visibleWithin(eye,b,4.5)){supplyOreInvisible++;continue;}
            rememberOre(b);
            if(supplyOreRetry.getOrDefault(CaveCell.of(b.getLocation()),0L)>now)continue;
            double distance=eye.distanceSquared(b.getLocation().add(.5,.5,.5));
            if(distance>9){
                if(lookAhead&&requested&&distance<closest&&visibleWithin(eye,b,4.5)){
                    nearby=b;closest=distance;rememberOre(b);
                }
                continue;
            }
            if(!canHarvestOre(body,nav,bag,b)){
                supplyOreUnsafe++;
                if(distance<=9&&requested&&distance<closest){nearby=b;closest=distance;}
                continue;
            }
            double d=distance-(requested?100:oreValue(m));
            if(d<score){score=d;best=b;}
        }
        if(nearby==null&&cavePortal==null){
            for(CaveCell c:shaftOreMemory.getOrDefault(shaft,new java.util.LinkedHashSet<>())){
                if(c.at(w).distanceSquared(here)>16||!loaded(w,c.x(),c.y(),c.z()))continue;
                Block remembered=w.getBlockAt(c.x(),c.y(),c.z());
                if(requestedOre(remembered.getType(),needIron,needCoal)&&visibleWithin(eye,remembered,4.5)){
                    nearby=remembered;break;
                }
            }
        }
        if(best!=null){
            supplyTargetState="visible "+best.getType()+" at "+CaveCell.of(best.getLocation()).encode();
            if(supplyCut(body,nav,bag,best))return true;
            supplyOreRetry.put(CaveCell.of(best.getLocation()),now+60000);
        }
        if(nearby!=null){
            if(cavePortal!=null&&branch>0&&supply.canApproach()&&approachSupplyOre(body,nav,nearby,branch))return true;
            if(directedSupplyProspect(body,nav,bag,nearby))return true;
            supplyTargetState="observed ore not safely reachable at "+CaveCell.of(nearby.getLocation()).encode();
        }
        // After an empty run, do not pass the same enclosed natural walls
        // indefinitely. Try a few bounded side cuts before continuing deeper.
        if(needCoal&&upperCoalProspect(body,nav,bag,needs,n))return true;
        // First inspect the upper lit stairs (actual visible ore only).
        // Even a rich deep branch is less useful than nearby requested coal.
        if(cavePortal==null&&n<Math.min(12,resourceRunLimit)&&needCoal&&(resourcePortal==null||n<resourcePortal.step())){
            Location next=shaft.cell(w,n+1);
            if(nav.mineEdge(here,next)&&next.getBlock().getLightFromBlocks()>=MIN_LIGHT&&nav.mineReturnStep(body,next)){
                resourceRunState="checking upper lit stairs for coal";nav.setWorkState(resourceRunState);return true;
            }
        }
        if(cavePortal!=null){
            if(supply.onSideStand())return resumeSupplyRoute(body,nav,home,branch);
            if(nearby!=null&&approachSupplyOre(body,nav,nearby,branch))return true;
            if(branch+1<cavePath.size()){
                Location next=cavePath.get(branch+1).at(w);
                if(caveStand(next,nav)&&nav.mineEdge(here,next)&&!fatalNearby(next)){
                    if(next.getBlock().getLightFromBlocks()<MIN_LIGHT){
                        if(bag.count(Material.TORCH)>2&&caveLight(body,nav,bag,next))return true;
                    }else if(nav.mineStep(body,next)){
                        if(CaveCell.of(body.getLocation()).equals(cavePath.get(branch+1)))resourcePathSteps++;
                        resourceRunState="surveying remembered supply passage";
                        nav.setWorkState(resourceRunState);return true;
                    }
                }
                // A failed edge is not evidence that the remaining passage is empty.
                return finishResourceRun(body,nav,home,"mapped supply passage obstructed or dark");
            }
            if(extendSupplyFrontier(body,nav,bag,needs,branch))return true;
            resourceBranchReturning=true;resourceRunState="returning along inspected supply passage";return true;
        }
        if(resourcePortal!=null&&n==resourcePortal.step()){
            List<CaveCell> path=mappedPassages.get(resourcePortal);
            if(path!=null&&path.size()>1){
                supply.beginBranch();resourceBranchStartLength=path.size();resourceBranchGains=supply.targetItems();
                cavePortal=resourcePortal;cavePath.clear();cavePath.addAll(path);caveReturning=false;caveComplete=false;caveDig=false;caveProject=false;caveExtending=false;deepMode=false;
                dirty=true;save();
                return true;
            }
            resourceSurveyRetry.put(resourcePortal,now+600000);resourcePortal=chooseResourcePortal(w,nav,bag,n);return true;
        }
        // After a miss, try a bounded, enclosed side bay on the outward
        // staircase too. A long list of mapped passages can otherwise keep
        // the end-of-shaft fallback unreachable on every shift.
        if(supply.tryBay(n,resourceProspects)&&!nearLandmark(here)
                &&(resourcePortal==null||n<resourcePortal.step())){
            Block bay=prospectBay(body,nav,bag,n);
            if(bay!=null&&naturalProspect(bay)&&!protectRoute(bay.getLocation())&&supplyProspect(body,nav,bag,bay))return true;
        }
        if(resourcePortal==null&&n>=resourceRunLimit){
            // A small prospect from the staircase yields usable stone and may
            // expose ore. No structure damage, no speculative cave tunnels.
            if(resourceProspects<4&&n>8&&!nearLandmark(here)){
                Block candidate=null;
                for(int[] d:SIDES)for(int h=0;h<=1;h++){
                    int x=here.getBlockX()+d[0],y=here.getBlockY()+h,z=here.getBlockZ()+d[1];
                    if(!loaded(w,x,y,z))continue;
                    Block b=w.getBlockAt(x,y,z);
                    if(!naturalProspect(b)||resourceProspected.contains(CaveCell.of(b.getLocation()))
                            ||protectRoute(b.getLocation())||caveProtected(b.getLocation())||!safeCut(b,nav,bag)||!visible(body.getEyeLocation(),b)||caveOccupied(body,b))continue;
                    candidate=b;break;
                }
                if(candidate!=null&&supplyProspect(body,nav,bag,candidate))return true;
            }
            if(supply.exhaustedShaft(resourceProspects)){
                exhaustedSupplyShaft=shaft;exhaustedLength=resourceRunLimit;nextShaftSweep=now+3600000;
            }
            return finishResourceRun(body,nav,home,supply.cuts()>0||resourceProspects>0?"bringing recovered resources home":"all accessible supply passages inspected");
        }
        int step=n+(resourcePortal!=null&&n>resourcePortal.step()?-1:1);
        Location next=shaft.cell(w,step);
        if(!readyStep(shaft,step,w,nav)||next.getBlock().getLightFromBlocks()<MIN_LIGHT||!nav.mineReturnStep(body,next))
            return finishResourceRun(body,nav,home,"supply corridor obstructed");
        state="walking to lit mine supply corridor";nav.setWorkState(state);return true;
    }
    private int foodRetreats;
    private double exitBudget;
    private boolean starterAllowed(Backpack bag){
        return frontier<3&&bag.count(Material.COBBLESTONE)+bag.count(Material.COBBLED_DEEPSLATE)<8
                &&!bag.has(Material.STONE_AXE)&&!bag.has(Material.STONE_SHOVEL);
    }
    private double returnBudget(int depth,Location home,Location here){
        double surface=shaft==null?here.distance(home):shaft.cell(home.getWorld(),0).distance(home);
        return 2.0+Math.max(0,depth)*.12+surface*.06;
    }
    boolean mustExit(Location home,Location here,Backpack bag,SurvivalNeeds needs){
        if(home==null||!home.getWorld().equals(here.getWorld()))return false;
        int n=inside(here,home);
        exitBudget=returnBudget(returnDepth(here,n),home,here);
        boolean low=SupplyPolicy.lowReserve(needs.food(),bag.foodReserve(),exitBudget,starterTrip,deep());
        if(n>0&&!returning&&needs.health()<12){returnReason="injury";returning=true;}
        if(n>0&&low&&!returning){foodRetreats++;returnReason="food return reserve";returning=true;}
        if(n>0&&!returning&&pickLife(bag)<12){returnReason="preserving pickaxe for safe return";returning=true;}
        if(n>0&&!returning&&!supply.active()&&deep()&&bag.count(Material.TORCH)<=2){returnReason="torch reserve exhausted; resupply";returning=true;expeditionPacked=false;}
        return n>0&&(returning||low||needs.health()<12);
    }
    boolean exitForFood(Mannequin body,WanderController nav,Location home){
        if(!returning)returnReason="survival or obstructed mine work";
        returning=true;return retreat(body,nav,home);
    }
    int priority(Location home,Location here,Backpack bag,SurvivalNeeds needs){
        if(home==null||!home.getWorld().equals(here.getWorld())){eligibility="no settlement";return 0;}
        if(!readable){eligibility="saved mine data invalid";return 0;}
        long time=here.getWorld().getTime(),now=System.currentTimeMillis();
        boolean day=time<10500||time>=23000;
        int n=inside(here,home);
        boolean starter=bag.foodReserve()<20&&starterAllowed(bag)&&day&&needs.health()>=16&&needs.food()>=(starterTrip?16:18)
                &&(starterTrip?now<starterUntil&&tripCuts<3:here.distanceSquared(home)<=24*24);
        exitBudget=returnBudget(Math.max(returnDepth(here,n),frontier+1),home,here);
        boolean stocked=bag.foodReserve()>=(n>0?10:20)&&needs.food()>(n>0?10:15)
                &&needs.food()+bag.foodReserve()>=exitBudget*(n>0?1:2)+12;
        boolean able=needs.health()>=14&&(stocked||starter)&&pick(bag,Material.STONE)!=null&&bag.usedSlots()<26&&(demand(bag)||deepWork());
        if(System.currentTimeMillis()<nextRetry&&returning&&n==0){eligibility="exit retry cooldown";return 0;}
        if((n>0||starterTrip)&&(returning||!able||tripCuts>=(starterTrip?3:expeditionPacked?48:bag.foodReserve()>=25&&needs.health()>=16&&lighting(bag)?36:12)||(!lighting(bag)&&n>=2&&here.getBlock().getLightFromBlocks()<MIN_LIGHT))){
            if(!returning)returnReason=!able?needs.health()<14?"health":bag.usedSlots()>=26?"backpack full":pick(bag,Material.STONE)==null?"pickaxe depleted":!stocked&&!starter?"nutrition reserve":"resource goal complete":!lighting(bag)&&here.getBlock().getLightFromBlocks()<MIN_LIGHT?"no safe light":"shift block quota";
            eligibility="returning safely";return 240;}
        if(returning&&n==0){eligibility="returning home";return 240;}
        if(n==0&&surveyRest.cooling(now)&&!inMine(home,here)){
            if(here.distanceSquared(home)<=4)surveyRest.arrived(now);
            entryCommitUntil=0;eligibility="settlement break after empty surveys";return 0;
        }
        if(n==0&&dangerDeferred()){entryCommitUntil=0;eligibility="remembered underground danger; settlement work until cooldown";return 0;}
        if(n==0&&now<nextDepartureProbe&&!surveyCommitted()&&!inMine(home,here)){
            eligibility="checking other survey entrances before leaving";return 0;
        }
        if(n>0&&deep()&&!deepWork()&&!returning){returnReason="no currently eligible survey objective; preserve routes for later review";eligibility="returning safely";return 240;}
        if(n==0&&deep()&&!deepWork()&&!returning){eligibility=waitingDeepPassage()?"deep passage deferred; returning after cooldown":"no currently verified open objective; recheck as conditions change";return 0;}
        if(n==0&&deep()&&!travelStock){entryCommitUntil=0;eligibility="replenishing settlement food before departure";return 0;}
        if(n==0&&deep()&&!returning&&bag.foodReserve()<DEEP_FOOD){entryCommitUntil=0;expeditionPacked=false;eligibility="survival reserve below departure minimum";return 0;}
        if(n==0&&deep()&&!returning&&entryCommitUntil<=now&&expeditionPacked&&!packed(bag,needs)){expeditionPacked=false;packState="loadout changed; repacking";}
        if(n==0&&deep()&&!returning&&!expeditionPacked){eligibility="deep expedition must be packed first";return 0;}
        if(n==0&&deep()&&!returning&&entryCommitUntil<=now&&!verifiedNightShift&&!enoughDay(here.getWorld())){eligibility="night departure requires verified commute";return 0;}
        if(now<floorRetryUntil&&n==0&&bottomPortal()==null&&!pendingSideSurvey()&&nextExtension()==null&&reviewPortal()==null&&cavePortal==null){eligibility="unsupported mine face deferred";return 0;}
        if(System.currentTimeMillis()<nextRetry){eligibility="retry cooldown";return 0;}
        if(!able){eligibility=needs.food()<=(n>0?10:15)?"low hunger / return budget":needs.health()<14?"low health":bag.foodReserve()<20?"need twenty nutrition for mining":pick(bag,Material.STONE)==null?"need pickaxe":bag.usedSlots()>=26?"backpack near full":"resource targets met";return 0;}
        eligibility=starter?"short daylight mining without pantry reserve":lighting(bag)?"ready":"shallow work / preparing light";
        return starter?(starterTrip?165:152):n>0?116:bag.count(Material.COBBLESTONE)<8?113:96;
    }
    private boolean sameEntrance(Shaft s){
        for(Shaft old:retired)if(old.world().equals(s.world())&&Math.abs(old.x()-s.x())<=2&&Math.abs(old.z()-s.z())<=2)return true;
        return false;
    }
    private boolean choose(Location home,Mannequin body,WanderController nav,Backpack bag){
        World w=home.getWorld();
        long openEntrances=retired.stream().filter(s->s.matches(home)&&!sealed.contains(s)).count();
        if(openEntrances>=MAX_OPEN_ENTRANCES){state="entrance limit; reuse or reclaim existing mines";siteCursor=0;bestSite=null;bestScore=Double.POSITIVE_INFINITY;nextRetry=System.currentTimeMillis()+30000;return false;}
        // Do not open a new hole while a substantial known mine is resting.
        for(Shaft old:retired)if(old.matches(home)&&!sealed.contains(old)&&blockedShafts.getOrDefault(old,0L)>System.currentTimeMillis()&&readyStep(old,6,w,nav)){
            state="main mine deferred; waiting rather than digging another entrance";siteCursor=0;bestSite=null;bestScore=Double.POSITIVE_INFINITY;nextRetry=System.currentTimeMillis()+30000;return false;
        }
        if(searchHome==null||!searchHome.equals(home)){searchHome=home.clone();siteCursor=0;bestSite=null;bestScore=Double.POSITIVE_INFINITY;}
        // Bounded slices of 36 surface columns; no giant synchronous scan.
        int width=37,total=width*width;
        for(int j=0;j<36&&siteCursor<total;j++,siteCursor++){
            int dx=siteCursor/width-18,dz=siteCursor%width-18;
            if(Math.max(Math.abs(dx),Math.abs(dz))<10)continue;
            int x=home.getBlockX()+dx,z=home.getBlockZ()+dz;
            if(!w.isChunkLoaded(x>>4,z>>4))continue;
            for(int dy=-3;dy<=3;dy++){
                int y=home.getBlockY()+dy;Location p=new Location(w,x+.5,y,z+.5);
                if(!nav.canStand(p)||!loaded(w,x,y,z)||!solid(p.clone().add(0,-1,0).getBlock())||nav.targetDeferred(p,false))continue;
                for(int[] d:SIDES){
                    if(dx*d[0]+dz*d[1]<=0)continue;
                    Shaft s=new Shaft(w.getUID(),home.getBlockX(),home.getBlockY(),home.getBlockZ(),x,y,z,d[0],d[1],1);
                    if(sameEntrance(s)||!stepSafe(s,1,w,nav,bag,true)||!stepSafe(s,2,w,nav,bag,true)||!stepSafe(s,3,w,nav,bag,true)||!stepSafe(s,4,w,nav,bag,true)||!stepSafe(s,5,w,nav,bag,true))continue;
                    Location first=s.cell(w,1);
                    if(open(first.getBlock())&&open(first.clone().add(0,1,0).getBlock()))continue;
                    double score=p.distanceSquared(home)*1.5+body.getLocation().distanceSquared(p)*.5+Math.abs(dy)*5;
                    if(score<bestScore&&nav.timberDistance(body.getLocation(),p)!=Integer.MAX_VALUE){bestScore=score;bestSite=s;}
                }
            }
        }
        if(siteCursor<total){state="surveying staircase entrances "+siteCursor+"/"+total;nextRetry=System.currentTimeMillis()+150;return false;}
        Shaft s=bestSite;siteCursor=0;bestSite=null;bestScore=Double.POSITIVE_INFINITY;
        if(s==null||nav.timberDistance(body.getLocation(),s.cell(w,0))==Integer.MAX_VALUE){state="no suitable reachable staircase entrance";nextRetry=System.currentTimeMillis()+30000;return false;}
        shaft=s;dirty=true;returning=false;replaceAfterExit=false;tripCuts=0;frontier=0;maxVerifiedFrontier=0;faceFailures=0;nextSurvey=0;nextLightCheck=0;save();return true;
    }
    private boolean fail(String reason){interrupt();entryCommitUntil=0;lastBlocker=reason;state=reason;nextRetry=System.currentTimeMillis()+3000;return false;}
    private int returnStairSteps,returnApproachSteps,completedMineReturns;
    private String returnBlocker="none";
    boolean returnCommitted(Location home,Location here){
        return readable&&returning&&home!=null&&shaft!=null&&shaft.matches(home)&&here.getWorld().equals(home.getWorld());
    }
    boolean resumeSurfaceReturn(Mannequin body,WanderController nav,Location home){
        return returnCommitted(home,body.getLocation())&&!inMine(home,body.getLocation())&&retreat(body,nav,home);
    }
    // The approach cells are persisted in the mine journal. Rebuild a live
    // reversible graph from them, rather than blindly replaying old geometry.
    List<Location> savedSurfaceApproach(Location home){
        if(home==null||shaft==null||!shaft.matches(home))return List.of();
        return surfaceApproaches.getOrDefault(shaft,new java.util.LinkedHashSet<>()).stream()
                .map(c->c.at(home.getWorld())).toList();
    }
    boolean recoverReturnAfterRestart(Location home,Location here){
        if(!readable||home==null||shaft==null||!shaft.matches(home)||!here.getWorld().equals(home.getWorld()))return false;
        if(!returning&&inMine(home,here)){
            returning=true;returnReason="rejoining verified exit after restart";entryCommitUntil=0;dirty=true;save();
        }
        return returning;
    }
    private boolean retreat(Mannequin body,WanderController nav,Location home){
        endSupply(returnReason);
        committedSurveyPortal=null;committedSurveyUntil=0;
        entryCommitUntil=0;transitState="committed mine return";
        reconcileCaveExit(home,body.getLocation(),nav);
        int branch=branchIndex(body.getLocation());
        if(branch>0){caveReturning=true;return returnCave(body,nav,caveComplete);}
        if(branch==0&&cavePortal!=null){finishCave(caveComplete);}
        int n=stairIndex(body.getLocation(),home);
        if(cavePortal!=null&&branch<0&&n==0){caveReturning=true;return returnCave(body,nav,false);}
        if(n>0){
            Location p=shaft.cell(body.getWorld(),n-1);
            state="leaving mine";
            if(nav.mineReturnStep(body,p)){
                if(stairIndex(body.getLocation(),home)<n){returnStairSteps++;nextRetry=0;}
                nav.setWorkState(state);return true;
            }
            returnBlocker="shaft step "+n+" -> "+(n-1)+" at "+CaveCell.of(p).encode();
            if(nav.repairVerifiedMineReturn(body,p,home)){
                state="repairing verified shaft exit";nav.setWorkState(state);return true;
            }
            state="holding safe shaft position; exit edge obstructed";lastBlocker=state+" "+returnBlocker;
            nav.setWorkState(state);return true;
        }
        Location surface=body.getLocation();
        if(surface.distanceSquared(home)>.12){
            if(System.currentTimeMillis()<nextSurfaceReturnAttempt){nav.setWorkState("holding safe position between mine exit probes");return true;}
            if(nav.followSavedMineExit(body,home,savedSurfaceApproach(home))){
                if(!CaveCell.of(surface).equals(CaveCell.of(body.getLocation()))){returnApproachSteps++;surfaceReturnFailures=0;}
                state="returning along verified mine approach";nav.setWorkState(state);return true;
            }
            if(nav.repairVerifiedMineReturn(body,home,home)||nav.recoverMineEntrance(body,entrance(home),home)){
                state="restoring safe mine surface exit";nav.setWorkState(state);return true;
            }
            returnRouteFailures++;surfaceReturnFailures++;nextSurfaceReturnAttempt=System.currentTimeMillis()+SupplyPolicy.caveRetryDelay(surfaceReturnFailures);transitState="return deferred: no reversible route";
            returnBlocker="surface route from "+CaveCell.of(surface).encode();
            nav.setWorkState(transitState);return true;
        }
        if(replaceAfterExit&&shaft!=null){
            if(deferAfterExit){blockedShafts.put(shaft,System.currentTimeMillis()+BLOCKED_SHAFT_RETRY);shaftSwitches++;}
            if(!retired.contains(shaft))retired.add(shaft);
            if(retired.size()>24){Shaft removed=retired.removeFirst();blockedShafts.remove(removed);sealed.remove(removed);inspectedThrough.remove(removed);}
            shaft=null;frontier=0;maxVerifiedFrontier=0;siteCursor=0;bestSite=null;bestScore=Double.POSITIVE_INFINITY;
            nextRetiredScan=0;replaceAfterExit=false;dirty=true;save();
        }
        returning=false;surveyRest.arrived(System.currentTimeMillis());surfaceReturnFailures=0;completedMineReturns++;returnBlocker="none";dirty=true;save();
        expeditionPacked=false;accessRepairExpedition=false;packUntil=0;tripCuts=0;waterPlugsThisTrip=0;starterTrip=false;starterUntil=0;nextRetry=System.currentTimeMillis()+12000;transitState="return completed";nextSurfaceReturnAttempt=0;nav.clearEntranceRecovery();
        state=deferAfterExit?"blocked mine preserved; seeking alternate entrance":"home; restock and resume";
        deferAfterExit=false;return false;
    }
    private boolean blocked(Mannequin body,WanderController nav,Location home,String reason,boolean permanent){
        lastBlocker=reason;returnReason=reason;state=reason;interrupt();
        if(restoringKnownAccess()){
            floorRetryUntil=System.currentTimeMillis()+5*60_000L;
            accessRecoveryState="deferred: "+reason;
            floorDeferrals++;
        }else if(permanent){faceFailures++;
            if(reason.startsWith("unsafe face: unstable floor")&&frontier>=6){
                // A deep mine opening into a void is a new engineering/exploration
                // problem, not a reason to repeat an identical long round trip.
                floorRetryUntil=System.currentTimeMillis()+5*60_000L;floorDeferrals++;
            }else if(faceFailures>=3){deferAfterExit=true;replaceAfterExit=true;}
        }
        returning=true;return retreat(body,nav,home);
    }
    // Replace a visible gravity roof only while it still has solid support.
    // Atomic material exchange avoids briefly removing the roof or its support.
    private boolean reinforceRoof(Mannequin body,WanderController nav,Backpack bag,Block roof){
        Material old=roof.getType();
        if(old!=Material.SAND&&old!=Material.RED_SAND&&old!=Material.GRAVEL)return false;
        if(!nav.mineEditAllowed(roof)||!solid(roof.getRelative(0,-1,0))||!visible(body.getEyeLocation(),roof))return false;
        if(!dry(roof.getRelative(0,1,0))||!dry(roof.getRelative(0,-1,0)))return false;
        for(int[] d:SIDES){Block q=roof.getRelative(d[0],0,d[1]);if(!q.getWorld().isChunkLoaded(q.getX()>>4,q.getZ()>>4)||!dry(q))return false;}
        BoundingBox box=new BoundingBox(roof.getX(),roof.getY(),roof.getZ(),roof.getX()+1,roof.getY()+1,roof.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return false;
        if(!nav.mineBudgetAvailable()||!bag.craft(Map.of(Material.COBBLESTONE,1),new ItemStack(old,1)))return false;
        roof.setType(Material.COBBLESTONE,false);body.swingMainHand();reinforcedRoofs++;faceFailures=0;nextSurvey=0;
        nav.countMineEdit();nav.gardenEdited(roof);nav.penTerrainChanged();state="reinforced supported mine roof";nav.setWorkState(state);return true;
    }

    // Only close a recorded, short, isolated descending dead end. Every
    // below-surface open cell must be in the fill plan; lateral connections,
    // water, construction, deeper shafts or unloaded areas reject the plan.
    private boolean activeRouteProtected(Location p){
        if(routeOf(shaft,p,Math.max(3,Math.max(frontier,maxVerifiedFrontier)+2)))return true;
        if(shaft!=null&&shaft.world().equals(p.getWorld().getUID())&&loaded(p.getWorld(),p.getBlockX(),p.getBlockY(),p.getBlockZ())){
            int dx=p.getBlockX()-shaft.x(),dz=p.getBlockZ()-shaft.z(),dy=p.getBlockY()-shaft.y();
            int along=dx*shaft.dx()+dz*shaft.dz(),side=-dx*shaft.dz()+dz*shaft.dx();
            Material m=p.getBlock().getType();
            if((along==0&&Math.abs(side)==1&&dy>=0&&dy<=4||along==-1&&side==0&&dy>=-2&&dy<=0)
                    &&(m==Material.COBBLESTONE||m==Material.COBBLED_DEEPSLATE||m==Material.TORCH))return true;
        }
        for(var e:mappedPassages.entrySet())if(e.getKey().shaft().equals(shaft)&&e.getKey().shaft().world().equals(p.getWorld().getUID()))
            for(CaveCell c:e.getValue())if(c.x()==p.getBlockX()&&c.z()==p.getBlockZ()&&p.getBlockY()>=c.y()-1&&p.getBlockY()<=c.y()+2)return true;
        if(cavePortal!=null&&cavePortal.shaft().world().equals(p.getWorld().getUID()))
            for(CaveCell c:cavePath)if(c.x()==p.getBlockX()&&c.z()==p.getBlockZ()&&p.getBlockY()>=c.y()-1&&p.getBlockY()<=c.y()+2)return true;
        return false;
    }
    private record EntranceCap(Shaft old,List<Block> blocks,Location stand,double score){}
    private EntranceCap closurePlan(Shaft old,Location home,Location here,WanderController nav,java.util.Set<Location> stands){
        World w=home.getWorld();
        if(shaft==null||!shaft.matches(home)||!old.matches(home)||old.slope()!=1||sealed.contains(old)||old.equals(shaft))return null;
        if(old.cell(w,0).distanceSquared(home)>24*24)return null;
        EntranceCap best=null;
        // Close a reachable cross-section near the mouth, below the intended
        // grounds level, without exploring or filling the entire deep network.
        for(int n=1;n<=Math.min(5,old.limit(w));n++){
            Location q=old.cell(w,n);
            if(q.getBlockY()+2>=home.getBlockY()||!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())||!solid(q.getBlock().getRelative(0,-1,0)))continue;
            List<Block> blocks=new ArrayList<>();boolean valid=true;
            for(int h=0;h<3;h++){
                Block b=q.clone().add(0,h,0).getBlock();
                if(!nav.mineEditAllowed(b)||activeRouteProtected(b.getLocation())||!w.getWorldBorder().isInside(b.getLocation().add(.5,.5,.5))){valid=false;break;}
                if(open(b))blocks.add(b);else if(!solid(b)){valid=false;break;}
                for(int[] d:SIDES){Block side=b.getRelative(d[0],0,d[1]);if(!loaded(w,side.getX(),side.getY(),side.getZ())||!dry(side)){valid=false;break;}}
                if(!valid)break;
            }
            if(!valid||blocks.isEmpty())continue;
            // Do not plug a tunnel while an online player is below the local
            // estate or close to the entrance. The dirt cap is removable.
            boolean guest=false;
            for(var player:w.getPlayers()){
                Location p=player.getLocation();
                if(p.distanceSquared(q)<8*8||p.getY()<home.getY()-2&&p.distanceSquared(home)<128*128){guest=true;break;}
            }
            if(guest){closureState="waiting for nearby player to leave mine area";continue;}
            for(Location stand:stands){
                if(routeOf(old,stand,old.limit(w))||stand.getBlockY()<q.getBlockY()+1||!nav.repairStandSafe(stand,blocks.getFirst()))continue;
                if(blocks.stream().anyMatch(b->b.getLocation().add(.5,.5,.5).distanceSquared(stand.clone().add(0,1.62,0))>9))continue;
                Block top=blocks.getLast();
                if(!nav.entranceCapVisible(stand.clone().add(0,1.62,0),top))continue;
                double score=here.distanceSquared(stand)+n;
                if(best==null||score<best.score())best=new EntranceCap(old,blocks,stand,score);
            }
        }
        return best;
    }
    private String reopeningState="waiting for entrance inspection";
    private int reopenedEntrances,reopeningCuts;
    private long nextReopenProbe,reopenCommitUntil;
    private Shaft reopenCommit;
    private final Map<Shaft,Long> reopenRetry=new java.util.HashMap<>();
    private boolean restoredMouth(Shaft s,World w,WanderController nav,int through){
        if(!readyStep(s,0,w,nav))return false;
        for(int n=1;n<=through;n++)if(!readyStep(s,n,w,nav)||!nav.mineEdge(s.cell(w,n-1),s.cell(w,n)))return false;
        return true;
    }
    private int mappedValue(Shaft s){
        return mappedPassages.entrySet().stream().filter(e->e.getKey().shaft().equals(s)).mapToInt(e->e.getValue().size()).sum();
    }
    // Recover only the remembered walking envelope, never a new shaft
    // through unknown rock. Old caps were recorded but their individual
    // block coordinates were not; require actual open steps behind a cap.
    private Block recordedMouthBlock(Shaft s,World w,WanderController nav,boolean retiredCap){
        int height=s.slope()==0?2:3;
        for(int n=0;n<=Math.min(5,s.limit(w)-3);n++){
            Location q=s.cell(w,n);
            if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())||!solid(q.getBlock().getRelative(0,-1,0)))return null;
            boolean blocked=false;
            for(int h=0;h<height;h++)if(!open(q.clone().add(0,h,0).getBlock()))blocked=true;
            if(!blocked){
                if(!readyStep(s,n,w,nav)||n>0&&!nav.mineEdge(s.cell(w,n-1),q))return null;
                continue;
            }
            if(retiredCap&&n==0)return null; // original caps were placed at steps 1..5
            for(int j=n+1;j<=n+3;j++)
                if(!readyStep(s,j,w,nav)||j>n+1&&!nav.mineEdge(s.cell(w,j-1),s.cell(w,j)))return null;
            for(int h=0;h<height;h++){
                Block b=q.clone().add(0,h,0).getBlock();
                if(open(b))continue;
                if(!SupplyPolicy.reopeningMaterial(b.getType().name(),retiredCap)
                        ||retiredCap&&activeRouteProtected(b.getLocation()))return null;
            }
            for(int h=height-1;h>=0;h--){
                Block b=q.clone().add(0,h,0).getBlock();
                if(!open(b))return b;
            }
        }
        return null;
    }
    private boolean reopenMouth(Mannequin body,WanderController nav,Backpack bag,Location home,Shaft s,boolean retiredCap){
        World w=home.getWorld();Location here=body.getLocation(),entry=s.cell(w,0);
        if(!s.matches(home)||entry.distanceSquared(home)>24*24||!loaded(w,s.x(),s.y(),s.z()))return false;
        String id=s.x()+","+s.y()+","+s.z();
        if(restoredMouth(s,w,nav,retiredCap?8:3)){
            if(nav.mineCommuteDistance(home,entry)!=Integer.MAX_VALUE&&nav.mineCommuteDistance(here,entry)!=Integer.MAX_VALUE){
                if(retiredCap){
                    sealed.remove(s);blockedShafts.remove(s);dirty=true;save();reopenedEntrances++;
                    reopeningState="verified reopened remembered shaft "+id;nav.setWorkState(reopeningState);return true;
                }
                reopeningState="active shaft mouth and home route verified "+id;return false;
            }
            if(nav.repairSupplyCommute(body,home,entry)){reopeningState="restoring reversible approach "+id;return true;}
            reopeningState="open mouth; no verified surface approach "+id;return false;
        }
        Block block=recordedMouthBlock(s,w,nav,retiredCap);
        if(block==null){reopeningState="cannot verify removable cap and intact steps behind it "+id;return false;}
        if(!nav.entranceEditAllowed(block)||!safeCut(block,nav,bag)){
            reopeningState="protected or unsafe cap "+id+" at "+block.getX()+","+block.getY()+","+block.getZ();return false;
        }
        Location stand=portalStand(body,nav,block,true);
        if(stand==null){
            if(nav.repairSupplyCommute(body,home,entry)){reopeningState="approaching remembered cap "+id;return true;}
            reopeningState="no safe visible cap work position "+id;return false;
        }
        if(here.distanceSquared(stand)>.12){
            if(nav.approachProject(body,stand)){reopeningState="walking to reopen shaft "+id;nav.setWorkState(reopeningState);return true;}
            return false;
        }
        if(!nav.mineBudgetAvailable()||caveOccupied(body,block)||!visible(body.getEyeLocation(),block))return false;
        Material t=tool(bag,block.getType());
        if(t==null||!bag.useToolAll(t,new ArrayList<>(block.getDrops(bag.tool(t)))))return false;
        block.setType(Material.AIR,true);body.swingMainHand();nav.countMineEdit();nav.groundsEdited(block);nav.penTerrainChanged();
        nextGeometryCheck=0;nextSurvey=0;reopeningCuts++;
        reopeningState="removed real obstruction from remembered entrance "+id;nav.setWorkState(reopeningState);return true;
    }
    boolean recoverRememberedEntrance(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs){
        long now=System.currentTimeMillis();Location here=body.getLocation();
        if(!readable||home==null||!home.getWorld().equals(here.getWorld())||here.distanceSquared(home)>24*24
                ||returning||cavePortal!=null||supply.active()||inMine(home,here)||dangerDeferred()
                ||needs.health()<16||needs.food()<16||bag.foodReserve()<30||bag.usedSlots()>=25
                ||home.getWorld().isThundering()||home.getWorld().getTime()>=10500&&home.getWorld().getTime()<23000){
            reopenCommit=null;return false;
        }
        if(reopenCommit!=null&&now>=reopenCommitUntil){
            reopenRetry.put(reopenCommit,now+30000);reopenCommit=null;
            reopeningState="bounded reopening work window ended; retry later";
        }
        // A successful approach/cut retains ownership between probe cooldowns.
        if(now<nextReopenProbe)return reopenCommit!=null;
        nextReopenProbe=now+1200;
        if(reopenCommit!=null){
            Shaft target=reopenCommit;
            boolean retiredCap=sealed.contains(target);
            if((retiredCap||target.equals(shaft))&&reopenMouth(body,nav,bag,home,target,retiredCap)){
                if(retiredCap&&!sealed.contains(target))reopenCommit=null;
                return true;
            }
            reopenRetry.put(target,now+15000);reopenCommit=null;
        }
        if(shaft!=null&&shaft.matches(home)&&Math.max(maxVerifiedFrontier,Math.max(frontier,inspectedThrough.getOrDefault(shaft,0)))>=3){
            if(reopenRetry.getOrDefault(shaft,0L)<=now){
                if(reopenMouth(body,nav,bag,home,shaft,false)){
                    reopenCommit=shaft;reopenCommitUntil=now+90000;return true;
                }
                reopenRetry.put(shaft,now+15000);
            }
        }
        // Keep the selected deep mine and its journal. Reopen separately
        // remembered dirt caps, preferring the shafts with mapped galleries.
        List<Shaft> candidates=sealed.stream().filter(s->s.matches(home)&&reopenRetry.getOrDefault(s,0L)<=now)
                .sorted(java.util.Comparator.comparingInt((Shaft s)->mappedValue(s)).reversed()
                        .thenComparingDouble(s->here.distanceSquared(s.cell(home.getWorld(),0)))).toList();
        for(Shaft old:candidates){
            if(reopenMouth(body,nav,bag,home,old,true)){
                if(sealed.contains(old)){reopenCommit=old;reopenCommitUntil=now+90000;}
                return true;
            }
            reopenRetry.put(old,now+30000);
        }
        return false;
    }
    boolean reclaimEntrance(Mannequin body,WanderController nav,Backpack bag,Location home){
        // A retired shaft may be an alternative entrance or emergency exit.
        // Preserve access until connectivity can be proved.
        closureTarget=null;
        closureState="preserving all remembered mine entrances";
        return false;
    }

    private boolean light(Mannequin body,WanderController nav,Backpack bag,Location p){
        if(bag.count(Material.TORCH)==0){
            Material fuel=bag.count(Material.COAL)>0?Material.COAL:Material.CHARCOAL;
            if(!bag.craft(Map.of(fuel,1,Material.STICK,1),new ItemStack(Material.TORCH,4)))return false;
            state="crafted mine torches";nav.setWorkState(state);return true;
        }
        if(!p.getBlock().getType().isAir()||!solid(p.clone().add(0,-1,0).getBlock())||!bag.consumePlain(Material.TORCH,1))return false;
        p.getBlock().setType(Material.TORCH,true);lit++;nextLightCheck=0;nextEdit=System.currentTimeMillis()+700;body.swingMainHand();state="lit mine passage where light was insufficient";nav.setWorkState(state);return true;
    }
    // Actual block light, not fixed spacing. Existing torches are never removed.
    private int lightNeeded(World w,long now){
        if(now<nextLightCheck&&cachedLightFrontier==frontier)return cachedLightAt;
        nextLightCheck=now+800;cachedLightFrontier=frontier;cachedLightAt=-1;adequateLightCells=0;minObservedLight=15;
        for(int n=0;n<=frontier;n++){
            Location p=shaft.cell(w,n);
            if(!loaded(w,p.getBlockX(),p.getBlockY(),p.getBlockZ()))break;
            Block b=p.getBlock();int level=b.getLightFromBlocks();
            minObservedLight=Math.min(minObservedLight,level);
            if(level>=MIN_LIGHT||b.getType()==Material.TORCH){adequateLightCells++;continue;}
            if(cachedLightAt<0)cachedLightAt=n;
        }
        return cachedLightAt;
    }
    // Inspect from the verified staircase, including visible ores through
    // side openings. Never walk into an unmapped cave or cut a route floor.
    private Block reviewVisibleOre(Mannequin body,WanderController nav,Backpack bag,int n){
        Location p=shaft.cell(body.getWorld(),n),eye=body.getEyeLocation();World w=body.getWorld();
        Block best=null;double score=Double.POSITIVE_INFINITY;
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int h=0;h<=2;h++){
            if(dx==0&&dz==0)continue;
            Block b=p.clone().add(dx,h,dz).getBlock();
            if(!loaded(w,b.getX(),b.getY(),b.getZ())||!ore(b.getType())||pick(bag,b.getType())==null)continue;
            // Do not change any active or remembered stair's roof or support.
            if(protectRoute(b.getLocation())||!safeCut(b,nav,bag))continue;
            double distance=eye.distanceSquared(b.getLocation().add(.5,.5,.5));
            if(distance>9||distance-oreValue(b.getType())>=score||!visible(eye,b))continue;
            BoundingBox area=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+2,b.getZ()+1);
            if(body.getBoundingBox().overlaps(area))continue;
            boolean occupied=false;
            for(var entity:body.getNearbyEntities(4,4,4))if(entity instanceof LivingEntity&&entity.getBoundingBox().overlaps(area)){occupied=true;break;}
            if(!occupied){best=b;score=distance-oreValue(b.getType());}
        }
        return best;
    }
    private Block accessibleWallOre(Mannequin body,WanderController nav,Backpack bag,int n){
        if(n<3)return null;
        Location p=shaft.cell(body.getWorld(),n);
        if(body.getLocation().distanceSquared(p)>.12)return null;
        for(int h=1;h>=0;h--)for(int sign:new int[]{1,-1}){
            Block b=p.clone().add(-shaft.dz()*sign,h,shaft.dx()*sign).getBlock();
            if(!loaded(b.getWorld(),b.getX(),b.getY(),b.getZ()))continue;
            if(ore(b.getType())&&pick(bag,b.getType())!=null&&safeCut(b,nav,bag)&&visible(body.getEyeLocation(),b))return b;
        }
        return null;
    }
    // A one-cell side prospecting bay, two blocks of headroom,
    // excavated from the established shaft. No entering unverified branches.
    private Block prospectBay(Mannequin body,WanderController nav,Backpack bag,int n){
        if(bag.foodReserve()<25||tripCuts>=9)return null;
        World w=body.getWorld();Location p=shaft.cell(w,n);
        if(body.getLocation().distanceSquared(p)>.12||p.getBlock().getLightFromBlocks()<10)return null;
        int sign=(n/4)%2==0?1:-1;
        Block first=prospectSide(body,nav,bag,p,sign);
        return first!=null?first:prospectSide(body,nav,bag,p,-sign);
    }
    private Block prospectSide(Mannequin body,WanderController nav,Backpack bag,Location p,int sign){
        World w=p.getWorld();
        int dx=-shaft.dz()*sign,dz=shaft.dx()*sign;
        if(!loaded(w,p.getBlockX()+dx,p.getBlockY(),p.getBlockZ()+dz))return null;
        Block bottom=p.clone().add(dx,0,dz).getBlock();
        if(!solid(bottom.getRelative(0,-1,0))||!solid(bottom.getRelative(0,2,0)))return null;
        for(int h=0;h<2;h++){
            Block b=bottom.getRelative(0,h,0);
            if(!open(b)&&(!naturalProspect(b)||protectRoute(b.getLocation())||!safeCut(b,nav,bag)))return null;
            // Keep the outside and both lateral walls solid, so a bay is not
            // an accidental entrance into a cave, water or another corridor.
            for(int[] d:new int[][]{{dx,dz},{shaft.dx(),shaft.dz()},{-shaft.dx(),-shaft.dz()}}){
                int x=b.getX()+d[0],z=b.getZ()+d[1];
                if(!w.isChunkLoaded(x>>4,z>>4)||!solid(w.getBlockAt(x,b.getY(),z)))return null;
            }
        }
        for(int h=1;h>=0;h--){
            Block b=bottom.getRelative(0,h,0);
            if(!open(b))return visible(body.getEyeLocation(),b)?b:null;
        }
        return null;
    }
    boolean surfaceCoalCandidate(Block block,WanderController nav){
        Material type=block.getType();return (type==Material.COAL_ORE||type==Material.DEEPSLATE_COAL_ORE)
                &&nav.mineEditAllowed(block)&&!protectRoute(block.getLocation())&&!caveProtected(block.getLocation());
    }
    boolean surfaceCoalVisible(Location eye,Block block){return visible(eye,block);}
    boolean harvestSurfaceCoal(Mannequin body,WanderController nav,Backpack bag,Block block){
        if(!surfaceCoalCandidate(block,nav)||!replaceableOre(block,body,nav,bag)||!nav.mineBudgetAvailable())return false;
        Material tool=pick(bag,block.getType()),support=oreSupport(bag);if(tool==null||support==null)return false;
        var drops=new ArrayList<>(block.getDrops(bag.tool(tool)));if(drops.isEmpty()||!bag.useToolAll(tool,drops,support))return false;
        block.setType(support,false);nav.countMineEdit();nav.groundsEdited(block);body.swingMainHand();nav.setWorkState("collected local coal and restored solid wall");return true;
    }
    private boolean craftTorchBatch(Backpack bag){
        Material fuel=bag.count(Material.COAL)>0?Material.COAL:Material.CHARCOAL;
        return bag.count(Material.TORCH)<torchSupplyTarget()&&bag.count(fuel)>0&&bag.count(Material.STICK)>0
                &&bag.craft(Map.of(fuel,1,Material.STICK,1),new ItemStack(Material.TORCH,4));
    }
    boolean prepareTorches(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,Woodwork woodwork){
        if(bag.count(Material.TORCH)>=torchSupplyTarget())return false;
        if(craftTorchBatch(bag)){
            state="crafted torch supply";nav.setWorkState(state);return true;
        }
        return makeLight(body,nav,bag,island,woodwork);
    }
    private boolean makeLight(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,Woodwork woodwork){
        if(bag.count(Material.STICK)<2&&bag.count(Material.BAMBOO)>=2
                &&bag.craft(Map.of(Material.BAMBOO,2),new ItemStack(Material.STICK,1))){
            state="made stick from real bamboo";nav.setWorkState(state);return true;
        }
        if(bag.count(Material.STICK)==0&&IslandBuilder.plankCount(bag)>=2){
            for(Material m:Woodwork.BOARD_TYPES)if(bag.count(m)>=2&&bag.craft(Map.of(m,2),new ItemStack(Material.STICK,4))){
                state="made sticks for torches";nav.setWorkState(state);return true;}
        }
        if(nav.furnacePending()&&nav.collectFurnace(body,bag))return true;
        if(bag.count(Material.STICK)==0&&nav.storedSupply(Material.STICK)>0&&nav.fetchSupply(body,bag,Material.STICK,4))return true;
        int missingFuel=SupplyPolicy.fuelGoal(bag.count(Material.TORCH),torchSupplyTarget(),fuelCount(bag));
        if(missingFuel>0)for(Material fuel:new Material[]{Material.COAL,Material.CHARCOAL}){
            if(nav.storedSupply(fuel)>0&&nav.fetchSupply(body,bag,fuel,bag.count(fuel)+missingFuel)){
                state="fetching stored torch fuel";return true;
            }
        }
        Material log=Woodwork.carried(bag,Woodwork.LOG_TYPES);
        Material plank=Woodwork.carried(bag,Woodwork.BOARD_TYPES);
        if(log!=null&&bag.count(Material.STICK)==0&&IslandBuilder.plankCount(bag)<2
                &&(bag.count(log)>1||fuelCount(bag)>0)){
            Material boards=Material.matchMaterial(log.name().replace("_LOG","_PLANKS"));
            if(boards!=null&&bag.craft(Map.of(log,1),new ItemStack(boards,4))){state="making boards for torch sticks";return true;}
        }
        if(bag.count(Material.STICK)==0&&plank==null&&fuelCount(bag)>0&&nav.fetchBoards(body,bag,2)){
            state="fetching boards for torch sticks";return true;
        }
        if(nav.furnacePending())return false; // Native furnace processes while other jobs run.
        if(missingFuel>0&&nav.furnaceAvailable(bag)&&log!=null&&bag.count(Material.BAMBOO)>=4){
            state="making charcoal with four bamboo fuel";return nav.smelt(body,bag,log,Material.BAMBOO,Material.CHARCOAL);
        }
        if(missingFuel>0&&nav.furnaceAvailable(bag)&&log!=null&&plank!=null){
            state="making charcoal for mine";return nav.smelt(body,bag,log,plank,Material.CHARCOAL);
        }
        if(missingFuel>0&&nav.furnaceAvailable(bag)&&log!=null&&plank==null&&bag.count(Material.STICK)>=3){
            state="making charcoal with two sticks; retaining a torch stick";return nav.smelt(body,bag,log,Material.STICK,Material.CHARCOAL);
        }
        if(missingFuel>0&&nav.furnaceAvailable(bag)&&log!=null&&plank==null){
            for(Material boards:Woodwork.BOARD_TYPES)if(nav.storedSupply(boards)>0&&nav.fetchSupply(body,bag,boards,2)){
                state="fetching charcoal furnace fuel without consuming the last log";return true;
            }
            Material boards=Material.matchMaterial(log.name().replace("_LOG","_PLANKS"));
            if(Woodwork.LOG_TYPES.stream().mapToInt(bag::count).sum()>=2&&boards!=null&&bag.craft(Map.of(log,1),new ItemStack(boards,4))){state="made charcoal fuel";return true;}
            return woodwork.supplyTimber(body,nav,bag);
        }
        if(nav.furnaceAvailable(bag)&&island!=null){
            if(log==null)for(Material m:Woodwork.LOG_TYPES)if(nav.storedSupply(m)>0&&nav.fetchSupply(body,bag,m,4)){state="fetching stored charcoal timber";return true;}
            // Gather timber for charcoal rather than repeatedly probing the empty furnace.
            if(log==null&&woodwork.supplyTimber(body,nav,bag)){state="gathering independent charcoal timber";return true;}
            if(island.gather(body.getLocation(),nav,bag,woodwork))return true;
        }
        return fail("need torches; build furnace or gather coal");
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs,IslandBuilder island,Woodwork woodwork){
        if(home==null||!home.getWorld().equals(body.getWorld())||!readable)return false;
        if(supply.active())return resourceRunTick(body,nav,bag,home,needs);
        if(inMine(home,body.getLocation())&&needs.food()<=15&&bag.count(Material.BREAD)>0&&bag.consumePlain(Material.BREAD,1)){needs.eat(5);caveMeals++;}
        if(shaft!=null&&!shaft.matches(home)){finishCave(false);shaft=null;returning=false;replaceAfterExit=false;deferAfterExit=false;frontier=0;nextSurvey=0;nextLightCheck=0;dirty=true;}
        int priority=priority(home,body.getLocation(),bag,needs);
        if(priority>=240){returning=true;return retreat(body,nav,home);}
        if(priority==0){entryCommitUntil=0;return false;}
        long now=System.currentTimeMillis();World w=home.getWorld();
        if(bag.foodReserve()<20&&starterAllowed(bag)&&!starterTrip){starterTrip=true;starterUntil=now+60000;starterTrips++;tripCuts=0;}
        if(shaft==null&&!restoreRetired(home,nav)&&!choose(home,body,nav,bag))return false;
        Location entry=shaft.cell(w,0);
        if(!nav.canStand(entry)){
            if(!w.isChunkLoaded(entry.getBlockX()>>4,entry.getBlockZ()>>4)&&nav.approach(body,entry)){state="returning to mine area";return true;}
            return fail("mine entrance blocked or unloaded");
        }
        if(now>=nextSurvey){
            int last=0;
            while(last<shaft.limit(w)&&readyStep(shaft,last+1,w,nav))last++;
            Location stop=last<shaft.limit(w)?shaft.cell(w,last+1):null;
            geometryKnown=stop==null||loaded(w,stop.getBlockX(),stop.getBlockY(),stop.getBlockZ());
            frontier=last;if(last>maxVerifiedFrontier){maxVerifiedFrontier=last;dirty=true;}nextSurvey=now+800;
        }
        if(accessRepairExpedition&&(now>=accessRepairDeadline||!restoringKnownAccess()||tripCuts>=12||bag.count(Material.TORCH)<8)){
            accessRecoveryState=hasMappedTargetAccess()?"known access reverified; maintenance return":"maintenance budget reached; return safely";
            returnReason=accessRecoveryState;returning=true;return retreat(body,nav,home);
        }
        if(deep()&&!inMine(home,body.getLocation())&&!expeditionPacked&&!returning){packState="surveyed deep shaft; return for equipment";entryCommitUntil=0;return false;}
        if(cavePortal!=null&&branchIndex(body.getLocation())>=0){return caveTick(body,nav,bag,home);}
        if(cavePortal!=null&&branchIndex(body.getLocation())<0){
            // Rejoin a saved branch after a displacement, without treating it as surface travel.
            Location here=body.getLocation();Location anchor=shaft.cell(w,cavePortal.step());
            if(here.distanceSquared(anchor)<=(DEEP_ROUTE_LIMIT+4)*(DEEP_ROUTE_LIMIT+4)&&here.getBlockY()<=anchor.getBlockY()+DEEP_ROUTE_LIMIT&&stairIndex(here,home)==0){
                caveReturning=true;
                for(int i=cavePath.size()-1;i>=0;i--){Location q=cavePath.get(i).at(w);if(nav.timberDistance(here,q)!=Integer.MAX_VALUE&&nav.approachMineAccess(body,q)){caveState="rejoining saved cave route";return true;}}
                return fail("saved cave route not reachable");
            }
            if(stairIndex(here,home)>0||here.getBlockY()>=shaft.y())finishCave(false);
            else return fail("outside saved cave route");
        }
        if(frontier<24&&nextExtension()==null&&preferUninspectedOld(home,body,nav))return true;
        int currentStep=stairIndex(body.getLocation(),home);
        Location here=body.getLocation();
        // A successful gallery can fill several new inventory stacks. Once
        // safely back on the staircase, do not spend earned follow-ups on
        // ordinary rejected survey jobs while the required kit is missing.
        if(SupplyPolicy.galleryNeedsReload(galleryFollowups,currentStep>0,cavePortal!=null,packed(bag,needs),needs.health(),needs.food())){
            galleryReloadReturns++;returning=true;returnReason="productive gallery; return to unload and repack";
            productiveGalleryState="follow-up saved; returning to reload";entryCommitUntil=0;
            return retreat(body,nav,home);
        }
        // A kit packed indoors overnight can still use the warehouse in daylight.
        if(currentStep==0&&expeditionPacked&&deep()&&topUpSupport(body,nav,bag,home,now))return true;
        if(currentStep==0&&!departureReady(w,nav,bag,needs,now))return false;
        // Surface navigation always ends at the exact entrance, never the deep face.
        if(currentStep==0&&here.distanceSquared(entry)>.0001){
            if(entryCommitUntil!=0&&now>=entryCommitUntil){entryTimeouts++;transitState="entry timeout";return fail("mine entrance approach timed out");}
            if(entryCommitUntil==0){entryCommitUntil=now+45000;entryTrips++;}
            boolean moved=nav.approachMineAccess(body,entry);
            if(!moved&&here.distanceSquared(entry)>18*18)moved=nav.approach(body,entry);
            if(moved){transitState="committed exact entrance approach";state="aligning with verified mine entrance";nav.setWorkState(state);return true;}
            entryFailures++;transitState="entry route failed";return fail("exact mine entrance route unavailable");
        }
        if(entryCommitUntil!=0){entryArrivals++;entryCommitUntil=0;transitState="exact entrance reached";}
        if((w.getTime()<12000||w.getTime()>=23000)&&coverShaftFromInside(body,nav,bag,currentStep))return true;
        int lightAt=lightNeeded(w,now);
        if(lightAt>=0&&!lighting(bag)){
            if(frontier>=2){
                if(currentStep>0){returning=true;return retreat(body,nav,home);}
                return prepareTorches(body,nav,bag,island,woodwork);
            }
            lightAt=-1; // shallow initial opening remains possible
        }
        Block side=null;boolean prospect=false,review=false;
        int checked=inspectedThrough.getOrDefault(shaft,0);
        int reviewAt=shaft.slope()==0&&checked<frontier?checked+1:-1;
        Portal portal=null;
        boolean restoreAccess=!starterTrip&&restoringKnownAccess();
        if(restoreAccess){
            committedSurveyPortal=null;committedSurveyUntil=0;productiveGalleryPortal=null;
            accessRecoveryState="restoring known staircase access to step "+rememberedAccessStep();
        }else{
            if(rememberedAccessStep()<0&&accessRecoveryState.startsWith("restoring"))accessRecoveryState="known access reverified";
            if(lightAt<0&&!starterTrip){
                if(surveyCommitted())portal=committedSurveyPortal;
                else{
                    portal=selectSurveyPortal(w,nav,bag,needs,now);
                    if(portal!=null)commitSurvey(portal,now);
                }
            }
        }
        // Harvest visible safe ores on the current stair rather than creating
        // extra prospecting bays or redirecting a deep expedition upstairs.
        if(portal!=null&&currentStep>0&&body.getLocation().distanceSquared(shaft.cell(w,currentStep))<=.12){
            Block visibleOre=caveOre(body,nav,bag);
            if(visibleOre!=null&&caveCut(body,nav,bag,visibleOre,false))return true;
            if(visibleOre==null&&checked+1==currentStep){inspectedThrough.put(shaft,currentStep);inspectedSteps++;dirty=true;if(currentStep%8==0)save();}
        }
        if(portal!=null){
            if(currentStep==portal.step())return startCave(body,nav,bag,portal);
            Location next=shaft.cell(w,currentStep+Integer.signum(portal.step()-currentStep));
            if(nav.mineStep(body,next)){deepObjective="returning to deep passage at Y="+(shaft.y()-portal.step());state="walking to deep exploration at step "+portal.step();nav.setWorkState(state);return true;}
            return blocked(body,nav,home,"side survey staircase obstructed",false);
        }
        if(lightAt<0&&reviewAt>0){
            inspectionState="checking existing shaft step "+reviewAt+"/"+frontier;
            if(currentStep==reviewAt&&body.getLocation().distanceSquared(shaft.cell(w,currentStep))>.0001){
                if(nav.treeStep(body,shaft.cell(w,currentStep))){nav.setWorkState("centering for mine inspection");return true;}
                return fail("inspection cell alignment unavailable");
            }
            if(currentStep==reviewAt){
                side=reviewVisibleOre(body,nav,bag,currentStep);review=side!=null;
                if(side==null){
                    inspectedThrough.put(shaft,reviewAt);inspectedSteps++;dirty=true;
                    if(reviewAt==frontier||reviewAt%8==0)save();
                    inspectionState=reviewAt==frontier?"verified stair review complete":"checked existing stair step "+reviewAt;
                    nav.setWorkState(inspectionState);return true;
                }
            }
        }else if(!accessRepairExpedition&&lightAt<0&&currentStep>0&&needs.food()>15){
            Block exposed=caveOre(body,nav,bag);
            if(exposed!=null&&caveCut(body,nav,bag,exposed,false))return true;
            side=reviewVisibleOre(body,nav,bag,currentStep);review=side!=null;
            if(side==null&&checked+1==currentStep){inspectedThrough.put(shaft,currentStep);inspectedSteps++;dirty=true;if(currentStep%8==0)save();}
            // Do not excavate speculative side bays while descending.
        }
        if(lightAt<0&&reviewAt<0&&side==null&&frontier>=shaft.limit(w)){returning=true;return retreat(body,nav,home);}
        int workAt=lightAt>=0?lightAt:reviewAt>0?reviewAt:side!=null?currentStep:frontier;
        if((currentStep>0||body.getLocation().distanceSquared(entry)<=.12)&&currentStep!=workAt){
            Location next=shaft.cell(w,currentStep+Integer.signum(workAt-currentStep));
            if(nav.canStand(next)&&nav.mineStep(body,next)){state=reviewAt>0&&lightAt<0?"walking to inspect existing staircase":"walking along verified mine staircase";nav.setWorkState(state);return true;}
            return blocked(body,nav,home,"shaft step obstructed",false);
        }
        Location stand=shaft.cell(w,workAt);
        if(body.getLocation().distanceSquared(stand)>.12){
            if(body.getLocation().getBlock().equals(stand.getBlock())&&nav.treeStep(body,stand)){state="centering on mine work cell";nav.setWorkState(state);return true;}
            return fail("verified mine work cell not reached");
        }
        if(lightAt>=0){
            if(now<nextEdit){nav.setWorkState("waiting for light update");return true;}
            if(stand.getBlock().getLightFromBlocks()>=MIN_LIGHT){nextLightCheck=0;return true;}
            if(light(body,nav,bag,stand))return true;
            return blocked(body,nav,home,"torch position unavailable",false);
        }
        Block block=side;
        boolean preparingFace=false;
        if(block==null&&shaft.slope()==1&&!descentPending()){
            floorRetryUntil=now+5*60_000L;returnReason=waitingDeepPassage()?"known deep area deferred; preserve expedition route":"all available deep survey objectives completed or deferred";state="deep staircase complete; side survey deferred";returning=true;return retreat(body,nav,home);
        }
        if(block==null){
        Location face=shaft.cell(w,frontier+1);
        if(restoreAccess)accessRecoveryAttempts++;
        if(!w.isChunkLoaded(face.getBlockX()>>4,face.getBlockZ()>>4))return blocked(body,nav,home,"next mine chunk unloaded",false);
        String obstruction=stepBlocker(shaft,frontier+1,w,nav,bag,false);
        if(obstruction!=null){
            // Prepare the actual intended face before evaluating it again.
            if(obstruction.startsWith("fluid")||obstruction.startsWith("unstable floor")){
                int height=shaft.slope()==0?2:3;
                for(int h=height-1;h>=-1;h--){
                    Block target=face.getBlock().getRelative(0,h,0);
                    if(plugAdjacentWater(body,nav,bag,target))return true;
                }
            }
            if(obstruction.startsWith("unstable floor")){
                Block floor=face.getBlock().getRelative(0,-1,0);
                if(repairFloor(body,nav,bag,face)||placeFaceSupport(body,nav,bag,floor))return true;
                if(floor.getType().isAir()&&!faceSupportPossible(floor,nav,bag)
                        &&placeFaceSupport(body,nav,bag,floor.getRelative(0,-1,0)))return true;
                block=facePreparation(body,nav,bag,face);preparingFace=block!=null;
                faceEngineering=preparingFace?"opening visible upper face for foundation":"no safe visible foundation; "+obstruction;
                if(!preparingFace&&frontier>=BOTTOM_START){
                    blockedFaceCell=face.getBlockX()+","+face.getBlockY()+","+face.getBlockZ();
                    Portal alternate=restoreAccess?null:alternativeBottomPortal();
                    if(alternate!=null){
                        floorRetryUntil=now+5*60_000L;floorDeferrals++;faceDiversions++;interrupt();
                        faceEngineering="straight descent deferred; lateral engineering at stair "+alternate.step();
                        nav.setWorkState(faceEngineering);
                        if(alternate.step()==currentStep)return startCave(body,nav,bag,alternate);
                        return true;
                    }
                }
            }
            if(!preparingFace){
                if(obstruction.startsWith("falling roof")&&reinforceRoof(body,nav,bag,face.clone().add(0,shaft.slope()==0?2:3,0).getBlock()))return true;
                return blocked(body,nav,home,"unsafe face: "+obstruction,true);
            }
        }
        if(!preparingFace)for(int h=(shaft.slope()==0?1:2);h>=0;h--){
            Block b=face.clone().add(0,h,0).getBlock();if(!open(b)){block=b;break;}
        }
        if(block==null){nextSurvey=0;return fail("step needs stable floor");}
        }
        Material type=block.getType(),tool=tool(bag,type);
        if(rock(type)&&tool==null)return blocked(body,nav,home,"stronger pickaxe needed for "+type,false);
        if(!safeCut(block,nav,bag)){
            if(plugAdjacentWater(body,nav,bag,block))return true;
            return blocked(body,nav,home,"unsafe block or falling material",true);
        }
        if(!visible(body.getEyeLocation(),block))return blocked(body,nav,home,"rock face outside reach",true);
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+2,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return fail("mining position occupied");
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return fail("entity near mining face");
        if(now<nextEdit){nav.setWorkState("mining cooldown");return true;}
        if(!block.getLocation().equals(workBlock)||workType!=type){workBlock=block.getLocation();workType=type;work=0;}
        Location look=body.getLocation().setDirection(block.getLocation().add(.5,.5,.5).toVector().subtract(body.getEyeLocation().toVector()));
        body.setRotation(look.getYaw(),look.getPitch());
        state=(side==null?"mining ":prospect?"opening prospecting bay ":"mining visible wall ore ")+type.name();nav.setWorkState(state);
        if(work%8==0)body.swingMainHand();
        if(++work<(tool==null?30:tool==Material.WOODEN_PICKAXE?35:18))return true;
        var drops=new ArrayList<>(tool==null?block.getDrops():block.getDrops(bag.tool(tool)));
        boolean ok=tool==null?(drops.isEmpty()||bag.addAll(drops)):bag.useToolAll(tool,drops);
        if(!ok){returning=true;return retreat(body,nav,home);}
        block.setType(Material.AIR,true);body.swingMainHand();mined++;tripCuts++;faceFailures=0;
        if(preparingFace)facePreparationCuts++;
        if(side!=null){
            if(ore(type)){wallOres++;if(review)reviewOreCuts++;if(type==Material.DIAMOND_ORE||type==Material.DEEPSLATE_DIAMOND_ORE)diamondOreCuts++;}
            if(prospect){
                prospectCuts++;int sign=(currentStep/8)%2==0?1:-1;
                Location p=shaft.cell(w,currentStep).add(-shaft.dz()*sign,0,shaft.dx()*sign);
                if(open(p.getBlock())&&open(p.clone().add(0,1,0).getBlock()))prospectBays++;
            }
        }
        nextLightCheck=0;
        lastBlocker="none";nav.penTerrainChanged();interrupt();nextEdit=now+700;nextSurvey=0;
        state=(side==null?"mined ":prospect?"excavated prospecting bay ":"mined wall ore ")+type.name();nav.setWorkState(state);return true;
    }
    // Side surveys are separate from the old staircase inspection cursor.
    // The active route is recorded BEFORE each new movement, and retraced
    // without depending on generic exploration or a new surface entrance.
    private void caveMessage(WanderController nav,String message){caveState=message;state=message;nav.setWorkState(message);}
    private int portalDx(Portal p){return p.sign()==0?p.shaft().dx():-p.shaft().dz()*p.sign();}
    private int portalDz(Portal p){return p.sign()==0?p.shaft().dz():p.shaft().dx()*p.sign();}
    private Location firstSide(Portal p,World w){return p.shaft().cell(w,p.step()).add(portalDx(p),0,portalDz(p));}
    // Eligibility uses a cheap geometry check. Planning and execution also
    // require the actual reversible edge and a safe, loaded landing.
    private Location sideOpening(Portal p,World w,WanderController nav){
        Location level=firstSide(p,w);
        if(!w.isChunkLoaded(level.getBlockX()>>4,level.getBlockZ()>>4))return null;
        return UndergroundSurveyPolicy.firstOpening(dy->{
            Location q=level.clone().add(0,dy,0);
            if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ()))return null;
            Block foot=q.getBlock(),head=foot.getRelative(0,1,0),floor=foot.getRelative(0,-1,0),roof=foot.getRelative(0,2,0);
            if(!floor.getType().isOccluding()||floor.getType().hasGravity()||!dry(floor)||!dry(roof)||roof.getType().hasGravity()
                    ||!foot.isPassable()||!head.isPassable()||!dry(foot)||!dry(head))return null;
            if(nav!=null&&(fatalNearby(q)||caveProtected(q)||!caveStand(q,nav)||!nav.mineEdge(p.shaft().cell(w,p.step()),q)))return null;
            return q;
        });
    }
    private boolean caveStand(Location q,WanderController nav){
        World w=q.getWorld();
        if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())||!nav.canStand(q))return false;
        Block floor=q.getBlock().getRelative(0,-1,0),roof=q.getBlock().getRelative(0,2,0);
        return dry(floor)&&!floor.getType().hasGravity()&&dry(roof)&&!roof.getType().hasGravity()
                &&dry(q.getBlock())&&dry(q.getBlock().getRelative(0,1,0));
    }
    private boolean caveOccupied(Mannequin body,Block b){
        BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+2,b.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return true;
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return true;
        return false;
    }
    private boolean caveProtected(Location q){
        // Unlike surface grading, reserve actual stair cells rather than hypothetical future descending cells.
        if(routeOf(shaft,q,frontier))return true;
        for(Shaft old:retired)if(!sealed.contains(old)&&routeOf(old,q,old.limit(q.getWorld())))return true;
        if(cavePortal!=null)for(CaveCell c:cavePath)if(c.x()==q.getBlockX()&&c.z()==q.getBlockZ()&&q.getBlockY()>=c.y()-1&&q.getBlockY()<=c.y()+2)return true;
        return false;
    }
    private boolean tunnelCandidate(Location q,WanderController nav,Backpack bag){
        World w=q.getWorld();if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())||!w.getWorldBorder().isInside(q))return false;
        Block floor=q.getBlock().getRelative(0,-1,0),roof=q.getBlock().getRelative(0,2,0);
        if(!solid(floor)||!solid(roof)||!dry(floor)||!dry(roof))return false;
        for(int h=0;h<2;h++){
            Block b=q.clone().add(0,h,0).getBlock();
            if(caveProtected(b.getLocation()))return false;
            if(!open(b)&&(!rock(b.getType())||!safeCut(b,nav,bag)))return false;
        }
        return true;
    }
    private void rememberPassage(Portal portal){
        List<CaveCell> previous=mappedPassages.getOrDefault(portal,List.of());
        if(!previous.isEmpty()&&!SupplyPolicy.keepSurveyRoute(previous.size(),routeDepth(previous),cavePath.size(),routeDepth(cavePath)))return;
        mappedPassages.put(portal,List.copyOf(cavePath));
        rememberDepth(routeDepth(cavePath));
        // Prefer evicting shallow routes rather than valuable deep access.
        while(mappedPassages.size()>512){
            Portal victim=mappedPassages.entrySet().stream().max(java.util.Comparator.comparingInt(e->routeDepth(e.getValue()))).orElseThrow().getKey();
            mappedPassages.remove(victim);
        }
    }
    private void finishCave(boolean completed){
        scoutOrigin=null;
        if(cavePortal!=null){
            if(spatialGoal!=null){
                World w=shaftWorld();
                if(w!=null&&caveReturning&&!returning){
                    deferSpatial(w,spatialGoal.kind(),spatialGoal.target());noteTargetMiss("approach ended before work");
                }
                spatialGoal=null;
            }
            if(productiveGallery){
                int gain=mined-surveyStartCuts;
                productiveGalleryCuts+=Math.max(0,gain);
                if(activeSpurFace!=null)gallerySpurCuts+=Math.max(0,gain);
                productiveGalleryState=gain>0?"bounded gallery worked; returned safely":"gallery deferred without a safe cut";
                // Fresh galleries are real work, not an empty ordinary shift.
                // Clear both consecutive-empty trackers so a successful cut
                // cannot be followed by an early mandatory settlement break.
                if(gain>0||mineTravel.novel()>surveyStartNovel||lit>surveyStartLights){
                    emptySurveyStreak=0;surveyRest.finished(true,false);
                }
                // Reward actual block work only, and never replenish the
                // two follow-up credits during the follow-ups themselves.
                galleryFollowups=SupplyPolicy.galleryFollowupCredits(galleryFollowups,productiveGalleryFollowup,gain>0);
                productiveGalleryFollowup=false;
                nextProductiveGallery=System.currentTimeMillis()+(galleryFollowups>0?0:120000);
            }
            completed=SupplyPolicy.surveyCompleted(completed||deepMode&&!deepUncertain&&(caveComplete||deepDone.contains(cavePortal)),deepMode&&(deepLimitSeen||surveyLimited.contains(cavePortal)),deepMode&&deepUncertain);
            if(deepMode){
                // Keep an unfinished frontier, but do not replace the longer
                // verified target route with a short completed backtrack.
                List<CaveCell> previous=mappedPassages.getOrDefault(cavePortal,List.of());
                if(cavePath.size()>1&&SupplyPolicy.keepSurveyRoute(previous.size(),previous.stream().mapToInt(CaveCell::y).min().orElse(Integer.MAX_VALUE),
                        cavePath.size(),cavePath.stream().mapToInt(CaveCell::y).min().orElse(Integer.MAX_VALUE))){
                    rememberPassage(cavePortal);surveyedPortals.add(cavePortal);
                }
                boolean productive=outpostPlaced>surveyStartFixtures||mined>surveyStartCuts||mineTravel.novel()>surveyStartNovel||lit>surveyStartLights||caveOreCuts>surveyStartOreCuts;
                if(productive){productiveSurveyTrips++;emptySurveyStreak=0;}else{emptySurveyTrips++;emptySurveyStreak=Math.min(100,emptySurveyStreak+1);}
                if(surveyRest.finished(productive,!bottomMode()||bridgeShift)){
                    returning=true;returnReason="three empty surveys; settlement break after safe return";
                    entryCommitUntil=0;
                }
                if(completed&&!deepUncertain){
                    deepDone.add(cavePortal);surveyLimited.remove(cavePortal);surveyedPortals.add(cavePortal);
                    surveyReviewAfter.put(cavePortal,System.currentTimeMillis()+SURVEY_REVIEW_DELAY);
                    deepObjective=knownOreCount(cavePortal)==0
                            ?"currently reachable branches surveyed; scheduled recheck":"currently reachable branches surveyed; inaccessible ores remembered";
                }
                else {long pause=SupplyPolicy.surveyRetry(productive);
                    portalRetry.merge(cavePortal,System.currentTimeMillis()+pause,Math::max);
                    deepObjective=surveyLimited.contains(cavePortal)?"survey budget reached; unresolved frontier retained":"deep exploration saved for next expedition";}

            }
            if(caveProject&&!deepMode){
                // Save verified progress even if a shift ends early. Do not
                // mark an old passage completed merely for walking through it.
                List<CaveCell> previous=mappedPassages.getOrDefault(cavePortal,List.of());
                // A restart restores a return path without transient selection
                // state. Check its actual prefix before replacing any route.
                boolean fork=projectStartLength>0&&projectStartLength<previous.size()-1;
                if(cavePath.size()>1&&GallerySearch.extendsRoute(previous,cavePath)){
                    rememberPassage(cavePortal);surveyedPortals.add(cavePortal);
                }
                if(!fork&&completed&&(cavePath.size()-1>=PROJECT_RANGE||cavePath.size()-1<projectLimit)){
                    finishedProjects.add(cavePortal);projectCompleted++;projectState="gallery reached safe limit or no safe continuation";
                }else{portalRetry.put(cavePortal,System.currentTimeMillis()+(completed?30000:120000));projectState="gallery saved for continuation";}
            }
            if(completed){if(caveExtending)extendedPassages.add(cavePortal);surveyedPortals.add(cavePortal);if(!caveProject&&!deepMode)portalRetry.remove(cavePortal);caveVisits++;
                if(!caveProject&&!deepMode&&cavePath.size()>1){rememberPassage(cavePortal);}
            }
            else portalRetry.merge(cavePortal,Math.max(System.currentTimeMillis()+120000,unsafePortalUntil),Math::max);
            dirty=true;
        }
        mineTravel.finish(System.currentTimeMillis(),caveOreCuts-surveyStartOreCuts,mined-surveyStartCuts);
        clearCaveReturn();
        localSurveyRoute.clear();localSurveyTarget=null;walkOre=null;nextLocalSurvey=0;
        productiveGallery=false;productiveGalleryPortal=null;spatialGoal=null;activeSpurFace=null;plannedSpurFace=null;
        cavePortal=null;cavePath.clear();caveReturning=false;caveDig=false;caveComplete=false;caveExtending=false;caveProject=false;deepMode=false;deepUncertain=false;deepLimitSeen=false;deepVisitStart=0;deepBacktrack=-1;bottomTarget=null;bottomTripCuts=0;interrupt();save();
    }
    // Search the existing visited-cell graph for a reachable frontier.
    // The returned path is rebuilt from live, reversible edges, not a teleport.
    // A branch off an earlier path can be resumed even if it is not on the
    // last saved longest route. No new chunks are loaded by this search.
    // A sighting is a lead, never evidence of a visit or a safe return path.
    private final java.util.LinkedHashMap<TravelCell,Portal> caveLeads=new java.util.LinkedHashMap<>();
    private int leadArrivals,relitRoutes,stepSupports;
    private void rememberLead(Portal p,CaveCell c){
        TravelCell key=new TravelCell(p.shaft().world(),c);
        if(UndergroundSurveyPolicy.remember(caveLeads,key,p))dirty=true;
    }
    private void observeBranches(Location here,WanderController nav){
        World w=here.getWorld();
        for(int[] d:SIDES)for(int dy:new int[]{0,-1,1}){
            Location q=here.clone().add(d[0],dy,d[1]);CaveCell c=CaveCell.of(q);
            if(!loaded(w,c.x(),c.y(),c.z())||routeOf(shaft,q,frontier)||globallyKnown(q)
                    ||cavePath.contains(c)||fatalNearby(q)||!caveStand(q,nav)||!nav.mineEdge(here,q))continue;
            rememberLead(cavePortal,c);
        }
    }
    private boolean cacheNeeded(World w,Backpack bag){
        return outpost!=null&&outpost.world().equals(w.getUID())&&outpost.chest()==null
                &&UndergroundSurveyPolicy.cacheSupplies(bag.count(Material.CHEST),bag.foodReserve(),bag.count(Material.TORCH))
                &&System.currentTimeMillis()>=nextCacheSearch;
    }
    private Portal cachePortal(World w,Backpack bag,long now){
        if(!cacheNeeded(w,bag))return null;
        for(var e:mappedPassages.entrySet()){
            Portal p=e.getKey();
            if(!p.shaft().equals(shaft)||p.step()>frontier||!explorationRegion(p)||e.getValue().size()<2
                    ||portalRetry.getOrDefault(p,0L)>now)continue;
            if((e.getValue().contains(outpost.stand())||deepVisited.containsKey(p)&&deepVisited.get(p).contains(outpost.stand()))
                    &&!fatalMappedRoute(p))return p;
        }
        return null;
    }
    private Portal pendingLeadPortal(World w,long now){
        for(var e:caveLeads.entrySet()){
            Portal p=e.getValue();CaveCell c=e.getKey().cell();
            if(!p.shaft().equals(shaft)||p.step()>frontier||!mappedPassages.containsKey(p)
                    ||portalRetry.getOrDefault(p,0L)>now||mineTravel.known(e.getKey())
                    ||!loaded(w,c.x(),c.y(),c.z()))continue;
            boolean deferred=frontierDeferred(p,c)||!spatialReady(w,SpatialKind.FRONTIER,c);
            if(deferred&&(!adaptiveSurvey()||!spatialReady(w,SpatialKind.LIGHT,c)
                    ||c.at(w).getBlock().getLightFromBlocks()>=MIN_LIGHT))continue;
            if(!fatalMappedRoute(p)&&!fatalNearby(c.at(w)))return p;
        }
        return null;
    }
    // A single obstructing block in an otherwise open passage. Never start a blind tunnel.
    private Block narrowCut(Location from,Location q,WanderController nav,Backpack bag){
        World w=q.getWorld();
        int dx=q.getBlockX()-from.getBlockX(),dz=q.getBlockZ()-from.getBlockZ(),dy=q.getBlockY()-from.getBlockY();
        Block foot=q.getBlock(),head=foot.getRelative(0,1,0),roof=foot.getRelative(0,2,0);
        if(!UndergroundSurveyPolicy.throat(dx,dy,dz,foot.getType().isAir(),head.getType().isAir())
                ||!naturalGalleryRock(foot.getType().isAir()?head:foot)||!solid(foot.getRelative(0,-1,0))
                ||!dry(foot.getRelative(0,-1,0))||!dry(roof)||roof.getType().hasGravity()
                ||dy<0&&!open(roof)||dy>0&&!open(from.getBlock().getRelative(0,2,0)))return null;
        Block cut=foot.getType().isAir()?head:foot;
        Location beyond=q.clone().add(dx,0,dz);
        if(!w.getWorldBorder().isInside(q)||!w.getWorldBorder().isInside(beyond)
                ||!loaded(w,beyond.getBlockX(),beyond.getBlockY(),beyond.getBlockZ())
                ||!caveStand(beyond,nav)||fatalNearby(beyond)||nearLandmark(beyond)||outpostDanger(q,2)
                ||structureAdjacent(foot)||structureAdjacent(head)||caveProtected(cut.getLocation())
                ||protectRoute(cut.getLocation())||approachConstructionProtected(cut.getLocation())
                ||!safeCut(cut,nav,bag)||!visible(from.clone().add(0,1.62,0),cut))return null;
        // A torch, furniture or a known upper walkway must never lose its support.
        if(!cut.getRelative(0,1,0).getType().isAir()&&!naturalGalleryRock(cut.getRelative(0,1,0))
                ||globallyKnown(cut.getLocation().add(0,1,0)))return null;
        for(int[] d:SIDES){
            Block side=cut.getRelative(d[0],0,d[1]);
            if(!side.getType().isAir()&&!naturalGalleryRock(side)&&!ore(side.getType()))return null;
        }
        return cut;
    }
    private boolean spatialBridgeCandidate(Location here,Location q,WanderController nav,Backpack bag){
        return spatialBridgeCandidate(here,q,nav,bag,false);
    }
    private boolean spatialBridgeCandidate(Location here,Location q,WanderController nav,Backpack bag,boolean plannedSide){
        World w=q.getWorld();
        if(!UndergroundSurveyPolicy.supportHeight(q.getBlockY()-here.getBlockY(),MaterialEconomy.supportCount(bag))
                ||!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())||nearLandmark(q)||fatalNearby(q)
                ||!w.getWorldBorder().isInside(q)||routeOf(shaft,q,frontier))return false;
        Block floor=q.getBlock().getRelative(0,-1,0),roof=q.getBlock().getRelative(0,2,0);
        // Fill a dead end below a two-high ledge. Never seal a lateral exit.
        if(q.getBlockY()>here.getBlockY()){
            int dx=q.getBlockX()-here.getBlockX(),dz=q.getBlockZ()-here.getBlockZ();
            Location landing=q.clone().add(dx,1,dz);
            if(!floor.getType().isAir()||!open(roof)||!open(here.getBlock().getRelative(0,2,0))
                    ||!solid(floor.getRelative(0,-1,0))||!w.getWorldBorder().isInside(landing)
                    ||!caveStand(landing,nav)||fatalNearby(landing)||nearLandmark(landing)
                    ||!naturalGalleryRock(landing.getBlock().getRelative(0,-1,0))
                    ||outpostDanger(q,2)||globallyKnown(floor.getLocation())
                    ||approachConstructionProtected(floor.getLocation()))return false;
            for(int[] d:SIDES){
                if(d[0]==-dx&&d[1]==-dz)continue;
                Block side=floor.getRelative(d[0],0,d[1]);
                if(!naturalGalleryRock(side)||!naturalGalleryRock(side.getRelative(0,1,0)))return false;
            }
        }
        // A descending step must leave overhead clearance in both directions.
        if(q.getBlockY()<here.getBlockY()&&(!open(roof)||!solid(floor.getRelative(0,-1,0))))return false;
        return open(q.getBlock())&&open(q.getBlock().getRelative(0,1,0))&&dry(roof)&&!roof.getType().hasGravity()
                &&floor.getType().isAir()&&!protectRoute(floor.getLocation())&&!caveProtected(floor.getLocation())
                &&!structureAdjacent(floor)&&!structureAdjacent(q.getBlock())&&accessSupportPossible(floor,nav,bag,plannedSide);
    }
    // Aim into the empty support slot. The same range and collision query
    // are used from the planned stand and again from the real eye at work.
    private boolean bridgeVisible(Location eye,Block floor){
        World w=floor.getWorld();
        if(!w.equals(eye.getWorld())||!floor.getType().isAir()
                ||!loaded(w,floor.getX(),floor.getY(),floor.getZ())
                ||!w.isChunkLoaded(eye.getBlockX()>>4,eye.getBlockZ()>>4))return false;
        return CaveBridge.visible(floor.getX()+.5-eye.getX(),floor.getY()-eye.getY(),floor.getZ()+.5-eye.getZ(),
                (x,y,z)->{
                    var ray=new org.bukkit.util.Vector(x,y,z);
                    double distance=ray.length();
                    return w.rayTraceBlocks(eye,ray.normalize(),distance,FluidCollisionMode.NEVER,true)==null;
                });
    }

    // Ignore pits ending in a wall. The missing floor prevents mineEdge
    // from succeeding until after placement, so check the future headroom
    // here and keep the real two-way movement check after the edit.
    private boolean bridgeLeadsSomewhere(Portal portal,Location from,Location gap,WanderController nav,Backpack bag,
                                         java.util.Set<CaveCell> ores){
        World w=gap.getWorld();
        boolean overhead=open(gap.getBlock().getRelative(0,2,0));
        for(int[] d:SIDES){
            int x=gap.getBlockX()+d[0],z=gap.getBlockZ()+d[1];
            if(x==from.getBlockX()&&z==from.getBlockZ())continue;
            for(int dy:new int[]{0,-1,1}){
                CaveCell c=new CaveCell(x,gap.getBlockY()+dy,z);
                if(!loaded(w,x,c.y(),z)||frontierDeferred(portal,c)||!spatialReady(w,SpatialKind.FRONTIER,c))continue;
                Location landing=c.at(w);
                if(globallyKnown(landing)||routeOf(shaft,landing,frontier)||fatalNearby(landing)||lightBlocked(gap,landing)
                        ||!caveStand(landing,nav))continue;
                if(CaveBridge.onward(dy,overhead,open(landing.getBlock().getRelative(0,2,0))))return true;
            }
        }
        // A reachable vein is also a useful destination, even at a dead end.
        if(!ores.isEmpty())for(var offset:OreSurvey.REACH){
            CaveCell c=new CaveCell(gap.getBlockX()+offset.x(),gap.getBlockY()+offset.y(),gap.getBlockZ()+offset.z());
            if(!ores.contains(c)||!loaded(w,c.x(),c.y(),c.z())||!spatialReady(w,SpatialKind.ORE,c))continue;
            Block target=c.at(w).getBlock();
            if(ore(target.getType())&&oreStand(gap,target,nav,bag))return true;
        }
        return false;
    }

    private record SurveyPlan(SpatialGoal goal,List<CaveCell> route){}
    private SurveyPlan surveyFrontierRoute(Portal portal,World world,WanderController nav,Backpack bag,
                                           Location anchor,List<CaveCell> remembered,boolean preview,boolean scoutAllowed){
        // A newly discovered entrance can connect directly to an already
        // surveyed network. Require useful work beyond it just like a saved route.
        var known=new java.util.HashSet<CaveCell>();
        if(remembered!=null)known.addAll(remembered);
        var visitedHere=deepVisited.get(portal);
        if(visitedHere!=null)known.addAll(visitedHere);
        final int graphLimit=8192;
        for(var e:mappedPassages.entrySet()){
            if(!e.getKey().shaft().equals(portal.shaft()))continue;
            for(CaveCell cell:e.getValue()){if(known.size()>=graphLimit)break;known.add(cell);}
            if(known.size()>=graphLimit)break;
        }
        for(var e:deepVisited.entrySet()){
            if(!e.getKey().shaft().equals(portal.shaft()))continue;
            for(CaveCell cell:e.getValue()){if(known.size()>=graphLimit)break;known.add(cell);}
            if(known.size()>=graphLimit)break;
        }
        var ores=new java.util.HashMap<Integer,List<CaveCell>>();
        var present=checkOreMemory(portal,world);
        for(CaveCell c:present)if(spatialReady(world,SpatialKind.ORE,c))
            ores.computeIfAbsent(c.x(),key->new ArrayList<>()).add(c);
        boolean scout=scoutAllowed&&remembered!=null&&remembered.size()>1;
        long lookoutTime=System.currentTimeMillis();
        boolean allowBlind=surveyRest.allowBlindLookout(adaptiveSurvey(),lookoutTime);
        var hints=new ArrayList<CaveCell>();
        if(scout){
            for(var e:caveLeads.entrySet()){
                if(hints.size()>=MineProspecting.HINT_LIMIT)break;
                if(e.getValue().equals(portal)&&!mineTravel.known(e.getKey()))hints.add(e.getKey().cell());
            }
            var local=rememberedOres.get(portal);
            if(local!=null)for(CaveCell c:local){
                if(hints.size()>=MineProspecting.HINT_LIMIT)break;
                if(present.contains(c))hints.add(c);
            }
        }
        var lookouts=new MineProspecting.Lookouts<CaveCell>();
        // Collect candidates first. A failed early BFS cell must not starve
        // all later stands and ore. Keep only the best bounded batch.
        var veinOrder=java.util.Comparator.comparingLong(VeinCandidate::rank)
                .thenComparing(java.util.Comparator.comparingInt(VeinCandidate::score).reversed());
        var veinCandidates=new java.util.PriorityQueue<VeinCandidate>(veinOrder.reversed());
        boolean canProspect=prospectKit(bag)&&!accessRepairExpedition;
        CaveCell start=CaveCell.of(anchor);
        var parent=new java.util.HashMap<CaveCell,CaveCell>();
        var depth=new java.util.HashMap<CaveCell,Integer>();
        var queue=new java.util.ArrayDeque<CaveCell>();
        queue.add(start);parent.put(start,start);depth.put(start,0);
        CaveCell cache=cacheNeeded(world,bag)?outpost.stand():null;
        var cacheStands=new ArrayList<CaveCell>();
        boolean adapt=adaptiveSurvey(),canWiden=adapt&&bag.usedSlots()<26&&pickLife(bag)>DEEP_PICK_LIFE+1&&bag.count(Material.TORCH)>5;
        int throatChecks=0,bridgeChecks=0;
        boolean allowBridge=bridges.available(System.currentTimeMillis());
        SpatialGoal bestBridge=null;int bestBridgeScore=Integer.MIN_VALUE;
        SpatialGoal best=null;int bestScore=Integer.MIN_VALUE,scanned=0;
        while(!queue.isEmpty()&&scanned++<DEEP_VISIT_LIMIT){
            CaveCell cell=queue.removeFirst();Location here=cell.at(world);int n=depth.get(cell);
            if(n>0&&cache!=null&&cacheRange(cell)&&spatialReady(world,SpatialKind.OUTPOST,cell)
                    &&here.getBlock().getLightFromBlocks()>=MIN_LIGHT)cacheStands.add(cell);
            if(scout&&n>0&&n<DEEP_ROUTE_LIMIT&&spatialReady(world,SpatialKind.SCOUT,cell)
                    &&(allowBlind||emptyLookouts.ready(new TravelCell(world.getUID(),cell),lookoutTime))
                    &&here.getBlock().getLightFromBlocks()>=MIN_LIGHT){
                int distance=Integer.MAX_VALUE;
                for(CaveCell c:hints)distance=Math.min(distance,
                        Math.abs(cell.x()-c.x())+Math.abs(cell.y()-c.y())+Math.abs(cell.z()-c.z()));
                int score=MineProspecting.scoutScore(n,DEEP_ROUTE_LIMIT-n,distance,true,!nearLandmark(here));
                lookouts.offer(cell,score);
            }
            int radius=VeinRoute.MAX_STEPS+1;
            if(!ores.isEmpty())for(int dx=-radius;dx<=radius;dx++){
                var column=ores.get(cell.x()+dx);
                if(column==null)continue;
                for(CaveCell oreCell:column){
                    int dy=oreCell.y()-cell.y(),dz=oreCell.z()-cell.z();
                    if(Math.abs(dz)>radius||dy< -radius||dy>radius+1)continue;
                    Block oreBlock=oreCell.at(world).getBlock();
                    int score=SpatialTargets.score(2,n,true,oreValue(oreBlock.getType()));
                    if(score>bestScore&&OreSurvey.inRange(dx,dy+.5-1.62,dz,3)&&oreStand(here,oreBlock,nav,bag)){
                        bestScore=score;best=new SpatialGoal(SpatialKind.ORE,cell,oreCell);
                        continue;
                    }
                    if(n==0||!canProspect||score-240<=bestScore||!VeinRoute.candidate(dx,dy,dz,DEEP_ROUTE_LIMIT-n)
                            ||!spatialReady(world,SpatialKind.VEIN,oreCell))continue;
                    var key=new VeinKey(world.getUID(),portal,cell,oreCell);
                    if(!veinRetryReady(key,System.currentTimeMillis()))continue;
                    var candidate=new VeinCandidate(key,score-240,veinRotation.rank(key));
                    if(veinCandidates.size()<24)veinCandidates.add(candidate);
                    else if(veinOrder.compare(candidate,veinCandidates.peek())<0){
                        veinCandidates.remove();veinCandidates.add(candidate);
                    }
                }
            }
            if(n>=DEEP_ROUTE_LIMIT)continue;
            List<Location> choices=new ArrayList<>();
            if(n==0&&!bottomPortalKey(portal)){
                Location opening=sideOpening(portal,world,nav);
                if(opening!=null)choices.add(opening);
                else if(mappedPassages.containsKey(portal))choices.add(firstSide(portal,world));
            }
            else for(int[] d:SIDES)for(int dy:new int[]{0,-1,1})choices.add(here.clone().add(d[0],dy,d[1]));
            for(Location q:choices){
                CaveCell next=CaveCell.of(q);
                if(parent.containsKey(next)||routeOf(shaft,q,frontier)||fatalNearby(q)
                        ||!loaded(world,q.getBlockX(),q.getBlockY(),q.getBlockZ()))continue;
                if(lightBlocked(here,q))continue;
                boolean visited=known.contains(next)||globallyKnown(q);
                if(caveStand(q,nav)&&nav.mineEdge(here,q)){
                    if(!visited){
                        boolean pending=caveLeads.containsKey(travelCell(q));
                        boolean dark=q.getBlock().getLightFromBlocks()<MIN_LIGHT;
                        if(!spatialReady(world,SpatialKind.FRONTIER,next)||frontierDeferred(portal,next)){
                            // A movement cooldown still allows illumination from a verified neighbour.
                            int lightScore=1100-n*6;
                            if(adapt&&pending&&dark&&bag.count(Material.TORCH)>5
                                    &&spatialReady(world,SpatialKind.LIGHT,next)&&lightScore>bestScore){
                                bestScore=lightScore;best=new SpatialGoal(SpatialKind.LIGHT,cell,next);
                            }
                            continue;
                        }
                        if(!preview)rememberLead(portal,next);
                        int score=UndergroundSurveyPolicy.frontierScore(n,dark,pending,adapt);
                        if(score>bestScore){bestScore=score;best=new SpatialGoal(SpatialKind.FRONTIER,cell,next);}
                        continue;
                    }
                    if(bag.count(Material.TORCH)>5&&q.getBlock().getLightFromBlocks()<MIN_LIGHT
                            &&spatialReady(world,SpatialKind.LIGHT,next)&&600-n*8>bestScore){
                        bestScore=600-n*8;best=new SpatialGoal(SpatialKind.LIGHT,cell,next);
                    }
                    parent.put(next,cell);depth.put(next,n+1);queue.addLast(next);
                }else if(!visited&&best==null&&allowBridge&&bridgeChecks<CaveBridge.CHECK_LIMIT
                        &&!frontierDeferred(portal,next)&&spatialReady(world,SpatialKind.FRONTIER,next)
                        &&spatialReady(world,SpatialKind.BRIDGE,next)&&spatialBridgeCandidate(here,q,nav,bag)){
                    int score=SpatialTargets.score(0,n,false,0)+(next.y()==cell.y()?4:0);
                    if(score<=bestBridgeScore)continue;
                    bridgeChecks++;
                    if(!bridgeVisible(here.clone().add(0,1.62,0),q.getBlock().getRelative(0,-1,0))){
                        bridgeSightRejects++;continue;
                    }
                    if(!bridgeLeadsSomewhere(portal,here,q,nav,bag,present)){bridgeDeadEnds++;continue;}
                    bestBridgeScore=score;bestBridge=new SpatialGoal(SpatialKind.BRIDGE,cell,next);
                }else if(canWiden&&!visited&&n>0&&throatChecks<48&&780-n*6>bestScore
                        &&q.getBlock().getType().isAir()!=q.getBlock().getRelative(0,1,0).getType().isAir()
                        &&spatialReady(world,SpatialKind.WIDEN,next)&&spatialReady(world,SpatialKind.FRONTIER,next)
                        &&!frontierDeferred(portal,next)){
                    throatChecks++;
                    if(narrowCut(here,q,nav,bag)!=null){
                        bestScore=780-n*6;best=new SpatialGoal(SpatialKind.WIDEN,cell,next);
                    }
                }
            }
        }
        // Four independent slices per scan, each with a fresh 72-probe
        // allowance. Remember prior reads for the same stand and exit.
        var orderedVeins=new ArrayList<>(veinCandidates);
        orderedVeins.sort(veinOrder);
        int checkedLanes=0;
        for(var candidate:orderedVeins){
            if(candidate.score()<=bestScore)continue;
            var key=candidate.key();
            if(!veinRetryReady(key,System.currentTimeMillis()))continue;
            if(checkedLanes++>=4)break;
            veinRotation.attempted(key);veinScheduled++;
            var budget=new VeinRoute.Budget(MaterialEconomy.supportCount(bag),bridges.available(System.currentTimeMillis()));
            var path=veinApproach(portal,key.stand().at(world),key.ore().at(world).getBlock(),nav,bag,
                    DEEP_ROUTE_LIMIT-depth.get(key.stand()),budget,parent,key.stand());
            if(budget.exhausted())veinBudgetStops++;
            if(!path.isEmpty()){
                bestScore=candidate.score();best=new SpatialGoal(SpatialKind.VEIN,key.stand(),key.ore(),path);
            }
        }
        // Rotate a bounded batch of reachable work stands, not the furniture itself.
        if(!cacheStands.isEmpty()&&(best==null||best.kind()!=SpatialKind.ORE&&best.kind()!=SpatialKind.VEIN&&!(adapt&&best.kind()==SpatialKind.FRONTIER))){
            var batch=UndergroundSurveyPolicy.cacheBatch(cacheStands,cacheOffset);
            for(CaveCell c:batch){
                if(!preview)cacheScans++;
                if(cacheSite(c.at(world),nav,bag)){
                    best=new SpatialGoal(SpatialKind.OUTPOST,c,c);break;
                }
            }
            if(!preview||best==null||best.kind()!=SpatialKind.OUTPOST){
                cacheOffset=(cacheOffset+batch.size())%cacheStands.size();
                if(best==null||best.kind()!=SpatialKind.OUTPOST)nextCacheSearch=System.currentTimeMillis()+60000;
            }
        }
        best=CaveBridge.choose(best,bestBridge);
        if(best==null&&scout&&!lookouts.isEmpty()){
            // Avoid committing to a loaded dead end on preview. Rotate past
            // failed stands across portals, without deferring ore or exits.
            CaveCell lookout=lookouts.choose(c->{
                if(allowBlind&&(preview||!canProspect))return true;
                if(!canProspect)return false;
                lookoutFaceChecks++;
                if(sampleEnd(c.at(world),depth.get(c),nav,bag)!=null){lookoutFaceMatches++;return true;}
                emptyLookouts.defer(new TravelCell(world.getUID(),c),lookoutTime);
                return false;
            },allowBlind);
            if(lookout!=null)best=new SpatialGoal(SpatialKind.SCOUT,lookout,lookout);
            else lookoutDeferrals++;
        }
        if(best==null)return null;
        List<CaveCell> route=new ArrayList<>();
        for(CaveCell q=best.stand();;q=parent.get(q)){route.add(q);if(q.equals(start))break;}
        java.util.Collections.reverse(route);
        return new SurveyPlan(best,route);
    }
    private void beginPlan(World world,SurveyPlan plan){
        SpatialGoal best=plan.goal();spatialGoal=best;surveyFrontierPlans++;spatialPlans++;
        if(adaptiveSurvey())adaptivePlans++;
        if(best.kind()==SpatialKind.ORE)oreWorkPlans++;
        if(best.kind()==SpatialKind.VEIN){
            oreWorkPlans++;veinPlans++;
            if(best.approach().stream().noneMatch(s->s.dig()||s.build()))veinWalks++;
            if(best.approach().stream().anyMatch(s->s.dy()!=0))veinHeightPlans++;
            if(best.approach().stream().anyMatch(VeinRoute.Step::build))veinBuildPlans++;
            var first=best.approach().getFirst();
            if(best.approach().stream().anyMatch(s->s.dx()!=first.dx()||s.dz()!=first.dz()))veinTurns++;
        }
        if(best.kind()==SpatialKind.SCOUT)lookoutPlans++;
        if(best.kind()==SpatialKind.BRIDGE){bridgePlans++;bridgeShift=true;}
        if(best.kind()==SpatialKind.OUTPOST)cachePlans++;
        if(best.kind()==SpatialKind.WIDEN)widenPlans++;
        if(best.kind()==SpatialKind.LIGHT||best.kind()==SpatialKind.FRONTIER&&best.target().at(world).getBlock().getLightFromBlocks()<MIN_LIGHT)darkPlans++;
        spatialState="selected "+best.kind().name().toLowerCase(java.util.Locale.ROOT)+" target via "+(plan.route().size()-1)+" verified steps";
        surveyFrontierState=spatialState;
    }
    private void noteTargetMiss(String reason){
        spatialFailures++;
        lastTargetFailure=(spatialGoal==null?"survey":spatialGoal.kind().name())+" - "+reason;
        if(spatialGoal!=null&&spatialGoal.kind()==SpatialKind.BRIDGE){
            bridgeFailures++;bridges.failed(System.currentTimeMillis());
        }else if(spatialGoal!=null&&spatialGoal.kind()==SpatialKind.VEIN&&!spatialGoal.approach().isEmpty()){
            var step=spatialGoal.approach().getFirst();
            if(step.build()||step.placed()){veinBuildMisses++;bridges.failed(System.currentTimeMillis());}
        }
    }
    private boolean failSpatial(World w,String reason){
        if(spatialGoal!=null)deferSpatial(w,spatialGoal.kind(),spatialGoal.target());
        noteTargetMiss(reason);spatialGoal=null;deepUncertain=true;caveComplete=false;caveReturning=true;
        spatialState=reason;deepObjective=reason;dirty=true;save();return true;
    }
    private boolean retryLighting(Location here,Location target,WanderController nav,int index){
        missLight(here,target);
        noteTargetMiss("dark work edge has no safe light");spatialGoal=null;
        if(index>0&&planLocalSurvey(here,nav)){
            lightReplans++;spatialState="lighting blocked; following alternate approach";
        }else{
            deepUncertain=true;caveComplete=false;caveReturning=true;
            spatialState="lighting blocked; retain target for another approach";
        }
        deepObjective=spatialState;dirty=true;return true;
    }
    private boolean prospectKit(Backpack bag){
        return bag.usedSlots()<26&&bag.count(Material.TORCH)>5&&pickLife(bag)>=DEEP_PICK_LIFE+2
                &&MaterialEconomy.supportCount(bag)>=MineProspecting.RESERVE;
    }

    // Existing dry passages are for walking, even under a high ceiling. Only a
    // directed ore job may use them. A sample still requires enclosed rock.
    private VeinRoute.Tile prospectTile(Location p,WanderController nav,Backpack bag,boolean directed){
        return prospectTile(p,nav,bag,directed,null);
    }
    private VeinRoute.Tile prospectTile(Location p,WanderController nav,Backpack bag,boolean directed,Map<String,Integer> trace){
        World w=p.getWorld();
        if(!loaded(w,p.getBlockX(),p.getBlockY(),p.getBlockZ())||!w.getWorldBorder().isInside(p))
            return rejectVeinTile(VeinRoute.Tile.UNLOADED,"unloaded_or_border",trace);
        if(p.getBlockY()<SupplyPolicy.mineFloor(w.getMinHeight())||fatalNearby(p)||outpostDanger(p,1))
            return rejectVeinTile(VeinRoute.Tile.HAZARD,"depth_or_hazard",trace);
        if(cavePath.contains(CaveCell.of(p))||routeOf(shaft,p,frontier))return rejectVeinTile(VeinRoute.Tile.PROTECTED,"active_exit_or_shaft",trace);
        Block foot=p.getBlock(),head=foot.getRelative(0,1,0);
        Block floor=foot.getRelative(0,-1,0),roof=foot.getRelative(0,2,0);
        if(directed&&open(foot)&&open(head)){
            if(!dry(roof)||roof.getType().hasGravity())return rejectVeinTile(VeinRoute.Tile.ROOF,"wet_or_falling_roof",trace);
            if(caveStand(p,nav))return VeinRoute.Tile.OPEN;
            // A gap is only a request to check a support from a particular direction.
            if(floor.getType().isAir()){
                if(nearLandmark(p)||globallyKnown(floor.getLocation())||approachConstructionProtected(floor.getLocation())
                        ||protectRoute(floor.getLocation())||caveProtected(floor.getLocation()))return rejectVeinTile(VeinRoute.Tile.PROTECTED,"protected_gap_support",trace);
                return VeinRoute.Tile.GAP;
            }
            return rejectVeinTile(VeinRoute.Tile.FLOOR,"open_column_no_stand",trace);
        }
        if(nearLandmark(p))return rejectVeinTile(VeinRoute.Tile.PROTECTED,"landmark_buffer",trace);
        if(globallyKnown(p))return rejectVeinTile(VeinRoute.Tile.PROTECTED,"known_travel_cell",trace);
        if(caveProtected(p)||protectRoute(p)||approachConstructionProtected(p))return rejectVeinTile(VeinRoute.Tile.PROTECTED,"mapped_route_or_support",trace);
        if(structureAdjacent(floor)||structureAdjacent(roof))return rejectVeinTile(VeinRoute.Tile.PROTECTED,"structure_neighbor",trace);
        if(!solid(floor)||!dry(floor))return rejectVeinTile(VeinRoute.Tile.FLOOR,"solid_dry_floor_missing",trace);
        if(!solid(roof)||!dry(roof))return rejectVeinTile(VeinRoute.Tile.ROOF,"solid_dry_roof_missing",trace);
        boolean rock=false;
        for(Block b:new Block[]{foot,head}){
            if(!dry(b))return rejectVeinTile(VeinRoute.Tile.HAZARD,"wet_cut",trace);
            if(structureAdjacent(b)||approachConstructionProtected(b.getLocation()))return rejectVeinTile(VeinRoute.Tile.PROTECTED,"structure_or_protected_cut",trace);
            if(open(b))continue;
            if(!naturalGalleryRock(b))return rejectVeinTile(VeinRoute.Tile.UNSAFE_CUT,"non_gallery_material",trace);
            if(!accessCuttable(b,nav,bag)||!safeCut(b,nav,bag))return rejectVeinTile(VeinRoute.Tile.UNSAFE_CUT,"cut_safety_or_permission",trace);
            if(globallyKnown(b.getLocation().add(0,1,0)))return rejectVeinTile(VeinRoute.Tile.UNSAFE_CUT,"known_cell_above_cut",trace);
            for(int[] d:SIDES){
                Block side=b.getRelative(d[0],0,d[1]);
                if(!dry(side)||side.getType()==Material.WALL_TORCH||(!open(side)&&!naturalGalleryRock(side)&&!ore(side.getType())))
                    return rejectVeinTile(VeinRoute.Tile.UNSAFE_CUT,"unsafe_side_neighbor",trace);
            }
            rock=true;
        }
        return rock?VeinRoute.Tile.ROCK:VeinRoute.Tile.OPEN;
    }

    private boolean veinEdge(Location from,Location to,VeinRoute.Tile previous,VeinRoute.Tile next,
                             WanderController nav,Backpack bag){
        if(lightBlocked(from,to))return false;
        int rise=to.getBlockY()-from.getBlockY();
        if(!CaveBridge.onward(rise,open(from.getBlock().getRelative(0,2,0)),open(to.getBlock().getRelative(0,2,0)))){
            veinClearanceRejects++;return false;
        }
        if(next==VeinRoute.Tile.GAP){
            Block floor=to.getBlock().getRelative(0,-1,0);
            boolean plannedSide=previous==VeinRoute.Tile.GAP&&rise==0;
            if(previous==VeinRoute.Tile.ROCK||!bridges.available(System.currentTimeMillis())
                    ||rise==0&&caveStand(floor.getLocation().add(.5,0,.5),nav)
                    ||!spatialBridgeCandidate(from,to,nav,bag,plannedSide)){
                veinGapRejects++;return false;
            }
            if(!bridgeVisible(from.clone().add(0,1.62,0),floor)){veinSightRejects++;return false;}
            return true;
        }
        // No excavation of an extra ceiling or a vertical shaft. A planned
        // change still has to pass the real two-way movement check after work.
        if(next==VeinRoute.Tile.ROCK)return rise==0;
        return previous!=VeinRoute.Tile.OPEN||nav.mineEdge(from,to);
    }

    private boolean veinTarget(Location stand,Block oreBlock,WanderController nav,Backpack bag){
        return needsOreSupport(stand,oreBlock)?exchangeAllowed(oreBlock,nav,bag):safeCut(oreBlock,nav,bag);
    }

    private List<VeinRoute.Step> veinApproach(Portal portal,Location here,Block oreBlock,WanderController nav,Backpack bag,
                                             int remaining,VeinRoute.Budget budget,Map<CaveCell,CaveCell> parent,CaveCell start){
        laneChecks++;
        var detail=new java.util.TreeMap<String,Integer>();
        String outcome;
        int probes=0;
        if(fatalNearby(oreBlock.getLocation())){veinDanger++;outcome="danger";}
        else if(pick(bag,oreBlock.getType())==null){veinTool++;outcome="tool";}
        else if(!veinTarget(here,oreBlock,nav,bag)){veinUnsafe++;outcome="ore_cut_unsafe";}
        else{
            // The committed exit must stay simple. Other known branches can
            // be crossed on foot, but their floors and walls remain protected.
            var exit=new java.util.HashSet<CaveCell>();
            for(CaveCell c=start;c!=null&&exit.add(c);c=parent.get(c)){}
            if(!parent.containsKey(start)){laneRejects++;noteVeinAttempt(portal,here,oreBlock,"missing_exit",0,detail);return List.of();}
            var key=new VeinKey(here.getWorld().getUID(),portal,start,CaveCell.of(oreBlock.getLocation()));
            var remembered=veinMemory.get(key);
            if(remembered==null||!remembered.exit().equals(exit)){
                remembered=new VeinMemo(Set.copyOf(exit),new VeinRoute.Memo());
                veinMemory.put(key,remembered);
                if(veinMemory.size()>128)veinMemory.pollFirstEntry();
            }
            var memo=remembered.memo();
            memo.renew(System.currentTimeMillis());
            java.util.function.Function<VeinRoute.Point,VeinRoute.Tile> probe=offset->{
                        Location p=here.clone().add(offset.x(),offset.y(),offset.z());
                        CaveCell cell=CaveCell.of(p);
                        VeinRoute.Tile t;
                        if(exit.contains(cell))t=rejectVeinTile(VeinRoute.Tile.PROTECTED,"committed_exit",detail);
                        else if(frontierDeferred(portal,cell)||!spatialReady(p.getWorld(),SpatialKind.FRONTIER,cell))
                            t=rejectVeinTile(VeinRoute.Tile.DEFERRED,"retry_cooldown",detail);
                        else t=prospectTile(p,nav,bag,true,detail);
                        if(t==VeinRoute.Tile.GAP){
                            // Do not fill the feet, headroom or roof of the verified approach.
                            for(int dy=-3;dy<=0;dy++)if(exit.contains(new CaveCell(cell.x(),cell.y()+dy,cell.z()))){
                                t=rejectVeinTile(VeinRoute.Tile.PROTECTED,"exit_headroom_support",detail);break;
                            }
                        }
                        if(t!=VeinRoute.Tile.OPEN&&t!=VeinRoute.Tile.ROCK&&t!=VeinRoute.Tile.GAP)
                            veinBlocked.merge(t,1,Integer::sum);
                        return t;
                    };
            VeinRoute.Edge edge=(a,b,previous,next)->{
                int gaps=veinGapRejects,sight=veinSightRejects,clearance=veinClearanceRejects;
                boolean allowed=veinEdge(here.clone().add(a.x(),a.y(),a.z()),here.clone().add(b.x(),b.y(),b.z()),previous,next,nav,bag);
                if(!allowed)detail.merge(veinGapRejects>gaps?"edge_support":veinSightRejects>sight?"edge_sight":
                        veinClearanceRejects>clearance?"edge_headroom":"edge_movement_or_light",1,Integer::sum);
                return allowed;
            };
            java.util.function.Predicate<VeinRoute.Point> visible=p->oreStand(
                    here.clone().add(p.x(),p.y(),p.z()),oreBlock,nav,bag);
            var path=VeinRoute.find(oreBlock.getX()-start.x(),oreBlock.getY()-start.y(),oreBlock.getZ()-start.z(),
                    remaining,budget,probe,edge,visible,memo);
            probes=budget.used();
            outcome=budget.exhausted()?"probe_budget":"no_route";
            if(!path.isEmpty()){
                veinMemoRechecks++;
                if(VeinRoute.recheck(path,probe,edge,visible)){
                    noteVeinAttempt(portal,here,oreBlock,"planned_"+path.size(),probes,detail);return path;
                }
                memo.clear();veinMemoInvalidations++;outcome="live_recheck_failed";
            }
            veinNoRoute++;
        }
        if(outcome.equals("no_route")||outcome.equals("live_recheck_failed"))
            veinRetry.failed(new TravelCell(here.getWorld().getUID(),CaveCell.of(oreBlock.getLocation())),start,System.currentTimeMillis());
        noteVeinAttempt(portal,here,oreBlock,outcome,probes,detail);
        laneRejects++;return List.of();
    }

    // One bounded sample per physical lookout. Do not start a shaft or cross
    // the floor of a previously explored passage to reach a hypothetical vein.
    private CaveCell sampleEnd(Location here,int index,WanderController nav,Backpack bag){
        if(!prospectKit(bag)||index<=0||nearLandmark(here)||here.getBlock().getLightFromBlocks()<MIN_LIGHT)return null;
        int longest=0;CaveCell end=null;
        for(int[] d:SIDES){
            int length=MineProspecting.sampleLength(DEEP_ROUTE_LIMIT-index,
                    i->prospectTile(here.clone().add(i*d[0],0,i*d[1]),nav,bag,false).column());
            if(length<=longest)continue;
            CaveCell target=CaveCell.of(here.clone().add(length*d[0],0,length*d[1]));
            if(!spatialReady(here.getWorld(),SpatialKind.SAMPLE,target))continue;
            longest=length;end=target;
        }
        return end;
    }
    private boolean startSample(Location here,int index,WanderController nav,Backpack bag){
        CaveCell end=sampleEnd(here,index,nav,bag);
        if(end==null){prospectState="lookout checked; no safe natural face";return false;}
        var lane=MineProspecting.remaining(end.x()-here.getBlockX(),end.y()-here.getBlockY(),end.z()-here.getBlockZ(),DEEP_ROUTE_LIMIT-index);
        if(lane==null)return false;
        var steps=java.util.Collections.nCopies(lane.steps(),new VeinRoute.Step(lane.dx(),lane.dz(),true));
        spatialGoal=new SpatialGoal(SpatialKind.SAMPLE,CaveCell.of(here),end,steps);
        samplePlans++;spatialPlans++;prospectState="sampling a verified natural face";
        return true;
    }

    private boolean stopProspect(World w,String reason){
        prospectAborts++;prospectState=reason;
        return failSpatial(w,reason);
    }

    private boolean workProspect(Mannequin body,WanderController nav,Backpack bag,Location here,int index,SpatialGoal goal){
        World w=here.getWorld();
        boolean vein=goal.kind()==SpatialKind.VEIN;
        if(vein){
            Block target=goal.target().at(w).getBlock();
            if(!ore(target.getType())){forgetOre(target);return stopProspect(w,"vein changed; stop access cuts");}
            if(canHarvestOre(body,nav,bag,target)){
                if(!caveCut(body,nav,bag,target,false))return stopProspect(w,"vein harvest changed");
                return true;
            }
        }
        var path=goal.approach();
        if(path.isEmpty()||path.size()>DEEP_ROUTE_LIMIT-index||!prospectKit(bag)||!goal.stand().equals(CaveCell.of(body.getLocation())))
            return stopProspect(w,"no safe further prospect step");
        if(System.currentTimeMillis()<nextEdit)return true;
        // Recheck the whole approach including elevation, attachment, light
        // and remaining materials. The first step has a real, standing origin.
        Location from=here;
        VeinRoute.Tile previous=VeinRoute.Tile.OPEN;
        int supports=0;
        for(var step:path){
            Location p=from.clone().add(step.dx(),step.dy(),step.dz());
            CaveCell c=CaveCell.of(p);
            var tile=prospectTile(p,nav,bag,vein);
            if(!step.accepts(tile)||!veinEdge(from,p,previous,tile,nav,bag)
                    ||frontierDeferred(cavePortal,c)||!spatialReady(w,SpatialKind.FRONTIER,c))
                return stopProspect(w,"prospect route changed or protected");
            if(tile==VeinRoute.Tile.GAP)supports++;
            previous=tile;from=p;
        }
        if(supports>VeinRoute.allowance(MaterialEconomy.supportCount(bag),bridges.available(System.currentTimeMillis())))
            return stopProspect(w,"not enough spare stone for ore route");
        if(vein){
            Block target=goal.target().at(w).getBlock();
            if(previous==VeinRoute.Tile.ROCK?!veinTarget(from,target,nav,bag):!oreStand(from,target,nav,bag))
                return stopProspect(w,"planned ore stand lost sight or access");
        }
        var first=path.getFirst();
        Location next=here.clone().add(first.dx(),first.dy(),first.dz());
        CaveCell cell=CaveCell.of(next);
        if(first.build()&&!caveStand(next,nav)){
            if(!nav.mineBudgetAvailable())return true;
            Block floor=next.getBlock().getRelative(0,-1,0);
            if(!spatialBridgeCandidate(here,next,nav,bag)||!bridgeVisible(body.getEyeLocation(),floor)||caveOccupied(body,floor))
                return stopProspect(w,"ore support no longer reachable or clear");
            if(!installFloor(body,nav,bag,floor,MineProspecting.RESERVE))
                return stopProspect(w,"no spendable ore support");
            nav.countMineEdit();veinSupports++;
            if(first.dy()!=0)stepSupports++;
            if(first.dy()>0){caveLeads.remove(travelCell(floor.getLocation()));dirty=true;}
            // Consume permission immediately. A vanished support cannot be
            // placed again by this job, and a placement alone is not a crossing.
            var changed=new ArrayList<>(path);
            changed.set(0,first.afterPlacement());
            spatialGoal=new SpatialGoal(goal.kind(),goal.stand(),goal.target(),List.copyOf(changed));
            prospectState="placed ore support; verify return edge before crossing";
            return true;
        }
        for(int h=1;h>=0;h--){
            Block cut=next.getBlock().getRelative(0,h,0);
            if(open(cut))continue;
            if(!first.dig())return stopProspect(w,"ore walking step obstructed");
            if(!nav.mineBudgetAvailable())return true;
            int before=mined;
            if(!caveCut(body,nav,bag,cut,true))return stopProspect(w,"prospect face obstructed");
            if(mined>before){
                nav.countMineEdit();nav.groundsEdited(cut);
                if(vein)veinCuts++;else sampleCuts++;
                prospectState=vein?"opened natural rock towards a vein":"sampled natural rock";
                nextDistantOreScan=0;
            }
            return true;
        }
        if(!caveStand(next,nav)||!nav.mineEdge(here,next))return stopProspect(w,"prospect step has no safe exit");
        if(next.getBlock().getLightFromBlocks()<MIN_LIGHT){
            if(caveLight(body,nav,bag,next))return true;
            missLight(here,next);return stopProspect(w,"prospect needs a supported light");
        }
        boolean novel=!globallyKnown(next)&&!visitedDeep(cavePortal).contains(cell);
        if(!nav.mineStep(body,next))return stopProspect(w,"prospect movement blocked");
        if(!recordArrival(body,cell))return true;
        visitedDeep(cavePortal).add(cell);prospectSteps++;
        if(vein){
            if(first.dy()>0)veinAscents++;
            if(first.dy()<0)veinDescents++;
            if(first.placed()){veinCrossings++;bridges.crossed();}
        }
        if(novel){deepSteps++;caveSteps++;projectNewCells++;}else projectRevisitSteps++;
        if(!vein&&cell.equals(goal.target())){
            spatialArrivals++;spatialGoal=null;prospectState="finished sample; checking exposed ore and openings";
        }else spatialGoal=new SpatialGoal(goal.kind(),cell,goal.target(),path.subList(1,path.size()));
        dirty=true;save();return true;
    }

    // One local search from the already reached, lit stand. Never extend a
    // survival return or treat the search itself as a productive shift.
    private boolean reconsiderBridge(Mannequin body,WanderController nav,Backpack bag,Location here,int index,String reason){
        World w=here.getWorld();
        if(index<=0||returning||caveReturning||!prospectKit(bag)||!caveStand(here,nav)
                ||fatalNearby(here)||outpostDanger(here,2)||here.getBlock().getLightFromBlocks()<MIN_LIGHT
                ||!CaveCell.of(body.getLocation()).equals(spatialGoal.stand()))return failSpatial(w,reason);
        deferSpatial(w,SpatialKind.BRIDGE,spatialGoal.target());
        deferFrontier(cavePortal,spatialGoal.target());
        noteTargetMiss(reason);spatialGoal=null;deepUncertain=true;caveComplete=false;
        bridgeFallbacks++;bridgeFallback=true;scoutOrigin=CaveCell.of(here);
        nextDistantOreScan=0;nextLocalSurvey=0;nextOreWalk=0;
        spatialState="bridge deferred; inspect nearby ore, passages and natural faces";
        deepObjective=spatialState;dirty=true;return true;
    }

    private boolean executeSpatial(Mannequin body,WanderController nav,Backpack bag,Location here,int index){
        if(spatialGoal==null||index!=cavePath.size()-1)return false;
        World w=here.getWorld();SpatialGoal goal=spatialGoal;
        if(!goal.stand().equals(CaveCell.of(here)))return failSpatial(w,"target stand changed; return safely");
        Location q=goal.target().at(w);
        if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())||fatalNearby(q))return failSpatial(w,"target unloaded or dangerous; deferred");
        if(goal.kind()==SpatialKind.SCOUT){
            // Do not count standing at a lookout as work or as a new cell.
            if(!goal.stand().equals(CaveCell.of(body.getLocation())))return failSpatial(w,"lookout displacement");
            deferSpatial(w,SpatialKind.SCOUT,goal.stand());
            surveyRest.lookoutArrived(System.currentTimeMillis());
            lookoutArrivals++;spatialArrivals++;scoutOrigin=goal.stand();spatialGoal=null;
            nextDistantOreScan=0;nextLocalSurvey=0;nextOreWalk=0;
            prospectState="reached lookout; inspect open branches before taking a sample";
            spatialState=prospectState;dirty=true;return true;
        }
        if(goal.kind()==SpatialKind.VEIN||goal.kind()==SpatialKind.SAMPLE)
            return workProspect(body,nav,bag,here,index,goal);
        if(goal.kind()==SpatialKind.OUTPOST){
            if(outpost!=null&&outpost.chest()==null&&outpost.world().equals(w.getUID())&&cacheRange(goal.stand())){
                if(System.currentTimeMillis()<Math.max(nextEdit,nextOutpostProbe))return true;
                if(outpostTick(body,nav,bag,here,index))return true;
            }
            if(outpost!=null&&outpost.world().equals(w.getUID())&&goal.target().equals(outpost.stand())&&outpost.chest()!=null){
                spatialArrivals++;spatialState="outpost cache installed";
            }else{
                deferSpatial(w,goal.kind(),goal.target());noteTargetMiss("cache installation deferred");spatialState="cache installation deferred; continue survey";
            }
            spatialGoal=null;return true;
        }
        if(goal.kind()==SpatialKind.ORE){
            Block block=q.getBlock();
            if(!ore(block.getType())){forgetOre(block);return failSpatial(w,"remembered ore no longer present");}
            if(!canHarvestOre(body,nav,bag,block))return failSpatial(w,"ore visible but not safely harvestable; deferred");
            if(!caveCut(body,nav,bag,block,false))return failSpatial(w,"ore cut rejected; deferred");
            return true;
        }
        if(goal.kind()==SpatialKind.LIGHT){
            if(!caveStand(q,nav)||!nav.mineEdge(here,q))return failSpatial(w,"lighting route changed");
            if(q.getBlock().getLightFromBlocks()>=MIN_LIGHT){
                spatialGoal=null;spatialState="route lighting verified";return true;
            }
            if(bag.count(Material.TORCH)<=5)return failSpatial(w,"preserving torch reserve");
            if(System.currentTimeMillis()<nextEdit)return true;
            int before=caveLights;
            if(!caveLight(body,nav,bag,q)){
                if(globallyKnown(q)&&allowDarkStep(body,nav,bag,here,q,index)&&nav.mineStep(body,q)){
                    if(recordArrival(body,goal.target())){
                        spatialGoal=null;projectRevisitSteps++;dirty=true;save();
                    }
                    return true;
                }
                return retryLighting(here,q,nav,index);
            }
            if(caveLights>before){relitRoutes++;deferSpatial(w,SpatialKind.LIGHT,goal.target());spatialGoal=null;}
            return true;
        }
        if(globallyKnown(q))return failSpatial(w,"target already explored through another branch");
        if(goal.kind()==SpatialKind.WIDEN&&!caveStand(q,nav)){
            if(System.currentTimeMillis()<nextEdit||!nav.mineBudgetAvailable())return true;
            Block cut=narrowCut(here,q,nav,bag);
            if(cut==null||pickLife(bag)<=DEEP_PICK_LIFE+1||bag.usedSlots()>=26||bag.count(Material.TORCH)<=5)
                return failSpatial(w,"passage clearance or reserves changed");
            int before=mined;
            if(!caveCut(body,nav,bag,cut,true))return failSpatial(w,"passage cut rejected");
            if(mined>before){
                nav.countMineEdit();nav.groundsEdited(cut);widenCuts++;
                spatialGoal=new SpatialGoal(SpatialKind.FRONTIER,goal.stand(),goal.target());
                spatialState="passage widened; verify light and return edge";
            }
            return true;
        }
        if(goal.kind()==SpatialKind.BRIDGE&&!caveStand(q,nav)){
            if(System.currentTimeMillis()<nextEdit||!nav.mineBudgetAvailable())return true;
            if(!spatialBridgeCandidate(here,q,nav,bag))
                return reconsiderBridge(body,nav,bag,here,index,"support or terrain changed");
            Block floor=q.getBlock().getRelative(0,-1,0);
            if(!bridgeVisible(body.getEyeLocation(),floor))
                return reconsiderBridge(body,nav,bag,here,index,"support slot out of sight or reach");
            if(caveOccupied(body,floor))
                return reconsiderBridge(body,nav,bag,here,index,"support slot occupied");
            if(!bridgeLeadsSomewhere(cavePortal,here,q,nav,bag,activeOreCells(cavePortal)))
                return reconsiderBridge(body,nav,bag,here,index,"no useful onward passage");
            if(!installFloor(body,nav,bag,floor,MineProspecting.RESERVE))
                return reconsiderBridge(body,nav,bag,here,index,"no spendable support");
            nav.countMineEdit();
            if(q.getBlockY()>here.getBlockY()){
                caveLeads.remove(travelCell(q.clone().subtract(0,1,0)));
                dirty=true;
            }
            if(q.getBlockY()!=here.getBlockY())stepSupports++;
            spatialBridges++;spatialState="supported dry floor repaired";return true;
        }
        if(!caveStand(q,nav)||!nav.mineEdge(here,q)){
            if(goal.kind()==SpatialKind.BRIDGE)return reconsiderBridge(body,nav,bag,here,index,"landing has no reversible edge");
            return failSpatial(w,"target has no reversible edge; deferred");
        }
        if(q.getBlock().getLightFromBlocks()<MIN_LIGHT){
            if(System.currentTimeMillis()<nextEdit)return true;
            if(caveLight(body,nav,bag,q))return true;
            if(!allowDarkStep(body,nav,bag,here,q,index))return retryLighting(here,q,nav,index);
        }
        if(!nav.mineStep(body,q)){
            if(goal.kind()==SpatialKind.BRIDGE)return reconsiderBridge(body,nav,bag,here,index,"crossing movement rejected");
            return failSpatial(w,"target movement rejected; deferred");
        }
        if(!recordArrival(body,goal.target()))return true;
        if(goal.kind()==SpatialKind.BRIDGE){bridgeCrossings++;bridges.crossed();}
        visitedDeep(cavePortal).add(goal.target());deepSteps++;caveSteps++;projectNewCells++;protectedSurveySteps++;
        spatialArrivals++;spatialGoal=null;spatialState="new map cell physically reached";deepObjective=spatialState;
        dirty=true;save();caveMessage(nav,spatialState);return true;
    }
    private boolean startCave(Mannequin body,WanderController nav,Backpack bag,Portal portal){
        World w=body.getWorld();Location q=firstSide(portal,w),anchor=shaft.cell(w,portal.step());
        if(body.getLocation().distanceSquared(anchor)>.0001)return nav.treeStep(body,anchor);
        checkedDark=null;
        boolean workedOnApproach=portal.equals(committedSurveyPortal)&&surveyWorkToken()!=committedWorkToken;
        boolean scoutAllowed=committedScout&&portal.equals(committedSurveyPortal);
        committedScout=false;scoutOrigin=null;bridgeFallback=false;bridgeShift=false;
        committedSurveyPortal=null;committedSurveyUntil=0;spatialGoal=null;
        localSurveyRoute.clear();localSurveyTarget=null;walkOre=null;nextLocalSurvey=0;
        surveyStartFixtures=outpostPlaced;surveyStartCuts=mined;surveyStartSteps=deepSteps;surveyStartLights=lit;
        surveyStartNovel=mineTravel.novel();surveyStartOreCuts=caveOreCuts;
        if(portal.equals(productiveGalleryPortal)){
            productiveGalleryPortal=null;
            List<CaveCell> resume=productiveGalleryResume;productiveGalleryResume=List.of();
            boolean continuing=!resume.isEmpty();
            if(continuing?!galleryContinuation(portal,resume,w,nav,bag):!freshGalleryFace(portal,nav,bag)){
                portalRetry.put(portal,System.currentTimeMillis()+120000);nextProductiveGallery=System.currentTimeMillis()+120000;
                galleryFollowups=0;productiveGalleryFollowup=false;
                productiveGalleryState="planned face changed; no excavation";return true;
            }
            cavePortal=portal;cavePath.clear();
            activeSpurFace=continuing?plannedSpurFace:null;plannedSpurFace=null;
            if(continuing){cavePath.addAll(resume);galleryResumeStarts++;}
            else cavePath.add(CaveCell.of(anchor));
            if(activeSpurFace!=null)gallerySpurStarts++;
            caveReturning=false;caveComplete=false;caveDig=true;caveProject=true;caveExtending=false;deepMode=false;
            productiveGallery=true;productiveGalleryFollowup=galleryFollowups>0;
            if(productiveGalleryFollowup){galleryFollowups--;galleryFollowupStarts++;}
            projectStartLength=cavePath.size()-1;
            projectLimit=SupplyPolicy.galleryExtensionLimit(projectStartLength,TUNNEL_RANGE,PROJECT_RANGE);productiveGalleryStarts++;
            nextProductiveGallery=System.currentTimeMillis()+120000;
            mineTravel.begin(travelCell(anchor),System.currentTimeMillis(),surveyWorkToken());
            caveTrips++;dirty=true;save();productiveGalleryState=continuing?"continuing verified natural gallery":"opening bounded natural gallery";caveMessage(nav,productiveGalleryState);return true;
        }
        if(!bottomPortalKey(portal)&&!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())){portalRetry.put(portal,System.currentTimeMillis()+60000);return true;}
        List<CaveCell> remembered=mappedPassages.get(portal);
        if(explorationRegion(portal)&&(remembered!=null||!bottomPortalKey(portal))){
            // A shift can switch branches at the stair without a new surface
            // preview. Give it the same shared scout timer after empty work.
            long now=System.currentTimeMillis();
            boolean tryLookout=scoutAllowed||adaptiveSurvey()&&surveyRest.scoutReady(now);
            SurveyPlan planned=surveyFrontierRoute(portal,w,nav,bag,anchor,remembered,false,tryLookout);
            if(planned!=null&&planned.goal().kind()==SpatialKind.SCOUT&&!scoutAllowed
                    &&!surveyRest.canDepart(false,true,now))planned=null;
            if(planned!=null){beginPlan(w,planned);remembered=planned.route();}
            else if(!bottomPortalKey(portal)||hasMappedTargetAccess()){
                spatialNoTarget++;spatialState="no verified new target; unknown space retained";surveyFrontierState=spatialState;
                if(surveyRest.finished(workedOnApproach,true)){
                    returning=true;returnReason="three empty surveys including rejected routes; settlement break after safe return";
                    entryCommitUntil=0;
                }
                portalRetry.merge(portal,System.currentTimeMillis()+600000,Math::max);
                // An unmapped entrance needs to become eligible again after
                // cooldown. Only persisted passages have a later review cycle.
                if(remembered!=null){
                    surveyReviewAfter.put(portal,System.currentTimeMillis()+SURVEY_REVIEW_DELAY);
                    if(!deepDone.contains(portal))surveyLimited.add(portal);
                }
                emptySurveyStreak=workedOnApproach?0:Math.min(100,emptySurveyStreak+1);
                dirty=true;save();caveMessage(nav,"no verified new target; defer repeated gallery");return true;
            }
        }
        beginSurveyReview(portal);
        deepLimitSeen=false;
        if(bottomPortalKey(portal)){
            cavePortal=portal;cavePath.clear();
            if(remembered!=null)cavePath.addAll(remembered);
            else if(portal.sign()>BOTTOM_SIGN){
                Portal original=new Portal(shaft,portal.step(),BOTTOM_SIGN);
                List<CaveCell> old=mappedPassages.getOrDefault(original,List.of());
                if(old.size()<40){portalRetry.put(portal,System.currentTimeMillis()+600000);cavePortal=null;return false;}
                int limit=Math.min(old.size()-2,portal.sign()==BOTTOM_SIGN+1?120:95),fork=1;
                for(int i=1;i<=limit;i++)if(old.get(i).y()<=old.get(fork).y())fork=i;
                cavePath.addAll(old.subList(0,fork+1));
                var seen=visitedDeep(portal);
                for(var e:mappedPassages.entrySet())if(e.getKey().shaft().equals(shaft)&&bottomPortalKey(e.getKey())&&e.getKey().step()==portal.step())
                    for(CaveCell c:e.getValue())if(seen.size()<DEEP_VISIT_LIMIT-64)seen.add(c);
                rememberPassage(portal);surveyedPortals.add(portal);
            }else cavePath.add(CaveCell.of(anchor));
            deepMode=true;deepUncertain=false;deepBacktrack=-1;caveReturning=false;caveComplete=false;caveDig=false;caveProject=false;caveExtending=false;
            bottomTarget=null;bottomTripCuts=0;visitedDeep(portal).addAll(cavePath);deepVisitStart=visitedDeep(portal).size();
            if(deepDone.contains(portal)&&hasOreRetry(portal)){oreRetryAttempted.add(portal);deepDone.remove(portal);oreResurveys++;}
            mineTravel.begin(travelCell(anchor),System.currentTimeMillis(),surveyWorkToken());
            bottomState="engineering access from deepest staircase";caveTrips++;dirty=true;save();caveMessage(nav,bottomState);return true;
        }
        boolean project=surveyedPortals.contains(portal)&&!finishedProjects.contains(portal);
        if(explorationRegion(portal)&&remembered!=null){
            cavePortal=portal;cavePath.clear();cavePath.addAll(remembered);
            deepMode=true;deepUncertain=false;deepBacktrack=-1;caveReturning=false;caveComplete=false;caveDig=false;caveProject=false;caveExtending=false;
            if(deepDone.contains(portal)&&hasOreRetry(portal)){
                oreRetryAttempted.add(portal);deepDone.remove(portal);visitedDeep(portal).clear();oreResurveys++;
            }
            var visited=visitedDeep(portal);visited.addAll(cavePath);deepVisitStart=visited.size();
            mineTravel.begin(travelCell(anchor),System.currentTimeMillis(),surveyWorkToken());
            deepObjective="exploring known deep passage at Y="+anchor.getBlockY();caveTrips++;dirty=true;save();
            caveMessage(nav,deepObjective);return true;
        }
        if(remembered!=null&&project){
            cavePortal=portal;cavePath.clear();cavePath.addAll(remembered);caveReturning=false;caveComplete=false;caveDig=false;caveExtending=true;caveProject=true;
            projectStartLength=remembered.size()-1;projectLimit=Math.min(PROJECT_RANGE,projectStartLength+PROJECT_INCREMENT);
            projectState="resuming gallery at stair "+portal.step()+" to "+projectLimit+" cells";
            mineTravel.begin(travelCell(anchor),System.currentTimeMillis(),surveyWorkToken());
            extendedTrips++;caveTrips++;dirty=true;save();
            caveMessage(nav,"revisiting remembered passage to develop gallery");return true;
        }
        boolean open=caveStand(q,nav)&&!caveProtected(q);
        boolean dig=!explorationRegion(portal)&&!open&&project&&tunnelCandidate(q,nav,bag);
        if(!open&&!dig){
            if(explorationRegion(portal)){portalRetry.put(portal,System.currentTimeMillis()+600000);dirty=true;save();deepObjective="deep entrance not yet safely traversable";return true;}
            surveyedPortals.add(portal);if(project){finishedProjects.add(portal);projectCompleted++;projectState="gallery entrance has no verified safe cut";}dirty=true;if(project||surveyedPortals.size()%8==0)save();caveMessage(nav,"side opening checked; no safe passage at "+portal.step());return true;
        }
        cavePortal=portal;cavePath.clear();cavePath.add(CaveCell.of(anchor));caveReturning=false;caveDig=dig;caveComplete=false;caveProject=project;
        if(project){projectStartLength=0;projectLimit=PROJECT_INCREMENT;projectState="new horizontal gallery at stair "+portal.step();}
        mineTravel.begin(travelCell(anchor),System.currentTimeMillis(),surveyWorkToken());
        caveTrips++;dirty=true;save();
        caveMessage(nav,dig?"starting horizontal mining tunnel":"found existing side passage");return true;
    }
    private final java.util.ArrayDeque<CaveCell> caveReturnRoute=new java.util.ArrayDeque<>();
    private record ReturnEdge(CaveCell from,CaveCell to){}
    private final java.util.LinkedHashMap<ReturnEdge,Long> caveReturnAvoid=new java.util.LinkedHashMap<>();
    private Portal caveReturnPortal;
    private int caveReturnCeiling=Integer.MAX_VALUE,caveReturnGoal=-1;
    private long caveReturnRetry;
    private int caveReturnPlans,caveReturnSteps,caveReturnBlocks,caveReturnArrivals,caveReturnFailuresConsecutive;
    private String caveReturnBlocker="none";
    private void clearCaveReturn(){
        caveReturnRoute.clear();caveReturnAvoid.clear();caveReturnPortal=null;
        caveReturnCeiling=Integer.MAX_VALUE;caveReturnGoal=-1;caveReturnRetry=0;
        caveReturnFailuresConsecutive=0;caveReturnBlocker="none";
    }
    private void rejectCaveReturn(CaveCell from,CaveCell to,long now){
        caveReturnRoute.clear();caveReturnGoal=-1;caveReturnBlocks++;
        caveReturnAvoid.put(new ReturnEdge(from,to),now+15000);
        while(caveReturnAvoid.size()>64)caveReturnAvoid.remove(caveReturnAvoid.keySet().iterator().next());
        caveReturnRetry=now+1000;
        caveReturnBlocker="rejected edge "+from.encode()+" -> "+to.encode();
    }
    private boolean caveReturnEdge(World w,WanderController nav,CaveCell from,CaveCell to,long now){
        return caveReturnAvoid.getOrDefault(new ReturnEdge(from,to),0L)<=now
                &&caveStand(to.at(w),nav)&&nav.mineEdge(from.at(w),to.at(w));
    }
    private List<CaveCell> caveReturnNeighbors(World w,WanderController nav,CaveCell from,long now){
        List<CaveCell> out=new ArrayList<>(12);
        for(int[] d:SIDES)for(int dy:new int[]{0,1,-1}){
            CaveCell to=new CaveCell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
            if(caveReturnEdge(w,nav,from,to,now))out.add(to);
        }
        return out;
    }
    private boolean advanceCaveReturn(Mannequin body,WanderController nav,CaveCell from,CaveCell to,long now){
        World w=body.getWorld();
        if(!caveReturnEdge(w,nav,from,to,now)||!nav.mineReturnStep(body,to.at(w))){
            rejectCaveReturn(from,to,now);return false;
        }
        // Centering and movement cooldown are not actual route progress.
        if(CaveCell.of(body.getLocation()).equals(to)){
            caveReturnSteps++;caveReturnBlocker="none";caveReturnRetry=0;caveReturnFailuresConsecutive=0;
            if(!caveReturnRoute.isEmpty()&&caveReturnRoute.peekFirst().equals(to)){
                caveReturnRoute.removeFirst();
                if(caveReturnRoute.isEmpty()){caveReturnArrivals++;caveReturnGoal=-1;}
            }
        }
        return true;
    }
    private int verifiedExitStair(CaveCell cell,World w,WanderController nav){
        if(shaft==null||cavePortal==null)return -1;
        int dx=cell.x()-shaft.x(),dz=cell.z()-shaft.z(),n=dx*shaft.dx()+dz*shaft.dz();
        if(n<0||n>cavePortal.step()||n>shaft.limit(w)||dx!=n*shaft.dx()||dz!=n*shaft.dz()
                ||cell.y()!=shaft.y()-shaft.slope()*n||!loaded(w,cell.x(),cell.y(),cell.z()))return -1;
        return (n==0?nav.canStand(cell.at(w)):readyStep(shaft,n,w,nav))?n:-1;
    }
    private boolean returnCave(Mannequin body,WanderController nav,boolean complete){
        if(cavePortal==null||cavePath.isEmpty())return false;
        int index=branchIndex(body.getLocation());
        if(index==0){finishCave(complete);caveMessage(nav,"back at main staircase");return true;}
        long now=System.currentTimeMillis();World w=body.getWorld();CaveCell from=CaveCell.of(body.getLocation());
        if(!cavePortal.equals(caveReturnPortal)){
            clearCaveReturn();caveReturnPortal=cavePortal;caveReturnCeiling=cavePath.size();
        }
        if(index>=0)caveReturnCeiling=Math.min(caveReturnCeiling,index);
        caveReturnAvoid.entrySet().removeIf(e->e.getValue()<=now);
        // Keep the entire verified bypass, even across unmapped intermediate cells.
        if(!caveReturnRoute.isEmpty()){
            CaveCell next=caveReturnRoute.peekFirst();
            if(from.equals(next)){caveReturnRoute.removeFirst();if(caveReturnRoute.isEmpty()){caveReturnArrivals++;caveReturnGoal=-1;}return true;}
            if(advanceCaveReturn(body,nav,from,next,now)){
                caveMessage(nav,"following committed cave exit detour");return true;
            }
            caveMessage(nav,"cave detour changed; replanning after cooldown");return true;
        }
        if(now<caveReturnRetry){caveMessage(nav,"resting blocked cave exit before resurvey");return true;}
        if(index>0&&index==caveReturnCeiling){
            CaveCell next=cavePath.get(index-1);
            if(caveReturnEdge(w,nav,from,next,now)&&advanceCaveReturn(body,nav,from,next,now)){
                caveMessage(nav,"retracing saved cave route "+index);return true;
            }
        }
        caveReturnPlans++;
        List<CaveCell> plan=CaveReturnPlanner.find(from,caveReturnCeiling,
                cavePath::indexOf,c->caveReturnNeighbors(w,nav,c,now));
        if(plan.isEmpty()&&index<0&&caveReturnCeiling<cavePath.size()){
            // A displaced body may rejoin its last confirmed point once;
            // it must not choose a later point as a successful return.
            plan=CaveReturnPlanner.find(from,caveReturnCeiling+1,
                    cavePath::indexOf,c->caveReturnNeighbors(w,nav,c,now));
        }
        if(plan.isEmpty()&&caveReturnFailuresConsecutive>=2){
            // The old branch may be cut off while another connection to
            // the main staircase is open. Search the same bounded dry,
            // reversible graph for a genuinely earlier shaft landing.
            plan=CaveReturnPlanner.find(from,cavePortal.step()+1,
                    c->verifiedExitStair(c,w,nav),c->caveReturnNeighbors(w,nav,c,now));
            if(!plan.isEmpty()){
                returning=true;caveReturning=true;endSupply("alternate verified shaft exit");
                alternateShaftReturns++;dirty=true;save();
            }
        }
        if(!plan.isEmpty()){
            caveReturnRoute.addAll(plan);caveReturnGoal=cavePath.indexOf(plan.getLast());
            caveReturnBlocker="none";
            advanceCaveReturn(body,nav,from,caveReturnRoute.peekFirst(),now);
            caveMessage(nav,"following committed cave exit detour");return true;
        }
        caveReturnFailuresConsecutive++;
        caveReturnRetry=now+SupplyPolicy.caveRetryDelay(caveReturnFailuresConsecutive);
        caveReturnBlocker="no verified earlier cave cell reachable";
        if(index>0){
            Location next=cavePath.get(index-1).at(w);
            if(loaded(w,next.getBlockX(),next.getBlockY(),next.getBlockZ())){
                Block feet=next.getBlock();
                caveReturnBlocker+="; next feet="+feet.getType()+", floor="+feet.getRelative(0,-1,0).getType()
                        +", head="+feet.getRelative(0,1,0).getType();
            }else caveReturnBlocker+="; next chunk unloaded";
        }
        // Do not hand movement back to a surface job while still in the cave.
        // Eating is independent of navigation. The next survey checks terrain again.
        caveMessage(nav,"cave return obstructed; waiting for safe exit resurvey");return true;
    }
    private int caveLightSupports,alternateCaveLights;
    private int darkSteps,darkRelights,darkRetreats;
    private CaveCell checkedDark;
    private final Map<String,Integer> torchRejects=new java.util.LinkedHashMap<>();
    private boolean rejectTorch(String reason){
        torchRejects.merge(reason,1,Integer::sum);
        return false;
    }
    // Never infer a safe retreat from a saved route alone.
    private int darkDistance(Location here,WanderController nav,int index){
        World w=here.getWorld();
        Location current=here;
        for(int d=0;d<=UndergroundSurveyPolicy.DARK_LIMIT&&index>=d;d++){
            if(current.getBlock().getLightFromBlocks()>=MIN_LIGHT)return d;
            if(index==d||d==UndergroundSurveyPolicy.DARK_LIMIT)break;
            CaveCell prev=cavePath.get(index-d-1);
            if(!loaded(w,prev.x(),prev.y(),prev.z()))break;
            Location back=prev.at(w);
            if(!caveStand(back,nav)||!nav.mineEdge(current,back)||outpostDanger(back,1))break;
            current=back;
        }
        return -1;
    }
    private boolean allowDarkStep(Mannequin body,WanderController nav,Backpack bag,Location here,Location q,int index){
        if(returning||caveReturning||deepBacktrack>=0||!deepMode||index<0||index>=DEEP_ROUTE_LIMIT
                ||!cavePath.get(index).equals(CaveCell.of(here))||cavePath.subList(0,index+1).contains(CaveCell.of(q)))return false;
        if(!globallyKnown(q))rememberLead(cavePortal,CaveCell.of(q));
        return UndergroundSurveyPolicy.allowDark(darkDistance(here,nav,index),bag.count(Material.TORCH),
                caveStand(here,nav)&&caveStand(q,nav)&&nav.mineEdge(here,q),
                outpostDanger(here,1)||outpostDanger(q,1)||caveOccupied(body,q.getBlock()));
    }
    private boolean checkDarkArrival(Mannequin body,WanderController nav,Backpack bag,Location here,int index){
        if(index==0||deepBacktrack>=0||here.getBlock().getLightFromBlocks()>=MIN_LIGHT){
            checkedDark=null;return false;
        }
        if(System.currentTimeMillis()<nextEdit)return true;
        int distance=darkDistance(here,nav,index);
        if(distance>0&&bag.count(Material.TORCH)>5&&!outpostDanger(here,1)){
            CaveCell current=CaveCell.of(here);
            if(!current.equals(checkedDark)){
                checkedDark=current;darkSteps++;
                String material=here.getBlock().getType().name();
                if(darkFooting.size()<12||darkFooting.containsKey(material))darkFooting.merge(material,1,Integer::sum);
                if(mountCaveLight(body,nav,bag,here.getBlock())){
                    darkRelights++;return true;
                }
            }
            // Reaching a dark cell is not a successful relight. Keep other approaches open.
            Location previous=cavePath.get(index-1).at(here.getWorld());
            if(!lightBlocked(previous,here)){missLight(previous,here);darkDeferrals++;}
            if(distance<UndergroundSurveyPolicy.DARK_LIMIT)return false;
        }
        // A failed approach says nothing about an objective farther down this route.
        if(spatialGoal!=null){noteTargetMiss("dark approach blocked");spatialGoal=null;spatialState="dark approach blocked; retain objective";}
        darkRetreats++;deepUncertain=true;caveComplete=false;caveReturning=true;
        caveMessage(nav,"dark approach limit or unsafe exit; retracing verified route");return true;
    }
    private int wallLights,lightRejects,coverLights,darkDeferrals;
    private String lastTorchTarget="none",lastTorchResult="none";
    private final Map<String,Integer> darkFooting=new java.util.LinkedHashMap<>();
    private record TorchMount(Block slot,BlockData data,boolean ownFeet) {}

    private CaveLighting.Space lightSpace(Block origin,CaveLighting.Offset offset){
        World w=origin.getWorld();
        int x=origin.getX()+offset.x(),y=origin.getY()+offset.y(),z=origin.getZ()+offset.z();
        if(!loaded(w,x,y,z))return CaveLighting.Space.BLOCKED;
        Block b=w.getBlockAt(x,y,z);
        Material type=b.getType();
        if(type.isAir())return CaveLighting.Space.AIR;
        if(!b.isPassable()||!dry(b))return CaveLighting.Space.BLOCKED;
        boolean tallBase=type==Material.TALL_GRASS&&b.getBlockData() instanceof Bisected grass
                &&grass.getHalf()==Bisected.Half.BOTTOM;
        return CaveLighting.surface(type.name(),b.isReplaceable(),tallBase);
    }

    private TorchMount rejectedMount(String reason){
        rejectTorch(reason);return null;
    }
    private TorchMount findMount(Mannequin body,WanderController nav,Block slot){
        if(slot.getLightFromBlocks()>=12)return rejectedMount("already bright");
        if(!nav.mineEditAllowed(slot))return rejectedMount("protected or unsafe");
        if(!slot.getWorld().getWorldBorder().isInside(slot.getLocation().add(.5,.5,.5)))return rejectedMount("border");
        BlockData data=supportedTorch(nav,slot);
        if(data==null)return rejectedMount("no usable support");
        if(!nav.torchVisible(body.getEyeLocation(),slot))return rejectedMount("sight or reach");
        if(!slot.getType().isAir()&&outpostDanger(slot.getLocation(),1))return rejectedMount("unsafe cover");
        boolean own=slot.equals(body.getLocation().getBlock());
        if(own&&(!nav.mineBudgetAvailable()||!caveStand(body.getLocation(),nav)))return rejectedMount("stand or budget");
        // A torch occupies one cell. Only a paired plant also changes the cell above.
        BoundingBox box=BoundingBox.of(slot);
        if(slot.getType()==Material.TALL_GRASS){
            Block top=slot.getRelative(0,1,0);
            if(top.getType()!=Material.TALL_GRASS||!(top.getBlockData() instanceof Bisected grass)
                    ||grass.getHalf()!=Bisected.Half.TOP||!dry(top)||!top.isPassable()||!nav.mineEditAllowed(top))
                return rejectedMount("unpaired or protected grass");
            box=box.union(BoundingBox.of(top));
        }
        if(!own&&body.getBoundingBox().overlaps(box))return rejectedMount("self");
        for(var e:slot.getWorld().getNearbyEntities(box))
            if(e instanceof LivingEntity&&!e.getUniqueId().equals(body.getUniqueId()))return rejectedMount("entity");

        return new TorchMount(slot,data,own);
    }

    private BlockData supportedTorch(WanderController nav,Block slot){
        Block floor=slot.getRelative(0,-1,0);
        if(floor.getType().isSolid()&&dry(floor)&&!floor.getType().hasGravity()){
            var torch=Material.TORCH.createBlockData();
            if(torch.isSupported(slot))return torch;
            rejectTorch("unsupported floor");
        }
        for(int[] side:SIDES){
            int x=slot.getX()+side[0],z=slot.getZ()+side[1];
            if(!loaded(slot.getWorld(),x,slot.getY(),z))continue;
            Block wall=slot.getRelative(side[0],0,side[1]);
            if(!wall.getType().isSolid()||wall.getType().hasGravity()||!dry(wall)||!nav.mineEditAllowed(wall))continue;
            var torch=(org.bukkit.block.data.Directional)Material.WALL_TORCH.createBlockData();
            torch.setFacing(wall.getFace(slot));
            if(torch.isSupported(slot))return torch;
            rejectTorch("unsupported wall");
        }
        return null;
    }

    private boolean mountCaveLight(Mannequin body,WanderController nav,Backpack bag,Block target){
        lastTorchTarget=target.getType().name()+" over "+target.getRelative(0,-1,0).getType().name()
                +" at light "+target.getLightFromBlocks();
        if(!CaveLighting.canSpend(bag.count(Material.TORCH),deepMode)){
            lastTorchResult="torch reserve";return rejectTorch(lastTorchResult);
        }
        TorchMount mount=CaveLighting.find(o->lightSpace(target,o),
                o->findMount(body,nav,target.getRelative(o.x(),o.y(),o.z())));
        if(mount==null){
            lightRejects++;lastTorchResult="no supported visible slot";return false;
        }
        Block slot=mount.slot();
        Material original=slot.getType();
        if(!bag.consumePlain(Material.TORCH,1)){
            lastTorchResult="inventory rejected";return rejectTorch(lastTorchResult);
        }
        slot.setBlockData(mount.data(),true);
        nextEdit=System.currentTimeMillis()+700;
        if(slot.getType()!=mount.data().getMaterial()){
            lastTorchResult="placement failed";return rejectTorch(lastTorchResult);
        }
        if(!original.isAir())coverLights++;
        if(mount.ownFeet()){standLights++;nav.countMineEdit();}
        if(slot.getType()==Material.WALL_TORCH)wallLights++;
        if(!target.equals(slot))alternateCaveLights++;
        lastTorchResult=slot.getType().name()+" in "+original.name();
        lit++;caveLights++;body.swingMainHand();caveMessage(nav,"lighting cave: "+lastTorchResult);
        return true;
    }
    private boolean caveLight(Mannequin body,WanderController nav,Backpack bag,Location q){
        if(q.getBlock().getLightFromBlocks()>=MIN_LIGHT)return false;
        Block b=q.getBlock();
        if(bag.count(Material.TORCH)==0){
            Material fuel=bag.count(Material.COAL)>0?Material.COAL:Material.CHARCOAL;
            if(!bag.craft(Map.of(fuel,1,Material.STICK,1),new ItemStack(Material.TORCH,4)))return false;
            caveMessage(nav,"crafting cave torches");return true;
        }
        if(mountCaveLight(body,nav,bag,b))return true;
        // A pedestal needs both a spendable torch and a separate terrain edit.
        if(!CaveLighting.canSpend(bag.count(Material.TORCH),deepMode)
                ||!nav.mineBudgetAvailable()||System.currentTimeMillis()<nextEdit)return false;
        World w=q.getWorld();
        for(int[] d:SIDES){
            Location p=q.clone().add(d[0],0,d[1]);
            if(!loaded(w,p.getBlockX(),p.getBlockY(),p.getBlockZ()))continue;
            Block base=p.getBlock(),top=base.getRelative(0,1,0);
            if(!top.getType().isAir()||!nav.mineEditAllowed(top)||!nav.roofPlacementVisible(body.getEyeLocation(),top)
                    ||!accessSupportPossible(base,nav,bag)||!nav.roofPlacementVisible(body.getEyeLocation(),base)
                    ||caveProtected(base.getLocation())||protectRoute(base.getLocation())||caveOccupied(body,base))continue;
            // Do not obstruct an existing walkable cell or its headroom.
            if(nav.canStand(p)||nav.canStand(p.clone().add(0,-1,0)))continue;
            Material material=oreSupport(bag);
            if(material==null||!bag.consumePlain(material,1))continue;
            base.setType(material,false);nav.countMineEdit();nav.groundsEdited(base);supportedFloors++;caveLightSupports++;
            nextEdit=System.currentTimeMillis()+700;body.swingMainHand();caveMessage(nav,"building cave torch support");return true;
        }
        return false;
    }
    private boolean caveCut(Mannequin body,WanderController nav,Backpack bag,Block block,boolean tunnel){
        Material type=block.getType(),pick=pick(bag,type);
        boolean supported=!tunnel&&ore(type)&&needsOreSupport(body,block);
        Material replacement=supported?oreSupport(bag):null;
        if(pick==null||!rock(type)||!visible(body.getEyeLocation(),block)||(supported?oreBlockOccupied(body,block):caveOccupied(body,block))
                ||(supported?!replaceableOre(block,body,nav,bag):caveProtected(block.getLocation())||protectRoute(block.getLocation())||!safeCut(block,nav,bag)))return false;
        long now=System.currentTimeMillis();if(now<nextEdit)return true;
        if(!block.getLocation().equals(workBlock)||workType!=type){workBlock=block.getLocation();workType=type;work=0;}
        Location look=body.getLocation().setDirection(block.getLocation().add(.5,.5,.5).toVector().subtract(body.getEyeLocation().toVector()));
        body.setRotation(look.getYaw(),look.getPitch());
        caveMessage(nav,(tunnel?"excavating horizontal tunnel ":"collecting visible cave ore ")+type);
        if(work%8==0)body.swingMainHand();
        if(++work<(pick==Material.WOODEN_PICKAXE?35:18))return true;
        if(!bag.useToolAll(pick,new ArrayList<>(block.getDrops(bag.tool(pick))),replacement)){
            if(ore(type))rememberOre(block);
            returning=true;caveReturning=cavePortal!=null;returnReason="mined drops or support cannot fit; unload and restock";return true;
        }
        int relativeY=block.getY()-body.getLocation().getBlockY();
        block.setType(replacement==null?Material.AIR:replacement,replacement==null);
        if(replacement!=null){supportedFloors++;nav.groundsEdited(block);}
        body.swingMainHand();mined++;tripCuts++;if(tunnel)caveTunnelCuts++;
        if(ore(type)){
            if(spatialGoal!=null&&(spatialGoal.kind()==SpatialKind.ORE||spatialGoal.kind()==SpatialKind.VEIN)
                    &&spatialGoal.target().equals(CaveCell.of(block.getLocation()))){
                if(spatialGoal.kind()==SpatialKind.VEIN){veinHarvests++;prospectState="verified vein harvested";}
                spatialGoal=null;spatialArrivals++;spatialOreCuts++;spatialState="remembered ore harvested";
            }
            minedOreTypes.merge(type,1,Integer::sum);
            forgetOre(block);caveOreCuts++;wallOres++;if(deepMode)deepOreCuts++;
            if(relativeY<0)floorOreCuts++;else if(relativeY>=2)ceilingOreCuts++;
            if(type==Material.DIAMOND_ORE||type==Material.DEEPSLATE_DIAMOND_ORE)diamondOreCuts++;
            oreState="collected "+type.name()+(replacement==null?"":"; replaced with "+replacement.name());
        }
        nav.penTerrainChanged();nextEdit=now+700;interrupt();return true;
    }
    private static int oreValue(Material m){return switch(m){case DIAMOND_ORE,DEEPSLATE_DIAMOND_ORE->45;case EMERALD_ORE,DEEPSLATE_EMERALD_ORE->24;case IRON_ORE,DEEPSLATE_IRON_ORE->18;case GOLD_ORE,DEEPSLATE_GOLD_ORE->12;case COAL_ORE,DEEPSLATE_COAL_ORE->9;default->3;};}
    // Observe at a distance, but keep the existing three-block working reach.
    // The wider scan is throttled and records only ores hit by a real ray.
    private void surveyDistantOres(Mannequin body){
        long now=System.currentTimeMillis();if(cavePortal==null||(!deepMode&&!productiveGallery)||now<nextDistantOreScan)return;
        nextDistantOreScan=now+1000;
        Location here=body.getLocation(),eye=body.getEyeLocation();World w=body.getWorld();
        var known=rememberedOres.computeIfAbsent(cavePortal,p->new java.util.LinkedHashSet<>());
        for(int dx=-7;dx<=7;dx++)for(int dz=-7;dz<=7;dz++)for(int dy=-4;dy<=5;dy++){
            int x=here.getBlockX()+dx,y=here.getBlockY()+dy,z=here.getBlockZ()+dz;
            if(!loaded(w,x,y,z))continue;
            Block b=w.getBlockAt(x,y,z);if(!ore(b.getType())||!visibleWithin(eye,b,7))continue;
            CaveCell c=CaveCell.of(b.getLocation());if(known.contains(c))continue;
            if(known.size()<ORE_MEMORY_LIMIT&&known.add(c)){distantOresSeen++;dirty=true;}
        }
        if(known.isEmpty())rememberedOres.remove(cavePortal);
    }
    // Known cells are valid transit. Keep the entire walk and validate the exit
    // before setting off, then check every edge again at the time of movement.
    private boolean planOreWalk(Location here,WanderController nav,Backpack bag){
        long now=System.currentTimeMillis();
        if(now<nextOreWalk||cavePortal==null||spatialGoal!=null||!localSurveyRoute.isEmpty())return false;
        nextOreWalk=now+1500;
        World w=here.getWorld();
        List<Block> targets=new ArrayList<>();
        for(CaveCell c:activeOreCells(cavePortal)){
            if(c.at(w).distanceSquared(here)>100||!loaded(w,c.x(),c.y(),c.z())||!spatialReady(w,SpatialKind.ORE,c))continue;
            Block b=c.at(w).getBlock();
            if(ore(b.getType())&&pick(bag,b.getType())!=null&&!fatalNearby(b.getLocation()))targets.add(b);
        }
        if(targets.isEmpty())return false;
        targets.sort(java.util.Comparator.comparingDouble(b->b.getLocation().distanceSquared(here)-oreValue(b.getType())));
        var walk=OreSurvey.approach(CaveCell.of(here),cell->{
            var neighbours=new ArrayList<CaveCell>();
            Location from=cell.at(w);
            for(int[] d:SIDES)for(int dy:new int[]{0,-1,1}){
                Location q=from.clone().add(d[0],dy,d[1]);CaveCell next=CaveCell.of(q);
                if(!loaded(w,next.x(),next.y(),next.z())||routeOf(shaft,q,frontier)||fatalNearby(q)
                        ||lightBlocked(from,q)||frontierDeferred(cavePortal,next)||!spatialReady(w,SpatialKind.FRONTIER,next)
                        ||bottomMode()&&(bottomDeferred.containsKey(next)||next.y()<SupplyPolicy.mineFloor(w.getMinHeight()))
                        ||!caveStand(q,nav)||!nav.mineEdge(from,q))continue;
                neighbours.add(next);
            }
            return neighbours;
        },cell->{
            Location stand=cell.at(w);
            // Rank/filter relative to this proposed stand, not only the
            // original start. Out-of-reach ores must not use the six checks.
            for(Block b:OreSurvey.reachableBatch(targets,
                    b->OreSurvey.inRange(b.getX()-cell.x(),b.getY()-cell.y()+.5-1.62,b.getZ()-cell.z(),3),
                    java.util.Comparator.comparingDouble(b->b.getLocation().distanceSquared(stand)-oreValue(b.getType())),6)){
                if(oreStand(stand,b,nav,bag))return CaveCell.of(b.getLocation());
            }
            return null;
        });
        if(walk==null)return false;
        var exit=new ArrayList<>(cavePath);
        for(CaveCell c:walk.steps())if(!UndergroundSurveyPolicy.extendExit(exit,c,DEEP_ROUTE_LIMIT+1))return false;
        localSurveyRoute.addAll(walk.steps());localSurveyTarget=walk.steps().getLast();walkOre=walk.ore();
        localSurveyPlans++;oreDetours++;localSurveyState="walking to verified ore stand";return true;
    }
    // The departure planner sees only the old mapped graph. When physically
    // exploring a new branch, give its verified endpoint a bounded chance
    // to reach confirmed ore before walking all the way back.
    private boolean planLocalVein(Location here,WanderController nav,Backpack bag,int index){
        long now=System.currentTimeMillis();
        if(cavePortal==null||!deepMode||spatialGoal!=null||index<=0||index!=cavePath.size()-1
                ||now<nextLocalVeinProbe||!prospectKit(bag)||accessRepairExpedition)return false;
        nextLocalVeinProbe=now+5000;
        World world=here.getWorld();CaveCell stand=CaveCell.of(here);int remaining=DEEP_ROUTE_LIMIT-index;
        var candidates=new ArrayList<VeinKey>();
        for(CaveCell oreCell:activeOreCells(cavePortal)){
            if(!VeinRoute.candidate(oreCell.x()-stand.x(),oreCell.y()-stand.y(),oreCell.z()-stand.z(),remaining)
                    ||!loaded(world,oreCell.x(),oreCell.y(),oreCell.z())||!spatialReady(world,SpatialKind.VEIN,oreCell)
                    ||!spatialReady(world,SpatialKind.ORE,oreCell))continue;
            Block target=oreCell.at(world).getBlock();
            var key=new VeinKey(world.getUID(),cavePortal,stand,oreCell);
            if(ore(target.getType())&&pick(bag,target.getType())!=null&&veinRetryReady(key,now))
                candidates.add(key);
        }
        candidates.sort(veinRotation.priority(key->oreValue(key.ore().at(world).getBlock().getType())));
        if(candidates.isEmpty())return false;
        var parent=new java.util.HashMap<CaveCell,CaveCell>();
        for(int i=0;i<cavePath.size();i++)parent.put(cavePath.get(i),cavePath.get(Math.max(0,i-1)));
        int attempted=0;
        for(var key:candidates){
            if(!veinRetryReady(key,now))continue;
            if(attempted++>=2)break;
            veinRotation.attempted(key);veinScheduled++;localVeinChecks++;
            var budget=new VeinRoute.Budget(MaterialEconomy.supportCount(bag),bridges.available(now));
            var path=veinApproach(cavePortal,here,key.ore().at(world).getBlock(),nav,bag,remaining,budget,parent,stand);
            if(budget.exhausted())veinBudgetStops++;
            if(path.isEmpty())continue;
            beginPlan(world,new SurveyPlan(new SpatialGoal(SpatialKind.VEIN,stand,key.ore(),path),List.copyOf(cavePath)));
            localVeinPlans++;prospectState="selected vein access from physically reached frontier";return true;
        }
        return false;
    }
    private Block caveOre(Mannequin body,WanderController nav,Backpack bag){
        surveyDistantOres(body);
        Location here=body.getLocation(),eye=body.getEyeLocation();World w=body.getWorld();Block best=null;double score=Double.POSITIVE_INFINITY;
        for(OreSurvey.Offset offset:OreSurvey.REACH){
            int x=here.getBlockX()+offset.x(),y=here.getBlockY()+offset.y(),z=here.getBlockZ()+offset.z();
            if(!loaded(w,x,y,z))continue;
            Block b=w.getBlockAt(x,y,z);
            if(!ore(b.getType())||!visible(eye,b))continue;
            rememberOre(b);
            if(pick(bag,b.getType())==null||!canHarvestOre(body,nav,bag,b))continue;
            double distance=eye.distanceSquared(b.getLocation().add(.5,.5,.5))-oreValue(b.getType());
            if(b.getLocation().equals(workBlock))distance-=100;
            if(distance<score){best=b;score=distance;}
        }
        return best;
    }
    // mineStep also returns true when centering or waiting for movement cooldown.
    private boolean recordArrival(Mannequin body,CaveCell target){
        if(!target.equals(CaveCell.of(body.getLocation())))return false;
        cavePath.add(target);
        rememberDepth(target.y());
        return true;
    }
    private Map<Location,Integer> galleryOreDirections(Location here,List<Location> choices,Backpack bag){
        Map<Location,Integer> result=new java.util.HashMap<>();
        if(cavePortal==null||choices.isEmpty())return result;
        World world=here.getWorld();
        for(CaveCell cell:activeOreCells(cavePortal)){
            int dx=cell.x()-here.getBlockX(),dy=cell.y()-here.getBlockY(),dz=cell.z()-here.getBlockZ();
            if(Math.abs(dx)+Math.abs(dz)>8||dy<0||dy>1||!loaded(world,cell.x(),cell.y(),cell.z()))continue;
            Block oreBlock=cell.at(world).getBlock();
            if(!ore(oreBlock.getType())||pick(bag,oreBlock.getType())==null||fatalNearby(oreBlock.getLocation())||nearLandmark(oreBlock.getLocation()))continue;
            for(Location q:choices){
                int score=SupplyPolicy.galleryOreDirectionScore(dx,dy,dz,q.getBlockX()-here.getBlockX(),q.getBlockZ()-here.getBlockZ(),oreValue(oreBlock.getType()));
                if(score>0)result.merge(q,score,Math::max);
            }
        }
        return result;
    }
    private boolean caveTick(Mannequin body,WanderController nav,Backpack bag,Location home){
        int index=branchIndex(body.getLocation());World w=body.getWorld();
        if(index<0)return false;
        if(caveReturning)return returnCave(body,nav,caveComplete);
        if(deepMode)return deepCaveTick(body,nav,bag,index);
        Location here=cavePath.get(index).at(w);
        if(body.getLocation().distanceSquared(here)>.0001)return nav.treeStep(body,here);
        if(index<cavePath.size()-1){
            Location next=cavePath.get(index+1).at(w);
            if(caveStand(next,nav)&&nav.mineEdge(here,next)){
                if(next.getBlock().getLightFromBlocks()<MIN_LIGHT){if(System.currentTimeMillis()<nextEdit)return true;if(caveLight(body,nav,bag,next))return true;}
                else if(nav.mineStep(body,next)){if(caveProject&&branchIndex(body.getLocation())==index+1)projectRevisitSteps++;caveMessage(nav,"following saved side passage");return true;}
            }
            caveReturning=true;return true;
        }
        if(index>0){
            Block ore=caveOre(body,nav,bag);
            if(ore!=null&&caveCut(body,nav,bag,ore,false))return true;
        }
        int limit=caveProject?projectLimit:caveExtending?EXTENDED_RANGE:caveDig?TUNNEL_RANGE:CAVE_RANGE;
        if(index>=limit){caveReturning=true;caveComplete=true;return true;}
        List<Location> choices=new ArrayList<>();
        if(index==0||caveDig&&!caveProject)choices.add(firstSide(cavePortal,w).add(portalDx(cavePortal)*index,0,portalDz(cavePortal)*index));
        else if(productiveGallery&&activeSpurFace!=null&&index==projectStartLength){
            // Take the checked face only. Both cuts and the actual step still
            // pass the live safety checks below, including after a partial cut.
            choices.add(activeSpurFace.at(w));
        }
        else if(productiveGallery){
            // Straight galleries can hit a protected cavern or unsafe face
            // after just one column. Try forward, then either perpendicular
            // natural face, never cut back into the existing exit.
            CaveCell prev=cavePath.get(index-1);
            for(int[] d:SupplyPolicy.galleryDirections(here.getBlockX()-prev.x(),here.getBlockZ()-prev.z()))
                choices.add(here.clone().add(d[0],0,d[1]));
        }
        else for(int[] d:SIDES)choices.add(here.clone().add(d[0],0,d[1]));
        choices.removeIf(q->!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())
                ||productiveGallery&&(globallyKnown(q)||protectRoute(q)));
        Map<Location,Integer> oreDirections=productiveGallery?galleryOreDirections(here,choices,bag):Map.of();
        if(productiveGallery)choices.sort(java.util.Comparator.comparingInt((Location q)->oreDirections.getOrDefault(q,0)).reversed());
        else choices.sort(java.util.Comparator.comparingInt((Location q)->q.getBlock().getLightFromBlocks()).reversed());
        boolean temporary=false;
        for(Location q:choices){
            if(cavePath.contains(CaveCell.of(q))||caveProtected(q)||!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ()))continue;
            if(productiveGallery&&(nearLandmark(q)||fatalNearby(q)||structureAdjacent(q.getBlock())||structureAdjacent(q.getBlock().getRelative(0,1,0))))continue;
            if(!productiveGallery&&!caveStand(q,nav)&&repairFloor(body,nav,bag,q))return true;
            if(caveStand(q,nav)){
                if(q.getBlock().getLightFromBlocks()<MIN_LIGHT){
                    if(System.currentTimeMillis()<nextEdit)return true;
                    if(caveLight(body,nav,bag,q))return true;
                    temporary=true;continue;
                }
                // Validate both directions before recording any new cell.
                if(!nav.mineEdge(here,q))continue;
                if(nav.mineStep(body,q)){
                    if(!recordArrival(body,CaveCell.of(q)))return true;
                    if(activeSpurFace!=null&&visitedDeep(cavePortal).size()<DEEP_VISIT_LIMIT)
                        visitedDeep(cavePortal).add(CaveCell.of(q));
                    caveSteps++;if(caveProject)projectNewCells++;
                    if(oreDirections.getOrDefault(q,0)>0)galleryOreGuidedChoices++;
                    dirty=true;save();caveMessage(nav,"exploring illuminated horizontal passage");return true;
                }
                temporary=true;continue;
            }
        }
        // Prefer existing open passage. Only then try a safe natural rock
        // face; never cut an existing route, unsupported roof or liquid bank.
        if(caveDig||caveProject)for(Location q:choices){
            if(cavePath.contains(CaveCell.of(q))||caveProtected(q)||!tunnelCandidate(q,nav,bag))continue;
            if(productiveGallery){
                if(nearLandmark(q)||fatalNearby(q)||bag.count(Material.TORCH)<8||bag.usedSlots()>=25)continue;
                boolean safe=true;
                for(int h=0;h<2;h++){Block b=q.clone().add(0,h,0).getBlock();if(structureAdjacent(b)||!open(b)&&!naturalGalleryRock(b)&&!ore(b.getType()))safe=false;}
                if(!safe)continue;
            }
            for(int h=1;h>=0;h--){Block b=q.clone().add(0,h,0).getBlock();if(!open(b)&&caveCut(body,nav,bag,b,true))return true;}
            temporary=true;
        }
        caveReturning=true;caveComplete=!temporary;caveMessage(nav,temporary?"side passage deferred; returning safely":"side survey complete; returning to staircase");return true;
    }

    // Structure indicators are deliberately conservative: a hint is enough
    // to prefer exploration, but does not assert which generated structure it is.
    private static boolean structureMarker(Material m){
        String n=m.name();return n.contains("BRICK")||n.contains("DEEPSLATE_TILE")||n.contains("POLISHED_DEEPSLATE")
                ||n.equals("REINFORCED_DEEPSLATE")||n.endsWith("_STAIRS")||n.endsWith("_SLAB")||n.endsWith("_WALL")
                ||n.endsWith("_RAIL")||n.equals("RAIL")||n.endsWith("LANTERN")||n.endsWith("_PLANKS")
                ||n.endsWith("_FENCE")||n.endsWith("_FENCE_GATE")||n.endsWith("_DOOR")||n.endsWith("_TRAPDOOR")
                ||n.endsWith("_WOOL")||n.endsWith("_CARPET")||n.endsWith("CHEST")||n.equals("SPAWNER")
                ||n.equals("COBWEB")||n.contains("SCULK_SHRIEKER")||n.contains("SCULK_SENSOR");
    }
    private boolean nearLandmark(Location p){
        for(var e:deepLandmarks.entrySet())if(e.getKey().shaft().world().equals(p.getWorld().getUID())
                &&e.getValue().at(p.getWorld()).distanceSquared(p)<=144)return true;
        return false;
    }
    private boolean structureAdjacent(Block b){
        for(int[] d:FLUID_NEIGHBORS){int x=b.getX()+d[0],y=b.getY()+d[1],z=b.getZ()+d[2];
            if(loaded(b.getWorld(),x,y,z)&&structureMarker(b.getWorld().getBlockAt(x,y,z).getType()))return true;}
        return false;
    }
    private void observeDeepLandmark(Mannequin body,Location here){
        long now=System.currentTimeMillis();if(cavePortal==null||now<nextLandmarkScan||deepLandmarks.containsKey(cavePortal))return;
        nextLandmarkScan=now+1500;World w=here.getWorld();
        for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++)for(int dy=-3;dy<=4;dy++){
            Location pos=here.clone().add(dx,dy,dz);
            if(!loaded(w,pos.getBlockX(),pos.getBlockY(),pos.getBlockZ()))continue;
            Block b=pos.getBlock();
            if(structureMarker(b.getType())&&(pos.distanceSquared(here)<=4||visibleWithin(body.getEyeLocation(),b,7))){
                deepLandmarks.put(cavePortal,CaveCell.of(here));undergroundPolicy="structure-aware survey; preserve architecture";dirty=true;save();return;
            }
        }
    }
    private boolean surveyOnly(Location here){
        if(!bottomMode())return true;
        // The bottom-access job ends when the chosen depth is reached.
        // Keep this policy while backtracking and on later visits.
        return deepLandmarks.containsKey(cavePortal)||nearLandmark(here)
                ||here.getBlockY()<=SupplyPolicy.mineFloor(here.getWorld().getMinHeight())
                ||visitedDeep(cavePortal).stream().anyMatch(c->c.y()<=SupplyPolicy.mineFloor(here.getWorld().getMinHeight()));
    }

    // Optional kit, never a new requirement for departure. Pay real wood
    // only at a workbench and preserve six free inventory slots.
    private boolean prepareOutpostKit(Mannequin body,WanderController nav,Backpack bag,Location home,Woodwork woodwork){
        long now=System.currentTimeMillis();
        if(outpost!=null&&outpost.chest()!=null||bag.count(Material.CHEST)>0||now<nextOutpostPack)return false;
        if(outpostKitDeadline==0)outpostKitDeadline=now+30000;
        if(now>=outpostKitDeadline){outpostKitDeadline=0;nextOutpostPack=now+180000;outpostPackState="optional kit timed out; leave with safe travel kit";return false;}
        if(bag.usedSlots()>27-DEEP_FREE){outpostPackState="keep expedition free slots";return false;}
        if(IslandBuilder.plankCount(bag)<8){
            Material log=Woodwork.carried(bag,Woodwork.LOG_TYPES);
            if(log!=null){
                Material boards=Material.matchMaterial(log.name().replace("_LOG","_PLANKS"));
                if(boards!=null&&(bag.count(boards)>0||bag.count(log)==1||bag.usedSlots()<27-DEEP_FREE)
                        &&bag.craft(Map.of(log,1),new ItemStack(boards,4))){outpostPackState="made boards for underground cache";return true;}
            }
            if(nav.fetchBoards(body,bag,8)){outpostPackState="fetching stored boards for underground cache";return true;}
            if(bag.usedSlots()<27-DEEP_FREE&&woodwork.supplyTimber(body,nav,bag)){outpostPackState="gathering optional outpost timber";return true;}
            outpostPackState="no accessible spare wood; build stone alcove first";nextOutpostPack=now+60000;outpostKitDeadline=0;return false;
        }
        // At the slot limit, the recipe must actually free a board stack.
        if(bag.usedSlots()==27-DEEP_FREE){
            int remaining=8;boolean frees=false;
            for(Material m:Woodwork.BOARD_TYPES){
                int n=bag.count(m);if(n>0&&n<=remaining)frees=true;
                remaining-=Math.min(remaining,n);if(remaining==0)break;
            }
            if(!frees){outpostPackState="keep six free slots; optional chest deferred";return false;}
        }
        int access=nav.workshopAccess(body,bag);
        if(access==1){outpostPackState="approaching workbench for optional outpost chest";return true;}
        if(access!=2){nextOutpostPack=System.currentTimeMillis()+60000;return false;}
        var recipe=new java.util.EnumMap<Material,Integer>(Material.class);int left=8;
        for(Material m:Woodwork.BOARD_TYPES){int n=Math.min(left,bag.count(m));if(n>0)recipe.put(m,n);left-=n;if(left==0)break;}
        nextOutpostPack=System.currentTimeMillis()+60000;
        if(left==0&&bag.craft(recipe,new ItemStack(Material.CHEST))){outpostKitDeadline=0;outpostPackState="crafted real outpost chest";return true;}
        return false;
    }
    private boolean outpostDanger(Location here,int radius){
        World w=here.getWorld();
        for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++)for(int dy=-1;dy<=2;dy++){
            int x=here.getBlockX()+dx,y=here.getBlockY()+dy,z=here.getBlockZ()+dz;
            if(!loaded(w,x,y,z))return true;
            String name=w.getBlockAt(x,y,z).getType().name();
            if(name.equals("LAVA")||name.contains("SCULK_SHRIEKER")||name.contains("SCULK_SENSOR")
                    ||name.equals("SPAWNER")||name.equals("TRIAL_SPAWNER")||name.equals("MAGMA_BLOCK"))return true;
        }
        return fatalNearby(here);
    }
    private boolean visibleHazard(Location eye,Block b){
        if(b.getType()!=Material.LAVA)return visibleWithin(eye,b,7);
        var d=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(d.lengthSquared()<.001||d.lengthSquared()>49)return false;
        World w=b.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,d.clone().normalize(),d.length(),FluidCollisionMode.ALWAYS,true);
        return hit!=null&&b.equals(hit.getHitBlock());
    }
    private void observeUndergroundHazards(Mannequin body,Location here){
        long now=System.currentTimeMillis();if(now<nextHazardScan)return;
        nextHazardScan=now+2500;World w=here.getWorld();boolean changed=false;
        for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++)for(int dy=-3;dy<=3;dy++){
            int x=here.getBlockX()+dx,y=here.getBlockY()+dy,z=here.getBlockZ()+dz;
            if(!loaded(w,x,y,z))continue;
            Block b=w.getBlockAt(x,y,z);String m=b.getType().name();
            if(!(m.equals("LAVA")||m.contains("SCULK_SENSOR")||m.contains("SCULK_SHRIEKER")||m.equals("SPAWNER")||m.equals("TRIAL_SPAWNER")))continue;
            TravelCell key=travelCell(b.getLocation());
            if(undergroundHazards.containsKey(key)||!visibleHazard(body.getEyeLocation(),b))continue;
            if(undergroundHazards.size()>=256)undergroundHazards.remove(undergroundHazards.keySet().iterator().next());
            undergroundHazards.put(key,m);changed=true;
        }
        if(changed){dirty=true;save();}
    }
    // A one-exit dead-end niche is a furniture slot, not a corridor.
    // Reject all known return columns, adjacent existing chests, fluids,
    // unstable ceilings, occupied blocks and inaccessible placement rays.
    private boolean cacheSite(Location here,WanderController nav,Backpack bag){
        if(outpostDanger(here,3))return false;
        for(int[] d:SIDES){
            Location slot=here.clone().add(d[0],0,d[1]);
            if(!cacheRange(CaveCell.of(slot))||!loaded(slot.getWorld(),slot.getBlockX(),slot.getBlockY(),slot.getBlockZ()))continue;
            if(nicheShape(nav,here,slot)&&nav.roofPlacementVisible(here.clone().add(0,1.62,0),slot.getBlock()))return true;
            if(bag.usedSlots()<26&&pickLife(bag)>=DEEP_PICK_LIFE+2&&outpostWall(here,slot,nav,bag))return true;
        }
        return false;
    }
    private boolean outpostNiche(Mannequin body,WanderController nav,Location here,Location slot){
        return nicheShape(nav,here,slot)&&nav.roofPlacementVisible(body.getEyeLocation(),slot.getBlock())
                &&!caveOccupied(body,slot.getBlock());
    }
    private boolean nicheShape(WanderController nav,Location here,Location slot){
        World w=here.getWorld();Block b=slot.getBlock();
        if(!loaded(w,b.getX(),b.getY(),b.getZ())||!b.getType().isAir()
                ||!slot.clone().add(0,1,0).getBlock().getType().isAir()
                ||!caveStand(slot,nav)||!nav.mineEdge(here,slot)||protectRoute(slot)
                ||!nav.mineEditAllowed(b)||!w.getWorldBorder().isInside(slot)||structureAdjacent(b))return false;
        int exits=0;
        for(int[] d:SIDES)for(int dy:new int[]{0,-1,1}){
            Location q=slot.clone().add(d[0],dy,d[1]);
            if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ()))return false;
            if(q.getBlock().getType().name().endsWith("CHEST"))return false;
            if(caveStand(q,nav)&&nav.mineEdge(slot,q)){if(!CaveCell.of(q).equals(CaveCell.of(here)))return false;exits++;}
        }
        return exits==1;
    }
    // Natural wall alcove: one horizontal cell and two blocks high. The
    // floor, roof and all three non-entrance side columns remain intact.
    // Revalidate the whole envelope before each individual cut.
    private boolean outpostWall(Location here,Location slot,WanderController nav,Backpack bag){
        World w=here.getWorld();
        int dx=slot.getBlockX()-here.getBlockX(),dz=slot.getBlockZ()-here.getBlockZ();
        if(Math.abs(dx)+Math.abs(dz)!=1||slot.getBlockY()!=here.getBlockY()
                ||!loaded(w,slot.getBlockX(),slot.getBlockY(),slot.getBlockZ())||!w.getWorldBorder().isInside(slot))return false;
        Block bottom=slot.getBlock(),top=bottom.getRelative(0,1,0);
        if(protectRoute(slot)||globallyKnown(slot)||caveProtected(slot)||outpostDanger(slot,2)
                ||structureAdjacent(bottom)||structureAdjacent(top)||approachConstructionProtected(slot))return false;
        boolean floor=solid(bottom.getRelative(0,-1,0))&&dry(bottom.getRelative(0,-1,0));
        boolean roof=solid(top.getRelative(0,1,0))&&dry(top.getRelative(0,1,0));
        boolean closed=true;
        for(int[] d:SIDES){
            if(d[0]==-dx&&d[1]==-dz)continue;
            for(int y=0;y<2;y++){
                Block b=bottom.getRelative(d[0],y,d[1]);
                if(!loaded(w,b.getX(),b.getY(),b.getZ())||!solid(b)||!dry(b)||structureMarker(b.getType()))closed=false;
            }
        }
        boolean natural=true;
        for(Block b:List.of(bottom,top)){
            if(!b.getType().isAir()){
                // Deliberately narrower than general mining: no ore,
                // construction blocks or architecture-adjacent edits.
                if(!switch(b.getType()){case STONE,DEEPSLATE,ANDESITE,DIORITE,GRANITE,TUFF->true;default->false;}
                        ||pick(bag,b.getType())==null||!nav.mineEditAllowed(b)||structureAdjacent(b))natural=false;
            }
            for(int[] d:FLUID_NEIGHBORS){
                Block side=b.getRelative(d[0],d[1],d[2]);
                if(!loaded(w,side.getX(),side.getY(),side.getZ())||!dry(side))natural=false;
            }
        }
        return (!bottom.getType().isAir()||!top.getType().isAir())
                &&UndergroundOutpostPolicy.canExcavate(floor,roof,closed,natural,false,false);
    }
    private boolean excavateOutpost(Mannequin body,WanderController nav,Backpack bag,Location here,Location slot){
        if(!outpostWall(here,slot,nav,bag)||!nav.mineBudgetAvailable()||bag.usedSlots()>=26||pickLife(bag)<DEEP_PICK_LIFE+2)return false;
        for(Block b:List.of(slot.getBlock().getRelative(0,1,0),slot.getBlock())){
            if(b.getType().isAir()||!visible(body.getEyeLocation(),b)||caveOccupied(body,b))continue;
            Material tool=pick(bag,b.getType());
            if(tool==null||!bag.useToolAll(tool,new ArrayList<>(b.getDrops(bag.tool(tool)))))return false;
            b.setType(Material.AIR,true);nav.countMineEdit();nav.groundsEdited(b);nav.penTerrainChanged();
            body.swingMainHand();mined++;tripCuts++;outpostExcavated++;dirty=true;
            nextEdit=System.currentTimeMillis()+700;outpostHoldUntil=System.currentTimeMillis()+9000;
            outpostBuildDetail="excavated "+b.getX()+","+b.getY()+","+b.getZ()+" for furniture";
            outpostState="carving safe natural alcove";caveMessage(nav,outpostState);save();return true;
        }
        return false;
    }
    private boolean placeOutpostEquipment(Mannequin body,WanderController nav,Backpack bag,Location here,Location slot,Material m){
        if(!outpostNiche(body,nav,here,slot)||!nav.mineBudgetAvailable())return false;
        if(!bag.consumePlain(m,1)){
            if(m!=Material.FURNACE||!UndergroundOutpostPolicy.canSpendStone(MaterialEconomy.supportCount(bag),8)
                    ||!bag.has(Material.CRAFTING_TABLE))return false;
            var recipe=new java.util.EnumMap<Material,Integer>(Material.class);int left=8;
            for(Material stone:List.of(Material.COBBLESTONE,Material.COBBLED_DEEPSLATE)){
                int n=Math.min(left,bag.count(stone));if(n>0)recipe.put(stone,n);left-=n;
            }
            // The portable bench remains with the expedition; the standard
            // eight-block furnace recipe uses only cobblestone/deepslate.
            if(left!=0||!bag.craft(recipe,new ItemStack(Material.FURNACE))||!bag.consumePlain(Material.FURNACE,1))return false;
        }
        Block block=slot.getBlock();block.setType(m,false);
        if(m==Material.CHEST)StorageBrain.markNew(block);
        nav.countMineEdit();nav.groundsEdited(block);outpostPlaced++;nextEdit=System.currentTimeMillis()+700;
        outpostHoldUntil=System.currentTimeMillis()+9000;
        body.swingMainHand();return true;
    }
    private boolean outpostTick(Mannequin body,WanderController nav,Backpack bag,Location here,int index){
        long now=System.currentTimeMillis();World w=here.getWorld();CaveCell stand=CaveCell.of(here);
        if(index<1||(index<12&&outpost==null)||bag.foodReserve()<45||bag.count(Material.TORCH)<12)return false;
        boolean placingCache=spatialGoal!=null&&spatialGoal.kind()==SpatialKind.OUTPOST&&spatialGoal.stand().equals(stand);
        if(outpost!=null&&(!outpost.world().equals(w.getUID())||!outpost.stand().equals(stand)
                &&!(placingCache&&outpost.chest()==null&&cacheRange(stand))))return false;
        if(now<nextOutpostProbe||now<nextEdit)return outpost!=null&&now<outpostHoldUntil;
        nextOutpostProbe=now+2000;
        if(here.getBlock().getLightFromBlocks()<MIN_LIGHT)return false;
        if(outpostDanger(here,3)){outpostHazardRejects++;outpostState="candidate rejected: nearby fluid/hostile structure or unknown cells";return false;}
        var slots=new ArrayList<Location>();var walls=new ArrayList<Location>();int exits=0;
        Location previous=cavePath.get(index-1).at(w);
        if(caveStand(previous,nav)&&nav.mineEdge(here,previous))exits=1;
        for(int[] d:SIDES){
            Location q=here.clone().add(d[0],0,d[1]);
            if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ()))continue;
            if(placingCache&&outpost!=null&&!cacheRange(CaveCell.of(q)))continue;
            if(outpostNiche(body,nav,here,q))slots.add(q);
            else if(outpostWall(here,q,nav,bag))walls.add(q);
        }
        if(outpost==null){
            outpostCandidates++;outpostWallCandidates+=walls.size();
            if(!UndergroundOutpostPolicy.canBuild(here.getBlock().getLightFromBlocks(),exits,slots.size()+walls.size(),false)){
                outpostState="searching: no safe natural wall or equipment niche";return false;
            }
            outpost=new Outpost(w.getUID(),stand,null,null);dirty=true;save();
            outpostState="selected lit outpost "+stand.encode();
        }
        if(outpost.chest()!=null){
            Location chest=outpost.chest().at(w);
            if(loaded(w,chest.getBlockX(),chest.getBlockY(),chest.getBlockZ())&&StorageBrain.registered(chest)
                    &&visible(body.getEyeLocation(),chest.getBlock())&&chest.getBlock().getState() instanceof org.bukkit.block.Chest c){
                var inv=c.getBlockInventory();
                for(int j=0;j<inv.getSize();j++){
                    ItemStack s=inv.getItem(j);
                    if(s!=null&&s.getType()==Material.BREAD&&!s.hasItemMeta()&&UndergroundOutpostPolicy.canTakeFood(bag.foodReserve(),5)){
                        if(bag.add(new ItemStack(Material.BREAD,1))){
                            if(s.getAmount()==1)inv.setItem(j,null);else{s.setAmount(s.getAmount()-1);inv.setItem(j,s);}
                            outpostFoodWithdrawals++;outpostState="recovered one cached bread";return true;
                        }
                    }
                }
                if(UndergroundOutpostPolicy.canCacheFood(bag.foodReserve(),5)&&bag.count(Material.BREAD)>0){
                    for(int j=0;j<inv.getSize();j++){
                        ItemStack s=inv.getItem(j);
                        if(s!=null&&!s.getType().isAir()&&!(s.getType()==Material.BREAD&&!s.hasItemMeta()&&s.getAmount()<s.getMaxStackSize()))continue;
                        if(!bag.consumePlain(Material.BREAD,1))break;
                        if(s==null||s.getType().isAir())inv.setItem(j,new ItemStack(Material.BREAD,1));else{s.setAmount(s.getAmount()+1);inv.setItem(j,s);}
                        outpostFoodDeposits++;outpostState="cached spare bread; travel reserve preserved";return true;
                    }
                }
            }else outpostState="recorded chest missing, unloaded or not visible";
        }
        if(exits<1)return false;
        for(Location slot:slots){
            if(outpost.chest()==null&&bag.count(Material.CHEST)>0&&placeOutpostEquipment(body,nav,bag,here,slot,Material.CHEST)){
                outpost=new Outpost(w.getUID(),stand,CaveCell.of(slot),outpost.furnace());dirty=true;save();
                outpostState="placed marked underground cache";caveMessage(nav,outpostState);return true;
            }
            if(outpost.furnace()==null&&(outpost.chest()!=null||slots.size()+walls.size()>1||bag.count(Material.CHEST)==0)&&placeOutpostEquipment(body,nav,bag,here,slot,Material.FURNACE)){
                outpost=new Outpost(w.getUID(),stand,outpost.chest(),CaveCell.of(slot));dirty=true;save();
                outpostState="placed real underground furnace";caveMessage(nav,outpostState);return true;
            }
        }
        // Only carve enough for the missing fixtures, never a speculative tunnel.
        int needed=(outpost.chest()==null?1:0)+(outpost.furnace()==null?1:0);
        if(needed>slots.size()){
            for(Location wall:walls)if(excavateOutpost(body,nav,bag,here,wall))return true;
        }
        outpostHoldUntil=0;
        outpostBuildDetail="ready niches="+slots.size()+" candidate walls="+walls.size()+" missing fixtures="+needed;
        if(outpost.chest()==null)outpostState="lit waypoint; awaiting chest or additional safe niche";
        else outpostState="marked cache; furnace "+(outpost.furnace()==null?"pending":"placed");
        return false;
    }

    // Record visible structure points of interest without opening or editing
    // unknown containers. Only loaded blocks and real line of sight.
    private void observeUndergroundDiscoveries(Mannequin body,Location here){
        long now=System.currentTimeMillis();if(now<nextDiscoveryScan)return;
        nextDiscoveryScan=now+2000;World w=here.getWorld();
        for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++)for(int dy=-2;dy<=3;dy++){
            int x=here.getBlockX()+dx,y=here.getBlockY()+dy,z=here.getBlockZ()+dz;
            if(!loaded(w,x,y,z))continue;
            Block b=w.getBlockAt(x,y,z);String m=b.getType().name();
            if(!(m.endsWith("CHEST")||m.equals("BARREL")||m.equals("SPAWNER")||m.equals("TRIAL_SPAWNER")
                    ||m.equals("VAULT")||m.equals("SCULK_SHRIEKER")||m.equals("REINFORCED_DEEPSLATE")))continue;
            TravelCell key=travelCell(b.getLocation());
            if(undergroundDiscoveries.containsKey(key)||!visibleWithin(body.getEyeLocation(),b,7))continue;
            if(undergroundDiscoveries.size()>=64)undergroundDiscoveries.remove(undergroundDiscoveries.keySet().iterator().next());
            undergroundDiscoveries.put(key,m+"@"+key.cell().encode());
        }
    }
    // Search from the body, not the shaft anchor. Only already-known
    // reversible cells are transit; the first unknown cell is the goal.
    private boolean planLocalSurvey(Location here,WanderController nav){
        long now=System.currentTimeMillis();if(now<nextLocalSurvey)return false;
        nextLocalSurvey=now+1500;
        World w=here.getWorld();CaveCell start=CaveCell.of(here),best=null,bestParent=null;
        var parent=new java.util.HashMap<CaveCell,CaveCell>();
        var depth=new java.util.HashMap<CaveCell,Integer>();
        var pending=new java.util.ArrayDeque<CaveCell>();
        parent.put(start,start);depth.put(start,0);pending.add(start);
        int score=Integer.MIN_VALUE,scanned=0;
        while(!pending.isEmpty()&&scanned++<UndergroundSurveyPolicy.SEARCH_CELLS){
            CaveCell c=pending.removeFirst();int n=depth.get(c);
            if(n>=UndergroundSurveyPolicy.SEARCH_STEPS)continue;
            Location from=c.at(w);
            for(int[] d:SIDES)for(int dy:new int[]{0,-1,1}){
                Location q=from.clone().add(d[0],dy,d[1]);CaveCell next=CaveCell.of(q);
                if(parent.containsKey(next)||!loaded(w,next.x(),next.y(),next.z())||routeOf(shaft,q,frontier)
                        ||fatalNearby(q)||!caveStand(q,nav)||!nav.mineEdge(from,q))continue;
                if(lightBlocked(from,q))continue;
                if(globallyKnown(q)||visitedDeep(cavePortal).contains(next)||cavePath.contains(next)){
                    if(parent.size()>=UndergroundSurveyPolicy.SEARCH_CELLS)continue;
                    parent.put(next,c);depth.put(next,n+1);pending.addLast(next);continue;
                }
                if(frontierDeferred(cavePortal,next)||!spatialReady(w,SpatialKind.FRONTIER,next))continue;
                rememberLead(cavePortal,next);
                int value=UndergroundSurveyPolicy.score(n+1,q.getBlock().getLightFromBlocks()>=MIN_LIGHT,nearLandmark(q));
                if(value>score){best=next;bestParent=c;score=value;}
            }
        }
        if(best==null){localSurveyState="no nearby verified unvisited branch; ordinary return";return false;}
        var route=new ArrayList<CaveCell>();route.add(best);
        for(CaveCell c=bestParent;!c.equals(start);c=parent.get(c))route.add(c);
        java.util.Collections.reverse(route);
        var exit=new ArrayList<>(cavePath);
        for(CaveCell c:route)if(!UndergroundSurveyPolicy.extendExit(exit,c,DEEP_ROUTE_LIMIT+1)){
            localSurveyState="local branch exceeds verified exit length";return false;
        }
        localSurveyRoute.clear();localSurveyRoute.addAll(route);localSurveyTarget=best;
        localSurveyPlans++;localSurveyState="local unvisited target "+best.encode()+" via "+route.size()+" steps";return true;
    }
    private boolean failLocalSurvey(World w,String reason){
        if(walkOre!=null){
            nextOreWalk=System.currentTimeMillis()+15000;walkOre=null;
        }else if(localSurveyTarget!=null)deferSpatial(w,SpatialKind.FRONTIER,localSurveyTarget);
        localSurveyRoute.clear();localSurveyTarget=null;localSurveyFailures++;localSurveyState=reason;
        deepUncertain=true;return false;
    }
    private boolean followLocalSurvey(Mannequin body,WanderController nav,Backpack bag,Location here){
        if(localSurveyRoute.isEmpty())return false;
        World w=here.getWorld();CaveCell next=localSurveyRoute.peekFirst();Location q=next.at(w);
        if(!loaded(w,next.x(),next.y(),next.z())||fatalNearby(q)||!caveStand(q,nav)||!nav.mineEdge(here,q))
            return failLocalSurvey(w,"local edge changed; target deferred");
        if(q.getBlock().getLightFromBlocks()<MIN_LIGHT){
            if(System.currentTimeMillis()<nextEdit)return true;
            if(caveLight(body,nav,bag,q))return true;
            if(!allowDarkStep(body,nav,bag,here,q,cavePath.size()-1)){
                missLight(here,q);localSurveyTarget=null;
                return failLocalSurvey(w,"local lighting blocked; keep other approaches open");
            }
        }
        var exit=new ArrayList<>(cavePath);
        if(!UndergroundSurveyPolicy.extendExit(exit,next,DEEP_ROUTE_LIMIT+1))
            return failLocalSurvey(w,"local exit length limit");
        boolean novel=!globallyKnown(q)&&!visitedDeep(cavePortal).contains(next)&&!cavePath.contains(next);
        if(!nav.mineStep(body,q))return failLocalSurvey(w,"local movement rejected");
        if(!next.equals(CaveCell.of(body.getLocation())))return true;
        cavePath.clear();cavePath.addAll(exit);localSurveyRoute.removeFirst();localSurveyMoves++;
        if(walkOre!=null)oreApproachSteps++;
        rememberDepth(next.y());visitedDeep(cavePortal).add(next);
        if(novel){deepSteps++;caveSteps++;projectNewCells++;protectedSurveySteps++;}
        else projectRevisitSteps++;
        if(localSurveyRoute.isEmpty()){
            localSurveyArrivals++;localSurveyTarget=null;
            if(walkOre!=null){
                spatialGoal=new SpatialGoal(SpatialKind.ORE,next,walkOre);walkOre=null;
                spatialPlans++;oreWorkPlans++;localSurveyState="reached ore stand; rechecking harvest";
            }else localSurveyState="reached nearby new branch "+next.encode();
        }
        dirty=true;save();caveMessage(nav,localSurveyState);return true;
    }

    // Depth-first survey of existing open space. Each new edge must be
    // reversible; no digging through city walls or speculative floor filling.
    private boolean deepCaveTick(Mannequin body,WanderController nav,Backpack bag,int index){
        World w=body.getWorld();Location here=cavePath.get(index).at(w);
        if(body.getLocation().distanceSquared(here)>.0001)return nav.treeStep(body,here);
        if(checkDarkArrival(body,nav,bag,here,index))return true;
        var visited=visitedDeep(cavePortal);
        if(index>0){observeBranches(here,nav);observeDeepLandmark(body,here);observeUndergroundDiscoveries(body,here);observeUndergroundHazards(body,here);}
        if(index>0&&deepBacktrack<0&&localSurveyRoute.isEmpty()
                &&(spatialGoal==null||spatialGoal.kind()!=SpatialKind.OUTPOST)&&outpostTick(body,nav,bag,here,index))return true;
        if(!localSurveyRoute.isEmpty()){
            if(index==cavePath.size()-1&&followLocalSurvey(body,nav,bag,here))return true;
            localSurveyRoute.clear();localSurveyTarget=null;walkOre=null;
        }
        if(deepBacktrack>=0&&index>deepBacktrack){
            Location previous=cavePath.get(index-1).at(w);
            if(caveStand(previous,nav)&&nav.mineEdge(here,previous)&&nav.mineStep(body,previous))return true;
            deepUncertain=true;caveReturning=true;return true;
        }
        if(deepBacktrack>=0&&index==deepBacktrack){
            List<CaveCell> previous=mappedPassages.getOrDefault(cavePortal,List.of());
            if(cavePath.size()>1&&(cavePath.size()>previous.size()||cavePath.stream().mapToInt(CaveCell::y).min().orElse(Integer.MAX_VALUE)<previous.stream().mapToInt(CaveCell::y).min().orElse(Integer.MAX_VALUE))){
                rememberPassage(cavePortal);surveyedPortals.add(cavePortal);
            }
            while(cavePath.size()>index+1)cavePath.removeLast();
            deepBacktrack=-1;deepBacktracks++;dirty=true;save();
        }
        if(spatialGoal!=null&&index==cavePath.size()-1&&executeSpatial(body,nav,bag,here,index))return true;
        if(index>0||bottomMode()){
            Block ore=caveOre(body,nav,bag);
            if(ore!=null&&caveCut(body,nav,bag,ore,false))return true;
            if(harvestCaveBerries(body,nav,bag))return true;
        }
        if(index<cavePath.size()-1){
            Location next=cavePath.get(index+1).at(w);
            if(fatalNearby(next)){deepUncertain=true;caveReturning=true;deepObjective="remembered fatal area; postpone route";return true;}
            if(repairRecordedBlastFloor(body,nav,bag,next))return true;
            if(caveStand(next,nav)&&nav.mineEdge(here,next)){
                if(next.getBlock().getLightFromBlocks()<MIN_LIGHT){
                    if(System.currentTimeMillis()<nextEdit)return true;
                    if(caveLight(body,nav,bag,next))return true;
                if(allowDarkStep(body,nav,bag,here,next,index)&&nav.mineStep(body,next)){
                    if(branchIndex(body.getLocation())==index+1)projectRevisitSteps++;
                    return true;
                }
                missLight(here,next);
                    if(spatialGoal!=null){noteTargetMiss("cannot light saved route");spatialGoal=null;}
                }else if(nav.mineStep(body,next)){if(branchIndex(body.getLocation())==index+1)projectRevisitSteps++;caveMessage(nav,"following saved deep route");return true;}
            }
            deepUncertain=true;caveReturning=true;return true;
        }
        if(index>0&&planOreWalk(here,nav,bag)){scoutOrigin=null;bridgeFallback=false;return true;}
        if(scoutOrigin!=null){
            boolean onSite=scoutOrigin.equals(CaveCell.of(here)),afterBridge=bridgeFallback;
            scoutOrigin=null;bridgeFallback=false;
            if(onSite&&(planLocalSurvey(here,nav)||startSample(here,index,nav,bag)))return true;
            if(afterBridge){caveReturning=true;deepObjective="no safe local job after bridge rejection";return true;}
        }
        if(bottomMode()&&!surveyOnly(here)){undergroundPolicy="natural passage first; engineer descent only if needed";return bottomAdvance(body,nav,bag,here,index);}
        // Never cancel transit to the saved frontier, descent construction,
        // or a return. Defer only a prolonged exploration with no map/work gain.
        if(!bottomMode()&&index==cavePath.size()-1&&mineTravel.lowYield(System.currentTimeMillis())){
            lowYieldDeferrals++;portalRetry.merge(cavePortal,System.currentTimeMillis()+600000,Math::max);
            deepUncertain=true;caveComplete=false;caveReturning=true;deepObjective="low-yield survey; defer and choose another branch";dirty=true;
            return true;
        }
        bottomTarget=null;
        undergroundPolicy=deepLandmarks.containsKey(cavePortal)||nearLandmark(here)?"structure-aware survey; preserve architecture":"open cave survey; no speculative excavation";
        if(visited.size()>=DEEP_VISIT_LIMIT||visited.size()-deepVisitStart>=DEEP_SHIFT_VISITS){
            markSurveyLimit(cavePortal,visited.size()<DEEP_VISIT_LIMIT);
            deepObjective="survey memory/shift budget reached; frontier not exhausted";caveReturning=true;caveComplete=false;deepUncertain=true;return true;
        }
        List<Location> choices=new ArrayList<>();
        if(index==0&&!bottomMode()){
            Location opening=sideOpening(cavePortal,w,nav);
            if(opening!=null)choices.add(opening);
        }
        else for(int[] d:SIDES)for(int dy:new int[]{0,-1,1})choices.add(here.clone().add(d[0],dy,d[1]));
        choices.removeIf(q->visited.contains(CaveCell.of(q))||cavePath.contains(CaveCell.of(q))||globallyKnown(q));
        choices.sort(java.util.Comparator.comparingInt((Location q)->
                (loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())?20-q.getBlock().getLightFromBlocks():-1))
                .reversed().thenComparingInt(Location::getBlockY));
        boolean deferredHere=false;
        for(Location q:choices){
            if(frontierDeferred(cavePortal,CaveCell.of(q))||!spatialReady(w,SpatialKind.FRONTIER,CaveCell.of(q))){deferredHere=true;continue;}
            if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())){deferredHere=true;deferFrontier(cavePortal,CaveCell.of(q));continue;}
            if(fatalNearby(q)||routeOf(shaft,q,frontier)||!caveStand(q,nav)||!nav.mineEdge(here,q))continue;
            if(lightBlocked(here,q)){deferredHere=true;continue;}
            if(index>=DEEP_ROUTE_LIMIT){deepLimitSeen=true;continue;}
            if(q.getBlock().getLightFromBlocks()<MIN_LIGHT){
                if(System.currentTimeMillis()<nextEdit)return true;
                if(caveLight(body,nav,bag,q)){
                    // Keep the destination when our torch changes its score.
                    spatialGoal=new SpatialGoal(SpatialKind.FRONTIER,CaveCell.of(here),CaveCell.of(q));
                    return true;
                }
                if(!allowDarkStep(body,nav,bag,here,q,index)){deferredHere=true;missLight(here,q);continue;}
            }
            CaveCell cell=CaveCell.of(q);
            if(nav.mineStep(body,q)){
                if(!recordArrival(body,cell))return true;
                visited.add(cell);deepSteps++;caveSteps++;projectNewCells++;protectedSurveySteps++;
                dirty=true;save();
                deepObjective="exploring open underground area at Y="+q.getBlockY();caveMessage(nav,deepObjective);return true;
            }
            deferredHere=true;deferFrontier(cavePortal,CaveCell.of(q));deferSpatial(w,SpatialKind.FRONTIER,CaveCell.of(q));
        }
        // Before retracing the entire branch, connect to a nearby unknown
        // passage using a short verified route through the explored complex.
        if(index>0&&planLocalSurvey(here,nav)&&followLocalSurvey(body,nav,bag,here))return true;
        if(planLocalVein(here,nav,bag,index))return true;
        // One inaccessible frontier must not cancel the whole shift.
        if(deferredHere){deepUncertain=true;deepObjective="frontier deferred; checking another branch";}
        if(index==0){
            if(deepLimitSeen)markSurveyLimit(cavePortal,false);
            finishCave(!deepUncertain&&!deepLimitSeen);caveMessage(nav,"deep branch survey returned to staircase");return true;
        }
        Location previous=cavePath.get(index-1).at(w);
        if(caveStand(previous,nav)&&nav.mineEdge(here,previous)&&nav.mineStep(body,previous)){
            deepBacktrack=index-1;caveMessage(nav,"backtracking to another underground branch");return true;
        }
        deepUncertain=true;caveReturning=true;return true;
    }

    // Build an actual reversible staircase around a void, one neighboring
    // column at a time. Never jump, dig straight under the body, or fill lava.
    private boolean accessClear(Block b){
        return dry(b)&&b.isPassable()&&!b.getType().hasGravity();
    }
    private boolean accessCuttable(Block b,WanderController nav,Backpack bag){return accessCuttable(b,nav,bag,false);}
    private boolean accessCuttable(Block b,WanderController nav,Backpack bag,boolean planWater){
        Material m=b.getType();World w=b.getWorld();
        if(!loaded(w,b.getX(),b.getY(),b.getZ())||(!soil(m)&&!rock(m))||tool(bag,m)==null||m.hasGravity()
                ||!nav.mineEditAllowed(b)||caveProtected(b.getLocation())||protectRoute(b.getLocation())
                ||nearLandmark(b.getLocation())||structureAdjacent(b)
                ||!w.getWorldBorder().isInside(b.getLocation().add(.5,.5,.5)))return false;
        Block above=b.getRelative(0,1,0);
        if(!(planWater?dryOrWater(above):dry(above))||above.getType().hasGravity()
                ||!accessClear(above)&&!soil(above.getType())&&!rock(above.getType())&&!(planWater&&above.getType()==Material.WATER))return false;
        Block below=b.getRelative(0,-1,0);
        if(!(planWater?dryOrWater(below):dry(below)))return false;
        for(int[] d:SIDES){
            Block n=b.getRelative(d[0],0,d[1]);if(!loaded(w,n.getX(),n.getY(),n.getZ())||!(planWater?dryOrWater(n):dry(n)))return false;
        }
        return true;
    }
    private boolean accessSupportPossible(Block b,WanderController nav,Backpack bag){
        return accessSupportPossible(b,nav,bag,false);
    }
    // Only a preview may count the preceding, same-height planned support.
    // The next actual placement always needs an existing physical attachment.
    private boolean accessSupportPossible(Block b,WanderController nav,Backpack bag,boolean plannedSide){
        if(!b.getType().isAir()||oreSupport(bag)==null||!nav.mineEditAllowed(b)||!dry(b))return false;
        World w=b.getWorld();boolean attached=plannedSide||solid(b.getRelative(0,-1,0));
        for(int[] d:SIDES){
            Block n=b.getRelative(d[0],0,d[1]);if(!loaded(w,n.getX(),n.getY(),n.getZ())||!dry(n))return false;
            if(solid(n))attached=true;
        }
        return attached&&dry(b.getRelative(0,-1,0));
    }
    private int accessCost(Location here,Location q,WanderController nav,Backpack bag){
        World w=q.getWorld();int x=q.getBlockX(),y=q.getBlockY(),z=q.getBlockZ();
        if(y<SupplyPolicy.mineFloor(w.getMinHeight())||!loaded(w,x,y,z)||!w.getWorldBorder().isInside(q)
                ||cavePath.contains(CaveCell.of(q))||routeOf(shaft,q,frontier))return Integer.MAX_VALUE;
        for(Shaft old:retired)if(!sealed.contains(old)&&routeOf(old,q,old.limit(w)))return Integer.MAX_VALUE;
        int cost=0,clearance=here.getBlockY()>y?3:2;
        Block floor=q.getBlock().getRelative(0,-1,0);
        if(!solid(floor)){
            if(!accessSupportPossible(floor,nav,bag))return Integer.MAX_VALUE;
            cost+=4;
        }
        for(int h=0;h<clearance;h++){
            Block b=w.getBlockAt(x,y+h,z);
            if(!loaded(w,x,y+h,z)||!nav.mineEditAllowed(b)||!dry(b))return Integer.MAX_VALUE;
            if(accessClear(b))continue;
            if(!accessCuttable(b,nav,bag)){
                if(!accessCuttable(b,nav,bag,true))return Integer.MAX_VALUE;
                // A wet candidate is viable only if every wet neighbor has
                // a possible plug outside the protected route.
                for(int[] d:FLUID_NEIGHBORS){
                    Block n=b.getRelative(d[0],d[1],d[2]);
                    if(n.getType()==Material.WATER){
                        int ny=n.getY();
                        if(n.getX()==x&&n.getZ()==z&&ny>=y&&ny<y+clearance)return Integer.MAX_VALUE;
                        if(!waterPlugAllowed(n,b,nav,bag))return Integer.MAX_VALUE;
                        cost+=5;
                    }
                }
            }
            cost+=3;
        }
        Block roof=w.getBlockAt(x,y+clearance,z);
        if(!dry(roof)||roof.getType().hasGravity())return Integer.MAX_VALUE;
        if(cost>0&&nearLandmark(q))return Integer.MAX_VALUE;
        if(cost==0&&!nav.mineEdge(here,q))return Integer.MAX_VALUE;
        return cost;
    }
    private boolean accessExcavate(Mannequin body,WanderController nav,Backpack bag,Block b){
        if(!accessCuttable(b,nav,bag)){
            if(accessCuttable(b,nav,bag,true)&&plugAdjacentWater(body,nav,bag,b))return true;
            return false;
        }
        if(!visible(body.getEyeLocation(),b)||caveOccupied(body,b))return false;
        long now=System.currentTimeMillis();if(now<nextEdit)return true;
        Material m=b.getType(),t=tool(bag,m);if(t==null)return false;
        if(!b.getLocation().equals(workBlock)||workType!=m){workBlock=b.getLocation();workType=m;work=0;}
        Location look=body.getLocation().setDirection(b.getLocation().add(.5,.5,.5).toVector().subtract(body.getEyeLocation().toVector()));
        body.setRotation(look.getYaw(),look.getPitch());
        bottomState="excavating safe bottom access: "+m.name();caveMessage(nav,bottomState);
        if(work%8==0)body.swingMainHand();if(++work<18)return true;
        if(!bag.useToolAll(t,new ArrayList<>(b.getDrops(bag.tool(t))))){
            returnReason="bottom access inventory full";returning=true;caveReturning=true;return true;
        }
        b.setType(Material.AIR,true);mined++;tripCuts++;bottomCuts++;bottomTripCuts++;caveTunnelCuts++;
        if(ore(m)){wallOres++;caveOreCuts++;deepOreCuts++;forgetOre(b);if(m==Material.DIAMOND_ORE||m==Material.DEEPSLATE_DIAMOND_ORE)diamondOreCuts++;}
        nav.groundsEdited(b);nextEdit=now+700;body.swingMainHand();interrupt();return true;
    }
    private boolean deferBottom(Location q,WanderController nav,String reason){
        if(q!=null){if(bottomDeferred.size()>=256)bottomDeferred.clear();bottomDeferred.put(CaveCell.of(q),System.currentTimeMillis()+180000);}
        bottomTarget=null;interrupt();bottomState=reason;caveMessage(nav,reason);return true;
    }
    private boolean bottomAdvance(Mannequin body,WanderController nav,Backpack bag,Location here,int index){
        World w=here.getWorld();
        bottomDeferred.values().removeIf(t->t<=System.currentTimeMillis());
        int visits=visitedDeep(cavePortal).size();
        if(index>=DEEP_ROUTE_LIMIT||visits>=DEEP_VISIT_LIMIT||visits-deepVisitStart>=DEEP_SHIFT_VISITS){
            markSurveyLimit(cavePortal,index<DEEP_ROUTE_LIMIT&&visits<DEEP_VISIT_LIMIT);
            surveyedPortals.add(cavePortal);
            if(cavePath.size()>1)rememberPassage(cavePortal);
            caveComplete=false;deepUncertain=true;caveReturning=true;dirty=true;save();
            bottomState="bottom survey budget reached; map retained for future work";return true;
        }
        if(bottomTripCuts>=BOTTOM_MAX_CUTS){
            bottomState="bottom excavation shift saved";deepUncertain=true;caveReturning=true;return true;
        }
        // Existing passages always outrank digging, even if a side step
        // goes up. Prefer a reachable ore stand, then a lower open landing.
        Location openStep=null;double openScore=Double.POSITIVE_INFINITY;
        for(int[] d:SIDES)for(int dy:new int[]{-1,0,1}){
            Location q=here.clone().add(d[0],dy,d[1]);CaveCell c=CaveCell.of(q);
            if(cavePath.contains(c)||visitedDeep(cavePortal).contains(c)||bottomDeferred.containsKey(c)||routeOf(shaft,q,frontier)
                    ||q.getBlockY()<SupplyPolicy.mineFloor(w.getMinHeight())||!caveStand(q,nav)||!nav.mineEdge(here,q))continue;
            double score=(dy==-1?0:dy==0?6:15)-q.getBlock().getLightFromBlocks()*.2;
            if(score<openScore){openScore=score;openStep=q;}
        }
        if(openStep!=null){
            bottomTarget=null;interrupt();
            if(openStep.getBlock().getLightFromBlocks()<MIN_LIGHT){
                if(System.currentTimeMillis()<nextEdit)return true;
                if(caveLight(body,nav,bag,openStep))return true;
                return deferBottom(openStep,nav,"open passage needs accessible light");
            }
            CaveCell c=CaveCell.of(openStep);
            if(nav.mineStep(body,openStep)){
                if(!recordArrival(body,c))return true;
                visitedDeep(cavePortal).add(c);bottomSteps++;deepSteps++;caveSteps++;projectNewCells++;naturalAccessSteps++;
                if(openStep.getBlockY()<here.getBlockY())bottomLandings++;
                dirty=true;save();bottomState="following existing underground passage";caveMessage(nav,bottomState);return true;
            }
            return deferBottom(openStep,nav,"existing passage step rejected");
        }
        // Keep one chosen construction cell across individual edits.
        if(bottomTarget!=null&&accessCost(here,bottomTarget,nav,bag)==Integer.MAX_VALUE)return deferBottom(bottomTarget,nav,"access candidate changed; choosing alternative");
        if(bottomTarget==null){
            double best=Double.POSITIVE_INFINITY;
            for(int[] d:SIDES)for(int dy:new int[]{-1,0}){
                Location q=here.clone().add(d[0],dy,d[1]);
                if(visitedDeep(cavePortal).contains(CaveCell.of(q))||bottomDeferred.containsKey(CaveCell.of(q)))continue;
                int cost=accessCost(here,q,nav,bag);if(cost==Integer.MAX_VALUE)continue;
                // Prefer a natural lower landing; next prefer a short
                // material-backed descent, not a long horizontal gallery.
                double score=cost+(dy==0?3:0)-Math.min(12,q.getBlock().getLightFromBlocks())*.4;
                int exits=0;
                for(int[] e:SIDES){
                    Location n=q.clone().add(e[0],-1,e[1]);
                    if(n.distanceSquared(here)<.12||!loaded(w,n.getBlockX(),n.getBlockY(),n.getBlockZ()))continue;
                    if(caveStand(n,nav))exits++;
                }
                score-=exits*2;
                if(score<best){best=score;bottomTarget=q;}
            }
        }
        if(bottomTarget==null){
            // A constructed dead end is not a reason to abandon the entire
            // cavern. Retrace the last safe edge and try another direction.
            if(index>0){
                Location prev=cavePath.get(index-1).at(w);
                if(caveStand(prev,nav)&&nav.mineEdge(here,prev)&&nav.mineStep(body,prev)){
                    deepBacktrack=index-1;bottomState="lower access dead end; trying another direction";caveMessage(nav,bottomState);return true;
                }
            }
            if(index==0){visitedDeep(cavePortal).clear();visitedDeep(cavePortal).add(CaveCell.of(here));dirty=true;}
            bottomState="no reversible lower landing or safe excavation; saved access";deepUncertain=true;caveReturning=true;return true;
        }
        Location q=bottomTarget;int clearance=here.getBlockY()>q.getBlockY()?3:2;
        for(int h=clearance-1;h>=0;h--){
            Block b=q.clone().add(0,h,0).getBlock();
            if(accessClear(b))continue;
            if(accessExcavate(body,nav,bag,b))return true;
            return deferBottom(q,nav,"access face not visible or occupied; choosing alternative");
        }
        Block floor=q.getBlock().getRelative(0,-1,0);
        if(!solid(floor)){
            if(!accessSupportPossible(floor,nav,bag)||!supportVisible(body.getEyeLocation(),floor)||caveOccupied(body,floor)){
                return deferBottom(q,nav,"lower support not reachable; choosing alternative");
            }
            if(System.currentTimeMillis()<nextEdit)return true;
            Material m=oreSupport(bag);if(m==null||!bag.consumePlain(m,1)){deepUncertain=true;caveReturning=true;return true;}
            floor.setType(m,false);nav.groundsEdited(floor);bottomSupports++;supportedFloors++;body.swingMainHand();nextEdit=System.currentTimeMillis()+700;
            bottomState="placed supported step over void";caveMessage(nav,bottomState);return true;
        }
        if(!caveStand(q,nav)||!nav.mineEdge(here,q))return deferBottom(q,nav,"constructed step failed reversible check; choosing alternative");
        if(q.getBlock().getLightFromBlocks()<MIN_LIGHT){
            if(System.currentTimeMillis()<nextEdit)return true;
            if(caveLight(body,nav,bag,q))return true;
            return deferBottom(q,nav,"lower passage needs light; trying another safe direction");
        }
        CaveCell cell=CaveCell.of(q);
        if(nav.mineStep(body,q)){
            if(!recordArrival(body,cell))return true;
            visitedDeep(cavePortal).add(cell);bottomSteps++;deepSteps++;caveSteps++;projectNewCells++;
            if(q.getBlockY()<here.getBlockY())bottomLandings++;
            bottomTarget=null;dirty=true;save();
            bottomState="verified lower access at Y="+q.getBlockY();caveMessage(nav,bottomState);return true;
        }
        return deferBottom(q,nav,"bottom step movement rejected; choosing alternative");
    }

    // At the start of a daylight trip, recover a longer remembered mine
    // with an unfinished review. Do not disturb an active underground shift.
    private boolean preferUninspectedOld(Location home,Mannequin body,WanderController nav){
        long now=System.currentTimeMillis();Location here=body.getLocation();World w=home.getWorld();
        if(now<nextReviewSelection||shaft==null||cavePortal!=null||returning||starterTrip||tripCuts!=0||inside(here,home)>0
                ||here.distanceSquared(home)>24*24||w.getTime()>=10500&&w.getTime()<23000)return false;
        nextReviewSelection=now+30000;
        Shaft best=null;int length=Math.max(2,frontier);
        for(Shaft old:retired){
            if(sealed.contains(old)||!old.matches(home)||blockedShafts.getOrDefault(old,0L)>now
                    ||!loaded(w,old.x(),old.y(),old.z())||!nav.canStand(old.cell(w,0)))continue;
            int n=0;
            while(n<old.limit(w)&&readyStep(old,n+1,w,nav))n++;
            if(n<=length||inspectedThrough.getOrDefault(old,0)>=n
                    ||nav.timberDistance(here,old.cell(w,0))==Integer.MAX_VALUE)continue;
            best=old;length=n;
        }
        if(best==null)return false;
        Shaft previous=shaft;
        retired.remove(best);blockedShafts.remove(best);
        if(!retired.contains(previous))retired.add(previous);
        shaft=best;frontier=length;maxVerifiedFrontier=length;faceFailures=0;replaceAfterExit=false;deferAfterExit=false;
        nextSurvey=0;nextLightCheck=0;interrupt();reviewVisits++;restoredShafts++;dirty=true;save();
        state="selected longer remembered shaft for first review";inspectionState=state;nav.setWorkState(state);return true;
    }
    private boolean geometryKnown;
    private long nextGeometryCheck;
    private boolean restoreRetired(Location home,WanderController nav){
        if(!readable||shaft!=null||siteCursor>0||home==null||nav==null||System.currentTimeMillis()<nextRetiredScan)return false;
        nextRetiredScan=System.currentTimeMillis()+10000;
        World w=home.getWorld();Shaft best=null;int length=2;
        for(Shaft old:retired){
            if(sealed.contains(old)||blockedShafts.getOrDefault(old,0L)>System.currentTimeMillis()||!old.matches(home)||!loaded(w,old.x(),old.y(),old.z())||!nav.canStand(old.cell(w,0)))continue;
            int n=0;
            while(n<old.limit(w)&&readyStep(old,n+1,w,nav))n++;
            if(n>length){best=old;length=n;}
        }
        if(best==null)return false;
        shaft=best;retired.remove(best);blockedShafts.remove(best);frontier=length;maxVerifiedFrontier=length;faceFailures=0;replaceAfterExit=false;
        returning=false;siteCursor=0;bestSite=null;bestScore=Double.POSITIVE_INFINITY;nextSurvey=0;nextLightCheck=0;
        restoredShafts++;dirty=true;save();state="restored verified old mine";return true;
    }
    void observeGeometry(Location home,WanderController nav){
        if(home==null||nav==null)return;
        if(shaft==null)restoreRetired(home,nav);
        if(shaft==null||!shaft.matches(home))return;
        long now=System.currentTimeMillis();if(now<nextGeometryCheck)return;nextGeometryCheck=now+10000;
        World w=home.getWorld();int n=0;
        maxVerifiedFrontier=Math.min(maxVerifiedFrontier,shaft.limit(w));
        // Include step zero: a lit, remembered lower shaft does not prove a
        // usable mouth. Keep the historical verified frontier for recovery.
        if(!readyStep(shaft,0,w,nav)){frontier=0;geometryKnown=false;minObservedLight=-1;adequateLightCells=0;return;}
        while(n<shaft.limit(w)){
            Location q=shaft.cell(w,n+1);
            if(!loaded(w,q.getBlockX(),q.getBlockY(),q.getBlockZ())){frontier=n;maxVerifiedFrontier=Math.max(maxVerifiedFrontier,n);geometryKnown=false;nextLightCheck=0;lightNeeded(w,now);return;}
            if(!readyStep(shaft,n+1,w,nav)||!nav.mineEdge(shaft.cell(w,n),q))break;n++;
        }
        frontier=n;geometryKnown=n>=maxVerifiedFrontier;maxVerifiedFrontier=Math.max(maxVerifiedFrontier,n);nextLightCheck=0;lightNeeded(w,now);
    }
    String describe(){
        return "Mine: "+state+" | Eligibility: "+eligibility+" | Entrance: "+(shaft==null?"not chosen":shaft.x()+","+shaft.y()+","+shaft.z())+
                " | Type: "+(shaft==null?"none":shaft.slope()==0?"legacy horizontal":"descending staircase")+
                " | Loaded verified prefix: "+frontier+" | Open length: "+frontier+" | Depth: "+(shaft==null?0:frontier*shaft.slope())+" | Geometry: "+(shaft==null?"not chosen":geometryKnown?"verified":"not fully surveyed")+" | Blocks mined: "+mined+" | Torches placed: "+lit+" | Light target: "+MIN_LIGHT+" | Lit shaft cells: "+adequateLightCells+" | Lowest observed block light: "+minObservedLight+" | Wall ores: "+wallOres+" | Review through: "+(shaft==null?0:inspectedThrough.getOrDefault(shaft,0))+" | Inspected steps this session: "+inspectedSteps+" | Review ore cuts: "+reviewOreCuts+" | Older shaft review visits: "+reviewVisits+" | Entry alignment failures: "+entryFailures+" | Entry approaches/arrivals/timeouts: "+entryTrips+"/"+entryArrivals+"/"+entryTimeouts+" | Return route failures: "+returnRouteFailures+" | Return stair/approach/completed: "+returnStairSteps+"/"+returnApproachSteps+"/"+completedMineReturns+" | Return blocker: "+returnBlocker+" | Transit: "+transitState+" | Mine stall retreats: "+stallRetreats+" | Repaired mine floors: "+supportedFloors+" | Unsupported floor deferrals: "+floorDeferrals+" | Floor retry ms: "+Math.max(0,floorRetryUntil-System.currentTimeMillis())+" | Mine inspection: "+inspectionState+" | Expedition packed: "+expeditionPacked+" | Packing: "+packState+" | Required torches: "+requiredTorches()+" | Expedition food target: "+PREFERRED_FOOD+" | Night packing actions: "+nightPackActions+" | Packing timeouts: "+packingTimeouts+" | Packing stagnation breaks: "+packStalls+" | Packed trips/actions: "+packedTrips+"/"+packActions+" | Late departures prevented: "+lateDeparturesPrevented+" | Return reason: "+returnReason+" | Gallery project: "+projectState+" | Gallery new cells/revisited/finished: "+projectNewCells+"/"+projectRevisitSteps+"/"+projectCompleted+" | Finished gallery projects: "+finishedProjects.size()+" | Extended passage trips: "+extendedTrips+" | Bottom access: "+bottomState+" | Bottom excavation blocks: "+bottomCuts+" | Bottom supports: "+bottomSupports+" | Alternate cave lights: "+alternateCaveLights+" | Torch supports: "+caveLightSupports+" | Bottom access steps/descents: "+bottomSteps+"/"+bottomLandings+" | Target depth Y: "+(shaft==null?"not chosen":shaft.y()-descentTarget())+" | Deep objective: "+deepObjective+" | Deep passage cells/backtracks: "+deepSteps+"/"+deepBacktracks+" | Deep ore cuts: "+deepOreCuts+" | Diamond ore cuts: "+diamondOreCuts+" | Floor ore cuts: "+floorOreCuts+" | Ceiling ore cuts: "+ceilingOreCuts+" | Glow berries collected: "+caveBerries+" | Remembered ores: "+rememberedOreCount()+" | Ore resurvey migrations: "+oreResurveys+" | Ore work: "+oreState+" | Deep areas surveyed: "+deepDone.size()+" | Survey budget limited: "+surveyLimited.size()+" | Survey revisits/budget returns: "+surveyRevisits+"/"+surveyBudgetReturns+" | Productive/empty deep shifts: "+productiveSurveyTrips+"/"+emptySurveyTrips+" | Deferred frontier cells: "+frontierDeferrals+" | Committed survey portal: "+(committedSurveyPortal==null?"none":committedSurveyPortal.encode())+" | Survey frontier plans: "+surveyFrontierPlans+" | Survey frontier: "+surveyFrontierState+" | Possible underground structures: "+deepLandmarks.values().stream().map(CaveCell::encode).toList()+" | Side survey: "+caveState+" | Surveyed portals: "+surveyedPortals.size()+" | Remembered passages: "+mappedPassages.size()+" | Deepest reached Y: "+depthLabel(deepestReachedY)+" | Deepest remembered Y: "+depthLabel(deepestRememberedY())+" | Known deep access step: "+rememberedAccessStep()+" | Access recovery: "+accessRecoveryState+" | Access recovery work ticks: "+accessRecoveryAttempts+" | Access repair expedition: "+accessRepairExpedition+" | Access repair departures: "+accessRepairDepartures+" | Mine snapshot status: "+(!readable?"invalid":writer.failed()?"write failed":dirty?"pending changes":"no unsent changes")+" | Cave trips/completions: "+caveTrips+"/"+caveVisits+" | Cave steps: "+caveSteps+" | Cave ore cuts: "+caveOreCuts+" | Horizontal cuts: "+caveTunnelCuts+" | Cave lights: "+caveLights+" | Underground meals: "+caveMeals+" | Saved cave route: "+cavePath.size()+" | Cave return index/target: "+(caveReturnCeiling==Integer.MAX_VALUE?-1:caveReturnCeiling)+"/"+caveReturnGoal+" | Cave return plans/steps/rejections/arrivals: "+caveReturnPlans+"/"+caveReturnSteps+"/"+caveReturnBlocks+"/"+caveReturnArrivals+" | Cave return detour left: "+caveReturnRoute.size()+" | Cave exit handoffs: "+caveExitHandoffs+" | Alternate shaft exits: "+alternateShaftReturns+" | Consecutive cave/surface return failures: "+caveReturnFailuresConsecutive+"/"+surfaceReturnFailures+" | Cave return blocker: "+caveReturnBlocker+" | Prospect cuts: "+prospectCuts+" | Prospect bays: "+prospectBays+
                supply.describe(System.currentTimeMillis())+" | Shaft ore observations/memory: "+observedShaftOres+"/"+shaftOreMemory.values().stream().mapToInt(java.util.Set::size).sum()+" | Supply frontier steps/lights/directed cuts: "+supplyFrontierSteps+"/"+supplyFrontierLights+"/"+directedProspects+" | Upper coal prospect cuts: "+upperCoalCuts+" | Supply ore candidates/invisible/tool blocked/unsafe: "+supplyOreCandidates+"/"+supplyOreInvisible+"/"+supplyOreToolBlocked+"/"+supplyOreUnsafe+" | Supply target: "+supplyTargetState+" | Barren supply branches deferred: "+barrenSupplyUntil.values().stream().filter(until->until>System.currentTimeMillis()).count()+" | Supply passage steps/prospect cuts: "+resourcePathSteps+"/"+sessionProspects+" | Supply run: "+resourceRunState+" | Starter trips: "+starterTrips+" | Short trip active: "+starterTrip+" | Trip cuts: "+tripCuts+" | Returning: "+returning+" | Old entrances: "+retired.size()+" | Remembered entrance locations: "+retired.stream().map(s->s.x()+","+s.y()+","+s.z()+(sealed.contains(s)?" (recorded sealed)":" (not recorded sealed)")).toList()+" | Restored shafts: "+restoredShafts+" | Max verified length: "+maxVerifiedFrontier+" | Shaft switches: "+shaftSwitches+" | Sealed entrances: "+sealed.size()+" | Closures this session: "+sealedEntrances+" | Entrance fill blocks: "+filledEntranceBlocks+" | Reinforced roofs: "+reinforcedRoofs+" | Portal: "+portalState+" | Portal frame: "+portalReady+"/"+portalTotal+" | Portal built/cleared/lights: "+portalBlocks+"/"+portalCleared+"/"+portalLights+" | Portal supply withdrawals: "+portalSupplyRequests+" | Portal approach actions: "+portalApproachRepairs+" | Entrance roof blocks: "+entranceRoofBlocks+" | Entrance roof: "+entranceRoofState+" | Closure: "+closureState+" | Entrance reopening: "+reopeningState+" | Reopened entrances/cuts: "+reopenedEntrances+"/"+reopeningCuts+" | Protected surface approach cells: "+surfaceApproaches.values().stream().mapToInt(java.util.Set::size).sum()+" | Deferred shafts: "+blockedShafts.values().stream().filter(t->t>System.currentTimeMillis()).count()+" | Face retries: "+faceFailures+" | Food retreat count: "+foodRetreats+" | Exit nutrition estimate: "+String.format(java.util.Locale.ROOT,"%.1f",exitBudget)+" | Night mine readiness: "+nightBlocker+" | Threat retreats: "+dangerRetreats+" | Last threat cell: "+lastThreatCell+" | Danger cooldown ms: "+(shaft==null?0:Math.max(0,dangerShafts.getOrDefault(shaft,0L)-System.currentTimeMillis()))+" | Last fatal combat: "+lastFatalCombat+" | Fatal area cooldown ms: "+Math.max(0,fatalUntil-System.currentTimeMillis())+" | Local recovery actions: "+localRecoveryActions+" | Underground policy: "+undergroundPolicy+" | Distant ores observed: "+distantOresSeen+" | Ore approach steps: "+oreApproachSteps+" | Natural access steps: "+naturalAccessSteps+" | Open survey steps: "+protectedSurveySteps+" | Water plugs: "+waterPlugs+" | Water plugs this trip: "+waterPlugsThisTrip+" | Water control: "+waterControl+" | Face diversions: "+faceDiversions+" | Blocked face cell: "+blockedFaceCell+" | Face engineering: "+faceEngineering+" | Face support blocks: "+faceSupports+" | Face preparation cuts: "+facePreparationCuts+" | Last blocker: "+lastBlocker+(readable?"":" | Memory unavailable")+mineTravel.describe(System.currentTimeMillis(),c->c.cell().encode())+blastDescription()
                +" | Lookout plans/arrivals: "+lookoutPlans+"/"+lookoutArrivals+" | Sample plans/cuts: "+samplePlans+"/"+sampleCuts
                +" | Lookout face checks/matches/deferred batches: "+lookoutFaceChecks+"/"+lookoutFaceMatches+"/"+lookoutDeferrals
                +" | Vein checks/rejected: "+laneChecks+"/"+laneRejects+" | Vein plans/access cuts/harvests: "+veinPlans+"/"+veinCuts+"/"+veinHarvests
                +" | Vein rejects danger/tool/unsafe ore/no route: "+veinDanger+"/"+veinTool+"/"+veinUnsafe+"/"+veinNoRoute
                +" | Vein blocked columns: "+veinBlocked+" | Vein probe budget hits: "+veinBudgetStops
                +" | Vein distinct attempted ores: "+veinAttemptTargets.size()+" | Vein reject details: "+veinRejectDetails
                +" | Vein cooldown stand/target skips: "+veinCooldownSkips+"/"+veinTargetCooldownSkips
                +" | Vein recent attempts: "+veinAttemptJournal+" | Gallery ore guided choices: "+galleryOreGuidedChoices
                +" | Cave ore by material: "+minedOreTypes
                +" | Vein scheduled/rechecks/invalidations: "+veinScheduled+"/"+veinMemoRechecks+"/"+veinMemoInvalidations
                +" | Remembered ore portal selections: "+orePortalSelections
                +" | Local vein checks/plans: "+localVeinChecks+"/"+localVeinPlans
                +" | Vein walking-only/turning plans: "+veinWalks+"/"+veinTurns
                +" | Vein elevation plans/up/down: "+veinHeightPlans+"/"+veinAscents+"/"+veinDescents
                +" | Vein bridge plans/placements/crossings/misses: "+veinBuildPlans+"/"+veinSupports+"/"+veinCrossings+"/"+veinBuildMisses
                +" | Vein edge rejects support/sight/headroom: "+veinGapRejects+"/"+veinSightRejects+"/"+veinClearanceRejects
                +" | Prospect steps/aborts: "+prospectSteps+"/"+prospectAborts+" | Prospect status: "+prospectState
                +" | Departure checks/skips/scouts: "+departureChecks+"/"+departureSkips+"/"+departureScouts
                +" | Active ore present/unloaded last scan: "+orePresent+"/"+oreUnloaded+" | Stale ore removed: "+oreStale
                +" | Ore stand checks/blocked sight/unsafe: "+oreStandChecks+"/"+oreSightMisses+"/"+oreUnsafe
                +" | Ore plans/detours: "+oreWorkPlans+"/"+oreDetours
                +" | Local survey plans/moves/arrivals/failures: "+localSurveyPlans+"/"+localSurveyMoves+"/"+localSurveyArrivals+"/"+localSurveyFailures
                +" | Cache stands checked/plans: "+cacheScans+"/"+cachePlans+" | Adaptive plans/dark targets: "+adaptivePlans+"/"+darkPlans
                +" | Widen plans/cuts: "+widenPlans+"/"+widenCuts
                +" | Stand lights/blocked approaches/replans: "+standLights+"/"+lightMisses+"/"+lightReplans
                +" | Dark stands/relights/retreats: "+darkSteps+"/"+darkRelights+"/"+darkRetreats
                +" | Torch candidate rejects: "+torchRejects
                +" | Dark footing materials: "+darkFooting+" | Cover lights/dark approach deferrals: "+coverLights+"/"+darkDeferrals
                +" | Last torch target: "+lastTorchTarget+" | Last torch result: "+lastTorchResult
                +" | Wall lights/mount misses: "+wallLights+"/"+lightRejects+" | Cave leads pending/arrivals: "+caveLeads.size()+"/"+leadArrivals+" | Route torches/step supports: "+relitRoutes+"/"+stepSupports
                +" | Local survey: "+localSurveyState+" | Local route remaining: "+localSurveyRoute.size()
                +" | Visible underground discoveries (session): "+undergroundDiscoveries.values()
                +" | Underground hazard memory: "+undergroundHazards.entrySet().stream().map(e->e.getValue()+"@"+e.getKey().cell().encode()).toList()
                +" | Underground outpost: "+(outpost==null?"not selected":outpost.world()+" stand="+outpost.stand().encode()+" chest="+encodeOutpostCell(outpost.chest())+" furnace="+encodeOutpostCell(outpost.furnace()))
                +" | Outpost state: "+outpostState+" | Outpost kit: "+outpostPackState
                +" | Outpost candidates/hazard rejects/placements: "+outpostCandidates+"/"+outpostHazardRejects+"/"+outpostPlaced
                +" | Outpost wall candidates/excavated: "+outpostWallCandidates+"/"+outpostExcavated
                +" | Outpost construction detail: "+outpostBuildDetail
                +" | Outpost bread cached/recovered: "+outpostFoodDeposits+"/"+outpostFoodWithdrawals;
    }
    private Shaft parse(String row,int format){
        String[] a=row.split(",",-1);if(a.length!=(format==1?9:10))throw new IllegalArgumentException("mine record");
        int[] p=new int[9];for(int i=0;i<a.length-1;i++)p[i]=Integer.parseInt(a[i+1]);
        if(Math.abs((long)p[0])>30_000_000||Math.abs((long)p[2])>30_000_000||Math.abs((long)p[3])>30_000_000||Math.abs((long)p[5])>30_000_000||
            Math.abs((long)p[1])>4096||Math.abs((long)p[4])>4096||Math.abs((long)p[6])+Math.abs((long)p[7])!=1||
            Math.max(Math.abs((long)p[0]-p[3]),Math.abs((long)p[2]-p[5]))>18||Math.abs((long)p[1]-p[4])>3||p[8]<0||p[8]>1)
            throw new IllegalArgumentException("mine coordinates");
        return new Shaft(UUID.fromString(a[0]),p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7],p[8]);
    }
    private Portal parsePortal(String row){
        String[] parts=row.split("\\|");if(parts.length!=3)throw new IllegalArgumentException("portal");
        Shaft s=parse(parts[0],2);int step=Integer.parseInt(parts[1]),sign=Integer.parseInt(parts[2]);
        if(step<3||step>4096||sign< -1||sign>LAST_BOTTOM_SIGN)throw new IllegalArgumentException("portal coordinates");
        return new Portal(s,step,sign);
    }
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());int format=y.getInt("format",-1);
            if(format!=1&&format!=2)throw new IllegalArgumentException("mine format");
            for(String row:y.getStringList("undergroundHazards")){
                if(undergroundHazards.size()>=256)break;
                try{String[] a=row.split(";",3);if(a.length==3)undergroundHazards.put(new TravelCell(UUID.fromString(a[0]),decodeOutpostCell(a[1])),a[2]);}
                catch(IllegalArgumentException ignored){}
            }
            String savedOutpost=y.getString("undergroundOutpost");
            if(savedOutpost!=null)try{
                String[] a=savedOutpost.split(";",4);
                if(a.length==4&&decodeOutpostCell(a[1])!=null)outpost=new Outpost(UUID.fromString(a[0]),decodeOutpostCell(a[1]),decodeOutpostCell(a[2]),decodeOutpostCell(a[3]));
            }catch(IllegalArgumentException ignored){}
            for(String row:y.getStringList("blastJournal")){if(blastJournal.size()>=16)break;if(row.length()<=300)blastJournal.addLast(row);}
            for(String row:y.getStringList("blastFloors")){
                if(blastFloors.size()>=128)break;
                try{String[] a=row.split(",");if(a.length==4)blastFloors.add(new TravelCell(UUID.fromString(a[0]),new CaveCell(Integer.parseInt(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]))));}
                catch(IllegalArgumentException ignored){}
            }
            for(String row:y.getStringList("spatialRetries")){
                try{
                    String[] v=row.split(",");if(v.length!=6)continue;
                    var key=new SpatialKey(UUID.fromString(v[0]),SpatialKind.valueOf(v[1]),new CaveCell(Integer.parseInt(v[2]),Integer.parseInt(v[3]),Integer.parseInt(v[4])));
                    spatialRetries.restore(key,Long.parseLong(v[5]),System.currentTimeMillis());
                }catch(IllegalArgumentException ignored){}
            }
            String shaftRow=y.getString("shaft");if(shaftRow!=null&&!shaftRow.isEmpty())shaft=parse(shaftRow,format);
            // Snapshot loading is independent of the Bukkit server and world lifecycle.
            // Apply the actual world's height limit when its geometry is inspected.
            if(shaft!=null)maxVerifiedFrontier=Math.clamp(y.getInt("maxVerifiedFrontier",0),0,shaft.slope()==0?64:4096);
            if(format==2)for(String old:y.getStringList("retired")){if(retired.size()>=24)break;retired.add(parse(old,2));}
            if(format==2)for(String rowBlocked:y.getStringList("blockedShafts")){
                int sep=rowBlocked.lastIndexOf('|');if(sep<0)continue;
                Shaft old=parse(rowBlocked.substring(0,sep),2);long until=Long.parseLong(rowBlocked.substring(sep+1));
                if(retired.contains(old)&&until>System.currentTimeMillis())blockedShafts.put(old,Math.min(until,System.currentTimeMillis()+BLOCKED_SHAFT_RETRY));
            }
            if(format==2)for(String rowSealed:y.getStringList("sealed")){Shaft old=parse(rowSealed,2);if(retired.contains(old))sealed.add(old);}
            if(format==2)for(String row:y.getStringList("surfaceApproaches")){
                String[] parts=row.split(";",-1);if(parts.length<2||parts.length>129)continue;
                Shaft s=parse(parts[0],2);if(!s.equals(shaft)&&!retired.contains(s))continue;
                var cells=surfaceApproaches.computeIfAbsent(s,key->new java.util.LinkedHashSet<>());
                for(int i=1;i<parts.length;i++){
                    String[] xyz=parts[i].split(",");if(xyz.length!=3)continue;
                    CaveCell c=new CaveCell(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2]));
                    if(Math.abs((long)c.x()-s.x())+Math.abs((long)c.z()-s.z())<=14&&Math.abs((long)c.y()-s.y())<=10&&cells.size()<128)cells.add(c);
                }
            }
            if(format==2)for(String rowReview:y.getStringList("inspectedThrough")){
                int sep=rowReview.lastIndexOf('|');if(sep<0)continue;
                Shaft old=parse(rowReview.substring(0,sep),2);int count=Integer.parseInt(rowReview.substring(sep+1));
                if(count>=0&&count<=4096&&(old.equals(shaft)||retired.contains(old))&&!sealed.contains(old))inspectedThrough.put(old,count);
            }
            if(format==2){
                for(String rowPortal:y.getStringList("surveyedPortals")){
                    if(surveyedPortals.size()>=8192)break;
                    Portal q=parsePortal(rowPortal);if(q.shaft().equals(shaft)||retired.contains(q.shaft()))surveyedPortals.add(q);
                }
                for(String rowMap:y.getStringList("mappedPassages")){
                    if(mappedPassages.size()>=512)break;
                    String[] values=rowMap.split(";",-1);if(values.length<3||values.length>DEEP_ROUTE_LIMIT+2)continue;
                    Portal q=parsePortal(values[0]);if(!surveyedPortals.contains(q))continue;
                    List<CaveCell> route=new ArrayList<>();boolean valid=true;
                    for(int i=1;i<values.length;i++){
                        String[] xyz=values[i].split(",");if(xyz.length!=3){valid=false;break;}
                        CaveCell c=new CaveCell(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2]));
                        if(route.isEmpty())valid=c.x()==q.shaft().x()+q.shaft().dx()*q.step()&&c.y()==q.shaft().y()-q.shaft().slope()*q.step()&&c.z()==q.shaft().z()+q.shaft().dz()*q.step();
                        else{CaveCell prev=route.getLast();valid=Math.abs((long)c.y()-prev.y())<=1&&Math.abs((long)c.x()-prev.x())+Math.abs((long)c.z()-prev.z())==1&&!route.contains(c);}
                        if(!valid)break;route.add(c);
                    }
                    if(valid&&route.size()>1)mappedPassages.put(q,List.copyOf(route));
                }
                for(String rowExtended:y.getStringList("extendedPassages")){Portal q=parsePortal(rowExtended);if(mappedPassages.containsKey(q))extendedPassages.add(q);}
                for(String rowProject:y.getStringList("finishedProjects")){Portal q=parsePortal(rowProject);if(surveyedPortals.contains(q))finishedProjects.add(q);}
                for(String row:y.getStringList("caveLeads")){
                    if(caveLeads.size()>=UndergroundSurveyPolicy.LEAD_LIMIT)break;
                    try{
                        String[] pair=row.split(";",-1);if(pair.length!=2)continue;
                        Portal p=parsePortal(pair[0]);if(!p.shaft().equals(shaft)&&!retired.contains(p.shaft()))continue;
                        String[] xyz=pair[1].split(",",-1);if(xyz.length!=3)continue;
                        CaveCell c=new CaveCell(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2]));
                        if(Math.abs((long)c.x()-p.shaft().x()-p.shaft().dx()*p.step())+Math.abs((long)c.z()-p.shaft().z()-p.shaft().dz()*p.step())<=DEEP_ROUTE_LIMIT
                                &&Math.abs((long)c.y()-p.shaft().y()+p.shaft().slope()*p.step())<=DEEP_ROUTE_LIMIT)
                            caveLeads.put(new TravelCell(p.shaft().world(),c),p);
                    }catch(IllegalArgumentException ignored){/* Skip corrupt optional leads independently. */}
                }
                for(String row:y.getStringList("deepVisited")){
                    if(deepVisited.size()>=512)break;
                    String[] cells=row.split(";",-1);if(cells.length<2||cells.length>DEEP_VISIT_LIMIT+1)continue;
                    Portal p=parsePortal(cells[0]);if(!p.shaft().equals(shaft)&&!retired.contains(p.shaft()))continue;
                    var visited=visitedDeep(p);
                    for(int i=1;i<cells.length;i++){
                        String[] xyz=cells[i].split(",");if(xyz.length!=3)continue;
                        CaveCell c=new CaveCell(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2]));
                        if(Math.abs((long)c.x()-(p.shaft().x()+p.shaft().dx()*p.step()))+Math.abs((long)c.z()-(p.shaft().z()+p.shaft().dz()*p.step()))<=DEEP_ROUTE_LIMIT
                                &&Math.abs((long)c.y()-(p.shaft().y()-p.shaft().slope()*p.step()))<=DEEP_ROUTE_LIMIT)visited.add(c);
                    }
                }
                for(String row:y.getStringList("deepDone")){Portal p=parsePortal(row);if((p.shaft().equals(shaft)||retired.contains(p.shaft()))&&(!bottomPortalKey(p)||y.getInt("bottomRouteVersion",0)>=1))deepDone.add(p);}
                if(y.getInt("bottomRouteVersion",0)<1)dirty=true;
                for(String row:y.getStringList("shaftOreMemory")){
                    String[] cells=row.split(";",-1);if(cells.length<2||cells.length>257)continue;
                    Shaft key=parse(cells[0],2);if(!key.equals(shaft)&&!retired.contains(key))continue;
                    var ores=shaftOreMemory.computeIfAbsent(key,k->new java.util.LinkedHashSet<>());
                    for(int i=1;i<cells.length;i++){
                        String[] xyz=cells[i].split(",");if(xyz.length!=3)continue;
                        CaveCell c=new CaveCell(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2]));
                        if(Math.abs((long)c.x()-key.x())+Math.abs((long)c.z()-key.z())<=4096
                                &&Math.abs((long)c.y()-key.y())<=4096)ores.add(c);
                    }
                }
                for(String row:y.getStringList("barrenSupplyBranches")){
                    String[] parts=row.split(";",-1);if(parts.length!=3)continue;
                    Portal key=parsePortal(parts[0]);long until=Long.parseLong(parts[1]);int mask=Integer.parseInt(parts[2]);
                    if(mappedPassages.containsKey(key)&&until>System.currentTimeMillis()&&mask>=1&&mask<=3){
                        barrenSupplyUntil.put(key,Math.min(until,System.currentTimeMillis()+3600000));barrenSupplyMask.put(key,mask);
                    }
                }
                for(String oreRow:y.getStringList("rememberedOres")){
                    if(rememberedOres.size()>=512)break;
                    String[] cells=oreRow.split(";",-1);if(cells.length<2||cells.length>ORE_MEMORY_LIMIT+1)continue;
                    Portal p=parsePortal(cells[0]);if(!p.shaft().equals(shaft)&&!retired.contains(p.shaft()))continue;
                    var ores=rememberedOres.computeIfAbsent(p,k->new java.util.LinkedHashSet<>());
                    for(int i=1;i<cells.length;i++){
                        String[] xyz=cells[i].split(",");if(xyz.length!=3)continue;
                        CaveCell c=new CaveCell(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2]));
                        if(Math.abs((long)c.x()-(p.shaft().x()+p.shaft().dx()*p.step()))+Math.abs((long)c.z()-(p.shaft().z()+p.shaft().dz()*p.step()))<=DEEP_ROUTE_LIMIT+3
                                &&Math.abs((long)c.y()-(p.shaft().y()-p.shaft().slope()*p.step()))<=DEEP_ROUTE_LIMIT+3)ores.add(c);
                    }
                }
                // One-time migration: keep shaft/route geometry, revisit areas
                // scanned by the previous floor-blind ore detector.
                for(String row:y.getStringList("deepLandmarks")){
                    if(deepLandmarks.size()>=512)break;
                    String[] parts=row.split(";",-1);if(parts.length!=2)continue;
                    Portal p=parsePortal(parts[0]);if(!p.shaft().equals(shaft)&&!retired.contains(p.shaft()))continue;
                    String[] xyz=parts[1].split(",");if(xyz.length!=3)continue;
                    CaveCell c=new CaveCell(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2]));
                    if(visitedDeep(p).contains(c))deepLandmarks.put(p,c);
                }
                if(y.getInt("oreMemoryVersion",0)<ORE_MEMORY_VERSION){deepDone.clear();deepVisited.clear();oreResurveys++;dirty=true;}
                for(String row:y.getStringList("surveyLimited")){
                    if(surveyLimited.size()>=512)break;Portal p=parsePortal(row);
                    if(p.shaft().equals(shaft)||retired.contains(p.shaft())){surveyLimited.add(p);deepDone.remove(p);}
                }
                for(String row:y.getStringList("surveyReviewAfter")){
                    if(surveyReviewAfter.size()>=512)break;int sep=row.lastIndexOf('|');if(sep<0)continue;
                    Portal p=parsePortal(row.substring(0,sep));long until=Long.parseLong(row.substring(sep+1));
                    if((p.shaft().equals(shaft)||retired.contains(p.shaft()))&&until>System.currentTimeMillis())
                        surveyReviewAfter.put(p,Math.min(until,System.currentTimeMillis()+SURVEY_REVIEW_DELAY));
                }
                // Legacy route/visit budgets were incorrectly recorded as completion.
                for(var e:mappedPassages.entrySet())if(e.getValue().size()-1>=DEEP_ROUTE_LIMIT
                        ||visitedDeep(e.getKey()).size()>=512&&y.getInt("surveyPolicyVersion",0)<1){
                    if(deepDone.remove(e.getKey())){surveyLimited.add(e.getKey());dirty=true;}
                }
                for(String row:y.getStringList("portalRetry")){
                    if(portalRetry.size()>=512)break;int sep=row.lastIndexOf('|');if(sep<0)continue;
                    Portal p=parsePortal(row.substring(0,sep));long until=Long.parseLong(row.substring(sep+1));
                    if((p.shaft().equals(shaft)||retired.contains(p.shaft()))&&until>System.currentTimeMillis())portalRetry.put(p,Math.min(until,System.currentTimeMillis()+600000));
                }
                for(String row:y.getStringList("dangerShafts")){
                    if(dangerShafts.size()>=25)break;
                    int sep=row.lastIndexOf('|');if(sep<0)continue;
                    Shaft key=parse(row.substring(0,sep),2);long until=Long.parseLong(row.substring(sep+1));
                    if((key.equals(shaft)||retired.contains(key))&&until>System.currentTimeMillis())dangerShafts.put(key,Math.min(until,System.currentTimeMillis()+300000));
                }
                lastThreatCell=y.getString("lastThreatCell","none");
                lastFatalCombat=y.getString("lastFatalCombat","none");
                String[] fatal=y.getString("fatalCell","").split(",");
                if(fatal.length==4){fatalWorld=UUID.fromString(fatal[0]);fatalCell=new CaveCell(Integer.parseInt(fatal[1]),Integer.parseInt(fatal[2]),Integer.parseInt(fatal[3]));fatalUntil=Math.min(y.getLong("fatalUntil",0),System.currentTimeMillis()+600000);}
                String active=y.getString("cavePortal");
                if(active!=null&&!active.isEmpty()){
                    Portal q=parsePortal(active);
                    if(q.shaft().equals(shaft)){
                        List<CaveCell> path=new ArrayList<>();
                        for(String rowCell:y.getStringList("cavePath")){
                            if(path.size()>DEEP_ROUTE_LIMIT)throw new IllegalArgumentException("cave route too long");
                            String[] parts=rowCell.split(",");if(parts.length!=3)throw new IllegalArgumentException("cave cell");
                            CaveCell c=new CaveCell(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),Integer.parseInt(parts[2]));
                            if(path.isEmpty()){
                                if(c.x()!=shaft.x()+shaft.dx()*q.step()||c.y()!=shaft.y()-shaft.slope()*q.step()||c.z()!=shaft.z()+shaft.dz()*q.step())throw new IllegalArgumentException("cave anchor");
                            }else{
                                CaveCell prev=path.getLast();if(Math.abs((long)c.y()-prev.y())>1||Math.abs((long)c.x()-prev.x())+Math.abs((long)c.z()-prev.z())!=1||path.contains(c))throw new IllegalArgumentException("cave edge");
                            }
                            path.add(c);
                        }
                        if(!path.isEmpty()){
                            cavePortal=q;cavePath.addAll(path);caveDig=y.getBoolean("caveDig");
                            caveExtending=y.getBoolean("caveExtending");caveProject=y.getBoolean("caveProject");
                            deepMode=y.getBoolean("deepMode");
                            // An older deep survey can share a portal with a supply
                            // detour. Its completion must not promote the exit path
                            // to the permanent route when a server restarts.
                            caveComplete=y.getBoolean("caveComplete")||(deepMode&&deepDone.contains(q));
                            if(deepMode)visitedDeep(q).addAll(path);
                            projectStartLength=Math.max(0,Math.min(PROJECT_RANGE,y.getInt("projectStartLength",0)));
                            projectLimit=Math.max(1,Math.min(PROJECT_RANGE,y.getInt("projectLimit",PROJECT_RANGE)));
                            caveReturning=true;
                        }
                    }
                }
            }
            if(format==2&&shaft!=null&&y.getBoolean("returning")){returning=true;returnReason="resuming committed mine exit after restart";}
            int recorded=y.getInt("deepestReachedY",Integer.MAX_VALUE);
            if(recorded>=-4096&&recorded<=4096)deepestReachedY=recorded;
            rememberDepth(deepestRememberedY());
            for(var cells:deepVisited.values())for(CaveCell c:cells)rememberDepth(c.y());
            for(CaveCell c:cavePath)rememberDepth(c.y());
            if(format==1)dirty=true; // Legacy stopped flag is deliberately ignored.
        }catch(Exception e){shaft=null;readable=false;logger.warning("Cannot load mine memory; original preserved: "+e);}
    }
    void save(){
        if(!readable||(!dirty&&!writer.failed()))return;
        try{
            // Capture only scalar values and detached lists on the server thread.
            // The worker exclusively owns the configuration after submission.
            YamlConfiguration y=new YamlConfiguration();y.set("format",2);
            if(shaft!=null){y.set("shaft",shaft.encode());y.set("maxVerifiedFrontier",maxVerifiedFrontier);}
            y.set("returning",returning);
            y.set("spatialRetries",spatialRetries.snapshot(System.currentTimeMillis()).entrySet().stream()
                    .map(e->e.getKey().world()+","+e.getKey().kind()+","+e.getKey().target().encode()+","+e.getValue()).toList());
            y.set("blastJournal",List.copyOf(blastJournal));
            y.set("undergroundHazards",undergroundHazards.entrySet().stream().map(e->e.getKey().world()+";"+e.getKey().cell().encode()+";"+e.getValue()).toList());
            if(outpost!=null)y.set("undergroundOutpost",outpost.world()+";"+outpost.stand().encode()+";"+encodeOutpostCell(outpost.chest())+";"+encodeOutpostCell(outpost.furnace()));
            y.set("blastFloors",blastFloors.stream().map(c->c.world()+","+c.cell().encode()).toList());
            if(deepestReachedY!=Integer.MAX_VALUE)y.set("deepestReachedY",deepestReachedY);
            y.set("retired",retired.stream().map(Shaft::encode).toList());
            y.set("sealed",sealed.stream().filter(retired::contains).map(Shaft::encode).toList());
            y.set("surfaceApproaches",surfaceApproaches.entrySet().stream().filter(e->e.getKey().equals(shaft)||retired.contains(e.getKey()))
                    .map(e->e.getKey().encode()+";"+String.join(";",e.getValue().stream().map(CaveCell::encode).toList())).toList());
            y.set("surveyedPortals",surveyedPortals.stream().filter(q->q.shaft().equals(shaft)||retired.contains(q.shaft())).map(Portal::encode).toList());
            y.set("finishedProjects",finishedProjects.stream().filter(surveyedPortals::contains).map(Portal::encode).toList());
            y.set("extendedPassages",extendedPassages.stream().filter(mappedPassages::containsKey).map(Portal::encode).toList());
            y.set("mappedPassages",mappedPassages.entrySet().stream().filter(e->e.getKey().shaft().equals(shaft)||retired.contains(e.getKey().shaft())).map(e->e.getKey().encode()+";"+String.join(";",e.getValue().stream().map(CaveCell::encode).toList())).toList());
            y.set("caveLeads",caveLeads.entrySet().stream().filter(e->e.getValue().shaft().equals(shaft)||retired.contains(e.getValue().shaft()))
                    .map(e->e.getValue().encode()+";"+e.getKey().cell().encode()).toList());
            y.set("deepVisited",deepVisited.entrySet().stream().filter(e->e.getKey().shaft().equals(shaft)||retired.contains(e.getKey().shaft())).map(e->e.getKey().encode()+";"+String.join(";",e.getValue().stream().map(CaveCell::encode).toList())).toList());
            y.set("deepDone",deepDone.stream().filter(p->p.shaft().equals(shaft)||retired.contains(p.shaft())).map(Portal::encode).toList());
            y.set("oreMemoryVersion",ORE_MEMORY_VERSION);y.set("bottomRouteVersion",1);y.set("surveyPolicyVersion",1);
            y.set("surveyLimited",surveyLimited.stream().filter(p->p.shaft().equals(shaft)||retired.contains(p.shaft())).limit(512).map(Portal::encode).toList());
            y.set("surveyReviewAfter",surveyReviewAfter.entrySet().stream().filter(e->e.getValue()>System.currentTimeMillis()&&(e.getKey().shaft().equals(shaft)||retired.contains(e.getKey().shaft()))).limit(512).map(e->e.getKey().encode()+"|"+e.getValue()).toList());
            y.set("lastThreatCell",lastThreatCell);
            y.set("lastFatalCombat",lastFatalCombat);
            if(fatalCell!=null&&fatalWorld!=null){y.set("fatalCell",fatalWorld+","+fatalCell.encode());y.set("fatalUntil",fatalUntil);}
            y.set("dangerShafts",dangerShafts.entrySet().stream().filter(e->e.getValue()>System.currentTimeMillis()&&(e.getKey().equals(shaft)||retired.contains(e.getKey()))).map(e->e.getKey().encode()+"|"+e.getValue()).toList());
            y.set("portalRetry",portalRetry.entrySet().stream().filter(e->e.getValue()>System.currentTimeMillis()&&(e.getKey().shaft().equals(shaft)||retired.contains(e.getKey().shaft()))).limit(512).map(e->e.getKey().encode()+"|"+e.getValue()).toList());
            y.set("shaftOreMemory",shaftOreMemory.entrySet().stream().filter(e->!e.getValue().isEmpty()&&(e.getKey().equals(shaft)||retired.contains(e.getKey())))
                    .map(e->e.getKey().encode()+";"+String.join(";",e.getValue().stream().map(CaveCell::encode).toList())).toList());
            y.set("barrenSupplyBranches",barrenSupplyUntil.entrySet().stream().filter(e->mappedPassages.containsKey(e.getKey())&&e.getValue()>System.currentTimeMillis())
                    .map(e->e.getKey().encode()+";"+e.getValue()+";"+barrenSupplyMask.getOrDefault(e.getKey(),0)).toList());
            y.set("rememberedOres",rememberedOres.entrySet().stream().filter(e->!e.getValue().isEmpty()&&(e.getKey().shaft().equals(shaft)||retired.contains(e.getKey().shaft()))).map(e->e.getKey().encode()+";"+String.join(";",e.getValue().stream().map(CaveCell::encode).toList())).toList());
            y.set("deepLandmarks",deepLandmarks.entrySet().stream().filter(e->e.getKey().shaft().equals(shaft)||retired.contains(e.getKey().shaft())).map(e->e.getKey().encode()+";"+e.getValue().encode()).toList());
            if(cavePortal!=null){y.set("deepMode",deepMode);y.set("caveComplete",caveComplete);y.set("cavePortal",cavePortal.encode());y.set("cavePath",cavePath.stream().map(CaveCell::encode).toList());y.set("caveDig",caveDig);y.set("caveExtending",caveExtending);y.set("caveProject",caveProject);y.set("projectStartLength",projectStartLength);y.set("projectLimit",projectLimit);}
            y.set("inspectedThrough",inspectedThrough.entrySet().stream().filter(e->e.getKey().equals(shaft)||retired.contains(e.getKey())).map(e->e.getKey().encode()+"|"+e.getValue()).toList());
            y.set("blockedShafts",blockedShafts.entrySet().stream().filter(e->retired.contains(e.getKey())&&e.getValue()>System.currentTimeMillis()).map(e->e.getKey().encode()+"|"+e.getValue()).toList());
            writer.submit(y::saveToString);
            dirty=false;
        }catch(Exception e){logger.warning("Cannot snapshot mine memory: "+e);}
    }
}
