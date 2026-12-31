package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.type.Farmland;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Small garden near the self-selected shelter. Crops persist as ordinary world blocks. */
final class FarmingBrain {
    private static final int RADIUS=12;
    static final int GARDEN_TARGET=140, SEED_RESERVE=6;
    private static final int SECONDARY_CROP_TARGET=8;
    private long nextCensus,lastCensus;
    private final java.util.List<Location> coreRipeWheat=new java.util.ArrayList<>(),coreBareWheat=new java.util.ArrayList<>();
    java.util.List<Location> coreBareWheat(Location home,long now){
        if(layoutHome==null||home==null||!layoutHome.equals(home)||now<lastCensus||now-lastCensus>=15000)return java.util.List.of();
        return coreBareWheat.stream().map(Location::clone).toList();
    }
    java.util.List<Location> coreRipeWheat(Location home,long now){
        if(layoutHome==null||home==null||!layoutHome.equals(home)||now<lastCensus||now-lastCensus>=15000)return java.util.List.of();
        return coreRipeWheat.stream().map(Location::clone).toList();
    }
    private int loadedColumns, nearlyRipe;
    private int gardenY=Integer.MIN_VALUE,levelPlots,aislesGraded,retiredPlots;
    private boolean reorganize,retireHarvest;
    private int fertilized;private long nextFertilize;
    private static final int LEVEL_RANGE=4;
    private int irrigatedAtLevel,levelOpportunity;
    private static final int MIGRATION_WET_MIN=80;
    private boolean migrationReady(){return irrigatedAtLevel>=MIGRATION_WET_MIN&&levelPlots>=MIGRATION_WET_MIN;}
    private String levelState="surveying water and land";
    private long nextGrade,terraceDeadline;
    private int pillarsRemoved,terraceFills,terraceCuts,terraceCandidates;
    private record TerraceJob(Location block,Location stand,boolean fill,boolean pillar,Material expected,double score){}
    private TerraceJob terraceJob;
    private final java.util.LinkedHashMap<Location,Long> terraceDeferred=new java.util.LinkedHashMap<>();
    private String gradeState="waiting for crop census";
    private record FoodAccess(Location stand,Location floor,Location crop){}
    private FoodAccess foodAccess;
    private long nextFoodAccess,foodAccessDeadline;
    private int foodAccessSteps,foodAccessDeferrals;
    private boolean accessCandidate(FoodAccess job,Location home,WanderController nav){
        Location floor=job.floor(),stand=job.stand(),crop=job.crop();World w=home.getWorld();
        int x=floor.getBlockX(),y=floor.getBlockY(),z=floor.getBlockZ();
        if(y<=w.getMinHeight()+1||y+3>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4)
                ||!w.getWorldBorder().isInside(floor.clone().add(.5,.5,.5))||!gardenArea(floor,home)
                ||!nav.gardenEditAllowed(floor)||!nav.gardenEditAllowed(floor.clone().add(0,1,0))
                ||!nav.repairStandSafe(stand,floor.getBlock())||!floor.getBlock().getType().isAir()
                ||!floor.clone().add(0,1,0).getBlock().getType().isAir()||!floor.clone().add(0,2,0).getBlock().getType().isAir()
                ||!terraceBase(floor.getBlock().getRelative(0,-1,0)))return false;
        int feet=y+1,dy=feet-stand.getBlockY();
        if(Math.abs(dy)>1||Math.abs(x-stand.getBlockX())+Math.abs(z-stand.getBlockZ())!=1)return false;
        if(dy>0&&!stand.clone().add(0,2,0).getBlock().getType().isAir())return false;
        if(dy<0&&!floor.clone().add(0,3,0).getBlock().getType().isAir())return false;
        for(int[] d:SIDES){
            int a=x+d[0],b=z+d[1];
            if(!w.isChunkLoaded(a>>4,b>>4))return false;
            for(int h=-1;h<=2;h++){
                Block near=w.getBlockAt(a,y+h,b);
                if(near.getType()==Material.LAVA||near.getType()==Material.MAGMA_BLOCK||near.getType()==Material.FIRE
                        ||near.getType()==Material.CACTUS||near.getType().hasGravity()&&!terraceBase(near))return false;
            }
        }
        // Never replace a crop, irrigation source or existing construction.
        return valid(crop,crop.getBlock().getType(),true)&&isCrop(crop.getBlock().getType())
                &&cropVisible(new Location(w,x+.5,feet+1.62,z+.5),crop)
                &&nav.roofPlacementVisible(stand.clone().add(0,1.62,0),floor.getBlock());
    }
    boolean restoreFoodAccess(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(home==null||!home.getWorld().equals(body.getWorld())||body.getLocation().distanceSquared(home)>24*24)return false;
        observe(home);long now=System.currentTimeMillis();Location here=body.getLocation();World w=here.getWorld();
        if(!hasRipe()||verifiedHarvestChoices>0&&crop!=null&&harvest){foodAccess=null;return false;}
        if(foodAccess==null&&now<nextFoodAccess)return false;
        Material material=bag.count(Material.DIRT)>0?Material.DIRT:bag.count(Material.COBBLESTONE)>16?Material.COBBLESTONE:
                bag.count(Material.COBBLED_DEEPSLATE)>16?Material.COBBLED_DEEPSLATE:null;
        if(material==null){
            if(nav.storedSupply(Material.DIRT)>0&&nav.fetchSupply(body,bag,Material.DIRT,8))return true;
            for(Material m:new Material[]{Material.COBBLESTONE,Material.COBBLED_DEEPSLATE})if(nav.storedSupply(m)+bag.count(m)>16&&nav.fetchSupply(body,bag,m,24))return true;
            nextFoodAccess=now+10000;return false;
        }
        if(foodAccess==null){
            nextFoodAccess=now+8000;
            java.util.List<Location> ripe=new java.util.ArrayList<>();
            for(int dx=-RADIUS;dx<=RADIUS;dx++)for(int dz=-RADIUS;dz<=RADIUS;dz++){
                int x=home.getBlockX()+dx,z=home.getBlockZ()+dz;if(!w.isChunkLoaded(x>>4,z>>4))continue;
                for(int y=home.getBlockY()-LEVEL_RANGE;y<=home.getBlockY()+LEVEL_RANGE;y++){
                    if(y<=w.getMinHeight()||y+2>=w.getMaxHeight())continue;
                    Block b=w.getBlockAt(x,y,z);
                    if(isCrop(b.getType())&&valid(b.getLocation(),b.getType(),true))ripe.add(b.getLocation());
                }
            }
            if(ripe.isEmpty())return false;
            java.util.Set<Location> reachable=nav.gardenReachable(here);
            double best=Double.POSITIVE_INFINITY;FoodAccess chosen=null;
            for(Location q:reachable){
                // If a reachable stand can already harvest any ripe crop,
                // avoid building an unnecessary new block.
                for(Location p:ripe)if(Math.abs(q.getBlockX()-p.getBlockX())+Math.abs(q.getBlockZ()-p.getBlockZ())>=1
                        &&Math.abs(q.getBlockX()-p.getBlockX())+Math.abs(q.getBlockZ()-p.getBlockZ())<=4&&Math.abs(q.getBlockY()-p.getBlockY())<=2
                        &&q.distanceSquared(p.clone().add(.5,0,.5))<20&&nav.repairStandSafe(q,p.getBlock())
                        &&cropVisible(q.clone().add(0,1.62,0),p)&&nav.timberDistance(here,q)!=Integer.MAX_VALUE){
                    nextSelection=0;failedStands.remove(q);return false;
                }
            }
            for(Location q:reachable){
                if(q.distanceSquared(home)>16*16)continue;
                for(int[] d:SIDES)for(int dy=-1;dy<=1;dy++){
                    Location landing=q.clone().add(d[0],dy,d[1]);Location floor=landing.getBlock().getRelative(0,-1,0).getLocation();
                    if(!w.isChunkLoaded(floor.getBlockX()>>4,floor.getBlockZ()>>4)||!floor.getBlock().getType().isAir()||!gardenArea(floor,home)||!aisle(landing,home))continue;
                    for(Location p:ripe){
                        double distance=landing.distanceSquared(p.clone().add(.5,0,.5));
                        if(distance>16||distance<.5)continue;
                        double score=here.distanceSquared(q)+distance*2+Math.abs(landing.getBlockY()-gardenY)*5;
                        if(score>=best)continue;
                        FoodAccess job=new FoodAccess(q,floor,p);
                        if(accessCandidate(job,home,nav)&&nav.timberDistance(here,q)!=Integer.MAX_VALUE){best=score;chosen=job;}
                    }
                }
            }
            foodAccess=chosen;foodAccessDeadline=now+20000;
        }
        if(foodAccess==null)return false;
        FoodAccess job=foodAccess;
        if(now>=foodAccessDeadline||!accessCandidate(job,home,nav)){
            foodAccess=null;foodAccessDeferrals++;nextFoodAccess=now+15000;return false;
        }
        if(here.distanceSquared(job.stand())>.12){
            if(nav.approachProject(body,job.stand())){nav.setWorkState("walking to verified crop access step");return true;}
            foodAccess=null;foodAccessDeferrals++;return false;
        }
        Block block=job.floor().getBlock();
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+1,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getNearbyEntities(3,3,3))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return false;
        if(!nav.roofPlacementVisible(body.getEyeLocation(),block)||!bag.consumePlain(material,1))return false;
        block.setType(material,false);nav.groundsEdited(block);body.swingMainHand();foodAccessSteps++;
        foodAccess=null;nextSelection=0;nextCensus=0;failedStands.clear();
        nav.setWorkState("built dedicated garden access step");return true;
    }
    boolean harvestSoon(){return nearlyRipe>0&&ripeObserved==0;}
    private int foodTarget=SurvivalNeeds.FOOD_RESERVE;
    void foodTarget(int target){foodTarget=Math.max(SurvivalNeeds.FOOD_RESERVE,target);}
    boolean hasRipe(){return ripeObserved>0;}
    int ripeCount(){return ripeObserved;}
    int nearRipeCount(){return nearlyRipe;}
    boolean needsSeeds(Backpack bag){
        return wheat+carrots+berries<GARDEN_TARGET&&bag.count(Material.WHEAT_SEEDS)<SEED_RESERVE;
    }
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private Location crop, stand, deferred;
    private long nextSelection,deferredUntil,approachDeadline;
    private double bestApproachDistance=Double.POSITIVE_INFINITY;
    private Location approachStand;
    private final java.util.LinkedHashMap<Location,Long> failedStands=new java.util.LinkedHashMap<>();
    private int failedGardenRoutes;
    private Material type;
    private boolean harvest;
    private int cooldown, work, failures, deferTicks;
    private String state="waiting for settlement";
    private int berries, carrots, wheat, organized;
    private int breadMade, soilPrepared, ripeObserved, harvestedCrops, tilled, plantedCrops;
    int projectProgress(){return harvestedCrops+soilPrepared+tilled+plantedCrops+aislesGraded+terraceFills+terraceCuts+retiredPlots+pillarsRemoved+fertilized+irrigatedCells;}
    String projectPhase(){return state;}
    private Location layoutHome;
    private final java.util.Set<Long> gardenFootprint=new java.util.HashSet<>();
    private static long column(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    boolean gardenArea(Location p,Location home){return home!=null&&layoutHome!=null&&home.getWorld().equals(p.getWorld())&&layoutHome.getWorld().equals(home.getWorld())&&layoutHome.getBlockX()==home.getBlockX()&&layoutHome.getBlockZ()==home.getBlockZ()&&Math.abs(p.getBlockY()-gardenY)<=4&&gardenFootprint.contains(column(p.getBlockX(),p.getBlockZ()));}
    private Location basin,basinStand,sourceWater,sourceStand;
    private int irrigationRetry,irrigatedCells;
    private long batchUntil,nextIrrigationProbe,irrigationDeadline;
    private String irrigationState="idle";

    String describe() {
        return "Farm: "+state+" | Berry bushes observed: "+berries+" | Carrot plants observed: "+carrots+" | Wheat observed: "+wheat+" | Garden footprint columns: "+gardenFootprint.size()+" | Layout: three crop columns per access aisle | In planned rows: "+organized+"/"+(berries+carrots+wheat)+" | Garden total: "+(berries+carrots+wheat)+"/"+GARDEN_TARGET+" | Ripe observed: "+ripeObserved+" | Nearly ripe: "+nearlyRipe+" | Scan age: "+(lastCensus==0?"not scanned":Math.max(0,(System.currentTimeMillis()-lastCensus)/1000)+"s")+" | Loaded columns: "+loadedColumns+" | Harvested: "+harvestedCrops+" | Bread made: "+breadMade+" | Crops fertilized: "+fertilized+" | Soil prepared: "+soilPrepared+" | Newly planted: "+plantedCrops+" | Tilled with hoe: "+tilled+" | Irrigated cells: "+irrigatedCells+" | Irrigation: "+irrigationState+" | Failed garden approaches: "+failedGardenRoutes+" | Deferred stands: "+failedStands.size()+" | Garden level Y: "+(gardenY==Integer.MIN_VALUE?"unknown":gardenY)+" | Plants at level: "+levelPlots+" | Hydrated plots at level: "+irrigatedAtLevel+" | Level opportunity: "+levelOpportunity+" | Level selection: "+levelState+" | Aisles graded: "+aislesGraded+" | Retired lower plots: "+retiredPlots+" | Pillar tops removed: "+pillarsRemoved+" | Terrace fills: "+terraceFills+" | Terrace cuts: "+terraceCuts+" | Reachable garden cells: "+reachableGardenStands+" | Harvest demand: "+harvestDemand+" | Carried food target: "+foodTarget+" | Verified harvest choices: "+verifiedHarvestChoices+" | Terrace candidates: "+terraceCandidates+" | Terrace target: "+(terraceJob==null?"none":terraceJob.block().getBlockX()+","+terraceJob.block().getBlockY()+","+terraceJob.block().getBlockZ())+" | Food access steps/deferrals: "+foodAccessSteps+"/"+foodAccessDeferrals+" | Grading: "+gradeState+(crop==null?"":" | Crop target: "+crop.getBlockX()+","+crop.getBlockY()+","+crop.getBlockZ());
    }

    void reset() {
        crop=null; stand=null; deferred=null; type=null; cooldown=0; work=0;
        nextSelection=0;deferredUntil=0;harvestDemand=false;failedStands.clear();failedGardenRoutes=0;nearlyRipe=0;
        batchUntil=nextIrrigationProbe=irrigationDeadline=0;
        basin=null;basinStand=null;sourceWater=null;sourceStand=null;irrigationRetry=0;irrigatedCells=0;irrigationState="idle";
        gardenY=Integer.MIN_VALUE;levelPlots=0;aislesGraded=0;retiredPlots=0;nextGrade=0;gradeState="waiting for crop census";
        foodAccess=null;nextFoodAccess=0;foodAccessSteps=0;foodAccessDeferrals=0;
        terraceJob=null;terraceDeferred.clear();terraceDeadline=0;pillarsRemoved=0;terraceFills=0;terraceCuts=0;terraceCandidates=0;
        failures=0; deferTicks=0; berries=0; carrots=0; wheat=0; organized=0;breadMade=0;soilPrepared=0;tilled=0;plantedCrops=0;ripeObserved=0;harvestedCrops=0;nextCensus=0;lastCensus=0;loadedColumns=0;layoutHome=null;gardenFootprint.clear(); state="waiting for settlement";
    }

    void interrupt() { work=0; }
    boolean awaitingGrowth(){return wheat+carrots+berries>0&&ripeObserved==0;}

    boolean fertilize(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(home==null||bag.count(Material.BONE_MEAL)==0||body.getLocation().distanceSquared(home)>18*18)return false;
        long now=System.currentTimeMillis();if(now<nextFertilize)return false;nextFertilize=now+1000;
        Location here=body.getLocation(),best=null,target=null;double score=Double.POSITIVE_INFINITY;
        for(Location q:nav.gardenReachable(here)){
            for(int[] d:SIDES)for(int dy=-1;dy<=1;dy++){
                Location p=q.clone().add(d[0]-.5,dy,d[1]-.5);
                if(Math.abs(p.getBlockX()-home.getBlockX())>RADIUS||Math.abs(p.getBlockZ()-home.getBlockZ())>RADIUS||!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))continue;
                Block b=p.getBlock();
                if(b.getType()!=Material.WHEAT||!(b.getBlockData() instanceof Ageable a)||a.getAge()>=a.getMaximumAge()||!nav.repairStandSafe(q,b)||!visible(q.clone().add(0,1.62,0),b.getLocation()))continue;
                double n=here.distanceSquared(q);if(n<score){score=n;best=q;target=b.getLocation();}
            }
        }
        if(best==null)return false;
        if(here.distanceSquared(best)>.12){nextFertilize=now+100;return nav.approachSupply(body,best);}
        Block b=target.getBlock();if(!(b.getBlockData() instanceof Ageable a)||a.getAge()>=a.getMaximumAge()||!visible(body.getEyeLocation(),target))return false;
        if(!bag.consumePlain(Material.BONE_MEAL,1))return false;
        a.setAge(Math.min(a.getMaximumAge(),a.getAge()+java.util.concurrent.ThreadLocalRandom.current().nextInt(2,6)));
        b.setBlockData(a,false);fertilized++;nextCensus=0;body.swingMainHand();nav.setWorkState("fertilizing wheat with recycled bone meal");return true;
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,Location home) {
        long now=System.currentTimeMillis();
        if(now>=deferredUntil)deferred=null;
        failedStands.values().removeIf(t->t<=now);
        if (home==null) { state="waiting for home site"; return false; }
        Location here=body.getLocation();
        if (!home.getWorld().equals(here.getWorld())) return false;
        layoutHome=home;
        observe(home);
        // Injury is a reason to prioritize renewable food, not to prohibit
        // planting forever. Only critical hunger suspends new crop work.
        boolean urgent=needs.food()<=8&&bag.foodReserve()==0||needs.food()<=3
                ||needs.recovering()&&needs.food()<18&&bag.foodReserve()==0;
        if(irrigationRetry>0)irrigationRetry--;
        if(urgent){sourceWater=null;sourceStand=null;}
        reorganize=!urgent&&needs.food()>=15&&needs.health()>=14&&bag.foodReserve()>=25;
        if(retireHarvest&&!reorganize)retireHarvest=false;
        if(crop!=null&&!harvest&&crop.getBlockY()!=home.getBlockY()){crop=null;stand=null;work=0;}
        // Only extend an actual harvest. A stale census, failed approach or
        // low personal reserve must never postpone a meal.
        int grain=bag.count(Material.WHEAT);
        if(now>=batchUntil)batchUntil=0;
        long day=here.getWorld().getTime();
        boolean batching=batchUntil>0&&(day<10500||day>=23000)&&hasRipe()&&!urgent&&bag.usedSlots()<25
                &&SupplyPolicy.batchWheat(grain,bag.foodReserve(),foodTarget,needs.food(),needs.health())
                &&(crop!=null?harvest:now>=nextSelection&&choose(home,here,nav,bag,true));
        if(grain>=3&&bag.foodReserve()<foodTarget&&!batching){
            batchUntil=0;
            int access=nav.workshopAccess(body,bag);
            if(access!=2)return access==1;
            if(bag.craft(java.util.Map.of(Material.WHEAT,3),new ItemStack(Material.BREAD,1))){
                breadMade++;state="crafted bread";nav.setWorkState(state);cooldown=0;return true;
            }
        }
        if((urgent||levelPlots>=GARDEN_TARGET||!reorganize&&berries+carrots+wheat>=GARDEN_TARGET)&&crop!=null&&!harvest){crop=null;stand=null;work=0;failures=0;}
        if (cooldown>0) { cooldown--; if(crop!=null){nav.setWorkState("waiting for next garden action");return true;} return false; }
        if (crop==null) {
            if(now<nextSelection)return false;
            if (here.distanceSquared(home)>18*18) {
                // Check actual loaded plots even after a restart. Travel to a
                // real crop's accessible work position, not the house anchor.
                if(!choose(home,here,nav,bag,urgent)){
                    nextSelection=now+3000;return false; // retain the specific result from choose()
                }
            }
            if(crop==null&&!urgent&&needs.food()>12&&bag.foodReserve()>=25
                    &&(!hasRipe()||bag.foodReserve()>=foodTarget)
                    &&(basin!=null||levelPlots==0||irrigatedAtLevel<levelPlots||bag.has(Material.WATER_BUCKET))
                    &&irrigationRetry==0&&irrigate(body,nav,bag,home))return true;
            if (crop==null&&!choose(home,here,nav,bag,urgent)) {
                if(!urgent&&needs.food()>12&&bag.foodReserve()>=4&&irrigationRetry==0
                        &&irrigate(body,nav,bag,home))return true;
                nextSelection=now+3000;return false;
            }
        }
        return workCrop(body,nav,bag,home,urgent,here,now);
    }
    int harvested(){return harvestedCrops;}
    void coreHarvestVerified(){harvestedCrops++;ripeObserved=Math.max(0,ripeObserved-1);}
    void coreBreadVerified(){breadMade++;}
    void corePlantVerified(){plantedCrops++;nextCensus=0;}
    // The home anchor is not the only legal work position at a real table.
    private Location breadStand(Location home,Location here,WanderController nav,Backpack bag){
        if(bag.count(Material.WHEAT)<3||bag.foodReserve()>=foodTarget
                ||bag.plainCapacity(Material.BREAD)<=0||!nav.installedWorkbench())return null;
        Location table=home.getBlock().getLocation().add(1,0,0);
        if(!nav.localWorkCell(table)||table.getBlock().getType()!=Material.CRAFTING_TABLE)return null;
        Location best=null;int cost=Integer.MAX_VALUE;
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-1;dy<=1;dy++){
            Location stand=table.clone().add(dx+.5,dy,dz+.5);
            if(!nav.localWorkCell(stand)||!nav.canStand(stand)
                    ||!visible(stand.clone().add(0,1.62,0),table))continue;
            int distance=nav.stockDistance(here,stand);
            if(distance<cost){best=stand;cost=distance;}
        }
        return best;
    }
    boolean probeBread(Location home,Location here,WanderController nav,Backpack bag){
        return breadStand(home,here,nav,bag)!=null;
    }
    boolean provisionBread(Mannequin body,WanderController nav,Backpack bag,Location home){
        Location stand=breadStand(home,body.getLocation(),nav,bag);
        if(stand==null)return false;
        if(body.getLocation().distanceSquared(stand)>.12)return nav.approachStock(body,stand);
        if(!visible(body.getEyeLocation(),home.getBlock().getLocation().add(1,0,0)))return false;
        if(!bag.craft(java.util.Map.of(Material.WHEAT,3),new ItemStack(Material.BREAD,1)))return false;
        breadMade++;state="crafted bread to replenish reserve";nav.setWorkState(state);return true;
    }
    boolean probeHarvest(Location home,Location here,WanderController nav,Backpack bag){
        long now=System.currentTimeMillis();
        if(bag.usedSlots()>=25||!hasRipe()||bag.foodReserve()>=foodTarget||now<nextSelection)return false;
        failedStands.values().removeIf(t->t<=now);
        if(now>=deferredUntil)deferred=null;
        if(crop==null){
            layoutHome=home;
            reorganize=false;
            if(!choose(home,here,nav,bag,true))return false;
        }
        if(!harvest||stand==null)return false;
        if(!nav.localWorkCell(crop)||!nav.localWorkCell(stand)||!valid(crop,type,true)
                ||!nav.canStand(stand)||nav.timberDistance(here,stand)==Integer.MAX_VALUE){
            abandon();return false;
        }
        return true;
    }
    boolean maintainHarvest(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(!harvest||crop==null||stand==null||!nav.localWorkCell(crop)||!nav.localWorkCell(stand)
                ||bag.usedSlots()>=25)return false;
        retireHarvest=false;
        return workCrop(body,nav,bag,home,true,body.getLocation(),System.currentTimeMillis());
    }
    private boolean workCrop(Mannequin body,WanderController nav,Backpack bag,Location home,
                             boolean urgent,Location here,long now){
        if ((!valid(crop,type,harvest)&&!(!harvest&&!urgent&&canPrepare(crop,type,bag))) || !nav.canStand(stand) || (!harvest&&!aisle(stand,home))) {
            abandon(); return false;
        }
        if (here.distanceSquared(stand)>.12) {
            work=0; state="walking to garden";
            double distance=here.distanceSquared(stand);
            if(!stand.equals(approachStand)){
                approachStand=stand.clone();bestApproachDistance=distance;approachDeadline=now+20000;
            }else if(distance+1<bestApproachDistance){
                bestApproachDistance=distance;approachDeadline=now+20000;
            }
            boolean timedOut=now>=approachDeadline;
            if(!timedOut&&nav.approachProject(body,stand)) { nav.setWorkState(state); failures=0; return true; }
            if(timedOut||++failures>=2){
                // A failed approach is evidence against this stand, not the crop.
                if(failedStands.size()>=64)failedStands.remove(failedStands.keySet().iterator().next());
                failedStands.put(stand.clone(),now+90000);failedGardenRoutes++;approachStand=null;
                crop=null;stand=null;work=0;failures=0;cooldown=0;nextSelection=now+1000;
                state="garden stand unreachable; trying another position";
            }
            return false;
        }
        approachStand=null;
        if (!harvest&&(!nav.gardenEditAllowed(crop)||!nav.gardenEditAllowed(crop.clone().add(0,-1,0)))) { abandon(); return false; }
        if (!(harvest?cropVisible(body.getEyeLocation(),crop):visible(body.getEyeLocation(),crop))) { abandon(); return false; }
        boolean preparing=!harvest&&!valid(crop,type,false);
        boolean tilling=!harvest&&!preparing&&(type==Material.WHEAT||type==Material.CARROTS)
                &&crop.getBlock().getRelative(0,-1,0).getType()!=Material.FARMLAND;
        Material hoe=CraftingBrain.bestTool(bag,"HOE");
        if(tilling&&hoe==null){abandon();state="need hoe to create farmland";return false;}
        state=harvest?"harvesting garden":preparing?"leveling garden soil":tilling?"tilling garden soil":"planting garden";
        nav.setWorkState(state);
        Vector facing=crop.clone().add(.5,.4,.5).toVector().subtract(body.getEyeLocation().toVector());
        if(facing.lengthSquared()>.001) {
            Location look=here.clone().setDirection(facing);
            body.setRotation(look.getYaw(),look.getPitch());
        }
        if(work%5==0)body.swingMainHand();
        if(++work<10) return true;
        Block block=crop.getBlock();
        Material item=type==Material.WHEAT?Material.WHEAT_SEEDS:type==Material.CARROTS?Material.CARROT:Material.SWEET_BERRIES;
        if(preparing){
            if(!canPrepare(crop,type,bag)||bag.count(item)==0||!plannedRow(crop.getBlockX(),home.getBlockX(),type)
                    ||Math.max(Math.abs(crop.getBlockX()-home.getBlockX()),Math.abs(crop.getBlockZ()-home.getBlockZ()))<4){abandon();return false;}
            Block soil=block.getRelative(0,-1,0);
            BoundingBox area=new BoundingBox(soil.getX(),soil.getY(),soil.getZ(),soil.getX()+1,soil.getY()+2,soil.getZ()+1);
            if(body.getBoundingBox().overlaps(area)){abandon();return false;}
            for(var entity:body.getNearbyEntities(4,4,4))
                if(entity instanceof LivingEntity&&entity.getBoundingBox().overlaps(area)){abandon();return false;}
            if(!bag.consumePlain(Material.DIRT,1)){abandon();return false;}
            soil.setType(Material.DIRT,true);
            body.swingMainHand();soilPrepared++;work=0;cooldown=10;
            state="prepared level garden soil";nav.setWorkState(state);
            // Keep the intended crop and work position. Plant in a later tick.
            return true;
        }
        if (harvest) {
            boolean retire=retireHarvest&&reorganize&&migrationReady()&&crop.getBlockY()!=gardenY
                    &&nav.gardenEditAllowed(crop)&&nav.gardenEditAllowed(crop.clone().add(0,-1,0));
            if (block.getBlockData() instanceof Ageable age && collectCrop(block,item,bag,retire)) {
                if(type==Material.WHEAT&&batchUntil==0)batchUntil=now+30000;
                if(retire){
                    block.setType(Material.AIR,true);
                    Block soil=block.getRelative(0,-1,0);if(soil.getType()==Material.FARMLAND)soil.setType(Material.DIRT,true);
                    retiredPlots++;nav.groundsEdited(block);nav.groundsEdited(soil);census(home);
                }else{age.setAge(type==Material.SWEET_BERRY_BUSH?1:0);block.setBlockData(age,false);}
                harvestedCrops++;ripeObserved=Math.max(0,ripeObserved-1);body.swingMainHand();
                state="harvested "+(type==Material.WHEAT?Material.WHEAT:item).name();
            }else{
                abandon();batchUntil=0;state="waiting for harvest space or replanting stock";
                nav.setWorkState(state);return false;
            }
        } else {
            BoundingBox box=new BoundingBox(block.getX(),block.getY()-1,block.getZ(),
                    block.getX()+1,block.getY()+1,block.getZ()+1);
            if(body.getBoundingBox().overlaps(box)) { abandon(); return false; }
            for(var entity:body.getNearbyEntities(4,4,4))
                if(entity instanceof LivingEntity && entity.getBoundingBox().overlaps(box)) {
                    abandon(); return false;
                }
            if(tilling){
                // Tilling and planting are separate world actions, as in
                // vanilla. No seed is consumed until actual planting.
                if(bag.count(item)==0||!valid(crop,type,false)||!bag.useTool(hoe,null)){
                    abandon();state="hoe or seed unavailable";return false;
                }
                Block soil=block.getRelative(0,-1,0);
                soil.setType(Material.FARMLAND,false);
                if(soil.getBlockData() instanceof Farmland data) {
                    data.setMoisture(data.getMaximumMoisture());
                    soil.setBlockData(data,false);
                }
                tilled++;body.swingMainHand();work=0;
                state="tilling garden soil";nav.setWorkState(state);return true;
            }
            if(!bag.consumePlain(item,1)) { abandon(); return false; }
            block.setType(type,false);
            if(block.getBlockData() instanceof Ageable age) {
                age.setAge(0);
                block.setBlockData(age,false);
            }
            state="planted "+item.name();
            if(type==Material.WHEAT) wheat++; else if(type==Material.CARROTS) carrots++; else berries++;
            organized++;plantedCrops++;
        }
        nav.setWorkState(state);
        crop=null; stand=null; work=0; failures=0;
        // A successful harvest is evidence of a productive location. Continue
        // checking the garden without a forced exploration interval.
        cooldown=bag.foodReserve()<foodTarget?0:10;
        return true;
    }

    // Replant wheat and carrots out of actual loot, or pay for a missing
    // seed from the backpack in the same transaction. Berries keep the bush.
    private boolean collectCrop(Block block,Material seed,Backpack bag,boolean retire){
        var drops=new java.util.ArrayList<ItemStack>();
        boolean replant=!retire&&block.getType()!=Material.SWEET_BERRY_BUSH;
        for(ItemStack item:block.getDrops()){
            ItemStack drop=item.clone();
            if(replant&&drop.getType()==seed&&!drop.hasItemMeta()&&drop.getAmount()>0){
                replant=false;
                if(drop.getAmount()==1)continue;
                drop.setAmount(drop.getAmount()-1);
            }
            drops.add(drop);
        }
        if(drops.isEmpty())return false;
        return replant?bag.craftAll(java.util.Map.of(seed,1),drops):bag.addAll(drops);
    }

    // Give an already selected basin a short shift as soon as the missing
    // iron or bucket comes home. Do not start a fresh garden survey here.
    boolean resumeIrrigation(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,Location home){
        long now=System.currentTimeMillis();
        if(basin==null||crop!=null||now<nextIrrigationProbe||needs.health()<16||needs.food()<15
                ||bag.foodReserve()<30||body.getLocation().distanceSquared(home)>18*18)return false;
        if(irrigationDeadline==0){
            nextIrrigationProbe=now+10000;
            if(!bag.has(Material.WATER_BUCKET)&&!bag.has(Material.BUCKET)
                    &&nav.storedSupply(Material.WATER_BUCKET)+nav.storedSupply(Material.BUCKET)==0
                    &&bag.count(Material.IRON_INGOT)+bag.count(Material.RAW_IRON)
                    +nav.storedSupply(Material.IRON_INGOT)+nav.storedSupply(Material.RAW_IRON)<3&&!nav.furnacePending())return false;
            irrigationDeadline=now+30000;
        }
        if(now<irrigationDeadline&&irrigate(body,nav,bag,home)){
            nextIrrigationProbe=now+100;
            if(basin==null)irrigationDeadline=0;
            return true;
        }
        irrigationDeadline=0;nextIrrigationProbe=now+20000;return false;
    }

    // One contained water source in a crop row, never in the reserved aisle.
    // Inventory and existing world blocks remain the authoritative resources.
    private boolean irrigate(Mannequin body,WanderController nav,Backpack bag,Location home){
        Location here=body.getLocation();World w=here.getWorld();
        if(!w.equals(home.getWorld())||here.distanceSquared(home)>18*18)return false;
        if(bag.count(Material.WHEAT_SEEDS)==0&&bag.count(Material.CARROT)==0){
            irrigationState="waiting for crops to expand";return false;
        }
        if(basin==null||!validBasin(basin,home,nav)||!nav.canStand(basinStand)){
            basin=null;basinStand=null;sourceWater=null;sourceStand=null;
            double best=Double.POSITIVE_INFINITY;
            for(int dx=-Math.min(RADIUS,12);dx<=Math.min(RADIUS,12);dx++)for(int dz=-Math.min(RADIUS,12);dz<=Math.min(RADIUS,12);dz++){
                if(Math.max(Math.abs(dx),Math.abs(dz))<5||plannedCrop(home.getBlockX()+dx,home.getBlockX())==null)continue;
                int x=home.getBlockX()+dx,z=home.getBlockZ()+dz;
                if(!w.isChunkLoaded(x>>4,z>>4))continue;
                for(int dy=0;dy<=0;dy++){
                    int y=(gardenY==Integer.MIN_VALUE?home.getBlockY():gardenY)+dy;
                    Location p=new Location(w,x,y,z);
                    if(!validBasin(p,home,nav))continue;
                    Material type=plannedCrop(x,home.getBlockX());
                    if(type==Material.CARROTS&&bag.count(Material.CARROT)==0&&bag.count(Material.WHEAT_SEEDS)>0)type=Material.WHEAT;
                    if(type!=Material.WHEAT&&type!=Material.CARROTS)continue;
                    if(type==Material.WHEAT&&bag.count(Material.WHEAT_SEEDS)==0||
                            type==Material.CARROTS&&bag.count(Material.CARROT)==0)continue;
                    // Require at least two currently dry, otherwise plantable cells
                    // in the same row within the future hydration radius.
                    int useful=0;
                    for(int offset=-4;offset<=4;offset++){
                        if(offset==0||Math.abs(dz+offset)>RADIUS||!w.isChunkLoaded(x>>4,(z+offset)>>4))continue;
                        Block ground=w.getBlockAt(x,y-1,z+offset);
                        Material soil=ground.getType();
                        if((soil==Material.DIRT||soil==Material.GRASS_BLOCK||soil==Material.FARMLAND)
                                &&(w.getBlockAt(x,y,z+offset).getType().isAir()||isCrop(w.getBlockAt(x,y,z+offset).getType()))
                                &&w.getBlockAt(x,y+1,z+offset).getType().isAir()
                                &&!waterNearby(w,x,y-1,z+offset))useful++;
                    }
                    if(useful<2)continue;
                    for(int side:new int[]{-1,1}){
                        Location stand=p.clone().add(side+.5,0,.5);
                        if(!aisle(stand,home)||!nav.canStand(stand)||nav.timberDistance(here,stand)==Integer.MAX_VALUE||!visible(stand.clone().add(0,1.62,0),p.clone().add(0,-1,0)))continue;
                        double score=here.distanceSquared(stand)-useful*3;
                        if(score<best){best=score;basin=p;basinStand=stand;}
                    }
                }
            }
        }
        if(basin==null){irrigationState="no suitable dry row";irrigationRetry=100;return false;}
        if(!bag.has(Material.BUCKET)&&!bag.has(Material.WATER_BUCKET)){
            for(Material m:new Material[]{Material.WATER_BUCKET,Material.BUCKET})if(nav.storedSupply(m)>0&&nav.fetchSupply(body,bag,m,1)){irrigationState="fetching stored bucket";return true;}
            if(bag.count(Material.IRON_INGOT)<3){
                if(bag.count(Material.IRON_INGOT)+nav.storedSupply(Material.IRON_INGOT)>=3&&nav.fetchSupply(body,bag,Material.IRON_INGOT,3)){irrigationState="fetching iron for irrigation bucket";return true;}
                if((bag.has(Material.RAW_IRON)||nav.storedSupply(Material.RAW_IRON)>0||nav.furnacePending())
                        &&nav.processStoredOre(body,bag)){
                    irrigationState="processing ore for irrigation bucket";return true;
                }
                irrigationState="waiting for three iron ingots";irrigationRetry=40;return false;
            }
            int access=nav.workshopAccess(body,bag);
            if(access!=2)return access==1;
            boolean ok=bag.craft(java.util.Map.of(Material.IRON_INGOT,3),new ItemStack(Material.BUCKET,1));
            irrigationState=ok?"crafted bucket":"bucket recipe unavailable";nav.setWorkState(irrigationState);
            if(!ok)irrigationRetry=40;
            return ok;
        }
        if(!bag.has(Material.WATER_BUCKET)){
            if(sourceWater==null||!refillableSource(sourceWater)||!nav.canStand(sourceStand)){
                sourceWater=null;sourceStand=null;double best=Double.POSITIVE_INFINITY;
                for(int dx=-7;dx<=7;dx++)for(int dz=-7;dz<=7;dz++){
                    int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
                    if(!w.isChunkLoaded(x>>4,z>>4))continue;
                    for(int dy=-2;dy<=1;dy++){
                        Location p=new Location(w,x,here.getBlockY()+dy,z);
                        if(!refillableSource(p)||!nav.gardenEditAllowed(p))continue;
                        for(int[] d:SIDES)for(int h=0;h<=1;h++){
                            Location stand=p.clone().add(d[0]+.5,h,d[1]+.5);
                            if(!nav.canStand(stand)||nav.timberDistance(here,stand)==Integer.MAX_VALUE||!visible(stand.clone().add(0,1.62,0),p))continue;
                            double score=here.distanceSquared(stand);
                            if(score<best){best=score;sourceWater=p;sourceStand=stand;}
                        }
                    }
                }
            }
            if(sourceWater==null){irrigationState="no reachable replenishable source";irrigationRetry=80;return false;}
            if(here.distanceSquared(sourceStand)>.12){
                if(nav.approach(body,sourceStand)){irrigationState="walking to fill bucket";nav.setWorkState(irrigationState);return true;}
                sourceWater=null;sourceStand=null;irrigationRetry=80;return false;
            }
            if(!refillableSource(sourceWater)||!nav.gardenEditAllowed(sourceWater)||!visible(body.getEyeLocation(),sourceWater)){sourceWater=null;sourceStand=null;irrigationRetry=40;return false;}
            if(!bag.craft(java.util.Map.of(Material.BUCKET,1),new ItemStack(Material.WATER_BUCKET,1))){
                irrigationRetry=40;return false;
            }
            sourceWater.getBlock().setType(Material.AIR,true);
            sourceWater=null;sourceStand=null;
            irrigationState="filled water bucket";nav.setWorkState(irrigationState);body.swingMainHand();return true;
        }
        if(here.distanceSquared(basinStand)>.12){
            if(nav.approach(body,basinStand)){irrigationState="carrying water to garden";nav.setWorkState(irrigationState);return true;}
            basin=null;basinStand=null;irrigationRetry=80;return false;
        }
        Location soil=basin.clone().add(0,-1,0);
        if(!validBasin(basin,home,nav)||!visible(body.getEyeLocation(),soil)){basin=null;basinStand=null;irrigationRetry=80;return false;}
        Block block=soil.getBlock();
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+2,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){irrigationRetry=40;return false;}
        // One atomic inventory exchange: return the bucket and recover the soil.
        if(!bag.craftAll(java.util.Map.of(Material.WATER_BUCKET,1),
                java.util.List.of(new ItemStack(Material.BUCKET,1),new ItemStack(Material.DIRT,1)))){
            irrigationRetry=40;return false;
        }
        block.setType(Material.WATER,true);
        body.swingMainHand();irrigatedCells++;basin=null;basinStand=null;irrigationRetry=100;
        irrigationState="irrigated garden row";nav.setWorkState(irrigationState);return true;
    }

    private static boolean source(Block b){
        return b.getType()==Material.WATER&&b.getBlockData() instanceof org.bukkit.block.data.Levelled l&&l.getLevel()==0;
    }
    private static boolean refillableSource(Location p){
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(y<=w.getMinHeight()||y+1>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4)
                ||!w.getWorldBorder().isInside(p.clone().add(.5,.5,.5)))return false;
        if(!source(w.getBlockAt(x,y,z))||!w.getBlockAt(x,y+1,z).getType().isAir())return false;
        Block bottom=w.getBlockAt(x,y-1,z);
        if(!bottom.getType().isOccluding()&&!source(bottom))return false;
        int n=0;
        for(int[] d:SIDES){
            int a=x+d[0],c=z+d[1];
            if(!w.isChunkLoaded(a>>4,c>>4))return false;
            if(source(w.getBlockAt(a,y,c)))n++;
        }
        return n>=2;
    }
    private boolean validBasin(Location p,Location home,WanderController nav){
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        int dx=x-home.getBlockX(),dz=z-home.getBlockZ();
        if(!w.equals(home.getWorld())||Math.max(Math.abs(dx),Math.abs(dz))<5||Math.max(Math.abs(dx),Math.abs(dz))>RADIUS
                ||y!=(gardenY==Integer.MIN_VALUE?home.getBlockY():gardenY)||plannedCrop(x,home.getBlockX())==null
                ||!nav.irrigationAllowed(p)||!nav.gardenEditAllowed(p.clone().add(0,-1,0))||y-2<w.getMinHeight()||y+1>=w.getMaxHeight()
                ||!w.isChunkLoaded(x>>4,z>>4)||!w.getWorldBorder().isInside(p.clone().add(.5,.5,.5)))return false;
        if(!w.getBlockAt(x,y,z).getType().isAir()||!w.getBlockAt(x,y+1,z).getType().isAir())return false;
        Material soil=w.getBlockAt(x,y-1,z).getType();
        if(soil!=Material.GRASS_BLOCK&&soil!=Material.DIRT)return false;
        if(!w.getBlockAt(x,y-2,z).getType().isOccluding()||waterNearby(w,x,y-1,z))return false;
        // A contained one-block source cannot run down a slope or into an aisle.
        for(int[] d:SIDES){
            int a=x+d[0],c=z+d[1];
            if(!w.isChunkLoaded(a>>4,c>>4))return false;
            Block side=w.getBlockAt(a,y-1,c);
            if(side.getType()!=Material.FARMLAND&&(!side.getType().isOccluding()||side.getType().hasGravity()))return false;
        }
        return true;
    }

    private void abandon() {
        deferred=crop;deferredUntil=System.currentTimeMillis()+15000;
        crop=null; stand=null; work=0; failures=0; cooldown=0;nextSelection=System.currentTimeMillis()+1000;
        state="looking for accessible garden plot";
    }

    // Independent read-only crop census, including when a different goal is active.
    // The world blocks are the durable garden memory; no duplicate crop save.
    void observe(Location home){
        if(home==null||System.currentTimeMillis()<nextCensus)return;
        census(home);
    }
    private void census(Location home){
        World w=home.getWorld();
        int hx=home.getBlockX(),hy=home.getBlockY(),hz=home.getBlockZ();
        layoutHome=home.clone();gardenFootprint.clear();coreRipeWheat.clear();coreBareWheat.clear();
        lastCensus=System.currentTimeMillis();nextCensus=lastCensus+10_000L;
        berries=0; carrots=0; wheat=0; organized=0; ripeObserved=0;nearlyRipe=0;loadedColumns=0;
        int[] heights=new int[2*LEVEL_RANGE+1],wet=new int[heights.length],potential=new int[heights.length];
        // Count plants from the real world, including after a restart.
        for(int dx=-RADIUS;dx<=RADIUS;dx++) for(int dz=-RADIUS;dz<=RADIUS;dz++) {
            if(Math.max(Math.abs(dx),Math.abs(dz))<3) continue;
            int x=hx+dx,z=hz+dz;
            if(!w.isChunkLoaded(x>>4,z>>4)) continue;
            loadedColumns++;
            for(int dy=-LEVEL_RANGE;dy<=LEVEL_RANGE;dy++) {
                int y=hy+dy;
                if(y<=w.getMinHeight() || y+1>=w.getMaxHeight()) continue;
                Material m=w.getBlockAt(x,y,z).getType();
                if(m==Material.CARROTS) carrots++;
                else if(m==Material.SWEET_BERRY_BUSH) berries++;
                else if(m==Material.WHEAT) wheat++;
                int index=dy+LEVEL_RANGE;
                if(isCrop(m)){heights[index]++;if(waterNearby(w,x,y-1,z))wet[index]++;
                    for(int gx=-2;gx<=2;gx++)for(int gz=-2;gz<=2;gz++)
                        if(Math.abs(dx+gx)<=RADIUS&&Math.abs(dz+gz)<=RADIUS)gardenFootprint.add(column(x+gx,z+gz));
                }
                else if(m.isAir()&&Math.max(Math.abs(dx),Math.abs(dz))>=5&&plannedCrop(x,hx)!=null&&w.getBlockAt(x,y+1,z).getType().isAir()){
                    Material soil=w.getBlockAt(x,y-1,z).getType();
                    if(soil==Material.FARMLAND&&y==hy&&plannedCrop(x,hx)==Material.WHEAT&&coreBareWheat.size()<512)
                        coreBareWheat.add(new Location(w,x,y,z));
                    if((soil==Material.DIRT||soil==Material.GRASS_BLOCK||soil==Material.FARMLAND)&&waterNearby(w,x,y-1,z))potential[index]++;
                    else if(soil==Material.WATER&&waterNearbyExcept(w,x,y-1,z,true)){
                        for(int[] d:SIDES){int a=x+d[0],b=z+d[1];if(w.isChunkLoaded(a>>4,b>>4)&&w.getBlockAt(a,y-1,b).getType().isOccluding()){potential[index]++;break;}}
                    }
                }
                if(isCrop(m)&&w.getBlockAt(x,y,z).getBlockData() instanceof Ageable age){
                    if(age.getAge()==age.getMaximumAge()){
                        ripeObserved++;
                        if(m==Material.WHEAT&&coreRipeWheat.size()<512)coreRipeWheat.add(new Location(w,x,y,z));
                    }
                    else if(age.getAge()==age.getMaximumAge()-1)nearlyRipe++;
                }
                if(isCrop(m)&&plannedRow(x,hx,m)&&Math.max(Math.abs(dx),Math.abs(dz))>=4)organized++;
            }
        }
        // Ground garden crops are at the same feet Y as the house. The
        // irrigating source and farmland are one block lower. Never change
        // this target merely because an old shoreline terrace has more crops.
        int chosen=LEVEL_RANGE;
        gardenY=hy;levelPlots=heights[chosen];irrigatedAtLevel=wet[chosen];levelOpportunity=potential[chosen];
        levelState=migrationReady()?"house-level garden established":"building house-level garden; preserving productive legacy crops";
    }

    private static boolean terraceSoil(Material m){
        return m==Material.DIRT||m==Material.GRASS_BLOCK||m==Material.COARSE_DIRT||m==Material.ROOTED_DIRT;
    }
    private static boolean protectedPlant(Material m){
        return isCrop(m)||m==Material.FARMLAND||m==Material.POTATOES||m==Material.BEETROOTS
                ||m==Material.PUMPKIN_STEM||m==Material.MELON_STEM||m==Material.ATTACHED_PUMPKIN_STEM
                ||m==Material.ATTACHED_MELON_STEM||m==Material.SUGAR_CANE;
    }
    private static boolean dryTerraceBlock(Block b){
        return !b.isLiquid()&&b.getType()!=Material.BUBBLE_COLUMN
                &&!(b.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged());
    }
    private static boolean terraceBase(Block b){
        Material m=b.getType();
        // A short sand/gravel stack is usable only with verified solid ground.
        if(m.hasGravity()){
            if(m!=Material.SAND&&m!=Material.RED_SAND&&m!=Material.GRAVEL)return false;
            for(int depth=1;depth<=4;depth++){
                if(b.getY()-depth<=b.getWorld().getMinHeight())return false;
                Block below=b.getRelative(0,-depth,0);
                if(!dryTerraceBlock(below)||!below.getType().isOccluding())return false;
                if(!below.getType().hasGravity())return terraceBase(below);
            }
            return false;
        }
        return m.isOccluding()&&m!=Material.MAGMA_BLOCK
                &&(terraceSoil(m)||m==Material.STONE||m==Material.COBBLESTONE||m==Material.SANDSTONE
                ||m==Material.ANDESITE||m==Material.DIORITE||m==Material.GRANITE);
    }
    // Evaluate the surface AFTER an edit, not the global preferred crop height.
    // Count distinct horizontal neighbors, not multiple heights of one column.
    private boolean gradeValid(Block b,Location home,WanderController nav,boolean fill,boolean pillar){
        World w=b.getWorld();int x=b.getX(),y=b.getY(),z=b.getZ(),hy=home.getBlockY();
        int radius=Math.max(Math.abs(x-home.getBlockX()),Math.abs(z-home.getBlockZ()));
        if(radius<5||radius>RADIUS||y<hy-LEVEL_RANGE-1||y>hy+LEVEL_RANGE+1||y-2<=w.getMinHeight()||y+3>=w.getMaxHeight()
                ||!w.isChunkLoaded(x>>4,z>>4)||!nav.gardenEditAllowed(b.getLocation())
                ||!w.getWorldBorder().isInside(b.getLocation().add(.5,.5,.5)))return false;
        // All columns between existing crops belong to the same terrace.
        if(!gardenArea(b.getLocation(),home))return false;
        if(!pillar&&(fill?y>=gardenY:y<gardenY))return false;
        Block base=b.getRelative(0,-1,0);
        if(!terraceBase(base)||!dryTerraceBlock(base))return false;
        if(fill?!b.getType().isAir():!terraceSoil(b.getType()))return false;
        for(int h=-3;h<=3;h++){
            int cy=hy+h;if(cy<=w.getMinHeight()||cy>=w.getMaxHeight())return false;
            if(protectedPlant(w.getBlockAt(x,cy,z).getType()))return false;
        }
        // Exposed tops only; never remove a support under another object.
        for(int h=1;h<=3;h++)if(!b.getRelative(0,h,0).getType().isAir())return false;
        int feet=fill?y+1:y,flat=0,connected=0,oldConnections=0,solidSides=0,lowerNeighbors=0;
        boolean besideCrop=false,highCrop=false;
        for(int[] d:SIDES){
            int a=x+d[0],c=z+d[1];
            if(!w.isChunkLoaded(a>>4,c>>4))return false;
            for(int h=-1;h<=2;h++){
                Block near=w.getBlockAt(a,y+h,c);
                if(!dryTerraceBlock(near)&&!(pillar&&h==-1&&near.getType()==Material.WATER)||near.getType().hasGravity()&&!terraceBase(near))return false;
            }
            if(w.getBlockAt(a,y,c).getType().isOccluding())solidSides++;
            boolean neighbor=false,oldNeighbor=false;
            for(int dy=-1;dy<=1;dy++){
                int level=feet+dy;
                Location q=new Location(w,a+.5,level,c+.5);
                if(nav.canStand(q)){
                    // A step needs overhead clearance on its lower side.
                    if(dy==-1&&!w.getBlockAt(a,level+2,c).getType().isAir())continue;
                    neighbor=true;if(dy==0)flat++;
                }
                int oldFeet=fill?y:y+1;
                if(nav.canStand(new Location(w,a+.5,oldFeet+dy,c+.5)))oldNeighbor=true;
            }
            if(neighbor)connected++;
            if(oldNeighbor)oldConnections++;
            for(int level=y-3;level<=y-1;level++){
                if(level<=w.getMinHeight())continue;
                if(nav.canStand(new Location(w,a+.5,level,c+.5))){lowerNeighbors++;break;}
            }
            for(int level=Math.max(hy-2,feet-1);level<=Math.min(hy+2,feet+1);level++)
                if(isCrop(w.getBlockAt(a,level,c).getType()))besideCrop=true;
            for(int level=y+1;level<=Math.min(y+3,hy+3);level++)
                if(protectedPlant(w.getBlockAt(a,level,c).getType()))highCrop=true;
        }
        // Preserve the work area of nearby elevated crops (including diagonal
        // access), and recognize lower terraces around a taller isolated top.
        if(!fill)for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            if(Math.abs(dx)+Math.abs(dz)>2||dx==0&&dz==0)continue;
            int a=x+dx,c=z+dz;if(!w.isChunkLoaded(a>>4,c>>4))return false;
            for(int level=Math.max(hy-2,y-3);level<=Math.min(hy+3,y+3);level++){
                Material t=w.getBlockAt(a,level,c).getType();
                if(isCrop(t)&&level<=y+1)besideCrop=true;
                if(protectedPlant(t)&&level>=y+1)highCrop=true;
            }
        }
        if(!besideCrop)return false;
        // A completely disconnected soil spike cannot be an existing path
        // to an elevated crop. Preserve all connected upper access.
        if(pillar)return !fill&&solidSides==0&&(!highCrop||oldConnections==0)&&(flat>=1&&connected>=2&&connected>oldConnections
                ||oldConnections==0&&lowerNeighbors>=1&&terraceSoil(base.getType()));
        if(!fill&&highCrop)return false;
        if(connected<1)return false;
        // A reachable supported step beside a crop can restore access.
        // Cuts and fills must improve connectivity, not turn a path into a tower.
        if(fill)return flat>=1&&connected>=oldConnections&&feet<=gardenY;
        return flat>=1&&connected>=oldConnections&&feet>=gardenY;
    }
    private void deferTerrace(long now){
        if(terraceJob!=null){
            if(terraceDeferred.size()>=96)terraceDeferred.remove(terraceDeferred.keySet().iterator().next());
            terraceDeferred.put(terraceJob.stand(),now+90000);
        }
        terraceJob=null;nextGrade=now+1200;
    }
    boolean gradeAisle(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(home==null||!home.getWorld().equals(body.getWorld())||body.getLocation().distanceSquared(home)>18*18)return false;
        observe(home);long now=System.currentTimeMillis();
        if(gardenY==Integer.MIN_VALUE)return false;
        if(terraceJob==null&&now<nextGrade)return false;
        Location here=body.getLocation();World w=here.getWorld();
        terraceDeferred.values().removeIf(t->t<=now);
        if(terraceJob==null){
            nextGrade=now+3000;terraceCandidates=0;
            TerraceJob best=null;
            int hy=home.getBlockY();
            for(int dx=-RADIUS;dx<=RADIUS;dx++)for(int dz=-RADIUS;dz<=RADIUS;dz++){
                if(Math.max(Math.abs(dx),Math.abs(dz))<5)continue;
                int x=home.getBlockX()+dx,z=home.getBlockZ()+dz;
                if(!w.isChunkLoaded(x>>4,z>>4))continue;
                for(int y=gardenY+2;y>=gardenY-2;y--){
                    if(y-2<=w.getMinHeight()||y+3>=w.getMaxHeight())continue;
                    Block block=w.getBlockAt(x,y,z);
                    boolean fill=block.getType().isAir();
                    if(fill&&bag.count(Material.DIRT)==0||!fill&&CraftingBrain.bestTool(bag,"SHOVEL")==null)continue;
                    boolean pillar=!fill&&gradeValid(block,home,nav,false,true);
                    if(!pillar&&!gradeValid(block,home,nav,fill,false))continue;
                    terraceCandidates++;
                    for(int[] d:SIDES)for(int dy=-2;dy<=1;dy++){
                        Location q=new Location(w,x+d[0]+.5,y+dy,z+d[1]+.5);
                        double score=here.distanceSquared(q)+(pillar?-10000:fill?12:0);
                        if(best!=null&&score>=best.score()||terraceDeferred.containsKey(q)||nav.targetDeferred(q,false)
                                ||nav.timberDistance(here,q)==Integer.MAX_VALUE||!nav.repairStandSafe(q,block)||!visible(q.clone().add(0,1.62,0),block.getLocation()))continue;
                        best=new TerraceJob(block.getLocation(),q,fill,pillar,block.getType(),score);
                    }
                }
            }
            terraceJob=best;terraceDeadline=now+20000;
            if(best==null){gradeState="no safe reachable terrace edit";return false;}
        }
        TerraceJob job=terraceJob;
        if(!w.isChunkLoaded(job.block().getBlockX()>>4,job.block().getBlockZ()>>4)){deferTerrace(now);return false;}
        Block target=job.block().getBlock();
        if(target.getType()!=job.expected()||!gradeValid(target,home,nav,job.fill(),job.pillar())
                ||!nav.repairStandSafe(job.stand(),target)||now>=terraceDeadline){
            deferTerrace(now);gradeState="terrace site changed or unreachable";return false;
        }
        if(here.distanceSquared(job.stand())>.12){
            if(nav.approachProject(body,job.stand())){
                gradeState=job.pillar()?"walking to isolated soil top":"walking to terrace edit";nav.setWorkState(gradeState);return true;
            }
            deferTerrace(now);gradeState="terrace approach deferred";return false;
        }
        if(!visible(body.getEyeLocation(),target.getLocation())){deferTerrace(now);return false;}
        BoundingBox box=new BoundingBox(target.getX(),target.getY(),target.getZ(),target.getX()+1,target.getY()+2,target.getZ()+1);
        if(body.getBoundingBox().overlaps(box)){deferTerrace(now);return false;}
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){deferTerrace(now);return false;}
        if(job.fill()){
            if(!bag.consumePlain(Material.DIRT,1)){deferTerrace(now);return false;}
            target.setType(Material.DIRT,true);terraceFills++;
        }else{
            Material shovel=CraftingBrain.bestTool(bag,"SHOVEL");
            if(shovel==null||!bag.useToolAll(shovel,new java.util.ArrayList<>(target.getDrops(bag.tool(shovel))))){deferTerrace(now);return false;}
            target.setType(Material.AIR,true);terraceCuts++;if(job.pillar())pillarsRemoved++;
        }
        body.swingMainHand();aislesGraded++;nav.groundsEdited(target);
        Location edited=target.getLocation();failedStands.keySet().removeIf(q->q.getWorld().equals(edited.getWorld())&&q.distanceSquared(edited)<=9);
        terraceDeferred.keySet().removeIf(q->q.getWorld().equals(edited.getWorld())&&q.distanceSquared(edited)<=9);
        nextSelection=0;crop=null;stand=null;work=0;nextCensus=0;terraceJob=null;nextGrade=now+1200;
        gradeState=job.pillar()?"removed isolated soil top":job.fill()?"filled connected terrace hollow":"lowered terrace ridge";
        nav.setWorkState(gradeState);return true;
    }

    private boolean choose(Location home,Location here,WanderController nav,Backpack bag,boolean urgent) {
        World w=home.getWorld();
        int hx=home.getBlockX(),hy=home.getBlockY(),hz=home.getBlockZ();
        census(home);
        reachableGarden=nav.gardenReachable(here);reachableGardenStands=reachableGarden.size();verifiedHarvestChoices=0;
        // Legacy crops do not consume the new level's capacity during migration.
        boolean space=levelPlots<GARDEN_TARGET&&(berries+carrots+wheat<GARDEN_TARGET||reorganize);
        boolean plantCarrots=!urgent && space && carrots<SECONDARY_CROP_TARGET && bag.count(Material.CARROT)>0;
        boolean plantBerries=!urgent && space && berries<SECONDARY_CROP_TARGET && bag.count(Material.SWEET_BERRIES)>0;
        boolean plantWheat=!urgent && space && bag.count(Material.WHEAT_SEEDS)>0;
        boolean gather=bag.foodReserve()<foodTarget;
        retireHarvest=false;
        harvestDemand=gather;
        boolean hasHoe=CraftingBrain.bestTool(bag,"HOE")!=null;
        double best=Double.POSITIVE_INFINITY;
        for(int dx=-RADIUS;dx<=RADIUS;dx++) for(int dz=-RADIUS;dz<=RADIUS;dz++) {
            if(Math.max(Math.abs(dx),Math.abs(dz))<3) continue;
            // Keep the doorway clear of new planting, but harvest existing crops there.
            int x=hx+dx,z=hz+dz;
            if(!w.isChunkLoaded(x>>4,z>>4)) continue;
            for(int dy=-LEVEL_RANGE;dy<=LEVEL_RANGE;dy++) {
                int y=hy+dy;
                if(y<=w.getMinHeight() || y+1>=w.getMaxHeight()) continue;
                Block block=w.getBlockAt(x,y,z);
                Location target=block.getLocation();
                if(target.equals(deferred)) continue;
                Material current=block.getType();
                boolean retire=reorganize&&migrationReady()&&y!=gardenY&&isCrop(current)&&nav.gardenEditAllowed(target)&&nav.gardenEditAllowed(target.clone().add(0,-1,0));
                if((retire||((gather && (current==Material.CARROTS || current==Material.SWEET_BERRY_BUSH))
                        || (current==Material.WHEAT && gather && bag.count(Material.WHEAT)<12)))
                        && valid(target,current,true)) {
                    double previous=best;best=consider(target,current,true,here,nav,best);if(best<previous)retireHarvest=retire;
                } else if(y==gardenY&&current.isAir()&&nav.gardenEditAllowed(target)&&nav.gardenEditAllowed(target.clone().add(0,-1,0))&&!(dx==0&&dz<0)&&Math.max(Math.abs(dx),Math.abs(dz))>=5) {
                    Material planned=plannedCrop(x,hx);
                    if((planned==Material.CARROTS&&bag.count(Material.CARROT)==0||planned==Material.SWEET_BERRY_BUSH&&bag.count(Material.SWEET_BERRIES)==0)&&plantWheat)planned=Material.WHEAT;
                    boolean allowed=planned==Material.WHEAT?plantWheat:planned==Material.CARROTS?plantCarrots:planned==Material.SWEET_BERRY_BUSH&&plantBerries;
                    boolean canPlant=planned==Material.SWEET_BERRY_BUSH||hasHoe||block.getRelative(0,-1,0).getType()==Material.FARMLAND;
                    if(allowed&&canPlant&&plantTerrace(target,home,nav)&&(valid(target,planned,false)||(!urgent&&y==gardenY&&canPrepare(target,planned,bag)))){double previous=best;best=consider(target,planned,false,here,nav,best);if(best<previous)retireHarvest=false;}
                }
            }
        }
        if(crop==null) state=ripeObserved>0?(gather?"ripe crops observed; no eligible work position":"ripe crops reserved; carried food target met"):(berries+carrots+wheat==0)?"waiting for seeds or suitable row soil":space?(urgent?"critical hunger; planting deferred":"waiting for growth, seeds or row space"):"garden target reached; waiting for growth";
        return crop!=null;
    }

    // Expand onto existing ground beside an accessible local terrace, not a raised lone block.
    private boolean plantTerrace(Location target,Location home,WanderController nav){
        World w=target.getWorld();int x=target.getBlockX(),y=target.getBlockY(),z=target.getBlockZ(),neighbors=0;
        boolean access=false;
        for(int[] d:SIDES){
            int a=x+d[0],c=z+d[1];if(!w.isChunkLoaded(a>>4,c>>4))return false;
            Material soil=w.getBlockAt(a,y-1,c).getType();
            if(soil==Material.FARMLAND||terraceSoil(soil)||terraceBase(w.getBlockAt(a,y-1,c)))neighbors++;
            for(int dist=1;dist<=2;dist++)for(int dy=-1;dy<=1;dy++){
                int ax=x+d[0]*dist,az=z+d[1]*dist;
                if(!w.isChunkLoaded(ax>>4,az>>4))continue;
                Location q=new Location(w,ax+.5,y+dy,az+.5);
                if(aisle(q,home)&&nav.canStand(q)&&nav.repairStandSafe(q,target.getBlock())&&visible(q.clone().add(0,1.62,0),target))access=true;
            }
        }
        return neighbors>=1&&access;
    }
    private java.util.Set<Location> reachableGarden=java.util.Set.of();
    private int reachableGardenStands,verifiedHarvestChoices;
    private boolean harvestDemand;
    private double consider(Location target,Material material,boolean harvesting,Location here,
                            WanderController nav,double best) {
        World w=target.getWorld();
        double rowBonus=harvesting?0:rowBonus(target,material)-(valid(target,material,false)?0:18)-Math.abs(target.getBlockY()-gardenY)*30;
        int reach=harvesting?4:2;
        for(int dx=-reach;dx<=reach;dx++)for(int dz=-reach;dz<=reach;dz++)for(int h=-2;h<=2;h++) {
            int horizontal=Math.abs(dx)+Math.abs(dz);
            if(horizontal<1||horizontal>reach)continue;
            Location next=target.clone().add(dx+.5,h,dz+.5);
            // Plant from a neighboring reserved aisle, not from another crop row.
            // A dry neighboring aisle one block higher/lower can be a valid
            // work position on uneven shores; visibility and reach still apply.
            if(!harvesting&&!aisle(next,layoutHome))continue;
            boolean verified=reachableGarden.contains(next);
            if(!verified)continue;
            double score=(harvesting?-1000000:20-rowBonus)+here.distanceSquared(next);
            if(score>=best)continue;
            if(failedStands.containsKey(next) || !nav.repairStandSafe(next,target.getBlock()) || !harvesting&&nav.targetDeferred(next,false) || !(harvesting?cropVisible(next.clone().add(0,1.62,0),target):visible(next.clone().add(0,1.62,0),target))) continue;
            if(nav.timberDistance(here,next)==Integer.MAX_VALUE)continue;
            if(harvesting)verifiedHarvestChoices++;
            best=score; crop=target; stand=next; type=material; harvest=harvesting;
        }
        return best;
    }

    // Three adjacent planting columns, one access aisle. Existing odd
    // crop columns remain planting columns. Only half the old aisles remain.
    // Berry bushes stay on outer columns to avoid blocking inner work reach.
    private static Material plannedCrop(int x,int hx){
        return switch(Math.floorMod(x-hx,12)){
            case 0,4,8 -> null;
            case 3 -> Material.CARROTS;
            case 11 -> Material.SWEET_BERRY_BUSH;
            default -> Material.WHEAT;
        };
    }
    private static boolean plannedRow(int x,int hx,Material m){return plannedCrop(x,hx)==m||m==Material.WHEAT&&plannedCrop(x,hx)!=null;}
    private static boolean isCrop(Material m){
        return m==Material.WHEAT||m==Material.CARROTS||m==Material.SWEET_BERRY_BUSH;
    }
    static boolean aisle(Location p,Location home){
        if(home==null||!home.getWorld().equals(p.getWorld())||plannedCrop(p.getBlockX(),home.getBlockX())!=null)return false;
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(y<=w.getMinHeight()||y+1>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))return false;
        // Don't use a legacy crop as an aisle and don't place new crops on it.
        return !isCrop(w.getBlockAt(x,y,z).getType())&&w.getBlockAt(x,y-1,z).getType()!=Material.FARMLAND;
    }
    private double rowBonus(Location p,Material type){
        double bonus=0;
        World w=p.getWorld();
        for(int[] side:SIDES){
            Location q=p.clone().add(side[0],0,side[1]);
            int x=q.getBlockX(),z=q.getBlockZ();
            if(Math.abs(x-layoutHome.getBlockX())>RADIUS||Math.abs(z-layoutHome.getBlockZ())>RADIUS
                    ||Math.max(Math.abs(x-layoutHome.getBlockX()),Math.abs(z-layoutHome.getBlockZ()))<4
                    ||!w.isChunkLoaded(x>>4,z>>4))continue;
            if(q.getBlock().getType()==type)bonus+=36;
            else if(isCrop(q.getBlock().getType()))bonus+=24;
            else if(valid(q,type,false))bonus+=10;
        }
        // Fill old inter-row gaps before expanding beyond existing beds.
        if(gardenArea(p,layoutHome))bonus+=40;
        if(Math.floorMod(p.getBlockX()-layoutHome.getBlockX(),4)==2&&gardenArea(p,layoutHome))bonus+=25;
        bonus-=.5*(Math.abs(p.getBlockX()-layoutHome.getBlockX())+Math.abs(p.getBlockZ()-layoutHome.getBlockZ()));
        return bonus;
    }

    // Fill only a one-block-deep dry hollow for a real planned crop.
    // No cutting hills, no filling water, no free dirt and no planting without seeds.
    private static boolean canPrepare(Location p,Material type,Backpack bag){
        if(bag.count(Material.DIRT)==0||!isCrop(type))return false;
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(y-2<w.getMinHeight()||y+1>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4)
                ||!w.getWorldBorder().isInside(p.clone().add(.5,.5,.5)))return false;
        if(!w.getBlockAt(x,y,z).getType().isAir()||!w.getBlockAt(x,y+1,z).getType().isAir()
                ||(!w.getBlockAt(x,y-1,z).getType().isAir()&&w.getBlockAt(x,y-1,z).getType()!=Material.WATER))return false;
        boolean overWater=w.getBlockAt(x,y-1,z).getType()==Material.WATER;
        Material base=w.getBlockAt(x,y-2,z).getType();
        if(!overWater&&base!=Material.DIRT&&base!=Material.GRASS_BLOCK&&base!=Material.STONE
                &&base!=Material.COARSE_DIRT&&base!=Material.SAND&&base!=Material.SANDSTONE)return false;
        if(type!=Material.SWEET_BERRY_BUSH&&!waterNearbyExcept(w,x,y-1,z,overWater))return false;
        if(overWater&&!preservesIrrigation(w,x,y-1,z))return false;
        // A hollow must have at least two neighboring full-height ground blocks,
        // with no liquid, waterlogged block or falling block beside the edit.
        int support=0;
        for(int[] d:SIDES){
            int a=x+d[0],c=z+d[1];
            if(!w.isChunkLoaded(a>>4,c>>4))return false;
            Block neighbor=w.getBlockAt(a,y-1,c),above=w.getBlockAt(a,y,c);
            if((neighbor.isLiquid()&&(!overWater||neighbor.getType()!=Material.WATER))||above.isLiquid()||
                    (neighbor.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet && wet.isWaterlogged())||
                    (above.getBlockData() instanceof org.bukkit.block.data.Waterlogged wetAbove && wetAbove.isWaterlogged()))return false;
            if(neighbor.getType().isOccluding())support++;
        }
        return support>=(overWater?1:2);
    }

    private static boolean valid(Location target,Material material,boolean harvesting) {
        World w=target.getWorld();
        int x=target.getBlockX(),y=target.getBlockY(),z=target.getBlockZ();
        if(y<=w.getMinHeight() || y+1>=w.getMaxHeight() || !w.isChunkLoaded(x>>4,z>>4)
                || !w.getWorldBorder().isInside(target.clone().add(.5,.5,.5))) return false;
        Block block=target.getBlock();
        if(harvesting) return block.getType()==material && block.getBlockData() instanceof Ageable age
                && age.getAge()==age.getMaximumAge();
        if(!block.getType().isAir() || !w.getBlockAt(x,y+1,z).getType().isAir()) return false;
        Material soil=w.getBlockAt(x,y-1,z).getType();
        if(material==Material.SWEET_BERRY_BUSH)
            return soil==Material.GRASS_BLOCK || soil==Material.DIRT || soil==Material.COARSE_DIRT || soil==Material.PODZOL;
        return (soil==Material.GRASS_BLOCK || soil==Material.DIRT || soil==Material.FARMLAND)
                && waterNearby(w,x,y-1,z);
    }

    // Do not remove the last usable water block of a nearby cultivated plot.
    private static boolean preservesIrrigation(World w,int x,int y,int z){
        for(int dx=-4;dx<=4;dx++)for(int dz=-4;dz<=4;dz++){
            int a=x+dx,b=z+dz;
            if(!w.isChunkLoaded(a>>4,b>>4))return false;
            for(int fy=y-1;fy<=y;fy++){
                if(w.getBlockAt(a,fy,b).getType()!=Material.FARMLAND)continue;
                boolean alternative=false;
                for(int sx=-4;sx<=4&&!alternative;sx++)for(int sz=-4;sz<=4&&!alternative;sz++){
                    int wx=a+sx,wz=b+sz;
                    if(!w.isChunkLoaded(wx>>4,wz>>4))continue;
                    for(int wy=fy;wy<=fy+1;wy++)if((wx!=x||wy!=y||wz!=z)&&w.getBlockAt(wx,wy,wz).getType()==Material.WATER){alternative=true;break;}
                }
                if(!alternative)return false;
            }
        }
        return true;
    }
    private static boolean waterNearby(World w,int x,int y,int z) {return waterNearbyExcept(w,x,y,z,false);}
    private static boolean waterNearbyExcept(World w,int x,int y,int z,boolean excludeSoil) {
        for(int dx=-4;dx<=4;dx++) for(int dz=-4;dz<=4;dz++) {
            int a=x+dx,b=z+dz;
            if(!w.isChunkLoaded(a>>4,b>>4)) continue;
            if((!excludeSoil||dx!=0||dz!=0)&&w.getBlockAt(a,y,b).getType()==Material.WATER || w.getBlockAt(a,y+1,b).getType()==Material.WATER)
                return true;
        }
        return false;
    }

    private static boolean cropVisible(Location eye,Location point){return visibleWithin(eye,point,4.0);}
    private static boolean visible(Location eye,Location point){return visibleWithin(eye,point,3.0);}
    private static boolean visibleWithin(Location eye,Location point,double reach) {
        World w=eye.getWorld();
        if(!w.equals(point.getWorld())) return false;
        Vector delta=point.clone().add(.5,.4,.5).toVector().subtract(eye.toVector());
        double distance=delta.length();
        if(distance<.01 || distance>reach) return false;
        for(int x=Math.min(eye.getBlockX(),point.getBlockX())>>4;x<=Math.max(eye.getBlockX(),point.getBlockX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),point.getBlockZ())>>4;z<=Math.max(eye.getBlockZ(),point.getBlockZ())>>4;z++)
                if(!w.isChunkLoaded(x,z)) return false;
        var hit=w.rayTraceBlocks(eye,delta.normalize(),distance,FluidCollisionMode.NEVER,true);
        return hit==null || (hit.getHitBlock()!=null && hit.getHitBlock().getLocation().equals(point));
    }
}
