package com.holovin.vitia;

import java.util.HashSet;

import java.util.Set;
import java.util.Optional;

import com.holovin.vitia.PhysicalCapabilities.Reason;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Gate;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.ThreadLocalRandom;

/** Local A* on walkable block centers. The search budget is not a travel boundary. */
final class WanderController {
    private static final double HALF_WIDTH = 0.30;
    private static final int SEARCH_BUDGET = 160;
    private static final int LOOKAHEAD = 16;
    private static final int[][] DIRECTIONS = {{1,0},{0,1},{-1,0},{0,-1}};
    private static final int[] HEIGHTS = {0,1,-1,-2,-3};
    private final Location home;
    private final ArrayDeque<Cell> route = new ArrayDeque<>();
    private Location routeTarget;
    private TerrainMemory terrain;
    private WorldMemory resourceMemory;
    private final ArrayDeque<Cell> explorationRoute=new ArrayDeque<>();
    private long nextFrontier, nextRememberedRoute;
    private record SurveyArea(int x,int z){
        static SurveyArea of(Cell c){return new SurveyArea(Math.floorDiv(c.x(),6),Math.floorDiv(c.z(),6));}
    }
    private final java.util.LinkedHashMap<SurveyArea,Long> surveyedAreas=new java.util.LinkedHashMap<>();
    private Cell surveyDestination;
    private long nextSurvey;
    private int surveysStarted,surveysCompleted,wellFedSurveyBaseline,surveyBreaks;
    private long surveyBreakUntil,localNoWorkSince;
    private int emptyWorkBreaks;
    private int surveyFoodReserve;
    private long nextGardenRest,gardenRestUntil;
    private long nextFoodReturn,nextFoodRest,foodRestUntil,nextRodProbe;
    private int foodSurveyBaseline,foodSurveyReserve=-1,foodSurveyPauses,foodHomeReturns,rodProbes;
    private String survivalPolicy="normal";
    private long idleSince,idleReturnUntil,nextIdleReturn;
    private int idleReturns;
    private boolean idleReturn,harvestReturn;
    private int cropWaits;
    private int productiveDayActions;
    private String daytimePolicy="normal";
    private int gardenRestCount;
    private final java.util.EnumMap<LifePlanner.Goal,Integer> unavailableByGoal=new java.util.EnumMap<>(LifePlanner.Goal.class);
    private String surveyState="idle";
    private void markSurveyed(Cell c){
        surveyedAreas.entrySet().removeIf(e->e.getValue()<=clock);
        SurveyArea key=SurveyArea.of(c);
        surveyedAreas.remove(key);
        if(surveyedAreas.size()>=128)surveyedAreas.remove(surveyedAreas.keySet().iterator().next());
        surveyedAreas.put(key,clock+6000);
    }
    private boolean recentlySurveyed(Cell c){
        return surveyedAreas.getOrDefault(SurveyArea.of(c),0L)>clock;
    }
    String surveyDescription(){
        return "Food survey: "+surveyState+" | Started: "+surveysStarted+" | Arrived: "+surveysCompleted
                +" | Target: "+(surveyDestination==null?"none":surveyDestination.x()+","+surveyDestination.y()+","+surveyDestination.z())
                +" | Survey breaks: "+surveyBreaks+" | Empty work breaks: "+emptyWorkBreaks+" | Break ticks left: "+Math.max(0,surveyBreakUntil-clock)+" | Economy: "+economyState+" | Supply actions: "+economyActions+" | Torch batches: "+torchBatches+" | Sandstone batches: "+sandstoneBatches+" | Soil collected actions: "+soilSupplyActions+" | Return rescue: "+returnRescueState+" | Return deadline renewals/field tables/pickaxes/tunnel cuts/steps: "+returnDeadlineRenewals+"/"+rescueTablePlacements+"/"+rescuePickaxes+"/"+rescueTunnelCuts+"/"+rescueTunnelSteps+" | Forest: "+forestState+" | Forest trips: "+forestTrips+" | Forest sectors: "+forestSegments+" | Forest returns: "+forestReturns+" | Forest radius: "+forestRadius+" | Work loop rejections: "+workLoopRejects+" | Work watch: "+workWatchState+" | Unproductive forest returns: "+forestUnproductiveReturns+" | Forest farthest: "+Math.round(forestFarthest)+" | Forest blocker: "+forestBlocker+" | Forest heading: "+(forestHeading==null?"none":forestHeading.getBlockX()+","+forestHeading.getBlockY()+","+forestHeading.getBlockZ())+" | Resource commitment: "+resourceGoal+" "+resourceGoalState+" | Resource results/stalls: "+resourceGoalResults+"/"+resourceGoalStalls+" | Resource retry ms: "+Math.max(0,resourceGoalRetry-System.currentTimeMillis())+" | Forest passages: "+forestPassages+" | Forest route failures: "+forestRouteFailures+" | Return probe failures: "+forestReturnFailures+" | Return wait ticks: "+forestReturnWaits+" | Breadcrumb steps: "+forestBacktracks+" | Breadcrumb cells: "+forestFootsteps.size()+" | Forest return edits: "+forestReturnEdits+" | Terrain links: "+terrainLinksFinished+" | Link blocks: "+terrainLinkBlocks+" | Link state: "+terrainLinkState;
    }
    private void cancelSurvey(String reason){
        if(surveyDestination!=null){markSurveyed(surveyDestination);surveyDestination=null;surveyState=reason;}
    }
    // A survey is a bounded trip to another six-block region. Known ground
    // remains useful because crops mature and animals change position.
    boolean optionalFuelWork(Backpack bag){
        return SupplyPolicy.optionalFuelWork(bag.count(Material.TORCH),bag.count(Material.STICK),timberCount(bag),
                bag.count(Material.COAL)+bag.count(Material.CHARCOAL),IslandBuilder.plankCount(bag));
    }
    private static int timberCount(Backpack bag){
        int count=0;for(Material m:Woodwork.LOG_TYPES)count+=bag.count(m);
        return count;
    }
    private void beginForestReturn(Woodwork woodwork,String reason){
        if(woodwork.supplyHarvested()==forestStartHarvested){
            forestUnproductiveReturns++;
            forestMisses=Math.min(3,forestMisses+1);
        }else forestMisses=0;
        forestTrip=false;forestReturning=true;forestRoute.clear();forestSegmentSector=null;forestHeading=null;clearRoute();cancelTrail();workSteps.clear();
        homeward.clear();returnVisits.clear();nextHomeward=0;nextForestReturnProbe=0;forestReturnFailures=0;cancelTerrainLink();forestReturnDeadline=System.currentTimeMillis()+180000;
        forestState=reason;
    }
    private boolean forestExpedition(Mannequin body,Location site,Backpack bag,SurvivalNeeds needs,Woodwork woodwork,LifePlanner planner){
        Location here=body.getLocation();World world=here.getWorld();
        if(site==null||!site.getWorld().equals(world))return false;
        long now=System.currentTimeMillis(),time=world.getTime();
        double distance=here.distance(site);
        int logs=timberCount(bag);
        // A reserve of daylight scales with the actual distance from home.
        long returnMargin=800+(long)Math.ceil(distance*35);
        if(forestTrip){
            Cell position=Cell.of(here);
            if(!position.equals(forestLastPosition)){forestLastPosition=position;forestLastMovement=now;}
            if(woodwork.supplyHarvested()!=forestHarvestBaseline){forestHarvestBaseline=woodwork.supplyHarvested();forestHarvestDeadline=now+90000;forestLastPosition=Cell.of(here);forestLastMovement=now;workSteps.clear();}
            String reason=MineBrain.pickLife(bag)<16?"pickaxe reserve":needs.food()<14||bag.foodReserve()<15?"hunger":needs.health()<14?"injury":clock-lastDangerAt<80?"danger":
                    SupplyPolicy.stopForestForWeather(world.isThundering())?"thunderstorm":(time<23000&&time+returnMargin>=11500)?"daylight budget":
                    now-forestLastMovement>=15000&&!woodwork.committedTimber()?"stationary timber expedition":now>=forestHarvestDeadline&&!woodwork.committedTimber()?"no timber harvested":now>=forestDeadline?"trip deadline":distance>forestRadius+4?"distance limit":
                    logs>=forestStartLogs+(resourceGoal==ResourceGoal.TIMBER?2:6)?"wood quota":bag.usedSlots()>=25?"inventory limit":null;
            if(reason!=null){
                if(reason.equals("no timber harvested")||reason.equals("stationary timber expedition")){deferForestArea(here,woodwork);if(reason.equals("stationary timber expedition"))forestStationaryReturns++;}
                forestBlocker=reason;beginForestReturn(woodwork,"returning from timber expedition: "+reason);
            }
        }
        if(forestReturning){
            if(distance<=8){
                forestReturning=false;forestRoute.clear();homeward.clear();clearRoute();cancelTerrainLink();forestFootsteps.clear();
                forestNeedSince=0;forestReturns+=distance<=8?1:0;nextForestTrip=clock+SupplyPolicy.forestCooldown(forestMisses);
                forestState=distance<=8?"returned from timber expedition":"return deferred for survival";
                return false;
            }
            if(now>=forestReturnDeadline){forestReturnDeadline=now+180000;returnDeadlineRenewals++;}
            if(needs.food()<=6&&bag.foodReserve()==0)return false;
            if(returnRescue(body,bag,site,planner))return true;
            if(followForestBreadcrumb(body,site)||!homeward.isEmpty()&&followHomeward(body)){
                decision="returning from timber expedition";planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
            }
            if(clock<nextForestReturnProbe){
                forestReturnWaits++;state="waiting for next timber return probe";
                planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
            }
            nextForestReturnProbe=clock+15;
            if(followHomeward(body)){
                forestReturnFailures=0;decision="returning from timber expedition";
                planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
            }
            forestRouteFailures++;forestReturnFailures++;forestBlocker="return path unavailable";
            if(forestReturnFailures>=2&&clock>=nextForestEdit&&clock-lastDangerAt>=80&&canStand(here)){
                nextForestEdit=clock+50;
                Location toward=localDirection(here,site);
                if(startTerrainLink(body,site,true)||beginTrail(body,toward,false,true)||buildSupport(body,toward,false)){
                    forestReturnEdits++;homewardEdits++;homeward.clear();nextHomeward=0;
                    forestState="engineering a daytime return passage";decision=forestState;
                    planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
                }
            }
            if(forestReturnFailures>=12){
                // Stop repeated full searches; try a bounded alternate local
                // position, then replan the home route from there.
                if(findMixedExit(here)&&followRescue(body)){
                    forestReturnFailures=0;forestState="repositioning for return";
                    planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
                }
                nextForestReturnProbe=clock+50;
            }
            state="retrying timber return";planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
        }
        if(!forestTrip){
            boolean needWood=SupplyPolicy.needsLogs(logs,IslandBuilder.plankCount(bag),bag.count(Material.TORCH),
                    mine==null?4:mine.torchSupplyTarget(),bag.count(Material.COAL)+bag.count(Material.CHARCOAL));
            boolean charcoalNeeded=mine!=null&&SupplyPolicy.fuelGoal(bag.count(Material.TORCH),mine.torchSupplyTarget(),bag.count(Material.COAL)+bag.count(Material.CHARCOAL))>0;
            if(needWood&&!charcoalNeeded&&distance<=24&&needs.food()>=15&&needs.health()>=16&&clock-lastDangerAt>=80&&IslandBuilder.plankCount(bag)<16&&fetchBoards(body,bag,16)){
                forestBlocker="using carried or stored timber before expedition";planner.observe(LifePlanner.Goal.STORAGE,true,0);return true;
            }
            int harvested=woodwork.supplyHarvested();
            if(!needWood||harvested!=forestNeedHarvest){forestNeedSince=0;forestNeedHarvest=harvested;}
            if(needWood&&forestNeedSince==0)forestNeedSince=clock;
            boolean failedLocal=woodwork.supplyProjects()>forestSupplyBaseline+1||woodwork.supplyUnavailable()
                    ||forestNeedSince>0&&clock-forestNeedSince>=250;
            if(needWood&&failedLocal&&distance<=24&&needs.food()>=16&&needs.health()>=16){
                if(!bag.has(Material.CRAFTING_TABLE)){
                    if(CraftingBrain.prepareTable(bag)||fetchSupply(body,bag,Material.CRAFTING_TABLE,1)
                            ||fetchBoards(body,bag,4)){
                        forestBlocker="preparing replacement portable workbench";planner.observe(LifePlanner.Goal.WORKSHOP,true,0);return true;
                    }
                    // If the previous workbench was lost and no boards remain,
                    // gather timber in a short restricted trip with a durable
                    // pick and replacement ingredients, not a long expedition.
                    if(woodwork.supplyTimber(body,this,bag)){planner.observe(LifePlanner.Goal.WOOD,true,0);return true;}
                }
                if(bag.count(Material.STICK)<2){
                    if(storedSupply(Material.STICK)>0&&fetchSupply(body,bag,Material.STICK,4)){planner.observe(LifePlanner.Goal.WORKSHOP,true,0);return true;}
                    if(bag.count(Material.BAMBOO)>=4&&bag.craft(Map.of(Material.BAMBOO,4),new ItemStack(Material.STICK,2))){planner.observe(LifePlanner.Goal.WORKSHOP,true,0);return true;}
                    for(Material board:Woodwork.BOARD_TYPES)if(bag.count(board)>=2&&bag.craft(Map.of(board,2),new ItemStack(Material.STICK,4))){planner.observe(LifePlanner.Goal.WORKSHOP,true,0);return true;}
                }
                if(MineBrain.pickLife(bag)<32&&bag.count(Material.COBBLESTONE)>=3&&bag.count(Material.STICK)>=2){
                    int access=workshopAccess(body,bag);
                    if(access==1||access==2&&bag.craft(Map.of(Material.COBBLESTONE,3,Material.STICK,2),new ItemStack(Material.STONE_PICKAXE))){planner.observe(LifePlanner.Goal.WORKSHOP,true,0);return true;}
                }
            }
            long day=time>=23000?0:time;
            int reserveRadius=bag.foodReserve()>=15?128:bag.foodReserve()>=5?96:48;
            int daylightRadius=(int)Math.max(0,Math.min(reserveRadius,(10500-day)/55));
            boolean fieldKit=SupplyPolicy.forestKit(MineBrain.pickLife(bag),bag.has(Material.CRAFTING_TABLE),bag.count(Material.STICK),Math.max(bag.count(Material.COBBLESTONE),bag.count(Material.COBBLED_DEEPSLATE)));
            boolean replacementTrip=!bag.has(Material.CRAFTING_TABLE)&&SupplyPolicy.shortTimberKit(MineBrain.pickLife(bag),bag.count(Material.STICK),Math.max(bag.count(Material.COBBLESTONE),bag.count(Material.COBBLED_DEEPSLATE)));
            boolean durableLocal=SupplyPolicy.durableLocalTimberKit(MineBrain.pickLife(bag),bag.has(Material.CRAFTING_TABLE),
                    MaterialEconomy.supportCount(bag));
            daylightRadius=SupplyPolicy.localTimberRadius(daylightRadius,forestMisses,fieldKit&&!replacementTrip);
            String kitBlocker=MineBrain.pickLife(bag)<32?"pickaxe durability too low":!bag.has(Material.CRAFTING_TABLE)?"missing portable workbench":
                    bag.count(Material.STICK)<2?"missing replacement-pick sticks; durable local kit unavailable":"missing emergency stone";
            String blocker=!needWood?"wood supply sufficient":!failedLocal?"waiting for local timber progress":
                    clock<nextForestTrip?"expedition cooldown":!fieldKit&&!replacementTrip&&!durableLocal?kitBlocker:!storage.travelStock(site,bag.foodReserve())?"replenishing settlement food":needs.food()<17?"low satiety":needs.health()<16?"low health":
                    clock-lastDangerAt<80?"recent danger":SupplyPolicy.stopForestForWeather(world.isThundering())?"thunderstorm":bag.usedSlots()>=25?"inventory full":
                    daylightRadius<24||daylightRadius<distance+8?"not enough daylight for return":null;
            if(blocker!=null){forestBlocker=blocker;return false;}
            forestRadius=daylightRadius;
            forestStartLogs=logs;forestSupplyBaseline=woodwork.supplyProjects();
            forestDeadline=now+Math.min(240000L,Math.max(30000L,(10500-day)*50L));
            forestTrip=true;forestTrips++;forestLoopReplans=0;forestFarthest=distance;forestBlocker="none";forestHeading=null;forestSegmentSector=null;
            forestFootsteps.clear();forestFootsteps.add(Cell.of(here));cancelTerrainLink();
            forestStartHarvested=forestHarvestBaseline=harvested;
            forestHarvestDeadline=now+SupplyPolicy.forestHarvestWindow(forestMisses);forestLastPosition=Cell.of(here);forestLastMovement=now;workSteps.clear();
            forestRoute.clear();homeward.clear();clearRoute();dropFocus();cancelSurvey("timber expedition");explorationRoute.clear();
            idleReturn=false;harvestReturn=false;forestState="searching farther for trees";woodwork.interrupt();
        }
        forestFarthest=Math.max(forestFarthest,distance);
        long before=bag.revision();
        // The timber worker throttles scans by time and distance. A real
        // work target supersedes an exploratory route past that tree.
        if(woodwork.supplyTimber(body,this,bag)){
            forestRoute.clear();forestSegmentSector=null;
            forestState="collecting timber on expedition";decision=forestState;
            planner.observe(LifePlanner.Goal.WOOD,true,bag.revision()-before);return true;
        }
        Cell from=Cell.of(here);
        if(!centered(here,from)||!canStand(here))return false;
        if(!forestRoute.isEmpty()){
            if(moveCooldown>0)return true;
            Cell next=forestRoute.peekFirst();
            if(legal(world,from,next)&&legal(world,next,from)&&canStand(next.at(world))&&progressEdge(world,from,next)
                    &&next.at(world).distanceSquared(site)<=forestRadius*forestRadius&&move(body,from,next,"walking to find forest")){
                forestRoute.removeFirst();forestState="walking to find forest";decision=forestState;
                if(forestRoute.isEmpty()&&forestSegmentSector!=null){markForestSector(next);forestSegmentSector=null;}
                planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
            }
            forestRouteFailures++;forestRoute.clear();forestSegmentSector=null;
        }
        if(clock<nextForestPlan){planner.observe(LifePlanner.Goal.WOOD,true,0);return true;}
        nextForestPlan=clock+10;
        forestSectors.entrySet().removeIf(e->e.getValue()<=clock);
        markForestSector(from);
        if(forestHeading!=null&&here.distanceSquared(forestHeading)<16){
            markForestSector(Cell.of(forestHeading));forestHeading=null;
        }
        if(forestHeading==null)forestHeading=resourceMemory==null?null:resourceMemory.forestHeading(here,site,forestRadius,
                q->forestSectors.containsKey(SurveyArea.of(Cell.of(q))));
        ArrayDeque<Node> pending=new ArrayDeque<>();java.util.HashSet<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(from,null,0,0));seen.add(from);
        Node best=null;double score=Double.NEGATIVE_INFINITY;int scanned=0;
        while(!pending.isEmpty()&&scanned++<640){
            Node n=pending.removeFirst();Cell c=n.cell();
            double d=c.at(world).distance(site);
            if(n.cost()>=4&&!forestSectors.containsKey(SurveyArea.of(c))){
                double value=(d-distance)*1.5+n.cost()*.15-Math.min(12,visitWeight(c,world))*.6;
                double gain=forestHeading==null?0:here.distance(forestHeading)-c.at(world).distance(forestHeading);
                if(forestHeading!=null)value+=gain*8-(d-distance)*1.5;
                if(unexplored(c,world))value+=8;
                if((forestHeading==null||gain>=2)&&value>score){best=n;score=value;}
            }
            if(n.cost()>=20)continue;
            for(Cell q:neighbors(world,c)){
                Location pos=q.at(world);
                // Reversible dry steps preserve a safe route home; no blind water crossing.
                if(!canStand(pos)||!legal(world,q,c)||!progressEdge(world,c,q)
                        ||pos.distanceSquared(site)>forestRadius*forestRadius||!seen.add(q))continue;
                pending.addLast(new Node(q,n,n.cost()+1,0));
            }
        }
        if(best!=null){
            forestRoute.addAll(unwind(best));forestSegmentSector=SurveyArea.of(best.cell());forestSegments++;
            forestState="new forest search sector";planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
        }
        // The existing editor can clear a short passage onto visible land.
        // Do not cut an arbitrary tunnel or build a long bridge in this search.
        if(clock>=nextForestEdit&&distance<forestRadius-4&&time+returnMargin<10500){
            nextForestEdit=clock+100;
            Location toward=forestHeading==null?null:localDirection(here,forestHeading);
            if(startTerrainLink(body,forestHeading,false)||beginTrail(body,toward,false,false,true)||buildSupport(body,toward,false)){
                forestPassages++;forestState="opening forest access";planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
            }
        }
        if(forestHeading!=null){
            markForestSector(Cell.of(forestHeading));forestHeading=null;
            forestBlocker="known timber direction blocked; selecting another sector";
            forestState=forestBlocker;planner.observe(LifePlanner.Goal.WOOD,true,0);return true;
        }
        forestBlocker="no reversible forest route";beginForestReturn(woodwork,"no reversible forest route; returning");return true;
    }
    private Location localDirection(Location here,Location target){
        if(here.distanceSquared(target)<=144)return target;
        Vector d=target.toVector().subtract(here.toVector());
        return here.clone().add(d.normalize().multiply(8));
    }
    private void recordForestFootstep(World w,Cell from,Cell to){
        if(!forestTrip)return;
        if(!canStand(from.at(w))||!canStand(to.at(w))||!legal(w,to,from))return;
        if(forestFootsteps.isEmpty())forestFootsteps.add(from);
        if(!forestFootsteps.getLast().equals(from)){
            int previous=forestFootsteps.lastIndexOf(from);
            if(previous<0)return;
            forestFootsteps.subList(previous+1,forestFootsteps.size()).clear();
        }
        int index=forestFootsteps.lastIndexOf(to);
        if(index>=0)forestFootsteps.subList(index+1,forestFootsteps.size()).clear();
        else forestFootsteps.add(to);
        if(forestFootsteps.size()>512)forestFootsteps.removeFirst();
    }
    private boolean followForestBreadcrumb(Mannequin body,Location site){
        Location here=body.getLocation();World w=here.getWorld();
        Cell from=Cell.of(here);
        if(!centered(here,from)||!canStand(here)||moveCooldown>0||forestFootsteps.size()<2)return false;
        int index=forestFootsteps.lastIndexOf(from);
        if(index<=0)return false;
        Cell to=forestFootsteps.get(index-1);
        if(!canStand(to.at(w))||!legal(w,from,to)||!legal(w,to,from))return false;
        if(!dryEscapeMove(body,from,to))return false;
        forestFootsteps.subList(index,forestFootsteps.size()).clear();
        forestBacktracks++;homeward.clear();clearRoute();homewardState="following actual outbound footsteps";
        return true;
    }
    private void deferForestArea(Location here,Woodwork woodwork){
        Cell c=Cell.of(here);
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            SurveyArea key=SurveyArea.of(new Cell(c.x()+dx*8,c.y(),c.z()+dz*8));
            forestSectors.remove(key);
            if(forestSectors.size()>=256)forestSectors.remove(forestSectors.keySet().iterator().next());
            forestSectors.put(key,clock+9000);
        }
        woodwork.deferSupplyArea(here);
    }
    // A movement window shared across targets. Only inspect it in ordinary
    // daylight work, never interrupt escape, curfew, mine ascent or return.
    private void observeWorkProgress(Backpack bag){
        if(workRevision!=bag.revision()){workRevision=bag.revision();workSteps.clear();workWatchState="inventory changed";}
    }
    private boolean repeatedWorkMovement(){
        if(workSteps.size()<48)return false;
        Map<Cell,Integer> counts=new HashMap<>();
        for(Cell c:workSteps)counts.merge(c,1,Integer::sum);
        int repeated=0;for(int n:counts.values())if(n>=3)repeated+=n;
        return counts.size()<=24&&repeated>=24;
    }
    private void breakWorkLoop(Location here,Woodwork woodwork){
        workLoopRejects++;workSteps.clear();timberPath.clear();timberGraphUntil=0;workWatchState="repeated cells without inventory progress";
        if(forestTrip){
            if(forestLoopReplans++<2){
                if(forestHeading!=null)markForestSector(Cell.of(forestHeading));
                forestHeading=null;forestRoute.clear();forestSegmentSector=null;
                woodwork.deferCurrentSupply();cancelTerrainLink();clearRoute();
                forestBlocker="replanning blocked timber target";return;
            }
            deferForestArea(here,woodwork);forestBlocker="repeated work movement";beginForestReturn(woodwork,"unproductive forest loop; returning");return;
        }
        if(routeTarget!=null)rejectTarget(routeTarget,routeWood);
        if(committedGoal!=null)goalRetry.put(committedGoal,clock+300);
        if(lastOrdinaryGoal!=null)goalRetry.put(lastOrdinaryGoal,clock+300);
        woodwork.interrupt();dropFocus();clearRoute();cancelSurvey("unproductive work loop");explorationRoute.clear();
        nextMorningFarm=clock+30;nextEconomyProbe=clock+100;
    }
    private void markForestSector(Cell c){
        SurveyArea key=SurveyArea.of(c);long expiry=Math.max(clock+6000,forestSectors.getOrDefault(key,0L));forestSectors.remove(key);
        if(forestSectors.size()>=256)forestSectors.remove(forestSectors.keySet().iterator().next());
        forestSectors.put(key,expiry);
    }
    private LifePlanner.Goal committedGoal;
    private long commitUntil,nextExploreProbe;
    private boolean committedUrgent,committedShortage;
    private LifePlanner.Goal lastOrdinaryGoal=LifePlanner.Goal.EXPLORE;
    private final java.util.EnumMap<LifePlanner.Goal,Long> goalRetry=new java.util.EnumMap<>(LifePlanner.Goal.class);
    private final java.util.EnumMap<LifePlanner.Goal,Integer> failedGoalStreak=new java.util.EnumMap<>(LifePlanner.Goal.class);
    private long nextFoundationInspection,nextFoundationWork;
    private int foundationWorkActions;
    private long lowGroundSince, nextLowGroundSearch;
    private double bestLowGroundMetric=Double.POSITIVE_INFINITY;
    private final ArrayDeque<Cell> lowGroundRoute=new ArrayDeque<>();
    private int lowGroundRecoveries,lowGroundExits;
    private String lowGroundState="idle";
    private Cell dryWatchCell;
    private long dryWatchSince,dryWatchRevision=-1,nextDryRecovery;
    private int dryRestRecoveries,dryRestSteps,dryEmergencyBuilds,nightRescueSwitches;
    private String dryRecoveryState="idle";
    private final ArrayDeque<Cell> dryRestRoute=new ArrayDeque<>();
    private record DryStep(Cell stand,Cell landing,Cell onward){}
    private DryStep dryStep;
    private void resetDryWatch(){
        dryWatchCell=null;dryWatchSince=0;dryWatchRevision=-1;dryRestRoute.clear();dryStep=null;
    }
    private boolean dryEscapeMove(Mannequin body,Cell from,Cell to){
        World w=body.getWorld();
        if(!canStand(to.at(w))||!legal(w,from,to)||!legal(w,to,from))return false;
        // Exact adjacent movement, with the same physical checks as a mine stair.
        mineAccessMove=true;
        try{
            if(!move(body,from,to,"escaping dry trap"))return false;
            if(shelterSite!=null&&from.y()<shelterSite.getBlockY()-1&&to.y()>from.y()){
                blockedEntries.entrySet().removeIf(e->e.getValue()<=clock);
                if(blockedEntries.size()>=64)blockedEntries.remove(blockedEntries.keySet().iterator().next());
                blockedEntries.put(new Entry(to,from),clock+2400);
            }
            return true;
        }finally{mineAccessMove=false;}
    }
    private boolean dryRouteStep(Mannequin body,Cell from,Cell to,Location site){
        World w=body.getWorld();
        if(legal(w,to,from))return dryEscapeMove(body,from,to);
        // A two/three-block safe drop is allowed only as part of a complete
        // currently verified route home, never as a speculative escape.
        if(from.y()-to.y()<2||dryRestRoute.isEmpty()||!Cell.of(site).equals(dryRestRoute.peekLast()))return false;
        Cell prev=from;
        for(Cell q:dryRestRoute){
            if(!canStand(q.at(w))||!legal(w,prev,q))return false;
            prev=q;
        }
        mineAccessMove=true;
        try{return move(body,from,to,"escaping dry trap");}finally{mineAccessMove=false;}
    }
    private Node directedHomeEscape(World w,Cell from,Location site){
        ArrayDeque<Node> pending=new ArrayDeque<>();java.util.Set<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(from,null,0,0));seen.add(from);
        Cell goal=Cell.of(site);int scanned=0;
        while(!pending.isEmpty()&&scanned++<700){
            Node n=pending.removeFirst();Cell p=n.cell();
            if(p.equals(goal)&&n.cost()>0)return n;
            if(n.cost()>=40)continue;
            for(Cell q:neighbors(w,p)){
                if(seen.size()>=700||Math.abs(q.x()-from.x())>24||Math.abs(q.z()-from.z())>24
                        ||!canStand(q.at(w))||mine!=null&&mine.protectRoute(q.at(w))||!seen.add(q))continue;
                pending.addLast(new Node(q,n,n.cost()+1,0));
            }
        }
        return null;
    }
    private boolean safeEmergencyFoundation(Block b){
        for(int i=0;i<12;i++){
            Block under=b.getRelative(0,-i,0);
            if(under.getY()<=b.getWorld().getMinHeight()||!under.getType().isOccluding()||hazardous(under)
                    ||under.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return false;
            if(!under.getType().hasGravity())return true;
        }
        return false;
    }
    private boolean emergencyStepAllowed(Block b,Location site){
        World w=b.getWorld();Location p=b.getLocation();
        if(!b.getType().isAir()||b.getY()<=w.getMinHeight()||b.getY()+3>=w.getMaxHeight()
                ||!w.isChunkLoaded(b.getX()>>4,b.getZ()>>4)||!w.getWorldBorder().isInside(p.clone().add(.5,.5,.5))
                ||annexReserved(p)||scaffoldBlock(p)||farmArea(p,site)||mine!=null&&mine.protectRoute(p)
                ||pen!=null&&pen.protects(p,site)||workshopIsland!=null&&workshopIsland.upperReserved(p))return false;
        if(Math.abs(p.getBlockX()-home.getBlockX())<=1&&Math.abs(p.getBlockZ()-home.getBlockZ())<=1)return false;
        int a=p.getBlockX()-site.getBlockX(),z=p.getBlockZ()-site.getBlockZ();
        // Keep the actual house, annex, foundations and doorway intact.
        // The general four-block no-edit buffer is not itself a building.
        if(a>=-1&&a<=2&&z>=-1&&z<=5)return false;
        if(homeDoor!=null&&Math.abs(p.getBlockX()-homeDoor.getBlockX())<=1&&Math.abs(p.getBlockZ()-homeDoor.getBlockZ())<=1)return false;
        boolean supported=safeEmergencyFoundation(b.getRelative(0,-1,0));
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            if(!w.isChunkLoaded((b.getX()+dx)>>4,(b.getZ()+dz)>>4))return false;
            for(int dy=-1;dy<=2;dy++){
                Block near=b.getRelative(dx,dy,dz);Material m=near.getType();
                if(m==Material.FARMLAND||m==Material.WHEAT||m==Material.CARROTS||m==Material.POTATOES
                        ||m==Material.BEETROOTS||m==Material.SWEET_BERRY_BUSH||hazardous(near)
                        ||near.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged()
                        ||m.hasGravity()&&dy>=1&&!safeEmergencyFoundation(near))return false;
                if(dy==0&&Math.abs(dx)+Math.abs(dz)==1&&safeEmergencyFoundation(near))supported=true;
            }
        }
        return supported;
    }
    private boolean validDryStep(World w,DryStep plan,Location site){
        Cell a=plan.stand(),b=plan.landing(),c=plan.onward();
        if(!canStand(a.at(w))||!canStand(c.at(w))||b.y()!=a.y()+1||c.y()<b.y()
                ||Math.abs(a.x()-b.x())+Math.abs(a.z()-b.z())!=1
                ||Math.abs(b.x()-c.x())+Math.abs(b.z()-c.z())!=1||c.y()-b.y()>1)return false;
        Block floor=b.at(w).getBlock().getRelative(0,-1,0);
        return emergencyStepAllowed(floor,site)&&clearColumn(w,b.x(),b.y(),b.z())
                &&clearColumn(w,a.x(),a.y()+1,a.z())
                &&(c.y()==b.y()||clearColumn(w,b.x(),b.y()+1,b.z()));
    }
    private boolean executeDryStep(Mannequin body,Backpack bag,Location site,LifePlanner planner){
        if(dryStep==null)return false;
        World w=body.getWorld();Cell from=Cell.of(body.getLocation());DryStep plan=dryStep;
        dryStep=null;
        if(!from.equals(plan.stand())||!validDryStep(w,plan,site)||!mineBudgetAvailable())return false;
        Block floor=plan.landing().at(w).getBlock().getRelative(0,-1,0);
        Material material=supportMaterial();if(material==null)return false;
        if(!roofPlacementVisible(body.getEyeLocation(),floor))return false;
        BoundingBox box=new BoundingBox(floor.getX(),floor.getY(),floor.getZ(),floor.getX()+1,floor.getY()+1,floor.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getNearbyEntities(3,3,3))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return false;
        if(!bag.consumePlain(material,1))return false;
        floor.setType(material,false);countMineEdit();groundsEdited(floor);timberGraphUntil=0;
        body.swingMainHand();dryEmergencyBuilds++;stepsBuilt++;homewardEdits++;
        dryRecoveryState="built safe emergency stair from carried material";state=dryRecoveryState;
        if(canStand(plan.landing().at(w))&&legal(w,from,plan.landing())&&legal(w,plan.landing(),from)
                &&canStand(plan.onward().at(w))&&legal(w,plan.landing(),plan.onward())&&legal(w,plan.onward(),plan.landing())){
            if(dryEscapeMove(body,from,plan.landing())){dryRestSteps++;dryRestRoute.addLast(plan.onward());}
            else {dryRestRoute.addLast(plan.landing());dryRestRoute.addLast(plan.onward());}
        }
        homeward.clear();homewardFailures=0;nextHomeward=0;
        planner.observe(LifePlanner.Goal.REST,true,1);return true;
    }
    // A genuinely enclosed pocket is a survival emergency, not a work site.
    // The usual landscape buffer and requirement for an existing onward landing
    // must not prevent a trapped companion from building its own next step.
    private Cell burialOrigin;
    private int burialGoalY,burialCuts,burialPillars,burialEscapes;
    private long nextBurialEdit,nextBurialSurvey;
    private final BurialRecovery<Cell> burialRecovery=new BurialRecovery<>();
    private int burialIntermediateSteps,burialYielded,burialTorchRecoveries;
    private int burialHandCuts,burialStairSteps,burialVerifiedSteps,burialDescentBlocks;
    private boolean burialRequiresHeight,burialVerifiedMove;
    private String burialPillarState="not evaluated";
    private final Map<Cell,Material> emergencyPillarSupports=new java.util.LinkedHashMap<>();
    private Cell descendingColumn,expectedPillarLanding;
    private Cell descentWorkTarget;
    private int descentWork,pillarRecovered,pillarLandings,pillarAscentsPrevented,pillarRecoveries;
    private long nextPillarProbe,pillarLandingSince;
    private int pillarLandingCorrections,pillarRestartLandings;
    private String pillarDescentState="idle";
    private static int emergencyBlocks(Backpack bag){
        int n=0;for(Material m:new Material[]{Material.SANDSTONE,Material.COBBLESTONE,Material.COBBLED_DEEPSLATE,
                Material.DIRT,Material.STONE,Material.ANDESITE,Material.DIORITE,Material.GRANITE,Material.TUFF,
                Material.COARSE_DIRT,Material.ROOTED_DIRT})n+=bag.count(m);
        return n;
    }
    private void rememberPillarSupport(Cell cell,Material material){
        if(emergencyPillarSupports.size()>=256&&!emergencyPillarSupports.containsKey(cell))
            emergencyPillarSupports.remove(emergencyPillarSupports.keySet().iterator().next());
        emergencyPillarSupports.put(cell,material);
    }
    private boolean pillarMaterial(Block b){
        return b.getType()==Material.COBBLESTONE||b.getType()==Material.COBBLED_DEEPSLATE;
    }
    private boolean isolatedPillarBlock(Block b){
        if(!burialLoaded(b)||!burialDry(b))return false;
        for(int[] d:DIRECTIONS){Block side=b.getRelative(d[0],0,d[1]);if(!burialLoaded(side)||!side.getType().isAir())return false;}
        return true;
    }
    // A restart loses the session-local support ledger. Only recognize an
    // isolated, homogeneous, at least three-block cobble/deepslate column
    // well above the settlement with no legal exit. Never infer ownership
    // of an ordinary wall, roof, bridge or terrain.
    private boolean legacyPillar(World w,Cell from,Block top,boolean exit){
        if(shelterSite==null||!w.equals(shelterSite.getWorld())||!pillarMaterial(top))return false;
        int matching=0;
        for(int i=0;i<3;i++){
            Block b=top.getRelative(0,-i,0);
            if(b.getType()!=top.getType()||!isolatedPillarBlock(b)||burialStructureProtected(b)||farmArea(b.getLocation(),shelterSite))break;
            matching++;
        }
        return BurialRecovery.legacyPillar(isolatedPillarBlock(top),matching,from.y()-shelterSite.getBlockY(),exit);
    }
    private boolean pillarExitAvailable(World w,Cell from){
        for(Cell q:neighbors(w,from))if(canStand(q.at(w)))return true;
        return false;
    }
    private boolean verifiedPillarLanding(World w,Cell from){
        Cell up=new Cell(from.x(),from.y()+1,from.z());
        for(int[] d:DIRECTIONS){
            Cell q=new Cell(up.x()+d[0],up.y(),up.z()+d[1]);
            if(!canStand(q.at(w))||!clearColumn(w,from.x(),up.y(),from.z()))continue;
            for(Cell onward:neighbors(w,q))
                if(!onward.equals(from)&&!onward.equals(up)&&canStand(onward.at(w))&&legal(w,onward,q))return true;
        }
        return false;
    }
    // A mannequin may retain isOnGround=true even after its floor is
    // removed. Derive the adjacent landing from the actual voxel geometry.
    private Cell unsupportedPillarLanding(Mannequin body,Location site){
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here);
        if(site==null||!w.equals(site.getWorld())||canStand(here)||touchesWater(here)
                ||Math.abs(here.getX()-from.x()-.5)>.02||Math.abs(here.getZ()-from.z()-.5)>.02)return null;
        for(int dy:new int[]{0,-1}){
            Cell q=new Cell(from.x(),from.y()+dy,from.z());
            double rise=here.getY()-q.y();
            if(rise<=.01||rise>1.01||q.y()-site.getBlockY()<4||!canStand(q.at(w)))continue;
            Block floor=q.at(w).getBlock().getRelative(0,-1,0);
            if(!pillarMaterial(floor))continue;
            boolean shape=true;
            for(int i=0;i<3;i++){Block b=floor.getRelative(0,-i,0);
                if(!burialLoaded(b)||b.getType()!=floor.getType()||!isolatedPillarBlock(b)){shape=false;break;}}
            if(shape)return q;
        }
        return null;
    }
    private boolean safePendingPillarLanding(Mannequin body,Cell landing){
        Location here=body.getLocation();World w=here.getWorld();
        Block feet=landing.at(w).getBlock(),head=feet.getRelative(0,1,0),floor=feet.getRelative(0,-1,0);
        boolean same=Math.abs(here.getX()-landing.x()-.5)<=.02&&Math.abs(here.getZ()-landing.z()-.5)<=.02;
        if(!burialLoaded(feet)||!burialLoaded(head)||!burialLoaded(floor))return false;
        return BurialRecovery.adjacentPillarLanding(here.getY()-landing.y(),same,
                canStand(landing.at(w))&&burialDry(floor)&&solidFooting(floor)&&!floor.getType().hasGravity(),
                feet.getType().isAir()&&head.getType().isAir()&&burialDry(feet)&&burialDry(head)
                        &&burialDry(head.getRelative(0,1,0))&&head.getRelative(0,1,0).getType().isAir(),
                burialOccupied(body,feet)||burialOccupied(body,head)||burialOccupied(body,floor));
    }
    private boolean recoverPillar(Mannequin body,Backpack bag,LifePlanner planner){
        World w=body.getWorld();Location here=body.getLocation();Cell from=Cell.of(here);
        long landingNow=System.currentTimeMillis();
        if(expectedPillarLanding==null&&!canStand(here)){
            Cell q=unsupportedPillarLanding(body,shelterSite);
            if(q!=null&&legacyPillar(w,q,q.at(w).getBlock().getRelative(0,-1,0),pillarExitAvailable(w,q))
                    &&safePendingPillarLanding(body,q)){
                expectedPillarLanding=q;descendingColumn=q;pillarLandingSince=landingNow;
                pillarRestartLandings++;pillarRecoveries++;clearBurial();dropFocus();cancelTrail();cancelTerrainLink();
                cancelSurvey("resuming interrupted pillar landing");clearRoute();homeward.clear();explorationRoute.clear();
            }
        }
        if(expectedPillarLanding!=null){
            Cell q=expectedPillarLanding;
            if(from.equals(q)&&canStand(here)){
                expectedPillarLanding=null;pillarLandings++;pillarLandingSince=0;
                falling=false;moveCooldown=Math.max(moveCooldown,4);pillarDescentState="verified supported landing";
                return true;
            }
            if(from.x()!=q.x()||from.z()!=q.z()||here.getY()<q.y()-.01||here.getY()>q.y()+1.01){
                expectedPillarLanding=null;descendingColumn=null;descentWorkTarget=null;descentWork=0;pillarLandingSince=0;return false;
            }
            decision="controlled pillar landing";
            if(!safePendingPillarLanding(body,q)){
                state=pillarDescentState="landing changed; awaiting safe actual support";return true;
            }
            if(pillarLandingSince==0)pillarLandingSince=landingNow;
            body.setGravity(true);
            if(!BurialRecovery.pillarLandingTimedOut(landingNow-pillarLandingSince)){
                state=pillarDescentState="waiting for one-block physical landing";return true;
            }
            // Same adjacent-cell movement used by the rest of the controller.
            // Never skip multiple blocks, cross solids or invent a support.
            Location destination=q.at(w);destination.setYaw(here.getYaw());destination.setPitch(here.getPitch());
            pillarLandingSince=landingNow;
            if(body.teleport(destination)){
                body.setVelocity(new Vector(0,0,0));body.setGravity(true);
                if(canStand(body.getLocation())&&Cell.of(body.getLocation()).equals(q)){
                    expectedPillarLanding=null;pillarLandingSince=0;pillarLandings++;pillarLandingCorrections++;
                    falling=false;moveCooldown=Math.max(moveCooldown,4);
                    state=pillarDescentState="corrected stalled one-block landing on verified support";
                }
            }
            return true;
        }
        if(!canStand(from.at(w)))return false;
        Block top=w.getBlockAt(from.x(),from.y()-1,from.z());Cell support=Cell.of(top.getLocation());
        boolean exit=pillarExitAvailable(w,from);
        boolean continuing=descendingColumn!=null&&from.x()==descendingColumn.x()&&from.z()==descendingColumn.z();
        boolean own=emergencyPillarSupports.get(support)==top.getType();
        if(exit){
            if(continuing){descendingColumn=null;descentWorkTarget=null;descentWork=0;clearBurial();pillarDescentState="reached dry exit from column";homeward.clear();nextHomeward=0;}
            return false;
        }
        if(!continuing&&!own&&!legacyPillar(w,from,top,false))return false;
        if(!continuing){
            descendingColumn=from;pillarRecoveries++;clearBurial();dropFocus();cancelTrail();cancelTerrainLink();
            cancelSurvey("isolated pillar descent");clearRoute();homeward.clear();explorationRoute.clear();
        }
        decision="controlled pillar descent";
        long now=System.currentTimeMillis();
        if(moveCooldown>0||now<nextPillarProbe)return true;
        if(!centered(here,from)){if(center(body,from))return true;nextPillarProbe=now+1000;return true;}
        Block lower=top.getRelative(0,-1,0);
        // Existing columns may be recognized only by their narrow shape.
        // Every removed block still needs actual solid support one block
        // lower, dry air around it, clear headroom and no other entity.
        boolean identified=own||pillarMaterial(top);
        boolean safe=BurialRecovery.safePillarDescent(identified,isolatedPillarBlock(top),
                burialStructureProtected(top)||farmArea(top.getLocation(),shelterSite),
                burialDry(lower)&&solidFooting(lower)&&!lower.getType().hasGravity(),
                clearColumn(w,from.x(),from.y(),from.z())&&burialDry(top.getRelative(0,1,0))&&burialDry(top.getRelative(0,2,0)),
                burialOccupied(body,top)||burialOccupied(body,lower)||burialOccupied(body,top.getRelative(0,1,0)));
        Material tool=burialStone(top.getType())?CraftingBrain.bestTool(bag,"PICKAXE"):
                plankForBurial(top.getType())?CraftingBrain.bestTool(bag,"AXE"):softTool(bag,top.getType());
        if(!safe||tool==null){
            descentWorkTarget=null;descentWork=0;nextPillarProbe=now+15000;
            pillarDescentState=!safe?"waiting for safe supported descent":"waiting for usable descent tool";
            state=pillarDescentState;return true;
        }
        if(!support.equals(descentWorkTarget)){descentWorkTarget=support;descentWork=0;}
        state="dismantling isolated pillar one block at a time";pillarDescentState=state;trailTool=tool;
        body.setRotation(here.getYaw(),90);
        if(++descentWork<workDuration(tool,24,16,12,8)){if(descentWork%4==0)body.swingMainHand();return true;}
        var drops=new ArrayList<ItemStack>(top.getDrops(bag.tool(tool)));
        if(!bag.useToolAll(tool,drops)){
            if(!bag.useTool(tool,null)){nextPillarProbe=now+15000;return true;}
            for(ItemStack item:drops)w.dropItemNaturally(top.getLocation().add(.5,.5,.5),item);
        }
        emergencyPillarSupports.remove(support);
        expectedPillarLanding=new Cell(from.x(),from.y()-1,from.z());pillarLandingSince=now;
        top.setType(Material.AIR,true);groundsEdited(top);body.swingMainHand();
        body.setGravity(true);body.setVelocity(new Vector(0,-.12,0));
        pillarRecovered++;descentWorkTarget=null;descentWork=0;moveCooldown=5;nextPillarProbe=now+500;
        planner.observe(LifePlanner.Goal.REST,true,1);return true;
    }
    private Material burialCutType;
    private String burialState="idle";
    private Block burialCutTarget;
    private int burialCutProgress;
    private boolean burialLoaded(Block b){
        return b.getY()>b.getWorld().getMinHeight()&&b.getY()<b.getWorld().getMaxHeight()-1
                &&b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4)
                &&b.getWorld().getWorldBorder().isInside(b.getLocation().add(.5,.5,.5));
    }
    private boolean burialProtected(Block b){
        return burialRecovery.isSupport(Cell.of(b.getLocation()))||burialStructureProtected(b);
    }
    private boolean burialStructureProtected(Block b){
        Location p=b.getLocation();
        if(!burialLoaded(b)||estateReserved(p)||scaffoldBlock(p)||annexReserved(p)||pen!=null&&pen.protects(p,shelterSite)
                ||workshopIsland!=null&&workshopIsland.upperReserved(p)||mine!=null&&mine.protectRoute(p))return true;
        if(shelterSite!=null&&shelterSite.getWorld().equals(p.getWorld())){
            int x=p.getBlockX()-shelterSite.getBlockX(),z=p.getBlockZ()-shelterSite.getBlockZ(),y=p.getBlockY()-shelterSite.getBlockY();
            // The real building envelope, not its entire landscaping buffer.
            if(x>=-1&&x<=2&&z>=-1&&z<=5&&y>=-2&&y<=6)return true;
        }
        return false;
    }
    private boolean burialDry(Block b){
        return burialLoaded(b)&&!hazardous(b)&&!(b.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged());
    }
    private boolean burialStone(Material m){
        return rock(m)||m==Material.COBBLESTONE||m==Material.COBBLED_DEEPSLATE||m==Material.DEEPSLATE;
    }
    private boolean burialCutAllowed(Block b){
        Material m=b.getType();
        if(burialProtected(b)||!burialDry(b)||!burialStone(m)&&!landscapeSoil(m)&&!plankForBurial(m))return false;
        // Never open a fluid pocket or undermine an unsupported falling column.
        for(int[] d:new int[][]{{0,1,0},{0,2,0},{0,-1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}}){
            Block n=b.getRelative(d[0],d[1],d[2]);
            if(!burialDry(n))return false;
            // A pile of ordinary sand or gravel may settle as its bottom
            // block is excavated. Keep normal gravity and clear it again if
            // needed; never undermine gravity blocks while cutting stone.
            if(d[1]>0&&n.getType().hasGravity()&&(!(m==Material.SAND||m==Material.RED_SAND||m==Material.GRAVEL)
                    ||!(n.getType()==Material.SAND||n.getType()==Material.RED_SAND||n.getType()==Material.GRAVEL)))return false;
        }
        return true;
    }
    private static boolean plankForBurial(Material m){return m.name().endsWith("_PLANKS");}
    private boolean burialOccupied(Mannequin body,Block b){
        BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
        for(var e:body.getWorld().getNearbyEntities(box))if(e instanceof LivingEntity&&!e.getUniqueId().equals(body.getUniqueId()))return true;
        return false;
    }
    private boolean burialCut(Mannequin body,Backpack bag,Block b){
        if(!burialCutAllowed(b)||burialOccupied(body,b))return false;
        Location eye=body.getEyeLocation();Vector delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()>9)return false;
        BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
        boolean intersecting=body.getBoundingBox().overlaps(box);
        if(!intersecting){
            if(delta.lengthSquared()<.001)return false;
            var hit=b.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
            if(hit==null||hit.getHitBlock()==null||!hit.getHitBlock().equals(b))return false;
        }
        Material tool=burialStone(b.getType())?CraftingBrain.bestTool(bag,"PICKAXE"):plankForBurial(b.getType())?CraftingBrain.bestTool(bag,"AXE"):softTool(bag,b.getType());
        boolean bareRock=burialStone(b.getType())&&tool==null;
        // Survival-only hand excavation of ordinary stone is slow and yields
        // no stone or ore. No free pickaxe and no harvest of tool-gated drops.
        if(bareRock&&!BurialRecovery.handBreakableStone(b.getType().name()))return false;
        if(!b.equals(burialCutTarget)||burialCutType!=b.getType()){burialCutTarget=b;burialCutType=b.getType();burialCutProgress=0;}
        if(delta.lengthSquared()>.001){Location look=body.getLocation().setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());}
        state="clearing path";trailTool=tool;burialState="digging out: "+b.getType().name();
        if(++burialCutProgress<(bareRock?BurialRecovery.HAND_STONE_WORK:workDuration(tool,24,16,12,8))){if(burialCutProgress%4==0)body.swingMainHand();return true;}
        if(!burialCutAllowed(b)||burialOccupied(body,b))return false;
        var drops=new ArrayList<ItemStack>(bareRock?List.<ItemStack>of():tool==null?b.getDrops():b.getDrops(bag.tool(tool)));
        // In an emergency, overflow is left as actual drops rather than
        // making a full backpack a reason to remain buried.
        boolean stored=tool==null?(drops.isEmpty()||bag.addAll(drops)):bag.useToolAll(tool,drops);
        if(!stored){
            if(tool!=null&&!bag.useTool(tool,null))return false;
            for(ItemStack item:drops)b.getWorld().dropItemNaturally(b.getLocation().add(.5,.5,.5),item);
        }
        b.setType(Material.AIR,true);groundsEdited(b);body.swingMainHand();burialCuts++;burialRecovery.progress();
        if(bareRock)burialHandCuts++;
        burialCutTarget=null;burialCutType=null;burialCutProgress=0;nextBurialEdit=System.currentTimeMillis()+250;return true;
    }
    private boolean burialReached(Cell c){
        return BurialRecovery.reached(c.y(),burialGoalY,
                Math.abs(c.x()-burialOrigin.x())+Math.abs(c.z()-burialOrigin.z()),burialRequiresHeight);
    }
    private Node burialExit(World w,Cell from,boolean allowDescent){
        ArrayDeque<Node> pending=new ArrayDeque<>();java.util.Set<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(from,null,0,0));seen.add(from);
        while(!pending.isEmpty()){
            Node n=pending.removeFirst();Cell c=n.cell();
            if(n.cost()>0&&burialReached(c))return n;
            if(n.cost()>=14)continue;
            for(Cell q:neighbors(w,c)){
                if(seen.size()>=128||!canStand(q.at(w))||!legal(w,q,c)
                        ||q.y()<from.y()-1||!allowDescent&&q.y()<c.y()||!seen.add(q))continue;
                pending.addLast(new Node(q,n,n.cost()+1,0));
            }
        }
        return null;
    }
    private boolean followBurialExit(Mannequin body,Cell from){
        World w=body.getWorld();Node exit=burialExit(w,from,false);
        if(exit==null)exit=burialExit(w,from,true);
        if(exit==null)return false;
        List<Cell> path=unwind(exit);
        if(path.isEmpty())return false;
        burialVerifiedMove=true;
        try{
            if(!dryEscapeMove(body,from,path.getFirst()))return false;
            burialRecovery.arrived(path.getFirst());burialVerifiedSteps++;
            burialState="following verified uphill exit";return true;
        }finally{burialVerifiedMove=false;}
    }
    private boolean burialPillar(Mannequin body,Backpack bag,Cell from){
        World w=body.getWorld();Block fill=w.getBlockAt(from.x(),from.y(),from.z());
        Cell up=new Cell(from.x(),from.y()+1,from.z());
        Material occupied=fill.getType();
        boolean torch=occupied==Material.TORCH||occupied==Material.SOUL_TORCH;
        if(!BurialRecovery.replaceableFeet(occupied.isAir(),torch)){burialPillarState="feet occupied: "+occupied;return false;}
        if(burialProtected(fill)){burialPillarState="protected support cell";return false;}
        if(!burialDry(fill)||!canStand(from.at(w))){burialPillarState="unsafe footing";return false;}
        if(!BurialRecovery.allowPillar(from.y()-burialOrigin.y(),emergencyBlocks(bag),verifiedPillarLanding(w,from))){pillarAscentsPrevented++;burialPillarState="no verified lateral landing or reserved material limit";return false;}
        if(!clearColumn(w,up.x(),up.y(),up.z())||!burialDry(w.getBlockAt(up.x(),up.y(),up.z()))
                ||!burialDry(w.getBlockAt(up.x(),up.y()+1,up.z()))){burialPillarState="blocked headroom: "+fill.getRelative(0,2,0).getType();return false;}
        if(burialOccupied(body,fill)||burialOccupied(body,w.getBlockAt(up.x(),up.y(),up.z()))
                ||burialOccupied(body,w.getBlockAt(up.x(),up.y()+1,up.z()))){burialPillarState="occupied escape column";return false;}
        Material m=supportMaterial();if(m==null||!bag.consumePlain(m,1)){burialPillarState="no usable carried support";return false;}
        // One adjacent vertical jump, then fill the vacated feet cell in
        // the same server tick. Never teleport through a solid ceiling.
        Location destination=up.at(w);destination.setYaw(body.getLocation().getYaw());destination.setPitch(body.getLocation().getPitch());
        if(!body.teleport(destination)){
            ItemStack refund=new ItemStack(m,1);if(!bag.add(refund))w.dropItemNaturally(body.getLocation(),refund);
            burialPillarState="adjacent jump rejected";return false;
        }
        // Only recover a verified floor torch after the adjacent jump succeeds.
        fill.setType(m,false);body.setVelocity(new Vector(0,0,0));body.setGravity(true);
        if(torch){ItemStack recovered=new ItemStack(occupied,1);if(!bag.add(recovered))w.dropItemNaturally(fill.getLocation().add(.5,1.1,.5),recovered);burialTorchRecoveries++;}
        rememberPillarSupport(from,m);burialRecovery.support(from);burialRecovery.arrived(up);
        groundsEdited(fill);body.swingMainHand();burialPillars++;dryEmergencyBuilds++;
        moveCooldown=5;nextBurialEdit=System.currentTimeMillis()+600;
        burialPillarState="placed "+m;burialState="climbing material-backed escape column";state="escaping dry trap";return true;
    }
    // Build an adjacent one-block rise when the current column is unsuitable.
    // Validate headroom, foundation, protection and reversibility; undo the
    // tentative placement and refund the actual item if the step is rejected.
    private boolean burialBuildStep(Mannequin body,Backpack bag,Cell from){
        World w=body.getWorld();
        if(!clearColumn(w,from.x(),from.y()+1,from.z()))return false;
        Material material=supportMaterial();if(material==null||emergencyBlocks(bag)<=BurialRecovery.EMERGENCY_BLOCK_RESERVE)return false;
        for(int[] d:DIRECTIONS){
            Cell q=new Cell(from.x()+d[0],from.y()+1,from.z()+d[1]);
            if(!burialRecovery.unvisited(q))continue;
            Block fill=w.getBlockAt(q.x(),q.y()-1,q.z());
            if(!burialDry(fill)||!fill.getType().isAir()||burialProtected(fill)
                    ||!safeEmergencyFoundation(fill.getRelative(0,-1,0))
                    ||!clearColumn(w,q.x(),q.y(),q.z())||!burialDry(fill.getRelative(0,1,0))
                    ||!burialDry(fill.getRelative(0,2,0))||burialOccupied(body,fill)
                    ||burialOccupied(body,fill.getRelative(0,1,0))||burialOccupied(body,fill.getRelative(0,2,0)))continue;
            if(!bag.consumePlain(material,1))return false;
            fill.setType(material,false);
            if(!dryEscapeMove(body,from,q)){
                fill.setType(Material.AIR,false);
                ItemStack refund=new ItemStack(material,1);
                if(!bag.add(refund))w.dropItemNaturally(body.getLocation(),refund);
                continue;
            }
            burialRecovery.support(Cell.of(fill.getLocation()));burialRecovery.arrived(q);
            groundsEdited(fill);burialStairSteps++;dryEmergencyBuilds++;stepsBuilt++;
            burialState="built and climbed emergency stair";nextBurialEdit=System.currentTimeMillis()+600;
            body.swingMainHand();return true;
        }
        return false;
    }
    // A verified, reversible dry step can reveal an exit beyond the current
    // search horizon. Prefer upward, then level, and do not revisit a cell
    // speculatively during the same emergency.
    private boolean burialIntermediate(Mannequin body,Cell from,boolean upwardOnly){
        World w=body.getWorld();
        for(int rise:new int[]{1,0}){
            if(upwardOnly&&rise!=1)continue;
            for(int[] d:DIRECTIONS){
                Cell q=new Cell(from.x()+d[0],from.y()+rise,from.z()+d[1]);
                if(!BurialRecovery.allowsStep(from.y(),q.y(),false,false)||!burialRecovery.unvisited(q)
                        ||Math.abs(q.x()-burialOrigin.x())+Math.abs(q.z()-burialOrigin.z())>12)continue;
                if(dryEscapeMove(body,from,q)){
                    burialRecovery.arrived(q);burialIntermediateSteps++;
                    burialState="following intermediate dry escape";return true;
                }
            }
        }
        return false;
    }
    private void clearBurial(){
        burialOrigin=null;burialCutTarget=null;burialCutType=null;burialCutProgress=0;burialRecovery.reset();
    }
    private void yieldBurial(long now,String reason){
        // Retry budgets reset; visited cells and placed supports do not.
        burialRecovery.retry();burialCutTarget=null;burialCutType=null;burialCutProgress=0;
        nextBurialSurvey=now+BurialRecovery.RETRY_MS;burialYielded++;burialState=reason;
    }
    private boolean escapeBurial(Mannequin body,Backpack bag,LifePlanner planner){
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here);
        if(touchesWater(here)||canClimb(from.at(w))&&!canStand(from.at(w))||from.y()<=w.getMinHeight()+1||from.y()+3>=w.getMaxHeight()){
            clearBurial();return false;
        }
        boolean standing=canStand(from.at(w));
        Block feet=w.getBlockAt(from.x(),from.y(),from.z()),head=feet.getRelative(0,1,0);
        boolean enclosed=!standing&&solidFooting(feet.getRelative(0,-1,0))&&(!passable(feet)||!passable(head));
        boolean mineInterior=mine!=null&&mine.inMine(shelterSite,here);
        if(!enclosed&&standing&&mine!=null&&mine.workingMineApproach(shelterSite,here,this)){
            clearBurial();return false;
        }
        boolean low=!mineInterior&&shelterSite!=null&&w.equals(shelterSite.getWorld())&&here.distanceSquared(shelterSite)<=36*36&&from.y()<shelterSite.getBlockY()-1;
        long now=System.currentTimeMillis();
        if(burialOrigin==null){
            if(!enclosed&&(!standing||mineInterior||!low&&!neighbors(w,from).isEmpty()))return false;
            if(now<nextBurialSurvey)return false;
            nextBurialSurvey=now+1500;
            int goal=low?shelterSite.getBlockY()-1:from.y()+1;
            burialOrigin=from;burialGoalY=goal;burialRequiresHeight=low;
            burialCutTarget=null;burialCutProgress=0;burialRecovery.start(from);
            if(terrain!=null)terrain.incident("enclosed pocket emergency at "+from.x()+","+from.y()+","+from.z());
            dropFocus();cancelSurvey("burial escape");cancelTrail();cancelTerrainLink();clearRoute();
            homeward.clear();explorationRoute.clear();dryRestRoute.clear();lowGroundRoute.clear();
        }
        burialRecovery.note(from);
        if(standing&&neighbors(w,from).stream().anyMatch(q->canStand(q.at(w))&&q.y()>=from.y())&&burialReached(from)){
            if(terrain!=null&&!from.equals(burialOrigin))terrain.markDryTrap(burialOrigin.at(w));
            burialEscapes++;clearBurial();burialState="escaped enclosure";return false;
        }
        // Do not move the goal upward when an escape reaches its height.
        // A verified lateral route or a controlled descent is required.
        if(Math.abs(from.x()-burialOrigin.x())+Math.abs(from.z()-burialOrigin.z())>12||from.y()-burialOrigin.y()>16){
            clearBurial();burialState="bounded escape; reassessing";nextBurialSurvey=now+BurialRecovery.RETRY_MS;burialYielded++;return false;
        }
        if(now<nextBurialSurvey&&burialRecovery.cooling())return false;
        burialRecovery.resume();
        decision="emergency burial escape";
        if(moveCooldown>0||now<nextBurialEdit)return true;
        if(burialRecovery.exhausted()){
            yieldBurial(now,"escape work budget exhausted; yielding to survival");return false;
        }
        if(standing&&!centered(here,from)){
            if(center(body,from))return true;
        }
        // Continue a real cut instead of running the bounded BFS every
        // tenth of a second while mining the same ceiling.
        if(burialCutTarget!=null){
            if(burialCut(body,bag,burialCutTarget)){planner.observe(LifePlanner.Goal.REST,true,0);return true;}
            burialCutTarget=null;burialCutType=null;burialCutProgress=0;
        }
        if(enclosed){
            for(Block b:new Block[]{head,feet})if(!passable(b)&&burialCut(body,bag,b)){planner.observe(LifePlanner.Goal.REST,true,0);return true;}
        }
        if(standing){
            if(followBurialExit(body,from)){planner.observe(LifePlanner.Goal.REST,true,0);return true;}
            // Use existing upward steps first; otherwise construct a rise.
            if(burialIntermediate(body,from,true)){planner.observe(LifePlanner.Goal.REST,true,0);return true;}
            if(burialPillar(body,bag,from)||burialBuildStep(body,bag,from)){planner.observe(LifePlanner.Goal.REST,true,1);return true;}
            Block ceiling=feet.getRelative(0,2,0);
            if(!passable(ceiling)&&burialCut(body,bag,ceiling)){planner.observe(LifePlanner.Goal.REST,true,0);return true;}
            if(burialIntermediate(body,from,false)){planner.observe(LifePlanner.Goal.REST,true,0);return true;}
            // If the overhead column is unsuitable, open a nearby upward
            // passage through ordinary terrain, without touching containers.
            for(int rise:new int[]{1,0})for(int[] d:DIRECTIONS){
                Cell q=new Cell(from.x()+d[0],from.y()+rise,from.z()+d[1]);Block lower=q.at(w).getBlock();
                if(!burialLoaded(lower)||!solidFooting(lower.getRelative(0,-1,0)))continue;
                if(rise==1&&!passable(ceiling))continue;
                if(burialProtected(lower)||burialProtected(lower.getRelative(0,1,0)))continue;
                for(Block b:new Block[]{lower.getRelative(0,1,0),lower})if(!passable(b)&&burialCut(body,bag,b)){planner.observe(LifePlanner.Goal.REST,true,0);return true;}
                // A just-cleared intermediate cell can be used without an
                // already verified complete exit, but avoid lateral loops.
                if(rise==1&&burialRecovery.unvisited(q)&&canStand(q.at(w))&&dryEscapeMove(body,from,q)){burialRecovery.arrived(q);planner.observe(LifePlanner.Goal.REST,true,0);return true;}
            }
        }
        burialState="escape blocked by protected, wet or unreachable blocks / materials";
        state="rechecking emergency escape";nextBurialEdit=now+1500;
        // A failed rescue is not productive work. Yield for a bounded interval
        // so food, equipment, other recovery routes and threat handling run.
        if(burialRecovery.failedSurvey()){
            yieldBurial(now,"blocked escape; yielding to survival");return false;
        }
        planner.observe(LifePlanner.Goal.REST,false,0);return true;
    }

    private Location edgeOrigin;
    private long edgeSince;
    private int edgeChecks,edgeRecoveries,edgeNoStand,edgeObstructions,edgeSupports,edgeMoveFailures;
    private String edgeResult="idle";

    // The entity can rest on a corner while its grid cell has no floor.
    // Only recenter across a clear, dry volume after a stationary interval.
    private boolean recoverGroundEdge(Mannequin body){
        Location here=body.getLocation();World w=here.getWorld();
        if(shelterSite==null||!w.equals(shelterSite.getWorld())||here.distanceSquared(shelterSite)>32*32
                ||!body.isOnGround()||falling||expectedPillarLanding!=null||moveCooldown>0
                ||canTravel(here)||touchesWater(here)||!here.getBlock().getRelative(0,-1,0).getType().isAir()){
            edgeOrigin=null;return false;
        }
        long now=System.currentTimeMillis();
        if(edgeOrigin==null||!w.equals(edgeOrigin.getWorld())||here.distanceSquared(edgeOrigin)>.0001){
            edgeOrigin=here.clone();edgeSince=now;return false;
        }
        if(now-edgeSince<1500)return false;
        edgeSince=now;edgeChecks++;
        Cell from=Cell.of(here);
        Location best=null;double cost=Double.MAX_VALUE;
        boolean candidate=false;
        for(int dy:new int[]{0,-1,1})for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            Cell cell=new Cell(from.x()+dx,from.y()+dy,from.z()+dz);
            Location q=cell.at(w);
            if(!canStand(q))continue;
            // Minimize the sweep at corners, then let ordinary navigation center the body.
            q.setX(BurialRecovery.edgeCoordinate(here.getX(),cell.x(),HALF_WIDTH));
            q.setZ(BurialRecovery.edgeCoordinate(here.getZ(),cell.z(),HALF_WIDTH));
            if(!BurialRecovery.edgeStep(q.getX()-here.getX(),q.getZ()-here.getZ(),q.getY()-here.getY())
                    ||!canStand(q))continue;
            candidate=true;
            if(!clearEdgeSweep(body,here,q))continue;
            boolean exit=neighbors(w,cell).stream().anyMatch(n->canStand(n.at(w))&&legal(w,n,cell));
            double score=here.distanceSquared(q)+Math.abs(dy)*3+q.distanceSquared(shelterSite)*.001+(exit?0:10);
            if(score<cost){best=q;cost=score;}
        }
        if(best==null){
            if(candidate){edgeObstructions++;edgeResult="landing sweep blocked";}
            else{edgeNoStand++;edgeResult="no supported adjacent landing";}
            best=restoreEdgeFloor(body,here,from);
            if(best==null)return false;
        }
        best.setYaw(here.getYaw());best.setPitch(here.getPitch());
        if(!body.teleport(best)||!body.getWorld().equals(w)||body.getLocation().distanceSquared(best)>.0001
                ||!canStand(body.getLocation())){
            edgeMoveFailures++;edgeResult="landing not confirmed";return false;
        }
        body.setVelocity(new Vector(0,0,0));body.setGravity(true);
        clearRoute();resetDryWatch();clearBurial();cancelTrail();cancelTerrainLink();
        homeward.clear();homewardFailures=0;nextHomeward=0;litMineRoute.clear();
        timberPath.clear();timberGraphUntil=0;blockedGoals.clear();explorationRoute.clear();
        edgeOrigin=null;edgeRecoveries++;moveCooldown=4;
        state=edgeResult=dryRecoveryState="recovered adjacent footing; replanning";return true;
    }
    private Location restoreEdgeFloor(Mannequin body,Location here,Cell from){
        // Only fill a shallow, empty hole beneath the feet. No elevated pillars or route edits.
        if(trailBag==null||!mineBudgetAvailable()||Math.abs(here.getY()-from.y())>.0001
                ||emergencyBlocks(trailBag)<=BurialRecovery.EMERGENCY_BLOCK_RESERVE)return null;
        Location center=from.at(here.getWorld());
        Block floor=here.getBlock().getRelative(0,-1,0),base=floor.getRelative(0,-1,0);
        if(!burialDry(base)||!solidFooting(base)||base.getType().hasGravity()||burialProtected(floor)
                ||!safeSupport(floor)||burialOccupied(body,floor)||!roofPlacementVisible(body.getEyeLocation(),floor)
                ||!clearEdgeSweep(body,here,center))return null;
        Material m=supportMaterial();
        if(m==null||!trailBag.consumePlain(m,1))return null;
        floor.setType(m,true);countMineEdit();groundsEdited(floor);body.swingMainHand();
        if(floor.getType()!=m||!canStand(center)){edgeResult="support not confirmed";return null;}
        edgeSupports++;return center;
    }
    private boolean clearEdgeSweep(Mannequin body,Location a,Location b){
        // On a descent move above the lip first, then down. On a rise clear the head first.
        for(BoundingBox volume:BurialRecovery.edgeSweep(a.getX(),a.getY(),a.getZ(),b.getX(),b.getY(),b.getZ(),
                Math.max(HALF_WIDTH,body.getWidth()/2),body.getHeight())){
            World w=a.getWorld();
            for(int x=(int)Math.floor(volume.getMinX());x<volume.getMaxX();x++)
                for(int z=(int)Math.floor(volume.getMinZ());z<volume.getMaxZ();z++){
                    if(!w.isChunkLoaded(x>>4,z>>4))return false;
                    for(int y=(int)Math.floor(volume.getMinY());y<volume.getMaxY();y++){
                        if(y<=w.getMinHeight()||y>=w.getMaxHeight()-1||!burialDry(w.getBlockAt(x,y,z)))return false;
                    }
                }
            if(body.wouldCollideUsing(volume))return false;
            for(var e:w.getNearbyEntities(volume))
                if(e instanceof LivingEntity&&!e.getUniqueId().equals(body.getUniqueId()))return false;
        }
        return true;
    }

    private boolean dryRestRecovery(Mannequin body,Backpack bag,Location site,LifePlanner planner,boolean returnRequired){
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here);
        if(site==null||!w.equals(site.getWorld())||!canStand(from.at(w))||!returnRequired&&here.distanceSquared(site)>36*36){resetDryWatch();return false;}
        long now=System.currentTimeMillis();
        if(!from.equals(dryWatchCell)||!returnRequired&&dryWatchRevision!=bag.revision()){
            dryWatchCell=from;dryWatchSince=now;
        }
        dryWatchRevision=bag.revision();
        if(moveCooldown>0||motion!=null)return false;
        if(!centered(here,from)){
            if(center(body,from)){dryRecoveryState="centering for safe dry recovery";return true;}
            return false;
        }
        if(!dryRestRoute.isEmpty()){
            Cell next=dryRestRoute.peekFirst();
            if(dryRouteStep(body,from,next,site)){
                dryRestRoute.removeFirst();dryRestSteps++;homewardFailures=0;nextHomeward=0;
                dryRecoveryState="following verified emergency route";decision=dryRecoveryState;
                planner.observe(LifePlanner.Goal.REST,true,0);return true;
            }
            dryRestRoute.clear();dryStep=null;
        }
        if(dryStep!=null&&executeDryStep(body,bag,site,planner))return true;
        boolean forced=returnRequired&&homewardFailures>=3;
        if((!forced&&now-dryWatchSince<30000)||now<nextDryRecovery)return false;
        if(!returnRequired&&PhysicalCapabilities.ordinaryDryStand(false,
                from.y()-site.getBlockY(),(int)neighbors(w,from).stream()
                    .filter(q->canStand(q.at(w))&&legal(w,q,from)).limit(2).count())){
            // Waiting at an ordinary dry stand is not evidence of entrapment.
            dryWatchSince=now;return false;
        }
        nextDryRecovery=now+12000;dryRestRecoveries++;
        if(forced)nightRescueSwitches++;
        if(terrain!=null&&here.getBlockY()<site.getBlockY()-1)
            terrain.incident("dry rest stalled at "+from.x()+","+from.y()+","+from.z());
        ArrayDeque<Node> pending=new ArrayDeque<>();Map<Cell,Node> reached=new HashMap<>();
        Node root=new Node(from,null,0,0);pending.add(root);reached.put(from,root);
        Node best=null;double score=Double.NEGATIVE_INFINITY;int scanned=0;
        while(!pending.isEmpty()&&scanned++<900){
            Node n=pending.removeFirst();Cell p=n.cell();Location pos=p.at(w);
            if(n.cost()>0){
                if(returnRequired&&p.equals(Cell.of(site))){best=n;break;}
                if(p.y()>=site.getBlockY()-1&&pos.distanceSquared(site)<=144){
                    int exits=0;for(Cell e:neighbors(w,p))if(canStand(e.at(w))&&legal(w,e,p))exits++;
                    double value=(p.y()-from.y())*8-Math.sqrt(pos.distanceSquared(site))*2-n.cost()*.3-Math.min(10,visitWeight(p,w))*.25;
                    boolean progress=p.y()>from.y()||homeMetric(p)<homeMetric(from)-.5;
                    if(exits>=2&&(!returnRequired||progress)&&value>score){best=n;score=value;}
                }
            }
            if(n.cost()>=40)continue;
            for(Cell q:neighbors(w,p)){
                if(reached.size()>=900||Math.abs(q.x()-from.x())>24||Math.abs(q.z()-from.z())>24
                        ||!canStand(q.at(w))||!legal(w,q,p)||mine!=null&&mine.protectRoute(q.at(w))||reached.containsKey(q))continue;
                Node step=new Node(q,n,n.cost()+1,0);reached.put(q,step);pending.addLast(step);
            }
        }
        if(returnRequired&&(best==null||!best.cell().equals(Cell.of(site)))){
            Node directed=directedHomeEscape(w,from,site);if(directed!=null)best=directed;
        }
        dropFocus();clearRoute();explorationRoute.clear();homeward.clear();timberGraphUntil=0;
        harvestPauseEnd=0;nextHarvestPause=clock+450;
        if(best!=null){
            dryRestRoute.addAll(unwind(best));Cell next=dryRestRoute.peekFirst();
            if(next!=null&&dryRouteStep(body,from,next,site)){
                dryRestRoute.removeFirst();dryRestSteps++;homewardFailures=0;nextHomeward=0;
                dryRecoveryState="verified escape to useful ground";decision=dryRecoveryState;planner.observe(LifePlanner.Goal.REST,true,0);return true;
            }
            dryRestRoute.clear();
        }
        // Search the entire reachable pocket for a one-block stair, not just
        // the current cell. Stable supported sand is a legitimate foundation.
        Node stand=null;DryStep plan=null;double stepScore=Double.NEGATIVE_INFINITY;
        if((returnRequired||from.y()<site.getBlockY()-1)&&supportMaterial()!=null&&mineBudgetAvailable()){
            List<Node> nearby=new ArrayList<>(reached.values());nearby.sort(Comparator.comparingInt(Node::cost));
            int examined=0;
            for(Node n:nearby){
                if(++examined>160)break;
                Cell a=n.cell();
                if(n.cost()>20||a.y()>site.getBlockY()+1)continue;
                for(int[] d:DIRECTIONS){
                    Cell b=new Cell(a.x()+d[0],a.y()+1,a.z()+d[1]);
                    if(reached.containsKey(b)||!w.isChunkLoaded(b.x()>>4,b.z()>>4)
                            ||!emergencyStepAllowed(b.at(w).getBlock().getRelative(0,-1,0),site))continue;
                    for(int[] e:DIRECTIONS)for(int rise:new int[]{0,1}){
                        Cell c=new Cell(b.x()+e[0],b.y()+rise,b.z()+e[1]);
                        if(reached.containsKey(c)||!canStand(c.at(w))||homeMetric(c)>=homeMetric(a)+2)continue;
                        DryStep candidate=new DryStep(a,b,c);
                        if(!validDryStep(w,candidate,site)||!roofPlacementVisible(a.at(w).add(0,1.62,0),b.at(w).getBlock().getRelative(0,-1,0)))continue;
                        double value=(c.y()-from.y())*8-homeMetric(c)*2-n.cost()*.5;
                        if(value>stepScore){stand=n;plan=candidate;stepScore=value;}
                    }
                }
            }
        }
        if(plan!=null){
            dryStep=plan;
            if(stand.cell().equals(from)&&executeDryStep(body,bag,site,planner))return true;
            dryRestRoute.addAll(unwind(stand));
            Cell next=dryRestRoute.peekFirst();
            if(next!=null&&dryEscapeMove(body,from,next)){
                dryRestRoute.removeFirst();dryRestSteps++;homewardFailures=0;nextHomeward=0;
                dryRecoveryState="walking to safe emergency stair site";decision=dryRecoveryState;planner.observe(LifePlanner.Goal.REST,true,0);return true;
            }
            dryRestRoute.clear();dryStep=null;
        }
        if((returnRequired||here.getBlockY()<site.getBlockY()-1)&&here.distanceSquared(site)<=144
                &&(buildSupport(body,site,false)||beginTrail(body,site,false,true))){
            dryRecoveryState="opening material-backed dry access";decision=dryRecoveryState;
            homewardFailures=0;nextHomeward=0;planner.observe(LifePlanner.Goal.REST,true,0);return true;
        }
        dryRecoveryState="no verified dry escape or safe stair; bounded retry";
        if(returnRequired)nextHomeward=Math.max(nextHomeward,clock+60);
        return false;
    }
    String dryRestDescription(){return "Dry rest recovery attempts/steps: "+dryRestRecoveries+"/"+dryRestSteps
            +" | Emergency dry stairs: "+dryEmergencyBuilds+" | Blocked return recovery switches: "+nightRescueSwitches+" | Dry recovery: "+dryRecoveryState
            +" | Burial escape: "+burialState+" | Burial cuts/pillars/escapes: "+burialCuts+"/"+burialPillars+"/"+burialEscapes
             +" | Burial intermediate steps/yields/torch recoveries: "+burialIntermediateSteps+"/"+burialYielded+"/"+burialTorchRecoveries
             +" | Burial verified steps/stairs/hand cuts/descent blocks: "+burialVerifiedSteps+"/"+burialStairSteps+"/"+burialHandCuts+"/"+burialDescentBlocks
             +" | Burial pillar: "+burialPillarState+" | Burial visited: "+burialRecovery.visitedCount()+" | Pillar descent: "+pillarDescentState+" | Pillar recoveries/blocks/landings/prevented ascents: "+pillarRecoveries+"/"+pillarRecovered+"/"+pillarLandings+"/"+pillarAscentsPrevented+" | Known emergency pillar supports: "+emergencyPillarSupports.size()+" | Pillar landing corrections/restart recoveries: "+pillarLandingCorrections+"/"+pillarRestartLandings;}

    private long recycleShiftUntil,nextRecycleShift,nextTorchReserveProbe;
    private int focusTimeouts,unavailableGoals;
    private boolean nightFoodTrip;
    private static final long FOCUS_WINDOW=400;
    private static int carriedLogs(Backpack backpack){
        int count=0;
        for(var type:Woodwork.LOG_TYPES)count+=backpack.count(type);
        return count;
    }

    private int goalSwitches,newCells,routeFailures,exploreWaits;
    private String decision="starting";
    private double bestTargetDistance=Double.POSITIVE_INFINITY;
    private int stepsWithoutProgress;
    boolean targetDeferred(Location target,boolean wood){
        return terrain!=null&&terrain.deferred(target,wood);
    }
    String decisionDescription(){
        return "Decision: "+decision+" | Focus: "+(committedGoal==null?"none":committedGoal)
                +" | Goal switches: "+goalSwitches+" | New cells: "+newCells
                +" | Failed routes: "+routeFailures+" | Exploration waits: "+exploreWaits
                +" | Focus ticks left: "+Math.max(0,commitUntil-clock)+" | Focus timeouts: "+focusTimeouts
                +" | Low ground recovery: "+lowGroundState+" | Low ground recoveries/exits: "+lowGroundRecoveries+"/"+lowGroundExits+" | Unavailable probes: "+unavailableGoals+" | By goal: "+unavailableByGoal+" | Garden rest periods: "+gardenRestCount+" | Near-ripe pauses: "+cropWaits
                +" | Idle returns: "+idleReturns+" | Returning after idle: "+idleReturn
                +" | Day policy: "+daytimePolicy+" | Productive daytime probes: "+productiveDayActions+" | Failed goal streaks: "+failedGoalStreak+" | Expedition standby: retired | Standby work/inspections/pauses: 0/0/0 | Standby project result actions: 0 | Standby project stall deferrals: 0 | Housekeeping: "+housekeepingState+" | Completion actions/deferrals: 0/0"+projectDescription()+" | Optional grounds budget skips: "+groundBudgetSkips+" | Housekeeping actions: "+housekeepingActions+" | Topsoil placed: "+topsoilPlaced+" | Pasture work actions: "+pastureWorkActions+" | Foundation work actions: "+foundationWorkActions+" | Settlement stage: "+settlementStage+" | Settlement actions: "+settlementActions+" | Home access steps: "+homeStepsBuilt+" | Survival policy: "+survivalPolicy+" | Food survey pauses: "+foodSurveyPauses+" | Food home returns: "+foodHomeReturns+" | Rod probes: "+rodProbes;
    }
    private void dropFocus(){committedGoal=null;commitUntil=0;}
    private void rejectTarget(Location target,boolean wood){
        Cell key=Cell.of(target);
        if(blockedGoals.size()>=32)blockedGoals.remove(blockedGoals.keySet().iterator().next());
        blockedGoals.put(key,clock+600);
        if(terrain!=null)terrain.defer(target,wood);
        routeFailures++;clearRoute();routeHistory.clear();trackedGoal=null;
        decision="unreachable target deferred";
    }
    private boolean newLanding(Cell c,World w){
        if(unexplored(c,w))return true;
        for(Cell next:neighbors(w,c))if(canStand(next.at(w))&&unexplored(next,w))return true;
        return false;
    }
    private boolean unexplored(Cell c,World w){
        return visits.getOrDefault(c,0)==0&&(terrain==null||terrain.visits(c.at(w))==0);
    }
    // A real frontier search through loaded, legal land/climb cells. Unlike
    // random wandering, every returned path ends at an unvisited cell.
    private List<Cell> findNewGround(Location here){
        World w=here.getWorld();Cell start=Cell.of(here);
        ArrayDeque<Node> pending=new ArrayDeque<>();
        java.util.HashSet<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(start,null,0,0));seen.add(start);
        int scanned=0;
        while(!pending.isEmpty()&&scanned++<160){
            Node n=pending.removeFirst();
            if(n.cost()>0&&canStand(n.cell().at(w))&&unexplored(n.cell(),w))return unwind(n);
            if(n.cost()>=24)continue;
            for(Cell next:neighbors(w,n.cell())){
                if(!landOrClimb(next.at(w))||!progressEdge(w,n.cell(),next)||!seen.add(next))continue;
                pending.addLast(new Node(next,n,n.cost()+1,0));
            }
        }
        return List.of();
    }
    void attachTerrain(TerrainMemory memory){terrain=memory;}
    private EngineeringBrain engineering;
    void attachEngineering(EngineeringBrain brain){engineering=brain;}
    boolean engineeringAllowed(Location p){return gardenEditAllowed(p);}
    boolean upperBuildAllowed(Location p){
        return p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)&&p.getWorld().getWorldBorder().isInside(p)
                &&!scaffoldBlock(p)&&(mine==null||!mine.protectRoute(p))&&(pen==null||!pen.protects(p,shelterSite));
    }
    boolean gardenEditAllowed(Location p){return !protectedGround(p)&&(mine==null||!mine.protectRoute(p));}
    boolean orchardEditAllowed(Location p,Location site){return gardenEditAllowed(p)&&!farmArea(p,site)&&!estateReserved(p);}
    boolean pastureEditAllowed(Location p){return !protectedExceptPen(p)&&(mine==null||!mine.protectRoute(p));}
    boolean roofPlacementVisible(Location eye,Block block){return block.getType().isAir()&&torchVisible(eye,block); }
    void gardenEdited(Block b){if(repair!=null)repair.forget(b);}
    String engineeringDescription(){return engineering==null?"Engineering: unavailable":engineering.describe();}
    private RepairBrain repair;
    void attachRepair(RepairBrain brain){repair=brain;}
    // One bounded dry reachability survey per crop selection, not one
    // expensive route search for each possible work stand.
    java.util.Set<Location> gardenReachable(Location here){
        World w=here.getWorld();Cell start=Cell.of(here);
        java.util.Set<Location> result=new java.util.HashSet<>();
        if(!canStand(start.at(w)))return result;
        ArrayDeque<Cell> queue=new ArrayDeque<>();java.util.Set<Cell> seen=new java.util.HashSet<>();
        queue.add(start);seen.add(start);
        while(!queue.isEmpty()&&result.size()<640){
            Cell from=queue.removeFirst();result.add(from.at(w));
            for(Cell to:neighbors(w,from)){
                if(Math.abs(to.x()-start.x())>18||Math.abs(to.z()-start.z())>18||Math.abs(to.y()-start.y())>6
                        ||!canStand(to.at(w))||!legal(w,to,from)||!progressEdge(w,from,to)||!seen.add(to))continue;
                queue.addLast(to);
            }
        }
        return result;
    }
    boolean repairStandSafe(Location stand,Block target){
        if(!canStand(stand))return false;
        World w=stand.getWorld();Cell from=Cell.of(stand);
        // At least one independent dry exit, not the column about to be filled.
        for(Cell to:neighbors(w,from))if(canStand(to.at(w))&&(to.x()!=target.getX()||to.z()!=target.getZ()))return true;
        return false;
    }
    boolean queueSupplyWood(Location here,Woodwork woodwork){return resourceMemory!=null&&resourceMemory.queueWood(here,this,woodwork,true);}
    boolean queueRememberedWood(Location here,Woodwork woodwork){
        return resourceMemory!=null&&resourceMemory.queueWood(here,this,woodwork);
    }
    private boolean knownStep(Location a,Location b){
        World w=a.getWorld();
        return w.equals(b.getWorld())&&landOrClimb(a)&&landOrClimb(b)&&legal(w,Cell.of(a),Cell.of(b))&&progressEdge(w,Cell.of(a),Cell.of(b));
    }
    private int visitWeight(Cell cell,World w){
        return visits.getOrDefault(cell,0)+(terrain==null?0:Math.min(12,terrain.visits(cell.at(w))));
    }
    private List<Cell> rememberedRoute(Location here,Location target){
        if(terrain==null||clock<nextRememberedRoute)return List.of();
        nextRememberedRoute=clock+20;
        return dryEnded(here.getWorld(),terrain.route(here,target,this::knownStep,this::canStand).stream().map(Cell::of).toList());
    }
    private Backpack trailBag;
    private RenewalBrain activeRenewal;
    private Location shelterSite;
    private final HomeTravel<Cell> homeTravel=new HomeTravel<>();
    private boolean homeTravelArea(World world,Cell cell){
        return shelterSite!=null&&world.equals(shelterSite.getWorld())
                &&Math.abs(cell.y()-shelterSite.getBlockY())<=8
                &&Math.hypot(cell.x()-shelterSite.getBlockX(),cell.z()-shelterSite.getBlockZ())<=32
                &&(mine==null||!mine.inMine(shelterSite,cell.at(world)));
    }
    private void noteHomeReject(World world,Cell from,Cell to,String reason){
        if(!homeTravelArea(world,from)||!homeTravelArea(world,to))return;
        String detail=reason;
        if(world.isChunkLoaded(to.x()>>4,to.z()>>4)&&to.y()>world.getMinHeight()&&to.y()+1<world.getMaxHeight()){
            Block b=world.getBlockAt(to.x(),to.y(),to.z());
            detail+=" feet="+b.getType()+" head="+b.getRelative(0,1,0).getType()+" floor="+b.getRelative(0,-1,0).getType();
        }
        homeTravel.reject(from,to,detail);
    }
    String homeTravelDescription(){return homeTravel.describe(c->c.x()+","+c.y()+","+c.z());}
    void invalidateBlastRoutes(){
        clearRoute();homeward.clear();explorationRoute.clear();timberGraphUntil=0;timberPath.clear();
    }
    private IslandBuilder workshopIsland;
    private final FurnaceStation furnace=new FurnaceStation();
    private long nextOreProcessing,oreProcessingSince,oreProcessingRevision=-1;
    private int oreProcessingStalls;
    boolean processStoredOre(Mannequin body,Backpack bag){
        long now=System.currentTimeMillis();
        if(now<nextOreProcessing||!installedFurnace())return false;
        boolean hasOre=furnacePending();
        if(!hasOre)for(Material m:new Material[]{Material.RAW_IRON,Material.RAW_GOLD,Material.RAW_COPPER})if(bag.count(m)>0||storage.stock(shelterSite,m)>0){hasOre=true;break;}
        if(!hasOre){oreProcessingSince=0;nextOreProcessing=now+15000;return false;}
        if(!furnacePending()&&!optionalFuelWork(bag)){nextOreProcessing=now+15000;return false;}
        if(oreProcessingRevision!=bag.revision()){oreProcessingRevision=bag.revision();oreProcessingSince=now;}
        if(oreProcessingSince==0)oreProcessingSince=now;
        if(now-oreProcessingSince>25000){oreProcessingStalls++;nextOreProcessing=now+60000;oreProcessingSince=0;return false;}
        if(furnacePending()){
            if(collectFurnace(body,bag))return true;
            nextOreProcessing=now+2500;return false;
        }
        Material raw=null,output=null;
        Material[] inputs={Material.RAW_IRON,Material.RAW_GOLD,Material.RAW_COPPER};
        Material[] outputs={Material.IRON_INGOT,Material.GOLD_INGOT,Material.COPPER_INGOT};
        for(int i=0;i<inputs.length;i++)if(bag.count(inputs[i])>0||storage.stock(shelterSite,inputs[i])>0){raw=inputs[i];output=outputs[i];break;}
        if(raw==null){nextOreProcessing=now+15000;return false;}
        if(bag.count(raw)==0){if(fetchSupply(body,bag,raw,1))return true;nextOreProcessing=now+15000;return false;}
        Material fuel=null;
        for(Material m:Woodwork.BOARD_TYPES)if(bag.count(m)>0){fuel=m;break;}
        if(fuel==null){if(!SupplyPolicy.reserveLogsForFuel(timberCount(bag),bag.count(Material.TORCH),bag.count(Material.COAL)+bag.count(Material.CHARCOAL))&&fetchBoards(body,bag,2))return true;nextOreProcessing=now+15000;return false;}
        if(smelt(body,bag,raw,fuel,output))return true;
        nextOreProcessing=now+3000;return false;
    }
    private final StorageBrain storage=new StorageBrain();
    private MineBrain mine;
    private PenBrain pen;
    private HerdBrain herd;
    private Location heldPenGate;
    private long holdPenGateUntil;
    void attachHerd(HerdBrain brain){herd=brain;}
    Material herdFeed(){return herd==null?null:herd.heldFeed();}
    boolean protectedHerd(Location p){return pen!=null&&pen.insidePen(p,shelterSite);}
    boolean holdPenGate(Mannequin body,Location p){
        if(p==null||!body.getWorld().equals(p.getWorld())||body.getLocation().distanceSquared(p)>9||pen==null||!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)||!pen.managedGate(p.getBlock(),shelterSite))return false;
        if(!openGardenGate(p))return false;
        openedGardenGate=p.getBlock().getLocation();heldPenGate=openedGardenGate.clone();holdPenGateUntil=System.currentTimeMillis()+1500;return true;
    }
    void releasePenGate(){heldPenGate=null;holdPenGateUntil=0;}
    void attachMine(MineBrain brain){mine=brain;}
    void attachPen(PenBrain brain){pen=brain;}
    private EstateBrain estate;
    void attachEstate(EstateBrain brain){estate=brain;storage.attachEstate(brain);}
    boolean estateReserved(Location p){return estate!=null&&estate.reserved(p,shelterSite);}
    void penTerrainChanged(){clearRoute();explorationRoute.clear();timberGraphUntil=0;timberPath.clear();}
    int prepareAnnexTerrain(Mannequin body,Backpack bag,Location site){return pen==null?-1:pen.prepareAnnex(body,this,bag,site);}
    boolean entranceEditAllowed(Block b){return mineEditAllowed(b)&&!farmArea(b.getLocation(),shelterSite);}
    boolean privateEditAllowed(Block block){
        Location p=block.getLocation();
        return mineEditAllowed(block)&&!linkProtected(block)&&!farmArea(p,shelterSite)&&!estateReserved(p)
                &&block.getWorld().getWorldBorder().isInside(p.clone().add(.5,.5,.5));
    }
    boolean mineEditAllowed(Block block){return !protectedGround(block.getLocation())&&!hazardous(block)&&block.getWorld().isChunkLoaded(block.getX()>>4,block.getZ()>>4);}
    // Narrow exception: displace ordinary water only, not lava, waterlogged
    // structures, or protected settlement blocks. MineBrain checks reach and routes.
    boolean mineWaterPlugAllowed(Block b){return b.getType()==Material.WATER&&!protectedGround(b.getLocation())&&b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4);}
    boolean mineBudgetAvailable(){return mineBudgetAvailable(1);}
    boolean mineBudgetAvailable(int edits){if(clock-trailWindow>=600){trailWindow=clock;trailBudget=0;}return edits>0&&trailBudget+edits<=6;}
    void countMineEdit(){trailBudget++;clearRoute();explorationRoute.clear();}
    String storageDescription(){return storage.describe(shelterSite)+" | Morning farm actions: "+morningFarmActions+" | Harvest returns: "+harvestReturns+" | Morning: "+morningState+" | Torch reserve target: "+SupplyPolicy.HOME_TORCH_RESERVE+" | Renewable economy: "+orchardEconomy+" | Surface fuel: "+surfaceFuelState+" | Surface coal collected: "+surfaceCoalCollected+" | Night stack merges/furnace collections: "+nightStackMerges+"/"+nightFurnaceActions+(activeRenewal==null?"":" | "+activeRenewal.describe());}
    boolean packMineStorage(Mannequin body,Backpack bag,Location home,int food,int torches,int free,int durability,boolean indoorOnly){return storage.packMine(body,this,bag,home,food,torches,free,durability,indoorOnly);}
    boolean installedFurnace(){return FurnaceStation.installed(shelterSite);}
    boolean furnaceAvailable(Backpack bag){return installedFurnace()||bag.has(Material.FURNACE);}
    boolean furnacePending(){return furnace.pending(shelterSite);}
    int furnaceAccess(Mannequin body,Backpack bag){return furnace.access(body,this,bag,shelterSite);}
    boolean collectFurnace(Mannequin body,Backpack bag){return furnace.collect(body,this,bag,shelterSite);}
    boolean smelt(Mannequin body,Backpack bag,Material raw,Material fuel,Material output){return furnace.submit(body,this,bag,shelterSite,raw,fuel,output);}
    String furnaceDescription(){return furnace.describe(shelterSite)+" | Ore processing stalls: "+oreProcessingStalls;}
    private String workshopState="waiting for shelter";
    boolean installedWorkbench(){return workshopIsland!=null&&workshopIsland.installedWorkbench();}
    String workshopDescription(){return "Workshop: "+workshopState+" | Table installed: "+installedWorkbench();}
    // 0 unavailable, 1 useful preparation/travel action, 2 ready to craft.
    // Read-only shadow probe: never travel, craft, place blocks or load chunks.
    private com.holovin.vitia.runtime.WorldModel.Truth shadowWorkbench(Mannequin body){
        var unknown=com.holovin.vitia.runtime.WorldModel.Truth.UNKNOWN;
        var absent=com.holovin.vitia.runtime.WorldModel.Truth.ABSENT;
        if(body==null||!body.isValid()||body.isDead()||workshopIsland==null||shelterSite==null||!workshopIsland.complete())return unknown;
        if(!body.getWorld().equals(shelterSite.getWorld()))return absent;
        var w=shelterSite.getWorld();
        int x=shelterSite.getBlockX()+1,z=shelterSite.getBlockZ();
        if(!w.isChunkLoaded(x>>4,z>>4))return unknown;
        if(!installedWorkbench()||body.getLocation().distanceSquared(shelterSite)>.12)return absent;
        return canStand(shelterSite)?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:absent;
    }
    int workshopAccess(Mannequin body,Backpack bag){
        if(workshopIsland==null||!workshopIsland.complete()||shelterSite==null){
            // Preserve bootstrap recipes before a home exists.
            workshopState="portable bootstrap";return 2;
        }
        if(!body.getWorld().equals(shelterSite.getWorld()))return 0;
        World world=shelterSite.getWorld();int x=shelterSite.getBlockX()+1,z=shelterSite.getBlockZ();
        if(!world.isChunkLoaded(x>>4,z>>4)){
            workshopState="returning to unloaded workshop";
            return approach(body,shelterSite)?1:0;
        }
        if(!installedWorkbench()){
            if(!bag.has(Material.CRAFTING_TABLE)){
                workshopState="preparing workbench materials";
                return CraftingBrain.prepareTable(bag)?1:0;
            }
            workshopState="installing workbench";
            return workshopIsland.installWorkbench(body,this,bag)?1:0;
        }
        if(!canStand(shelterSite)){workshopState="work position obstructed";return 0;}
        if(body.getLocation().distanceSquared(shelterSite)>.12){
            workshopState="returning to workbench";
            if(approach(body,shelterSite)){setWorkState(workshopState);return 1;}
            return 0;
        }
        workshopState="working at placed table";return 2;
    }
    private Cell trailOrigin,trailDestination;
    private Location trailBlock,trailExcluded;
    private Material trailKind,trailTool;
    private int trailProgress,clearedBlocks,trailPassages,trailBudget;
    private long trailWindow,trailRetry;
    private record LandscapeJob(Location block,Location stand,Material expected,Material fill,double score){}
    private LandscapeJob landscapeJob;
    private long nextLandscape;
    private int landscapeWork,landCuts,landFills,landPlants,shovelCuts,toolPathCuts;
    static final int GROUNDS_RADIUS=48;
    private static final int INNER_GROUNDS=24;
    private Location groundsSurvey;
    private long groundsSurveyUntil,nextGroundsSurvey,nextShoreProbe;
    private int groundsSurveys,shoreFills;
    private boolean groundsExcursion;
    private int currentGroundsRadius=24;
    private long nextHousekeeping,housekeepingUntil,nextTopsoil,nextGroundsShift,groundsShiftUntil;
    private long nextPressureHousekeeping,nextCleanupSurvey,cleanupDeadline,nextPillarSurvey;
    private int cleanupCuts,cleanupDeferrals,cleanupWork,pillarSurveyCursor;
    private Location cleanupTarget,cleanupStand;
    private Material cleanupExpected;
    private boolean legacyCleanupRecognized;
    private final java.util.LinkedHashMap<Cell,Integer> suspectedPillars=new java.util.LinkedHashMap<>();
    private String cleanupState="waiting for safe owned temporary supports";
    // The historical runaway pillar was observed in this settlement's reports
    // before ownership tracking existed. This migration is deliberately scoped
    // to the exact world, house and recorded column, never arbitrary pillars.
    private boolean historicalPillar(Location site,Block b){
        return site.getWorld().getUID().toString().equals("aa3934ed-d433-41d6-a28f-be413e752a10")
                &&site.getBlockX()==-959&&site.getBlockY()==64&&site.getBlockZ()==-215
                &&b.getX()==-954&&b.getZ()==-225;
    }
    private boolean cleanupTopSafe(Block b,Location site){
        if(!pillarMaterial(b)||!isolatedPillarBlock(b)||protectedGround(b.getLocation())
                ||burialStructureProtected(b)||farmArea(b.getLocation(),site)
                ||b.getY()<=site.getBlockY()||!b.getWorld().getWorldBorder().isInside(b.getLocation().add(.5,.5,.5))
                ||b.getY()+2>=b.getWorld().getMaxHeight())return false;
        return b.getRelative(0,1,0).getType().isAir()&&b.getRelative(0,2,0).getType().isAir()
                &&burialDry(b.getRelative(0,-1,0));
    }
    private boolean cleanupOwned(Block b,Location site){
        if(emergencyPillarSupports.get(Cell.of(b.getLocation()))==b.getType())return true;
        if(!historicalPillar(site,b))return false;
        if(legacyCleanupRecognized)return true;
        if(b.getY()>=site.getBlockY()+3&&b.getRelative(0,-1,0).getType()==b.getType()
                &&b.getRelative(0,-2,0).getType()==b.getType()
                &&isolatedPillarBlock(b.getRelative(0,-1,0))&&isolatedPillarBlock(b.getRelative(0,-2,0))){
            legacyCleanupRecognized=true;return true;
        }
        return false;
    }
    // A small rolling height-map survey, loaded chunks only. Other tall
    // columns are diagnostics, not permission to demolish player structures.
    private void surveyCleanupPillars(Location site,long now){
        if(now<nextPillarSurvey)return;
        nextPillarSurvey=now+4000;World w=site.getWorld();
        for(int i=0;i<64;i++){
            int cursor=pillarSurveyCursor++%(49*49);
            if(pillarSurveyCursor>=49*49)pillarSurveyCursor=0;
            int x=site.getBlockX()+cursor/49-24,z=site.getBlockZ()+cursor%49-24;
            if(!w.isChunkLoaded(x>>4,z>>4))continue;
            Block top=w.getHighestBlockAt(x,z);
            suspectedPillars.keySet().removeIf(c->c.x()==x&&c.z()==z);
            if(top.getY()<site.getBlockY()+4||!cleanupTopSafe(top,site))continue;
            int count=1;
            for(int j=1;j<48&&top.getY()-j>site.getBlockY();j++){
                Block b=top.getRelative(0,-j,0);
                if(b.getType()!=top.getType()||!isolatedPillarBlock(b)||burialStructureProtected(b))break;
                count++;
            }
            if(count>=4&&suspectedPillars.size()<32)suspectedPillars.put(Cell.of(top.getLocation()),count);
        }
    }
    boolean canReclaimPillar(Block b){
        return shelterSite!=null&&b.getWorld().equals(shelterSite.getWorld())&&cleanupTopSafe(b,shelterSite)&&cleanupOwned(b,shelterSite);
    }
    boolean reclaimPillarFromStair(Mannequin body,Backpack bag,Block b){
        Location here=body.getLocation();
        if(!canReclaimPillar(b)||!repairStandSafe(here,b)||!landscapeVisible(body.getEyeLocation(),b,false)
                ||here.getBlockX()==b.getX()&&here.getBlockZ()==b.getZ()
                ||burialOccupied(body,b)||burialOccupied(body,b.getRelative(0,1,0))||burialOccupied(body,b.getRelative(0,2,0))
                ||body.getBoundingBox().overlaps(new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+3,b.getZ()+1)))return false;
        Material tool=CraftingBrain.bestTool(bag,"PICKAXE");
        if(tool==null||MineBrain.pickLife(bag)<64||!bag.useToolAll(tool,new ArrayList<ItemStack>(b.getDrops(bag.tool(tool)))))return false;
        emergencyPillarSupports.remove(Cell.of(b.getLocation()));b.setType(Material.AIR,true);groundsEdited(b);body.swingMainHand();
        cleanupCuts++;cleanupState="recovered owned pillar top from verified stairs";return true;
    }
    private void clearCleanup(){cleanupTarget=null;cleanupStand=null;cleanupExpected=null;cleanupWork=0;cleanupDeadline=0;}
    private boolean cleanupSettlement(Mannequin body,Backpack bag,Location site){
        long now=System.currentTimeMillis();World w=body.getWorld();Location here=body.getLocation();
        if(site==null||!w.equals(site.getWorld())||here.distanceSquared(site)>24*24)return false;
        surveyCleanupPillars(site,now);
        if(bag.usedSlots()>=23||MineBrain.pickLife(bag)<64){cleanupState="need inventory room or a durable pick";clearCleanup();return false;}
        if(cleanupTarget==null){
            if(now<nextCleanupSurvey)return false;
            nextCleanupSurvey=now+8000;
            var candidates=new ArrayList<Block>();
            for(Cell c:emergencyPillarSupports.keySet())if(w.isChunkLoaded(c.x()>>4,c.z()>>4)
                    &&Math.abs(c.x()-site.getBlockX())<=24&&Math.abs(c.z()-site.getBlockZ())<=24){
                Block b=w.getBlockAt(c.x(),c.y(),c.z());
                if(cleanupTopSafe(b,site)&&cleanupOwned(b,site))candidates.add(b);
            }
            if(site.getBlockX()==-959&&site.getBlockY()==64&&site.getBlockZ()==-215&&w.isChunkLoaded(-954>>4,-225>>4)){
                Block b=w.getHighestBlockAt(-954,-225);
                if(cleanupTopSafe(b,site)&&cleanupOwned(b,site)&&!candidates.contains(b))candidates.add(b);
            }
            if(candidates.isEmpty()){cleanupState=suspectedPillars.isEmpty()?"no verified abandoned support":"unverified tall columns; leaving protected";return false;}
            var stands=gardenReachable(here);double best=Double.POSITIVE_INFINITY;
            for(Block b:candidates)for(Location stand:stands){
                if(stand.getBlockX()==b.getX()&&stand.getBlockZ()==b.getZ()||!repairStandSafe(stand,b)
                        ||!landscapeVisible(stand.clone().add(0,1.62,0),b,false))continue;
                double score=here.distanceSquared(stand);
                if(score<best){best=score;cleanupTarget=b.getLocation();cleanupStand=stand;cleanupExpected=b.getType();}
            }
            if(cleanupTarget==null){
                if(activeWoodwork!=null){
                    for(Block target:candidates)if(activeWoodwork.requestReclaim(body,this,bag,target)){
                        cleanupState="planned journaled stairs for owned pillar recovery";nextCleanupSurvey=now+30000;return true;
                    }
                    cleanupState="owned pillar top unreachable: "+activeWoodwork.reclaimBlocker();
                }else cleanupState="owned pillar top unreachable; no verified stair project";
                cleanupDeferrals++;nextCleanupSurvey=now+60000;return false;
            }
            cleanupDeadline=now+25000;
        }
        if(!w.equals(cleanupTarget.getWorld())||!w.isChunkLoaded(cleanupTarget.getBlockX()>>4,cleanupTarget.getBlockZ()>>4)){
            clearCleanup();nextCleanupSurvey=now+15000;return false;
        }
        Block b=cleanupTarget.getBlock();
        if(now>=cleanupDeadline||!cleanupTopSafe(b,site)||!cleanupOwned(b,site)||b.getType()!=cleanupExpected
                ||!repairStandSafe(cleanupStand,b)){
            cleanupDeferrals++;clearCleanup();nextCleanupSurvey=now+15000;return false;
        }
        if(here.distanceSquared(cleanupStand)>.12){
            cleanupState="walking to abandoned support";
            if(approachSupply(body,cleanupStand)){setWorkState(cleanupState);return true;}
            cleanupDeferrals++;clearCleanup();nextCleanupSurvey=now+15000;return false;
        }
        if(!landscapeVisible(body.getEyeLocation(),b,false)||burialOccupied(body,b)||burialOccupied(body,b.getRelative(0,1,0))
                ||burialOccupied(body,b.getRelative(0,2,0))||body.getBoundingBox().overlaps(new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+3,b.getZ()+1))){
            cleanupDeferrals++;clearCleanup();nextCleanupSurvey=now+15000;return false;
        }
        Material tool=CraftingBrain.bestTool(bag,"PICKAXE");if(tool==null){clearCleanup();return false;}
        cleanupState="recovering abandoned emergency support";setWorkState(cleanupState);trailTool=tool;
        if(++cleanupWork<workDuration(tool,24,16,12,8)){if(cleanupWork%4==0)body.swingMainHand();return true;}
        if(!bag.useToolAll(tool,new ArrayList<ItemStack>(b.getDrops(bag.tool(tool))))){clearCleanup();nextCleanupSurvey=now+15000;return false;}
        emergencyPillarSupports.remove(Cell.of(b.getLocation()));b.setType(Material.AIR,true);groundsEdited(b);body.swingMainHand();
        cleanupCuts++;clearCleanup();nextCleanupSurvey=now+1500;return true;
    }
    private String cleanupDescription(){
        return " | Settlement cleanup: "+cleanupState+" | Recovered supports/deferrals: "+cleanupCuts+"/"+cleanupDeferrals
                +" | Suspected tall columns (top/count, not ownership): "+suspectedPillars.entrySet().stream()
                .map(e->e.getKey().x()+","+e.getKey().y()+","+e.getKey().z()+"/"+e.getValue()).toList();
    }
    private int groundsShifts,groundsEdits;
    private boolean groundsCell(Location p,Location site){
        if(site==null||!site.getWorld().equals(p.getWorld()))return false;
        int dx=p.getBlockX()-site.getBlockX(),dz=p.getBlockZ()-site.getBlockZ();
        return Math.max(Math.abs(dx),Math.abs(dz))>=5&&dx*dx+dz*dz<=currentGroundsRadius*currentGroundsRadius;
    }
    void groundsEdited(Block block){stockGraphUntil=0;groundsEdits++;gardenEdited(block);penTerrainChanged();clearRoute();explorationRoute.clear();timberGraphUntil=0;timberPath.clear();}
    boolean entranceCapVisible(Location eye,Block block){return landscapeVisible(eye,block,block.getType().isAir());}
    int visibleStoredSupply(Material m){return storage.stock(shelterSite,m);}
    int storedSupply(Material m){return visibleStoredSupply(m)+(pirateLedger==null?0:pirateLedger.secrets.homeStock(m,shelterSite));}
    boolean fetchSupply(Mannequin body,Backpack bag,Material m,int target){return storage.takeSupply(body,this,bag,shelterSite,m,target)||!marine.active()&&pirateLedger!=null&&pirateLedger.secrets.requestHomeSupply(body,this,bag,shelterSite,m,target);}
    int restoreStoredTool(Mannequin body,Backpack bag,Material desired,boolean indoorOnly){return storage.restoreTool(body,this,bag,shelterSite,desired,indoorOnly);}
    boolean smeltRecycled(Mannequin body,Backpack bag,Material raw,ItemStack fuel,Material output){return furnace.submitRecycled(body,this,bag,shelterSite,raw,fuel,output);}
    boolean fetchBoards(Mannequin body,Backpack bag,int target){return storage.takeBoards(body,this,bag,shelterSite,target);}
    boolean fetchExpeditionStone(Mannequin body,Backpack bag,Location home,int target,int free){return storage.packSupport(body,this,bag,home,target,free);}
    boolean fetchBuildingStone(Mannequin body,Backpack bag,int target){return storage.takeBuildingStone(body,this,bag,shelterSite,target);}
    int storedBuildingStone(){return storage.buildingStoneStock(shelterSite);}
    String storageInventoryDescription(Backpack bag){return "Stock access engineering: "+stockAccessDescription()+"\n"+storage.inventoryReport(shelterSite,bag)+"\nRECENT STOCK ROUTES (max 32; session only)\n"+String.join("\n",stockRouteTrace);}
    boolean fetchGroundDirt(Mannequin body,Backpack bag,Location site){return storage.takeGroundDirt(body,this,bag,site);}
    private int housekeepingActions,topsoilPlaced;
    private long optionalGroundWindow,optionalGroundStarted;
    private int optionalGroundBaseline,groundBudgetSkips;
    private String projectDescription(){
        // Compatibility fields for existing report readers; Paper no longer schedules projects.
        return " | Active project: none | Project phase: retired | Verified project results: 0 | Project rotations: 0 | Deferred projects: []";
    }
    private boolean groundBudgetAvailable(){
        long now=System.currentTimeMillis();
        return optionalGroundWindow==0||now-optionalGroundWindow>=120000
                ||groundsEdits-optionalGroundBaseline<8&&(optionalGroundStarted==0||now-optionalGroundStarted<20000);
    }
    private boolean optionalGroundAllowed(){
        long now=System.currentTimeMillis();
        if(optionalGroundWindow==0||now-optionalGroundWindow>=120000){
            optionalGroundWindow=now;optionalGroundStarted=0;optionalGroundBaseline=groundsEdits;
        }
        // Necessary food-access, repair and escape operations do not use
        // this quota. Only optional broad landscaping and shoreline work.
        if(trailBag==null||trailBag.foodReserve()<65||groundsEdits-optionalGroundBaseline>=8
                ||optionalGroundStarted!=0&&now-optionalGroundStarted>=20000){groundBudgetSkips++;return false;}
        if(optionalGroundStarted==0)optionalGroundStarted=now;
        return true;
    }
    private boolean pastureShift;
    private int pastureWorkActions;
    private Location topsoilTarget;
    private String housekeepingState="idle";
    private Material landscapeTool;
    Material landscapeTool(){return landscapeTool;}
    private String landscapeState="idle";
    String landscapeDescription(){return "Landscape: "+landscapeState+" | Grounds radius: "+GROUNDS_RADIUS+" | Grounds target feet Y: "+(shelterSite==null?"unknown":shelterSite.getBlockY())+" | Grounds shifts/edits: "+groundsShifts+"/"+groundsEdits+" | Local project actions: 0 | Local project result actions: 0 | Local project stall deferrals: 0 | Outer surveys: "+groundsSurveys+" | Shore fill blocks: "+shoreFills+" | Cuts: "+landCuts+" | Filled: "+landFills+" | Vegetation cleared: "+landPlants+" | Shovel cuts: "+shovelCuts+" | Tool-assisted path cuts: "+toolPathCuts+" | Homestead: "+yardState+" | Yard fills/cuts/topsoil: "+yardFills+"/"+yardCuts+"/"+yardTopsoil+cleanupDescription()+(landscapeJob==null?"":" | Target: "+landscapeJob.block().getBlockX()+","+landscapeJob.block().getBlockY()+","+landscapeJob.block().getBlockZ());}
    private void interruptLandscape(){landscapeJob=null;landscapeWork=0;landscapeTool=null;}
    private long nextSupport;
    private int stepsBuilt,gapsBridged;
    private long nextPaving;
    private int pavedCells;
    private long nextLighting,nextMorningFarm,nextLocalBridge,nextHarvestReturn;
    private int harvestReturns;
    private int morningFarmActions,localBridges;
    private String morningState="idle",localBridgeState="idle";
    private int placedLights;
    private long nextFence;
    private int fencesPlaced,gatesPlaced,gateUses;
    private Location openedGardenGate;
    private String fenceState="idle";
    private String lightingState="idle";
    private String pavingState="idle";
    private String supportState="idle";
    Material pathTool(){return trailTool;}
    private String trailState="idle";
    private long nextTrapProbe,nextPocketProbe;
    private final java.util.Set<Cell> escapingPocket=new java.util.HashSet<>();
    private final java.util.LinkedHashMap<Cell,Long> avoidedPockets=new java.util.LinkedHashMap<>();
    private int pocketAttempts,pocketExits,pocketReturnsPrevented;
    private String pocketState="idle";
    private boolean pocketEntryBlocked(Cell from,Cell to){
        return (avoidedPockets.getOrDefault(to,0L)>clock
                &&avoidedPockets.getOrDefault(from,0L)<=clock)
                ||terrain!=null&&terrain.dryTrap(to.at(home.getWorld()))&&!terrain.dryTrap(from.at(home.getWorld()));
    }
    private void rememberPocket(){
        avoidedPockets.entrySet().removeIf(e->e.getValue()<=clock);
        for(Cell cell:escapingPocket){
            if(avoidedPockets.size()>=128&&!avoidedPockets.containsKey(cell))
                avoidedPockets.remove(avoidedPockets.keySet().iterator().next());
            avoidedPockets.put(cell,clock+1200);
        }
        escapingPocket.clear();
    }
    String pocketDescription(){
        avoidedPockets.entrySet().removeIf(e->e.getValue()<=clock);
        return "Pocket: "+pocketState+" | Attempts/exits: "+pocketAttempts+"/"+pocketExits
                +" | Avoided cells: "+avoidedPockets.size()+" | Prevented returns: "+pocketReturnsPrevented;
    }
    private boolean trapTrail;
    private int trapAttempts,trapEscapes,avoidedDeadEnds;
    private String trapState="not needed";
    private final java.util.LinkedHashMap<Cell,Long> failedCuts=new java.util.LinkedHashMap<>();
    private final ArrayDeque<Cell> crossing=new ArrayDeque<>();
    private final ArrayDeque<Cell> recentLandings=new ArrayDeque<>();
    private long nextCrossing;
    private int waterSteps, crossings;
    private boolean swimming;
    private int escapeSteps;
    private long blockedEscapeUntil;
    private final ArrayDeque<Cell> climbRoute=new ArrayDeque<>();
    private long nextClimb;
    private int climbSteps,climbExits;
    private boolean climbing;
    private int waterRecoveries,shoreExits;
    private String waterState="dry";
    private final ArrayDeque<Cell> rescueRoute=new ArrayDeque<>();
    private long nextRescue;
    private record Entry(Cell land,Cell suspended){}
    private final java.util.LinkedHashMap<Entry,Long> blockedEntries=new java.util.LinkedHashMap<>();
    private Entry currentEntry;
    private int transitSteps,rescueLoopPreventions;
    // Only ordinary planning excludes failed entries; rescue and evasion
    // retain access to every physically legal exit.
    private boolean progressEdge(World w,Cell from,Cell to){
        if(burialOrigin!=null&&!BurialRecovery.allowsStep(from.y(),to.y(),false,false))return false;
        if(terrain!=null&&canStand(from.at(w))&&canSwim(to.at(w))&&terrain.waterTrap(to.at(w)))return false;
        Long until=blockedEntries.get(new Entry(from,to));
        return (until==null||until<=clock)&&!deadEndDrop(w,from,to)&&!pocketEntryBlocked(from,to);
    }
    private void deferFailedEntry(){
        if(currentEntry==null)return;
        blockedEntries.entrySet().removeIf(e->e.getValue()<=clock);
        if(blockedEntries.size()>=64)blockedEntries.remove(blockedEntries.keySet().iterator().next());
        blockedEntries.put(currentEntry,clock+1200);
        currentEntry=null;rescueLoopPreventions++;
    }
    private int blockedEntryCount(){
        blockedEntries.entrySet().removeIf(e->e.getValue()<=clock);
        return blockedEntries.size();
    }
    private List<Cell> dryEnded(World w,List<Cell> path){
        int n=path.size();
        while(n>0&&!canStand(path.get(n-1).at(w)))n--;
        return new ArrayList<>(path.subList(0,n));
    }
    private int rescueAttempts,rescueSuccesses,rescueFailures,mixedTransitions,safeDrops;
    private final java.util.LinkedHashMap<Cell,Integer> waterGuideVisits=new java.util.LinkedHashMap<>();
    private long nextWaterGuide;
    private int waterGuidePlans,waterGuideSegments,waterGuideScanned;
    private String waterGuideState="idle";
    private Cell waterGuideTarget;
    private Cell lastWetCell;
    private long wetCellSince,nextWaterEscapeProbe;
    private int waterStalls,waterEscapeSteps,waterEscapeBuilds;
    private final ArrayDeque<Cell> waterEscapeRoute=new ArrayDeque<>();
    private boolean wetStallMarked;
    String waterEscapeDescription(){return "Water watchdog stalls/steps/builds: "+waterStalls+"/"+waterEscapeSteps+"/"+waterEscapeBuilds
            +" | Shore return watchdog: "+shoreReturnState+" | Shore loop breaks/plans/steps/builds/exits: "+shoreLoopBreaks+"/"+shoreReturnPlans+"/"+shoreReturnSteps+"/"+shoreReturnBuilds+"/"+shoreReturnExits+" | Surface shore loops: "+surfaceShoreLoops;}
    // Observe the whole return episode, including brief dry landings. The
    // ordinary water watchdog intentionally resets when the feet leave water.
    private long shoreWatchSince,nextShoreReturnProbe,shoreLastWet;
    private Cell shoreWatchOrigin;
    private boolean shoreWatchingReturn;
    private int surfaceShoreLoops;
    private double shoreWatchBest;
    private int shoreWatchExits,shoreLoopBreaks,shoreReturnPlans,shoreReturnSteps,shoreReturnBuilds,shoreReturnExits;
    private Cell shoreLoopOrigin;
    private String shoreReturnState="idle";
    private final ArrayDeque<Cell> shoreReturnRoute=new ArrayDeque<>();
    private final java.util.LinkedHashMap<Cell,Integer> shoreReturnVisits=new java.util.LinkedHashMap<>();
    private void resetShoreReturn(){shoreWatchSince=0;shoreWatchOrigin=null;shoreLastWet=0;shoreLoopOrigin=null;shoreReturnRoute.clear();shoreReturnVisits.clear();nextShoreReturnProbe=0;}
    private int shoreSeparation(Cell a,Cell b){return Math.abs(a.x()-b.x())+Math.abs(a.z()-b.z());}
    private void rememberShoreReturn(Cell c){
        shoreReturnVisits.merge(c,1,(a,b)->Math.min(10,a+b));
        while(shoreReturnVisits.size()>256)shoreReturnVisits.remove(shoreReturnVisits.keySet().iterator().next());
    }
    private void clearShoreConflicts(){
        homeward.clear();rescueRoute.clear();crossing.clear();climbRoute.clear();waterEscapeRoute.clear();
        clearRoute();explorationRoute.clear();cancelTrail();cancelTerrainLink();dropFocus();nextHomeward=0;
    }
    // Search a connected route, not merely the next shore cell. Prefer dry
    // ground and require four consecutive dry steps at the selected endpoint.
    private boolean planShoreReturn(World w,Cell from){
        PriorityQueue<Node> pending=new PriorityQueue<>(Comparator.comparingInt(Node::cost));
        Map<Cell,Integer> cost=new HashMap<>();
        pending.add(new Node(from,null,0,0));cost.put(from,0);
        Node best=null;double score=Double.NEGATIVE_INFINITY;int scanned=0;
        while(!pending.isEmpty()&&scanned++<1100){
            Node n=pending.poll();Cell p=n.cell();if(n.cost()!=cost.getOrDefault(p,Integer.MAX_VALUE))continue;
            if(n.parent()!=null&&canStand(p.at(w))){
                int tail=0;for(Node a=n;a.parent()!=null&&tail<4&&canStand(a.cell().at(w));a=a.parent())tail++;
                int separation=shoreSeparation(p,shoreLoopOrigin);
                int visits=shoreReturnVisits.getOrDefault(p,0);
                if(SupplyPolicy.shoreEscapeDestination(tail,separation,visits)){
                    double value=(homeMetric(from)-homeMetric(p))*2+Math.min(20,separation)*1.5-n.cost()*.35-visits*10;
                    if(value>score){best=n;score=value;}
                }
            }
            if(n.cost()>=100)continue;
            for(Cell q:neighbors(w,p)){
                if(Math.abs(q.x()-from.x())>18||Math.abs(q.z()-from.z())>18||Math.abs(q.y()-from.y())>16)continue;
                boolean dry=canStand(q.at(w)),wet=canSwim(q.at(w));
                // Avoid irreversible drops: the return planner must not create another pocket.
                if(!legal(w,q,p))continue;
                int c=n.cost()+SupplyPolicy.shoreEscapeCost(dry,wet,shoreReturnVisits.getOrDefault(q,0));
                if(c>=cost.getOrDefault(q,Integer.MAX_VALUE))continue;
                cost.put(q,c);pending.add(new Node(q,n,c,0));
            }
        }
        if(best==null)return false;
        shoreReturnRoute.addAll(unwind(best));return !shoreReturnRoute.isEmpty();
    }
    private boolean recoverShoreReturn(Mannequin body,Backpack bag,LifePlanner planner){
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here);
        if(shelterSite==null||!here.getWorld().equals(shelterSite.getWorld())||mine!=null&&mine.inMine(shelterSite,here)){
            resetShoreReturn();return false;
        }
        boolean returning=rescueOwnsReturn(here,shelterSite);
        boolean wet=swimming||canClimb(from.at(w))&&!canStand(from.at(w));
        long now=System.currentTimeMillis();double distance=homeMetric(from);int exits=shoreExits+climbExits;
        if(wet)shoreLastWet=now;
        if(shoreLoopOrigin==null&&SupplyPolicy.shoreWatchExpired(wet,now-shoreLastWet)){
            resetShoreReturn();return false;
        }
        if(shoreLoopOrigin==null&&(shoreWatchSince==0||shoreWatchOrigin==null||shoreWatchingReturn!=returning
                ||(returning?shoreWatchBest-distance:shoreSeparation(from,shoreWatchOrigin))>=8)){
            shoreWatchSince=now;shoreWatchBest=distance;shoreWatchExits=exits;shoreWatchOrigin=from;
            shoreWatchingReturn=returning;
        }
        if(shoreLoopOrigin==null){
            double progress=returning?shoreWatchBest-distance:shoreSeparation(from,shoreWatchOrigin);
            if(!SupplyPolicy.shoreReturnStalled(now-shoreWatchSince,exits-shoreWatchExits,progress))return false;
            shoreLoopOrigin=from;shoreLoopBreaks++;if(!returning)surfaceShoreLoops++;
            shoreReturnState=returning?"mixed shore return loop detected":"surface work shore loop detected";
            clearShoreConflicts();rememberShoreReturn(from);
        }
        if(shoreReturnRoute.isEmpty()&&canStand(here)&&shoreSeparation(from,shoreLoopOrigin)>=14){
            shoreReturnExits++;shoreReturnState="reached connected alternate land";resetShoreReturn();
            if(returning){homewardFailures=0;forestReturnFailures=0;}return false;
        }
        if(moveCooldown>0)return true;
        if(!centered(here,from)){if(canTravel(from.at(w))&&center(body,from))return true;return false;}
        if(!shoreReturnRoute.isEmpty()){
            Cell q=shoreReturnRoute.peekFirst();
            if(legal(w,from,q)&&move(body,from,q,"escaping water or cliff")){
                shoreReturnRoute.removeFirst();rememberShoreReturn(q);shoreReturnSteps++;
                shoreReturnState="following committed alternate shore route";return true;
            }
            shoreReturnRoute.clear();nextShoreReturnProbe=0;
        }
        if(now<nextShoreReturnProbe)return false;
        nextShoreReturnProbe=now+3000;shoreReturnPlans++;
        if(planShoreReturn(w,from)){
            clearShoreConflicts();Cell q=shoreReturnRoute.peekFirst();
            if(legal(w,from,q)&&move(body,from,q,"escaping water or cliff")){
                shoreReturnRoute.removeFirst();rememberShoreReturn(q);shoreReturnSteps++;
                shoreReturnState="taking alternate shore route";return true;
            }
            shoreReturnRoute.clear();
        }
        if(canSwim(here)&&mineBudgetAvailable()&&buildWaterEscape(body,bag,from)){
            countMineEdit();shoreReturnBuilds++;shoreReturnState="built grounded alternate shore step";return true;
        }
        if(returning&&canStand(here)){
            homewardFailures=Math.max(homewardFailures,3);forestReturnFailures=Math.max(forestReturnFailures,3);
            if(returnRescue(body,bag,shelterSite,planner)){shoreReturnState="engineering dry escape passage";return true;}
        }
        shoreReturnState="alternate route unavailable; retrying safely";return false;
    }
    private void resetWaterWatch(){lastWetCell=null;wetCellSince=0;wetStallMarked=false;waterEscapeRoute.clear();nextWaterEscapeProbe=0;}
    private boolean waterEmergency(Mannequin body,Backpack bag){
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here);Location grid=from.at(w);
        long now=System.currentTimeMillis();
        if(!canSwim(grid))return false;
        if(!from.equals(lastWetCell)){lastWetCell=from;wetCellSince=now;wetStallMarked=false;}
        boolean stalled=now-wetCellSince>=10000;
        if(!stalled&&waterEscapeRoute.isEmpty()&&canSwim(here)&&centered(here,from))return false;
        if(stalled&&!wetStallMarked){
            wetStallMarked=true;waterStalls++;if(terrain!=null){terrain.markWaterTrap(grid);terrain.save();}
            waterEscapeRoute.clear();rescueRoute.clear();crossing.clear();clearRoute();explorationRoute.clear();homeward.clear();
            nextWaterEscapeProbe=0;
        }
        // A current can displace the body between every AI tick. Plan from
        // the validated surface cell rather than repeatedly centering it.
        if(!waterEscapeRoute.isEmpty()){
            Cell next=waterEscapeRoute.peekFirst();
            if(legal(w,from,next)&&move(body,from,next,"escaping water or cliff")){
                waterEscapeRoute.removeFirst();waterEscapeSteps++;waterState="following emergency shore route";return true;
            }
            waterEscapeRoute.clear();
        }
        if(now<nextWaterEscapeProbe)return false;
        nextWaterEscapeProbe=now+1200;
        ArrayDeque<Node> pending=new ArrayDeque<>();java.util.Set<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(from,null,0,0));seen.add(from);
        Node land=null,alternate=null;double score=Double.NEGATIVE_INFINITY;int scanned=0;
        while(!pending.isEmpty()&&scanned++<768){
            Node n=pending.removeFirst();Cell p=n.cell();
            if(n.cost()>0&&canStand(p.at(w))){land=n;break;}
            if(n.cost()>0&&canSwim(p.at(w))){
                double value=n.cost()-waterGuideVisits.getOrDefault(p,0)*5;
                if(value>score){score=value;alternate=n;}
            }
            if(n.cost()>=32)continue;
            for(Cell q:shoreNeighbors(w,p)){
                if(Math.abs(q.x()-from.x())>24||Math.abs(q.z()-from.z())>24||Math.abs(q.y()-from.y())>4
                        ||!seen.add(q)||!canStand(q.at(w))&&!canSwim(q.at(w)))continue;
                pending.addLast(new Node(q,n,n.cost()+1,0));
            }
        }
        if(land==null&&stalled&&buildWaterEscape(body,bag,from))return true;
        Node chosen=land!=null?land:alternate;
        if(chosen==null)return false;
        List<Cell> path=unwind(chosen);if(path.isEmpty())return false;
        if(land==null&&path.size()>8)path=path.subList(0,8);
        waterEscapeRoute.addAll(path);
        Cell next=waterEscapeRoute.peekFirst();
        if(legal(w,from,next)&&move(body,from,next,"escaping water or cliff")){
            waterEscapeRoute.removeFirst();waterEscapeSteps++;waterState="verified emergency water escape";return true;
        }
        waterEscapeRoute.clear();return false;
    }
    private boolean buildWaterEscape(Mannequin body,Backpack bag,Cell from){
        World w=body.getWorld();Material m=supportMaterial();if(m==null)return false;
        for(int[] d:DIRECTIONS){
            Cell q=new Cell(from.x()+d[0],from.y()+1,from.z()+d[1]);
            if(!w.isChunkLoaded(q.x()>>4,q.z()>>4)||!w.getWorldBorder().isInside(q.at(w))
                    ||!clearColumn(w,q.x(),q.y(),q.z())||!clearColumn(w,from.x(),from.y()+1,from.z()))continue;
            Block b=q.at(w).getBlock().getRelative(0,-1,0);
            if(b.getType()!=Material.WATER||linkProtected(b)||farmArea(b.getLocation(),shelterSite)
                    ||!solidFooting(b.getRelative(0,-1,0)))continue;
            boolean onward=false;
            for(int[] e:DIRECTIONS)for(int dy:new int[]{0,1,-1}){
                Cell t=new Cell(q.x()+e[0],q.y()+dy,q.z()+e[1]);
                if(!t.equals(from)&&canStand(t.at(w))&&legal(w,q,t))onward=true;
            }
            if(!onward)continue;
            BoundingBox area=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
            if(body.getBoundingBox().overlaps(area))continue;
            boolean occupied=false;for(var e:body.getNearbyEntities(3,3,3))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(area))occupied=true;
            if(occupied||!bag.consumePlain(m,1))continue;
            b.setType(m,false);groundsEdited(b);body.swingMainHand();waterEscapeBuilds++;
            if(canStand(q.at(w))&&legal(w,from,q)&&move(body,from,q,"escaping water or cliff"))waterEscapeSteps++;
            waterState="built grounded emergency shore step";return true;
        }
        return false;
    }
    private void rememberWaterStep(Cell c){
        waterGuideVisits.merge(c,1,(a,b)->Math.min(20,a+b));
        while(waterGuideVisits.size()>512)waterGuideVisits.remove(waterGuideVisits.keySet().iterator().next());
    }
    private double waterGuideDistance(Cell c,Location anchor){
        return Math.abs(c.x()+.5-anchor.getX())+Math.abs(c.z()+.5-anchor.getZ())
                +Math.abs(c.y()-anchor.getBlockY())*.5;
    }
    // A wide body of water can exceed the radius/node budget of a circular
    // shore search. Search toward a known home/arrival landmark, and commit
    // a short reachable surface segment when land is beyond the current scan.
    // The fallback still tests every edge and never loads a new chunk.
    private boolean guideOpenWater(Mannequin body){
        Location here=body.getLocation();World w=here.getWorld();Cell start=Cell.of(here);
        if(!centered(here,start)||!canSwim(here)||clock<nextWaterGuide)return false;
        nextWaterGuide=clock+30;waterGuidePlans++;waterGuideScanned=0;
        Location anchor=shelterSite!=null&&w.equals(shelterSite.getWorld())?shelterSite:home;
        if(!w.equals(anchor.getWorld()))return false;
        rememberWaterStep(start);
        double initial=waterGuideDistance(start,anchor);
        PriorityQueue<Node> pending=new PriorityQueue<>(Comparator.comparingDouble(n->n.cost()+n.estimate()));
        Map<Cell,Integer> costs=new HashMap<>();
        Node root=new Node(start,null,0,initial),land=null,best=null,alternative=null;
        pending.add(root);costs.put(start,0);
        double bestScore=Double.NEGATIVE_INFINITY,alternativeScore=Double.NEGATIVE_INFINITY;
        while(!pending.isEmpty()&&waterGuideScanned++<192){
            Node n=pending.poll();Cell p=n.cell();
            if(n.cost()!=costs.getOrDefault(p,Integer.MAX_VALUE))continue;
            if(n.parent()!=null&&canStand(p.at(w))){land=n;break;}
            if(n.parent()!=null&&canSwim(p.at(w))){
                int displacement=Math.abs(p.x()-start.x())+Math.abs(p.z()-start.z());
                int repeat=waterGuideVisits.getOrDefault(p,0);
                double gain=initial-waterGuideDistance(p,anchor);
                double score=gain*3.0-n.cost()*.15-repeat*8.0;
                if(displacement>=3&&gain>0&&score>bestScore){best=n;bestScore=score;}
                double novelty=displacement*.8-n.cost()*.2-repeat*12.0+gain*.25;
                if(repeat<3&&novelty>alternativeScore){alternative=n;alternativeScore=novelty;}
            }
            if(n.cost()>=80)continue;
            for(Cell to:shoreNeighbors(w,p)){
                if(Math.abs(to.x()-start.x())>24||Math.abs(to.z()-start.z())>24||Math.abs(to.y()-start.y())>3)continue;
                Location q=to.at(w);
                if(!canStand(q)&&!canSwim(q))continue;
                int cost=n.cost()+1+Math.min(12,waterGuideVisits.getOrDefault(to,0)*3);
                if(cost>=costs.getOrDefault(to,Integer.MAX_VALUE))continue;
                costs.put(to,cost);
                pending.add(new Node(to,n,cost,waterGuideDistance(to,anchor)*1.6));
            }
        }
        Node chosen=land!=null?land:best!=null&&bestScore>0?best:alternative;
        if(chosen==null){waterGuideState="no safe advancing segment in loaded water";waterGuideTarget=null;return false;}
        List<Cell> path=unwind(chosen);
        if(path.isEmpty())return false;
        // Limit speculative segments to twelve adjacent steps; a fully
        // verified land route can be followed to its actual destination.
        if(land==null&&path.size()>12)path=new ArrayList<>(path.subList(0,12));
        rescueRoute.clear();rescueRoute.addAll(path);
        crossing.clear();climbRoute.clear();explorationRoute.clear();clearRoute();
        waterGuideTarget=path.getLast();waterGuideSegments++;
        waterGuideState=land!=null?"verified shoreline route":"advancing through verified surface cells toward land";
        rescueState=waterGuideState;
        if(followRescue(body))return true;
        waterGuideState="planned first step rejected";waterGuideTarget=null;return false;
    }
    private String rescueState="not needed";
    String rescueDescription(Location p){
        return "Position: "+p.getBlockX()+","+p.getBlockY()+","+p.getBlockZ()
                +" | State: "+state()+" | Rescue: "+rescueState
                +" | Route left: "+rescueRoute.size()+" | Attempts: "+rescueAttempts
                +" | Exits: "+rescueSuccesses+" | Failures: "+rescueFailures
                +" | Transit steps: "+transitSteps+" | Avoided loops: "+rescueLoopPreventions+" | Blocked entries: "+blockedEntryCount()
                +" | Target route: "+route.size()+" | Explore route: "+explorationRoute.size()
                +" | Water/vine transitions: "+mixedTransitions+" | Safe drops: "+safeDrops
                +" | "+localGeometry(p)+" | Trap: "+trapState+" | Attempts/exits: "+trapAttempts+"/"+trapEscapes
                +" | Avoided dead ends: "+avoidedDeadEnds+" | Pathwork: "+trailState
                +" | Open water guide: "+waterGuideState+" | Plans/segments/scanned: "+waterGuidePlans+"/"+waterGuideSegments+"/"+waterGuideScanned
                +" | Water target: "+(waterGuideTarget==null?"none":waterGuideTarget.x()+","+waterGuideTarget.y()+","+waterGuideTarget.z());
    }
    private final java.util.LinkedHashMap<Cell,Integer> visits=new java.util.LinkedHashMap<>();
    private final java.util.LinkedHashMap<Cell,Long> blockedGoals=new java.util.LinkedHashMap<>();
    private final java.util.ArrayDeque<Cell> routeHistory=new java.util.ArrayDeque<>();
    private Cell trackedGoal;
    private boolean trackedWood;
    private int blockedCount;
    private long clock;
    String diagnostics(){return "Navigation: "+state+" | Route: "+route.size()+" steps | Recent cells: "+visits.size()+" | Rejected loops: "+blockedCount+" | Escape steps: "+escapeSteps+" | Climbing: "+climbing+" | Climb steps: "+climbSteps+" | Climb exits: "+climbExits+" | Climb route: "+climbRoute.size()+" | Swimming: "+swimming+" | Water recovery: "+waterState+" | Recoveries: "+waterRecoveries+" | Shore exits: "+shoreExits+" | Water steps: "+waterSteps+" | Crossings: "+crossings+" | Shore route: "+crossing.size()+" | Pathwork: "+trailState+" | Cleared: "+clearedBlocks+" | Passages: "+trailPassages+" | Steps built: "+stepsBuilt+" | Gaps bridged: "+gapsBridged+" | Support: "+supportState+" | Paved cells: "+pavedCells+" | Paths: "+pavingState+" | Outdoor lights: "+placedLights+" | Lighting: "+lightingState+" | Local water bridges: "+localBridges+" | Bridge: "+localBridgeState+" | Fences placed: "+fencesPlaced+" | Gates placed: "+gatesPlaced+" | Gate uses: "+gateUses+" | Garden fence: "+fenceState+" | Rescue: "+rescueState+" | Mixed exits: "+rescueSuccesses;}
    private Location homeDoor;
    private boolean openedHomeDoor;
    private long nextGuestYield,guestYieldUntil;
    private long nextEconomyProbe,economyUntil;
    private boolean forestTrip,forestReturning,surfaceReturnRestored;
    private int returnDeadlineRenewals,rescuePickaxes,rescueTablePlacements,rescueTunnelSteps,rescueTunnelCuts;
    private Cell rescueTarget,rescueTable;
    private World rescueTableWorld;
    private long nextRescueTunnel;
    private String returnRescueState="idle";
    private final java.util.LinkedHashSet<Cell> rescueTunnelVisited=new java.util.LinkedHashSet<>();
    private boolean rescueOwnsReturn(Location here,Location site){
        return site!=null&&here.getWorld().equals(site.getWorld())&&here.distanceSquared(site)>8*8
                &&(forestReturning||idleReturn||nightActive||homeEmergency);
    }
    List<Location> surfaceReturnCorridor(Location here,Location site){
        if(site==null||!here.getWorld().equals(site.getWorld())||!rescueOwnsReturn(here,site)&&!forestTrip)return List.of();
        List<Location> result=new ArrayList<>();result.add(site);
        for(int i=1;i<=8;i++)result.add(here.clone().add(site.toVector().subtract(here.toVector()).multiply(i/8.0)));
        for(int i=forestFootsteps.size()-1;i>=0;i--)result.add(forestFootsteps.get(i).at(here.getWorld()));
        return result;
    }
    private boolean fieldTableSafe(Block block,Mannequin body){
        return burialLoaded(block)&&!burialProtected(block)&&!farmArea(block.getLocation(),shelterSite)
                &&!burialOccupied(body,block)&&!body.getBoundingBox().overlaps(new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+1,block.getZ()+1));
    }
    private boolean fieldPick(Mannequin body,Backpack bag){
        World world=body.getWorld();Location here=body.getLocation();
        if(rescueTable!=null){
            if(!world.equals(rescueTableWorld)){rescueTable=null;return false;}
            Block table=rescueTable.at(world).getBlock();
            if(table.getType()!=Material.CRAFTING_TABLE){rescueTable=null;return false;}
            if(here.distanceSquared(rescueTable.at(world))>9||!fieldTableSafe(table,body))return false;
            if(MineBrain.pickLife(bag)<16){
                Material stone=bag.count(Material.COBBLESTONE)>=3?Material.COBBLESTONE:Material.COBBLED_DEEPSLATE;
                if(bag.craft(Map.of(stone,3,Material.STICK,2),new ItemStack(Material.STONE_PICKAXE))){
                    rescuePickaxes++;body.swingMainHand();returnRescueState="crafted real field stone pickaxe";return true;
                }
            }
            if(bag.addAll(List.of(new ItemStack(Material.CRAFTING_TABLE)))){
                table.setType(Material.AIR,false);rescueTable=null;body.swingMainHand();returnRescueState="recovered field workbench";return true;
            }
            return false;
        }
        if(MineBrain.pickLife(bag)>=16||bag.count(Material.STICK)<2
                ||bag.count(Material.COBBLESTONE)<3&&bag.count(Material.COBBLED_DEEPSLATE)<3)return false;
        if(!bag.has(Material.CRAFTING_TABLE))return CraftingBrain.prepareTable(bag);
        if(moveCooldown>0||!canStand(here))return false;
        Cell from=Cell.of(here);
        for(int[] d:DIRECTIONS){
            Block block=from.at(world).add(d[0],0,d[1]).getBlock();
            if(!block.getType().isAir()||!fieldTableSafe(block,body)||!solidFooting(block.getRelative(0,-1,0))
                    ||!landscapeVisible(body.getEyeLocation(),block,true))continue;
            if(!bag.consumePlain(Material.CRAFTING_TABLE,1))return false;
            block.setType(Material.CRAFTING_TABLE,false);rescueTable=Cell.of(block.getLocation());rescueTableWorld=world;
            rescueTablePlacements++;body.swingMainHand();returnRescueState="placed temporary field workbench";return true;
        }
        return false;
    }
    private boolean returnRescue(Mannequin body,Backpack bag,Location site,LifePlanner planner){
        Location here=body.getLocation();World world=here.getWorld();Cell from=Cell.of(here);
        if(!rescueOwnsReturn(here,site)||!canStand(here)||touchesWater(here)
                ||mine!=null&&mine.inMine(site,here)||clock-lastDangerAt<80)return false;
        if(rescueTable!=null||MineBrain.pickLife(bag)<16){
            if(fieldPick(body,bag)){planner.observe(LifePlanner.Goal.WORKSHOP,true,0);return true;}
        }
        if(homewardFailures<3&&forestReturnFailures<3&&rescueTarget==null)return false;
        if(moveCooldown>0)return true;
        if(!centered(here,from))return center(body,from);
        if(shoreLoopOrigin==null&&followForestBreadcrumb(body,site)){rescueTarget=null;return true;}
        if(rescueTarget!=null&&(Math.abs(from.x()-rescueTarget.x())+Math.abs(from.z()-rescueTarget.z())!=1||Math.abs(from.y()-rescueTarget.y())>1))rescueTarget=null;
        if(clock<nextRescueTunnel&&rescueTarget==null)return false;
        if(rescueTarget==null){
            Cell best=null;double score=Double.POSITIVE_INFINITY;
            for(int[] d:DIRECTIONS)for(int dy:new int[]{0,1,-1}){
                Cell q=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
                if(rescueTunnelVisited.contains(q)||homeMetric(q)>=homeMetric(from)-.1)continue;
                Block feet=q.at(world).getBlock();
                if(!burialLoaded(feet)||!solidFooting(feet.getRelative(0,-1,0)))continue;
                List<Block> edits=new ArrayList<>();
                edits.add(feet.getRelative(0,1,0));edits.add(feet);
                if(dy>0)edits.add(here.getBlock().getRelative(0,2,0));
                if(dy<0)edits.add(feet.getRelative(0,2,0));
                boolean ok=true;int count=0;
                for(Block block:edits)if(!passable(block)){
                    if(!BurialRecovery.handBreakableStone(block.getType().name())&&!landscapeSoil(block.getType())||!burialCutAllowed(block)||burialOccupied(body,block)){ok=false;break;}
                    count++;
                }
                if(!ok||count==0&&!mineEdge(here,q.at(world)))continue;
                double cost=count*3+homeMetric(q)-(dy>0?1:0);
                if(cost<score){score=cost;best=q;}
            }
            if(best==null){nextRescueTunnel=clock+60;returnRescueState="no dry supported return step";return false;}
            rescueTarget=best;
            if(rescueTunnelVisited.size()>128)rescueTunnelVisited.clear();
        }
        Cell q=rescueTarget;Block feet=q.at(world).getBlock();
        List<Block> edits=new ArrayList<>();
        if(q.y()>from.y())edits.add(here.getBlock().getRelative(0,2,0));
        if(q.y()<from.y())edits.add(feet.getRelative(0,2,0));
        edits.add(feet.getRelative(0,1,0));edits.add(feet);
        for(Block block:edits)if(!passable(block)){
            if(!mineBudgetAvailable()){returnRescueState="waiting for return edit budget";return true;}
            int before=burialCuts;
            if(burialCut(body,bag,block)){
                if(burialCuts>before){rescueTunnelCuts++;countMineEdit();}
                returnRescueState="cutting a dry return passage";planner.observe(LifePlanner.Goal.REST,true,0);return true;
            }
            rescueTunnelVisited.add(q);rescueTarget=null;nextRescueTunnel=clock+30;return false;
        }
        if(mineEdge(here,q.at(world))&&dryEscapeMove(body,from,q)){
            rescueTunnelSteps++;rescueTunnelVisited.add(from);rescueTarget=null;nextRescueTunnel=clock+10;
            homeward.clear();nextHomeward=0;returnRescueState="walking engineered return passage";planner.observe(LifePlanner.Goal.REST,true,0);return true;
        }
        rescueTunnelVisited.add(q);rescueTarget=null;nextRescueTunnel=clock+30;return false;
    }
    private long forestDeadline,nextForestTrip,nextForestPlan,forestReturnDeadline,forestNeedSince,nextForestEdit,nextForestReturnProbe;
    private long forestHarvestDeadline,nextWarehouseProbe,workRevision=-1;
    private long nextSettlementProbe,nextAccessProbe;
    private int settlementActions,homeStepsBuilt;
    private String settlementStage="survival";
    private int forestHarvestBaseline,forestStartHarvested,forestMisses,forestUnproductiveReturns,workLoopRejects;
    private final ArrayDeque<Cell> workSteps=new ArrayDeque<>();
    private final Map<Cell,Node> timberGraph=new HashMap<>();
    private final ArrayDeque<Cell> timberPath=new ArrayDeque<>();
    private Cell timberPathTarget,timberPathFrom;
    private World timberPathWorld;
    private Cell timberOrigin;
    private World timberWorld;
    private long timberGraphUntil;
    private String workWatchState="observing";
    private int forestReturnWaits,forestBacktracks,forestReturnEdits,forestReturnFailures;
    private final ArrayList<Cell> forestFootsteps=new ArrayList<>();
    private final ArrayDeque<Cell> terrainLink=new ArrayDeque<>();
    private Cell terrainLinkFrom;
    private boolean terrainLinkReturn,terrainLinkMineAccess,terrainLinkTimberAccess;
    private int terrainLinkBlocks,terrainLinksFinished;
    private String terrainLinkState="idle";
    private int forestNeedHarvest,forestPassages,forestRouteFailures,forestLoopReplans;
    private String forestBlocker="not evaluated";
    private Location forestHeading;
    private SurveyArea forestSegmentSector;
    private int forestTrips,forestSegments,forestReturns,forestRadius,forestStartLogs,forestSupplyBaseline;
    private double forestFarthest;
    private String forestState="idle";
    private final ArrayDeque<Cell> forestRoute=new ArrayDeque<>();
    private final java.util.LinkedHashMap<SurveyArea,Long> forestSectors=new java.util.LinkedHashMap<>();
    private long harvestPauseEnd,nextHarvestPause;
    private int economyActions,torchBatches,sandstoneBatches,soilSupplyActions;
    private String economyState="waiting for settlement";
    private String orchardEconomy="waiting",surfaceFuelState="waiting";
    private long nextSurfaceFuelProbe;
    private int surfaceCoalCollected,nightStackMerges,nightFurnaceActions;
    private Location surfaceFuelOre,surfaceFuelStand;
    private boolean surfaceFuel(Mannequin body,Backpack bag,Location site){
        Location here=body.getLocation();World w=here.getWorld();long now=System.currentTimeMillis();
        if(mine==null||!SupplyPolicy.surfaceFuelNeeded(bag.count(Material.TORCH),bag.count(Material.COAL)+bag.count(Material.CHARCOAL))||MineBrain.pickLife(bag)<32||!canStand(here)||here.distanceSquared(site)>24*24){surfaceFuelOre=null;surfaceFuelStand=null;return false;}
        if(surfaceFuelOre!=null){
            if(!w.equals(surfaceFuelOre.getWorld())||!w.isChunkLoaded(surfaceFuelOre.getBlockX()>>4,surfaceFuelOre.getBlockZ()>>4)||!mine.surfaceCoalCandidate(surfaceFuelOre.getBlock(),this)||!canStand(surfaceFuelStand)){surfaceFuelOre=null;surfaceFuelStand=null;}
            else if(here.distanceSquared(surfaceFuelStand)>.12){if(approachProject(body,surfaceFuelStand)){surfaceFuelState="walking to observed local coal";return true;}surfaceFuelOre=null;surfaceFuelStand=null;}
            else {int before=bag.count(Material.COAL);if(mine.harvestSurfaceCoal(body,this,bag,surfaceFuelOre.getBlock())){surfaceCoalCollected+=Math.max(0,bag.count(Material.COAL)-before);surfaceFuelState="harvesting observed local coal";return true;}surfaceFuelOre=null;surfaceFuelStand=null;}
        }
        if(now<nextSurfaceFuelProbe)return false;nextSurfaceFuelProbe=now+8000;
        int checked=0;for(Location stand:projectStands(here)){
            if(++checked>180)break;
            if(stand.distanceSquared(site)>24*24||stand.getBlockY()<site.getBlockY()-4)continue;
            for(int[] d:DIRECTIONS)for(int dy=0;dy<=1;dy++){
                Location target=stand.clone().add(d[0],dy,d[1]);if(!w.isChunkLoaded(target.getBlockX()>>4,target.getBlockZ()>>4))continue;
                Block ore=target.getBlock();
                if(!mine.surfaceCoalCandidate(ore,this)||!repairStandSafe(stand,ore)||!mine.surfaceCoalVisible(stand.clone().add(0,1.62,0),ore))continue;
                surfaceFuelOre=ore.getLocation();surfaceFuelStand=stand;surfaceFuelState="observed reachable local coal";
                if(here.distanceSquared(stand)<=.12){int before=bag.count(Material.COAL);boolean done=mine.harvestSurfaceCoal(body,this,bag,ore);surfaceCoalCollected+=Math.max(0,bag.count(Material.COAL)-before);return done;}
                return approachProject(body,stand);
            }
        }
        surfaceFuelState="no visible coal on bounded reversible local routes";return false;
    }
    private enum ResourceGoal { NONE, TIMBER, LIGHT }
    private ResourceGoal resourceGoal=ResourceGoal.NONE;
    private long resourceGoalDeadline,resourceGoalRetry;
    private int resourceGoalBest,resourceGoalResults,resourceGoalStalls,resourceConsecutiveMisses;
    private String resourceGoalState="waiting";
    private int guestYields,guestDoorHolds;
    private boolean routeWood;
    private int direction;
    private int stepsRemaining;
    private int restTicks = 10;
    private int moveCooldown;
    private Motion motion;
    private double travelEffort;
    private record Motion(Cell from,Cell to,Location start,Location end,String action,int ticks,int elapsed){}
    double consumeTravelEffort(){double value=travelEffort;travelEffort=0;return value;}
    Location stableLocation(Mannequin body){return motion!=null&&canStand(motion.start())?motion.start().clone():body.getLocation();}
    private boolean paused, falling;
    private int supportLosses;
    String physicsDescription(Mannequin body){return "Physics: gravity="+body.hasGravity()+" | Immovable="+body.isImmovable()+" | Ground="+body.isOnGround()+" | Falling="+falling+" | Support losses="+supportLosses+" | Edge checks/recoveries: "+edgeChecks+"/"+edgeRecoveries
            +" | Edge no landing/blocked/supports/move failures: "+edgeNoStand+"/"+edgeObstructions+"/"+edgeSupports+"/"+edgeMoveFailures
            +" | Last edge recovery: "+edgeResult;}
    // Run independently of task scheduling, including while paused. Never
    // use navigation teleports to hold a body whose actual support vanished.
    boolean checkPhysics(Mannequin body){
        Location p=body.getLocation();
        if(!contains(p))return false;
        Location grid=Cell.of(p).at(p.getWorld());
        boolean grip=canClimb(grid)&&p.distanceSquared(grid)<.16&&!canStand(grid);
        boolean wet=touchesWater(p)&&!grip;
        if(body.isImmovable())body.setImmovable(false);
        if(grip||wet){falling=false;return false;}
        if(!body.hasGravity())body.setGravity(true);
        boolean supported=canStand(p);
        if(!supported&&!body.isOnGround()){
            if(!falling){
                supportLosses++;motion=null;dropFocus();clearRoute();cancelTrail();cancelSurvey("lost physical support");
                crossing.clear();explorationRoute.clear();climbRoute.clear();rescueRoute.clear();currentEntry=null;
            }
            falling=true;swimming=false;climbing=false;state="falling; waiting for landing";return true;
        }
        if(falling){falling=false;clearRoute();moveCooldown=4;state="landed; replanning";}
        return false;
    }
    private String state = "resting";

    private record Cell(int x, int y, int z) {
        static Cell of(Location l) { return new Cell(l.getBlockX(), l.getBlockY(), l.getBlockZ()); }
        Location at(World w) { return new Location(w, x+.5, y, z+.5); }
    }

    private record Node(Cell cell, Node parent, int cost, double estimate) {}

    private final MarineTravel marine = new MarineTravel();
    private PirateLedger pirateLedger;
    private WarMemory war;
    void attachPirates(PirateLedger pirates){pirateLedger=pirates;marine.attachPirates(pirates);}
    void attachWar(WarMemory memory){war=memory;}
    private final ArrayDeque<Cell> marineWalkRoute=new ArrayDeque<>();
    private Cell marineWalkTarget;
    String marineDescription(Backpack bag){return marine.describe(bag);}
    void stopMarine(Mannequin body){marine.stop(body);}

    WanderController(Location home) {
        this.home = home.clone();
    }

    String state() { return paused ? "paused" : state; }
    boolean isPaused() { return paused; }
    boolean contains(Location location) { return home.getWorld().equals(location.getWorld()); }

    void setPaused(boolean paused) {
        this.paused = paused;
        clearDirectorSurvey(true);
        if(paused&&herd!=null)herd.interrupt(this);
        interruptLandscape();if(mine!=null)mine.interrupt();dropFocus();clearRoute();currentEntry=null;cancelSurvey("paused or resumed");
        crossing.clear();explorationRoute.clear();climbRoute.clear();rescueRoute.clear();cancelTrail();cancelTerrainLink();resetDryWatch();resetShoreReturn();
    }


    private PaperObserver shadowObserver;
    private ShadowSnapshotPublisher shadowPublisher;
    private final ShadowSampleCadence shadowSampleCadence=new ShadowSampleCadence();
    private boolean shadowConfigured;
    private java.util.concurrent.CompletableFuture<com.holovin.vitia.runtime.PrivateCellIdentity> shadowIdentity;
    private String shadowPrivateEdge;
    private com.holovin.vitia.runtime.BlockedEdgeEvent shadowBlockedEdge;
    // Read-only, bounded cardinal probes. Relative labels never expose coordinates.
    private enum ExternalStep {REJECTED,STARTED,ARRIVED}
    // Called only at a future exclusive movement handover point, after survival policy.
    private final com.holovin.vitia.runtime.NavigationExecution navigationExecution=new com.holovin.vitia.runtime.NavigationExecution();
    private com.holovin.vitia.runtime.NavigationExecution.PhysicalPort externalPhysicalPort;
    private com.holovin.vitia.runtime.NavigationCommand externalCommand;
    private com.holovin.vitia.runtime.NavigationFeedback externalTerminal;

    private com.holovin.vitia.runtime.NavigationFeedbackPublisher externalFeedbackPublisher;
    private long externalFeedbackRetry;
    private void publishExternalTerminal(){
        if(externalTerminal==null)return;
        long now=System.currentTimeMillis();
        if(externalFeedbackPublisher==null){
            String directory=System.getProperty("vitia.navigation.feedback.directory","");
            if(directory.isBlank())return;
            externalFeedbackPublisher=new com.holovin.vitia.runtime.NavigationFeedbackPublisher(java.nio.file.Path.of(directory));
        }
        switch(externalFeedbackPublisher.status()){
            case IDLE -> {if(now>=externalFeedbackRetry)externalFeedbackPublisher.submit(externalTerminal);}
            case WRITING -> {}
            case PUBLISHED -> {
                if(externalFeedbackPublisher.clear(externalTerminal)){
                    coreNavigationMetrics.published(externalTerminal.id(),now);
                    externalTerminal=null;
                    // Re-observe the actual body after receipt publication; never reuse an old edge.
                    shadowSampleCadence.navigationReleased(now);
                }
            }
            case FAILED -> {
                externalFeedbackPublisher.clear(externalTerminal);
                externalFeedbackRetry=now+5000;
            }
        }
    }

    // Retired controllers retain their receipt until the asynchronous writer confirms it.
    boolean retireNavigation(){
        if(externalCommand!=null&&externalPhysicalPort!=null){
            var result=navigationExecution.tick(System.currentTimeMillis(),true,false,externalPhysicalPort);
            if(result.isPresent()){
                coreNavigationMetrics.finished(externalCommand.id(),result.get().observedAt(),result.get().outcome());
                externalTerminal=result.get();externalCommand=null;externalPhysicalPort=null;
            }
        }
        publishExternalTerminal();
        return externalCommand==null&&externalTerminal==null;
    }

    // Tick-thread lifecycle hook. No permission is granted by scheduling it.
    boolean serviceNavigationTick(Mannequin body,SurvivalNeeds needs,Backpack bag,
                                  IslandBuilder island,GearBrain gear,GoalInbox inbox){
        serviceExternalNavigation(body,needs,bag,island,gear,inbox);
        publishExternalTerminal();
        return externalCommand!=null;
    }

    // Admission remains fail-closed while the published snapshot has no navigation permission.
    private boolean corePreparationNavigation;
    String beginExternalNavigation(Mannequin body,SurvivalNeeds needs,Backpack bag,
            IslandBuilder island,GearBrain gear,GoalInbox inbox,
            com.holovin.vitia.runtime.NavigationCommand command){
        if(!org.bukkit.Bukkit.isPrimaryThread())return "WRONG_THREAD";
        if(!Boolean.getBoolean("vitia.navigation.execute"))return "DISABLED";
        if(localRequest!=null||miningRequest!=null||directorRequest!=null||!surveyReturn.isEmpty()||idleReturn||harvestReturn)return "BUSY";
        if(externalCommand!=null||externalTerminal!=null||motion!=null)return "BUSY";
        var currentSnapshot=latestShadowSnapshot;
        boolean preparing=command.goal()==com.holovin.vitia.runtime.IntelligenceIntent.Goal.CRAFT&&currentSnapshot!=null
            &&com.holovin.vitia.runtime.PreparationAccess.edgeAllowed(currentSnapshot.world(),command.world(),command.from(),command.to(),System.currentTimeMillis());
        if(preparing?!corePreparationTravelSafe(body,bag,needs,island,gear):command.cursor()==com.holovin.vitia.runtime.HomeReturn.CURSOR
                ?!coreReturnSafe(body,needs,bag,island,gear)
                :navigationSafetyRequired(body,needs,bag,island,gear,command.goal()==com.holovin.vitia.runtime.IntelligenceIntent.Goal.EAT))return "SAFETY";
        long now=System.currentTimeMillis();
        var snapshot=latestShadowSnapshot;
        var intent=inbox==null?java.util.Optional.<com.holovin.vitia.runtime.IntelligenceIntent>empty():inbox.navigationIntent(now);
        if(command.cursor()==com.holovin.vitia.runtime.IntelligenceIntent.SURVIVAL_CURSOR)
            intent=com.holovin.vitia.runtime.IntelligenceIntent.validateSurvival(command,snapshot,now);
        if(command.cursor()==com.holovin.vitia.runtime.HomeReturn.CURSOR)
            intent=com.holovin.vitia.runtime.HomeReturn.validate(command,snapshot,now);
        if(snapshot==null||intent.isEmpty())return "NO_CONTEXT";
        var admission=command.admit(snapshot,intent.get(),now,java.util.Set.of(),false);
        if(admission!=com.holovin.vitia.runtime.NavigationCommand.Admission.ACCEPT)return admission.name();
        if(resolveNavigationStep(body,command).isEmpty())return "GEOMETRY_UNAVAILABLE";
        if(command.cursor()!=com.holovin.vitia.runtime.HomeReturn.CURSOR
                &&command.goal()!=com.holovin.vitia.runtime.IntelligenceIntent.Goal.EAT){
            boolean extended=command.goal()==com.holovin.vitia.runtime.IntelligenceIntent.Goal.MINE&&coreDeepStand(body.getLocation());
            var route=extended?coreWorkReturnRoute(body,island):expeditionRoute(body,island,false);
            var target=resolveNavigationStep(body,command).orElseThrow().at(body.getWorld());
            if(command.goal()==com.holovin.vitia.runtime.IntelligenceIntent.Goal.MINE){
                if(expeditionReturning)return "RETURN_COMMITTED";
                if(!coreMineKit(bag))return "MINE_KIT_NOT_READY";
                if(!route.reachesShelter()||!coreWorkEdgeBudget(body.getLocation(),target,route.steps().size(),extended,extended?coreLitMineReturnSteps(body.getLocation(),route):0))return "MINE_RETURN_BUDGET";
            }
            if(!route.reachesShelter()||shelterSite==null||!coreMineEnvelope(target)
                    ||!com.holovin.vitia.runtime.ExpeditionSafety.daylightBudget(body.getWorld().getTime(),route.steps().size(),extended,extended?coreLitMineReturnSteps(body.getLocation(),route):0))return "RETURN_NOT_VERIFIED";
        }
        var port=navigationPhysicalPort(body);
        navigationExecution.tick(now,false,true,port);
        corePreparationNavigation=preparing;
        externalCommand=command;externalPhysicalPort=port;
        coreNavigationMetrics.started(command,now,snapshot.sampledAt());
        java.util.Optional<com.holovin.vitia.runtime.NavigationFeedback> result;
        try{result=navigationExecution.begin(command,snapshot,intent.get(),now,false,port);}
        catch(RuntimeException failure){
            if(navigationExecution.owner()==com.holovin.vitia.runtime.MovementOwnership.Owner.EXTERNAL){
                result=navigationExecution.tick(System.currentTimeMillis(),true,false,port);
                if(result.isEmpty())return "RECOVERY_PENDING";
            }else{
                coreNavigationMetrics.abandoned(command.id());externalCommand=null;externalPhysicalPort=null;return "EXECUTION_ERROR";
            }
        }
        if(result.isPresent()){
            recordCoreExploreArrival(inbox,command,result.get());
            externalTerminal=result.get();externalCommand=null;externalPhysicalPort=null;
            return "TERMINAL";
        }
        if(navigationExecution.owner()!=com.holovin.vitia.runtime.MovementOwnership.Owner.EXTERNAL){
            coreNavigationMetrics.abandoned(command.id());externalCommand=null;externalPhysicalPort=null;return "NOT_ACQUIRED";
        }
        return "STARTED";
    }

    // Staged loop: no dispatcher call site until feedback and survival ordering are wired.
    private void serviceExternalNavigation(Mannequin body,SurvivalNeeds needs,Backpack bag,
                                           IslandBuilder island,GearBrain gear,GoalInbox inbox){
        if(externalPhysicalPort==null||externalCommand==null)return;
        long now=System.currentTimeMillis();
        boolean returning=externalCommand.cursor()==com.holovin.vitia.runtime.HomeReturn.CURSOR;
        boolean safety=corePreparationNavigation?!corePreparationTravelSafe(body,bag,needs,island,gear):returning?!coreReturnSafe(body,needs,bag,island,gear)
                :navigationSafetyRequired(body,needs,bag,island,gear,externalCommand.goal()==com.holovin.vitia.runtime.IntelligenceIntent.Goal.EAT);
        boolean current=inbox!=null&&inbox.navigationIntent(now).filter(i->
                i.cursor()==externalCommand.cursor()&&i.issued()==externalCommand.issued()
                &&i.goal()==externalCommand.goal()).isPresent();
        if(externalCommand.cursor()==com.holovin.vitia.runtime.IntelligenceIntent.SURVIVAL_CURSOR)
            current=com.holovin.vitia.runtime.IntelligenceIntent.validateSurvival(externalCommand,latestShadowSnapshot,now).isPresent();
        if(returning)current=com.holovin.vitia.runtime.HomeReturn.validate(externalCommand,latestShadowSnapshot,now).isPresent();
        var result=navigationExecution.tick(now,safety,current,externalPhysicalPort);
        if(result.isPresent()){
            recordCoreExploreArrival(inbox,externalCommand,result.get());
            externalTerminal=result.get();
            externalCommand=null;
            externalPhysicalPort=null;
        }
    }

    // Conservative preemption predicate for the future external movement loop.
    // Does not replace the ordinary survival controller or grant permission.
    private boolean navigationSafetyRequired(Mannequin body,SurvivalNeeds needs,Backpack bag,
                                             IslandBuilder island,GearBrain gear){
        return navigationSafetyRequired(body,needs,bag,island,gear,false);
    }
    private boolean navigationSafetyRequired(Mannequin body,SurvivalNeeds needs,Backpack bag,
                                             IslandBuilder island,GearBrain gear,boolean foodRecovery){
        return !navigationSafetyReason(body,needs,bag,island,gear,foodRecovery).equals("CLEAR");
    }
    private String navigationSafetyReason(Mannequin body,SurvivalNeeds needs,Backpack bag,
                                             IslandBuilder island,GearBrain gear,boolean foodRecovery){
        return navigationSafetyReason(body,needs,bag,island,gear,foodRecovery,false);
    }
    // A verified retreat needs a healthy body, not an expedition food stock.
    static boolean coreTravelSuppliesReady(double bodyHealth,double health,double food,int reserve,boolean foodRecovery,boolean returning){
        return foodRecovery||bodyHealth>=16&&health>=16&&food>=16&&(returning||reserve>=30);
    }
    private boolean coreReturnSafe(Mannequin body,SurvivalNeeds needs,Backpack bag,IslandBuilder island,GearBrain gear){
        return navigationSafetyReason(body,needs,bag,island,gear,false,true).equals("CLEAR");
    }
    private String navigationSafetyReason(Mannequin body,SurvivalNeeds needs,Backpack bag,
                                              IslandBuilder island,GearBrain gear,boolean foodRecovery,boolean returning){
        if(!org.bukkit.Bukkit.isPrimaryThread()||body==null||!body.isValid()||body.isDead()
                ||needs==null||bag==null||island==null||gear==null||paused)return "BODY_UNAVAILABLE_OR_PAUSED";
        var here=body.getLocation();var world=here.getWorld();
        if(!coreNavigationCell(here))return "UNSAFE_OR_UNLOADED_CELL";
        if(!coreTravelSuppliesReady(body.getHealth(),needs.health(),needs.food(),bag.foodReserve(),foodRecovery,returning))return "BODY_RESERVE";
        boolean urgentFood=foodRecovery&&needs.food()<=6;
        if(!urgentFood&&world.isThundering())return "STORM";
        if(!urgentFood&&!returning&&!coreOutdoorWorkAllowed(world.getTime(),nightActive,duskDue(here,needs)))return "NIGHT_OR_DUSK";
        if(marine.atSea()||storage.movingStock()||swimming||climbing||touchesWater(here)
                ||expectedPillarLanding!=null||forestReturning||forestTrip)return "PHYSICAL_TRANSITION";
        if(!urgentFood&&pirateLedger!=null&&(pirateLedger.secrets.refugeSheltered(here)
                ||pirateLedger.secrets.refugeOwns(here,this)))return "REFUGE";
        boolean sheltered=island.secureInterior(here);
        return gear.creeperThreat(body,sheltered)!=null||gear.threat(body,sheltered)!=null?"HOSTILE_THREAT":"CLEAR";
    }

    // Dormant physical adapter. Only the tick-thread execution transaction may use it.
    private com.holovin.vitia.runtime.NavigationExecution.PhysicalPort navigationPhysicalPort(Mannequin body){
        if(!org.bukkit.Bukkit.isPrimaryThread())throw new IllegalStateException("Paper thread required");
        return new com.holovin.vitia.runtime.NavigationExecution.PhysicalPort(){
            private boolean ownsMotion;
            @Override public com.holovin.vitia.runtime.NavigationExecution.Start start(
                    com.holovin.vitia.runtime.MovementOwnership ownership,
                    com.holovin.vitia.runtime.NavigationCommand command){
                if(!org.bukkit.Bukkit.isPrimaryThread())throw new IllegalStateException("Paper thread required");
                if(paused||motion!=null)return com.holovin.vitia.runtime.NavigationExecution.Start.REJECTED;
                var result=executeNavigationStep(body,ownership,command);
                ownsMotion=motion!=null&&"external navigation step".equals(motion.action());
                return com.holovin.vitia.runtime.NavigationExecution.Start.valueOf(result.name());
            }
            @Override public boolean moving(){
                if(!org.bukkit.Bukkit.isPrimaryThread())throw new IllegalStateException("Paper thread required");
                return motion!=null;
            }
            @Override public void stop(){
                if(!org.bukkit.Bukkit.isPrimaryThread())throw new IllegalStateException("Paper thread required");
                if(ownsMotion&&motion!=null&&"external navigation step".equals(motion.action())){
                    if(body.isValid()&&!body.isDead())abortMotion(body,motion,false);
                    else motion=null;
                }
                ownsMotion=false;
            }
            @Override public com.holovin.vitia.runtime.NavigationExecution.Position position(){
                if(!org.bukkit.Bukkit.isPrimaryThread())throw new IllegalStateException("Paper thread required");
                if(body==null||!body.isValid()||body.isDead()||motion!=null)return null;
                var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
                if(identity==null)return null;
                var here=body.getLocation();var w=here.getWorld();var cell=Cell.of(here);
                if(!centered(here,cell)||!coreNavigationCell(here)||!canStand(here))return null;
                return new com.holovin.vitia.runtime.NavigationExecution.Position(identity.world(w.getUID()),
                        identity.cell(w.getUID(),cell.x(),cell.y(),cell.z()));
            }
        };
    }

    private ExternalStep executeNavigationStep(Mannequin body,
            com.holovin.vitia.runtime.MovementOwnership ownership,
            com.holovin.vitia.runtime.NavigationCommand command){
        if(!org.bukkit.Bukkit.isPrimaryThread())return ExternalStep.REJECTED;
        if(ownership.owner()!=com.holovin.vitia.runtime.MovementOwnership.Owner.EXTERNAL
                ||ownership.active().filter(command::equals).isEmpty())return ExternalStep.REJECTED;
        // moveCooldown belongs to the retired controller and is not decremented in Core mode.
        // Ownership, deadline and live physical admission are the actual Core gates.
        if(motion!=null||marine.atSea()||storage.movingStock())return ExternalStep.REJECTED;
        var target=resolveNavigationStep(body,command);
        if(target.isEmpty()||(command.goal()!=com.holovin.vitia.runtime.IntelligenceIntent.Goal.EAT&&body.getHealth()<16))return ExternalStep.REJECTED;
        var here=body.getLocation();var w=here.getWorld();
        // The tick-thread admission already checks live needs and threats. Require
        // fresh critical-hunger evidence before bypassing this last weather veto.
        var evidence=latestShadowSnapshot;
        long now=System.currentTimeMillis();
        boolean emergency=command.goal()==com.holovin.vitia.runtime.IntelligenceIntent.Goal.EAT
                &&evidence!=null&&now>=evidence.sampledAt()&&now-evidence.sampledAt()<3000
                &&evidence.world().truth("body.food.critical",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT;
        boolean returning=command.cursor()==com.holovin.vitia.runtime.HomeReturn.CURSOR;
        if(!emergency&&(w.isThundering()||(!returning&&!coreOutdoorWorkAllowed(w.getTime(),nightActive,false))))return ExternalStep.REJECTED;
        if(returning&&(!com.holovin.vitia.runtime.HomeReturn.edgeAllowed(evidence,command,now)
                ||(!coreDaylight(w.getTime())||naturalTunnelCell(here)||naturalTunnelCell(target.orElseThrow().at(w)))
                    &&(here.getBlock().getLightLevel()<8||target.orElseThrow().at(w).getBlock().getLightLevel()<8)))return ExternalStep.REJECTED;
        var from=Cell.of(here);var to=target.orElseThrow();
        // No door/gate side effects: the shared live edge check admits only
        // a genuinely open, collision-free owned home doorway.
        if(!canStand(here)||!canStand(to.at(w)))return ExternalStep.REJECTED;
        // The admitted Core step owns movement; do not re-enter legacy behavioral vetoes.
        if(!coreNavigationEdge(w,from,to)||!centered(here,from))return ExternalStep.REJECTED;
        Location next=to.at(w);
        next.setYaw((float)Math.toDegrees(Math.atan2(from.x()-to.x(),to.z()-from.z())));
        // The smooth interpolator deliberately supports level walking only.
        // For a verified reversible one-block rise/drop use the existing discrete body step.
        if(from.y()!=to.y()){
            if(!body.teleport(next))return ExternalStep.REJECTED;
            body.setGravity(true);body.setVelocity(new Vector(0,0,0));
            travelEffort+=.0035;idleSince=0;swimming=false;climbing=false;moveCooldown=0;
            state="external navigation arrived";
            return body.getWorld().equals(w)&&centered(body.getLocation(),to)?ExternalStep.ARRIVED:ExternalStep.REJECTED;
        }
        motion=new Motion(from,to,here.clone(),next,"external navigation step",6,0);
        state="external navigation step";moveCooldown=0;
        if(motion!=null)return ExternalStep.STARTED;
        return body.getWorld().equals(w)&&centered(body.getLocation(),to)?ExternalStep.ARRIVED:ExternalStep.REJECTED;
    }

    // Read-only adapter: resolve a private command against current physical geometry.
    // Movement ownership remains with the existing controller until explicit handover.
    private Optional<Cell> resolveNavigationStep(Mannequin body,com.holovin.vitia.runtime.NavigationCommand command){
        if(!org.bukkit.Bukkit.isPrimaryThread()||body==null||!body.isValid()||body.isDead())return Optional.empty();
        var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
        if(identity==null||System.currentTimeMillis()>=command.deadline())return Optional.empty();
        var here=body.getLocation();var w=here.getWorld();var from=Cell.of(here);
        if(!centered(here,from)||!coreNavigationCell(here)
                ||!identity.world(w.getUID()).equals(command.world())
                ||!identity.cell(w.getUID(),from.x(),from.y(),from.z()).equals(command.from()))return Optional.empty();
        for(var to:coreNavigationNeighbors(w,from)){
            if(identity.cell(w.getUID(),to.x(),to.y(),to.z()).equals(command.to())
                    &&(!coreMineOnlyEdge(here,to.at(w))||command.cursor()==com.holovin.vitia.runtime.HomeReturn.CURSOR
                        ||command.goal()==com.holovin.vitia.runtime.IntelligenceIntent.Goal.MINE))return Optional.of(to);
        }
        return Optional.empty();
    }

    private String lastCoreEdgeReasons="";
    private Set<String> shadowObstacles(Mannequin body){
        var facts=new HashSet<String>();
        if(body==null||!body.isValid()||body.isDead())return facts;
        var here=body.getLocation();var w=here.getWorld();var from=Cell.of(here);
        var identityForPlace=shadowIdentity==null?null:shadowIdentity.getNow(null);
        // Only publish an existing, loaded, safe workshop stand; no travel or chunk loading.
        if(identityForPlace!=null&&shelterSite!=null&&workshopIsland!=null&&workshopIsland.complete()
                &&w.equals(shelterSite.getWorld())
                &&w.isChunkLoaded(shelterSite.getBlockX()>>4,shelterSite.getBlockZ()>>4)
                &&w.isChunkLoaded((shelterSite.getBlockX()+1)>>4,shelterSite.getBlockZ()>>4)
                &&installedWorkbench()&&canStand(shelterSite)&&w.getWorldBorder().isInside(shelterSite)){
            var stand=Cell.of(shelterSite);
            facts.add("private.place.WORKSHOP."+identityForPlace.world(w.getUID())+"."+identityForPlace.cell(w.getUID(),stand.x(),stand.y(),stand.z()));
        }
        if(identityForPlace!=null&&shelterSite!=null&&w.equals(shelterSite.getWorld())){
            var stockStand=storage.shadowStorageStand(shelterSite,body,this);
            if(stockStand!=null&&centered(stockStand,Cell.of(stockStand))){
                var stand=Cell.of(stockStand);
                facts.add("private.place.STORAGE."+identityForPlace.world(w.getUID())+"."+identityForPlace.cell(w.getUID(),stand.x(),stand.y(),stand.z()));
            }
            var entry=mine==null?null:mine.entrance(shelterSite);
            // Verify the actual mouth only while standing there; no remote route search.
            if(entry!=null&&w.equals(entry.getWorld())&&from.equals(Cell.of(entry))&&centered(here,from)
                    &&coreMineStand(entry)){
                facts.add("private.place.MINE_ENTRANCE."+identityForPlace.world(w.getUID())+"."+identityForPlace.cell(w.getUID(),from.x(),from.y(),from.z()));
            }
        }
        int[][] offsets={{0,-1},{1,0},{0,1},{-1,0}};
        String[] names={"north","east","south","west"};
        var edgeReasons=new java.util.ArrayList<String>();
        for(int i=0;i<4;i++){
            var to=new Cell(from.x()+offsets[i][0],from.y(),from.z()+offsets[i][1]);
            var p=to.at(w);String prefix="obstacle."+names[i]+".";
            if(!w.isChunkLoaded(from.x()>>4,from.z()>>4)||!w.isChunkLoaded(to.x()>>4,to.z()>>4)
                    ||to.y()<=w.getMinHeight()||to.y()+1>=w.getMaxHeight()){
                facts.add(prefix+"UNKNOWN");continue;
            }
            if(!coreNavigationCell(here)||!coreNavigationCell(p)){
                facts.add(prefix+"PROTECTED");continue;
            }
            var feet=w.getBlockAt(to.x(),to.y(),to.z());
            var head=w.getBlockAt(to.x(),to.y()+1,to.z());
            var floor=w.getBlockAt(to.x(),to.y()-1,to.z());
            boolean lava=feet.getType()==Material.LAVA||head.getType()==Material.LAVA||floor.getType()==Material.LAVA;
            boolean water=waterCell(feet)||waterCell(head)||waterCell(floor);
            boolean door=(feet.getBlockData() instanceof Door d&&!d.isOpen())||(head.getBlockData() instanceof Door h&&!h.isOpen());
            boolean solid=(!feet.isPassable()&&!(feet.getBlockData() instanceof Door))||(!head.isPassable()&&!(head.getBlockData() instanceof Door));
            boolean supported=solidFooting(floor);
            String edgeReason=centered(here,from)?coreNavigationEdgeReason(w,from,to):"ORIGIN_NOT_CENTERED";
            edgeReasons.add(names[i]+":"+edgeReason);
            boolean reversible=edgeReason.equals("CLEAR");
            long now=System.currentTimeMillis();
            var sample=new com.holovin.vitia.runtime.ObstacleModel.Sample(true,false,lava,water,door,solid,supported,0,reversible,now);
            var assessment=com.holovin.vitia.runtime.ObstacleModel.assess(sample,now,3000);
            for(var cause:assessment.causes())facts.add(prefix+cause.name());
            if(assessment.clear()){
                facts.add(prefix+"CLEAR");
                // The obstacle diagnostics remain level-specific. Executable
                // edge evidence is emitted by the shared resolver below.
            }
        }
        if(identityForPlace!=null&&centered(here,from)){
            long now=System.currentTimeMillis();
            for(var to:coreNavigationNeighbors(w,from)){
                var edge=identityForPlace.edge(w.getUID(),from.x(),from.y(),from.z(),to.x(),to.y(),to.z());
                facts.add("private.route.clear."+identityForPlace.world(w.getUID())+"."+edge.from()+"."+edge.to()+"."+now);
                if(coreMineOnlyEdge(here,to.at(w)))facts.add(com.holovin.vitia.runtime.ExpeditionSafety.mineOnlyFact(identityForPlace.world(w.getUID()),edge.from(),edge.to()));
                if(here.getBlock().getLightLevel()<8||to.at(w).getBlock().getLightLevel()<8)
                    facts.add("private.route.dark."+identityForPlace.world(w.getUID())+"."+edge.from()+"."+edge.to());
                if(to.y()!=from.y())edgeReasons.add("HEIGHT_STEP:"+Integer.signum(to.y()-from.y()));
            }
        }
        String edgeSummary=String.join(",",edgeReasons);
        if(!edgeSummary.equals(lastCoreEdgeReasons)){
            lastCoreEdgeReasons=edgeSummary;
            java.util.logging.Logger.getLogger("Vitia").info("Core route evidence="+edgeSummary);
        }
        if(shadowBlockedEdge!=null){
            long now=System.currentTimeMillis();
            if(shadowBlockedEdge.fresh(now)){
                facts.add(shadowBlockedEdge.fact());
                if(shadowPrivateEdge!=null)facts.add(shadowPrivateEdge);
            }else{shadowBlockedEdge=null;shadowPrivateEdge=null;}
        }
        // Bind only an active survey's actual next same-height edge, never an arbitrary neighbor.
        if(directorRequest!=null&&directorPlanner!=null&&directorPlanner.explorationPending(directorRequest)
                &&directorRequest.intent()==GoalInbox.Intent.EXPLORE&&from.equals(directorExpected)
                &&centered(here,from)&&!directorPath.isEmpty()){
            var next=directorPath.peekFirst();
            for(int i=0;i<4;i++){
                if(next.y()!=from.y()||next.x()!=from.x()+offsets[i][0]||next.z()!=from.z()+offsets[i][1])continue;
                String prefix="obstacle."+names[i]+".";
                if(facts.stream().anyMatch(f->f.startsWith(prefix))&&!facts.contains(prefix+"CLEAR")&&!facts.contains(prefix+"UNKNOWN")){
                    facts.add("mission.edge.EXPLORE."+directorRequest.cursor()+"."+directorRequest.issued()+"."+names[i]);
                }
            }
        }
        return Set.copyOf(facts);
    }

    private final com.holovin.vitia.runtime.CoreTaskExecutor coreTask=new com.holovin.vitia.runtime.CoreTaskExecutor();
    private final com.holovin.vitia.runtime.CoreMineEditBudget coreMineEditBudget=new com.holovin.vitia.runtime.CoreMineEditBudget();
    private record CoreOreTarget(Block block, Material expected, boolean passageRepair, boolean frontierCut) {
        CoreOreTarget(Block block,Material expected){this(block,expected,false,false);}
        CoreOreTarget(Block block,Material expected,boolean passageRepair){this(block,expected,passageRepair,false);}
    }
    private CoreOreTarget coreOreTarget, coreWallTarget;
    private static boolean coreWall(Material m){return m==Material.STONE||m==Material.DEEPSLATE||m==Material.ANDESITE||m==Material.DIORITE||m==Material.GRANITE||m==Material.TUFF;}
    private static boolean coreOre(Material m){
        return java.util.Set.of(Material.COAL_ORE,Material.DEEPSLATE_COAL_ORE,Material.IRON_ORE,Material.DEEPSLATE_IRON_ORE,
            Material.COPPER_ORE,Material.DEEPSLATE_COPPER_ORE,Material.GOLD_ORE,Material.DEEPSLATE_GOLD_ORE,
            Material.REDSTONE_ORE,Material.DEEPSLATE_REDSTONE_ORE,Material.LAPIS_ORE,Material.DEEPSLATE_LAPIS_ORE,
            Material.DIAMOND_ORE,Material.DEEPSLATE_DIAMOND_ORE,Material.EMERALD_ORE,Material.DEEPSLATE_EMERALD_ORE).contains(m);
    }
    private boolean coreOreSafe(Mannequin body,Backpack bag,CoreOreTarget target){
        return org.bukkit.Bukkit.isPrimaryThread()&&body.isValid()&&!body.isDead()
            &&coreOreAt(bag,target,body.getLocation(),body.getEyeLocation());
    }
    private boolean coreOreAt(Backpack bag,CoreOreTarget target,Location stand,Location eye){
        Block b=target.block(); World w=b.getWorld();
        if(!w.equals(eye.getWorld())
            ||!w.isChunkLoaded(b.getX()>>4,b.getZ()>>4)||b.getType()!=target.expected()||!(coreOre(b.getType())||coreWall(b.getType()))
            ||!bag.has(Material.IRON_PICKAXE)||!coreMineEditBudget.available(System.nanoTime())||corePrivateBuffer(b.getLocation())
            ||coreFrontierRoofOrFloor(b)||target.frontierCut()&&!coreFrontierCutAllowed(b,stand)
            ||(target.passageRepair()?!corePassageRepairAllowed(b,stand):
                !privateEditAllowed(b)||(mine!=null&&mine.protectRoute(b.getLocation()))||b.getY()<stand.getBlockY()))return false;
        for(BlockFace face:java.util.List.of(BlockFace.UP,BlockFace.DOWN,BlockFace.NORTH,BlockFace.SOUTH,BlockFace.EAST,BlockFace.WEST)){
            Block n=b.getRelative(face);
            if(n.getY()<w.getMinHeight()||n.getY()>=w.getMaxHeight()||!w.isChunkLoaded(n.getX()>>4,n.getZ()>>4)||n.isLiquid()||n.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged()
                ||face==BlockFace.UP&&n.getType().hasGravity())return false;
        }
        var delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()>9||delta.lengthSquared()<.01)return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit!=null&&b.equals(hit.getHitBlock());
    }
    private CoreOreTarget probeCoreOre(Mannequin body,Backpack bag){
        return probeCoreOreAt(bag,body.getLocation(),body.getEyeLocation(),3);
    }
    private CoreOreTarget probeCoreOreAt(Backpack bag,Location p,Location eye,int radius){
        World w=p.getWorld(); CoreOreTarget best=null; double distance=Double.POSITIVE_INFINITY;
        for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++)for(int y=0;y<=2;y++){
            int bx=p.getBlockX()+x,bz=p.getBlockZ()+z,by=p.getBlockY()+y;
            if(by>=w.getMaxHeight()||!w.isChunkLoaded(bx>>4,bz>>4))continue;
            Block b=w.getBlockAt(bx,by,bz); if(!coreOre(b.getType()))continue;
            var candidate=new CoreOreTarget(b,b.getType()); double d=p.distanceSquared(b.getLocation().add(.5,.5,.5));
            if(d<distance&&coreOreAt(bag,candidate,p,eye)){best=candidate;distance=d;}
        }
        return best;
    }
    private boolean coreFrontierRoofOrFloor(Block b){
        var end=mine==null?null:mine.coreTerminalStand(shelterSite);
        if(end==null||!end.getWorld().equals(b.getWorld()))return false;
        int dy=b.getY()-end.getBlockY();
        if(dy!=-1&&dy!=2)return false;
        return com.holovin.vitia.runtime.DeepMineFrontier.distance(b.getX()-end.getBlockX(),0,b.getZ()-end.getBlockZ())>0;
    }
    private boolean coreFrontierCutAllowed(Block b,Location stand){
        var target=new Location(b.getWorld(),b.getX()+.5,stand.getBlockY(),b.getZ()+.5);
        int depth=coreBranchDepth(stand),next=coreBranchDepth(target);
        return depth>=0&&next==depth+1&&coreBranchAdjacent(stand,target)
            &&(b.getY()==target.getBlockY()||b.getY()==target.getBlockY()+1)
            &&coreFrontierColumn(target)&&privateEditAllowed(b)&&!mine.protectRoute(b.getLocation());
    }
    private boolean coreFrontierColumn(Location p){
        if(!coreNavigationCell(p)||corePrivateBuffer(p)||p.getBlockY()+2>=p.getWorld().getMaxHeight())return false;
        Block foot=p.getBlock(),head=foot.getRelative(BlockFace.UP);
        Block floor=foot.getRelative(BlockFace.DOWN),roof=head.getRelative(BlockFace.UP);
        return com.holovin.vitia.runtime.DeepMineFrontier.cutFace(naturalTunnelStone(floor.getType()),
            naturalTunnelStone(roof.getType()),coreDryColumn(p),
            foot.getType().isAir()||foot.getType()==Material.TORCH||coreWall(foot.getType())||coreOre(foot.getType()),
            head.getType().isAir()||coreWall(head.getType())||coreOre(head.getType()))
            &&!protectedGround(p)&&!estateReserved(p)&&!farmArea(p,shelterSite);
    }
    private CoreOreTarget probeCoreFrontierCut(Backpack bag,Location from,Location to,Location eye){
        if(!coreFrontierColumn(to))return null;
        Block foot=to.getBlock();
        for(Block b:java.util.List.of(foot.getRelative(BlockFace.UP),foot)){
            if(!coreWall(b.getType())&&!coreOre(b.getType()))continue;
            var target=new CoreOreTarget(b,b.getType(),false,true);
            if(coreOreAt(bag,target,from,eye))return target;
        }
        return null;
    }
    private boolean coreFrontierLight;
    private long coreFrontierCuts;
    private String coreFrontierState="NOT_SAMPLED";
    private boolean observeCoreFrontier(Mannequin body,Backpack bag,
            java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt,int outbound){
        var here=body.getLocation();var w=here.getWorld();var origin=Cell.of(here);
        int depth=coreBranchDepth(here);
        if(!com.holovin.vitia.runtime.DeepMineFrontier.canAdvance(depth,outbound))return false;
        var end=mine.coreTerminalStand(shelterSite);
        double eyeHeight=body.getEyeLocation().getY()-here.getY();
        // Inspect only the bounded horizontal rays rooted at the end. Prefer
        // a real cut or ore over walking a fully open barren ray again.
        for(int[] d:DIRECTIONS){
            if(depth>0&&(here.getBlockX()-end.getBlockX()!=d[0]*depth||here.getBlockZ()-end.getBlockZ()!=d[1]*depth))continue;
            Location from=origin.at(w),first=null;boolean productive=false;
            for(int n=0;n<Math.min(outbound,com.holovin.vitia.runtime.DeepMineFrontier.LIMIT-depth);n++){
                var to=Cell.of(from.clone().add(d[0],0,d[1])).at(w);
                if(!coreFrontierColumn(to))break;
                if(first==null)first=to;
                var eye=from.clone().add(0,eyeHeight,0);
                if(probeCoreFrontierCut(bag,from,to,eye)!=null){productive=true;break;}
                if(!coreDeepAdjacent(from,to)||!coreNavigationEdge(w,Cell.of(from),Cell.of(to)))break;
                if(to.getBlock().getLightLevel()<8||probeCoreOreAt(bag,to,to.clone().add(0,eyeHeight,0),2)!=null){productive=true;break;}
                from=to;
            }
            if(!productive||first==null)continue;
            var cut=probeCoreFrontierCut(bag,here,first,body.getEyeLocation());
            if(cut!=null){
                coreWallTarget=cut;coreFrontierState="FRONTIER_CUT";return true;
            }
            if(!coreDeepAdjacent(here,first)||!coreNavigationEdge(w,origin,Cell.of(first)))continue;
            if(first.getBlock().getLightLevel()<8){
                if(homeLightSafe(body,bag,first.getBlock())){coreHomeLightTarget=first.getBlock();coreFrontierLight=true;
                    coreFrontierState="FRONTIER_LIGHT";return true;}
                continue;
            }
            var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
            if(identity==null)continue;
            var to=Cell.of(first);var edge=identity.edge(w.getUID(),origin.x(),origin.y(),origin.z(),to.x(),to.y(),to.z());
            String suffix=identity.world(w.getUID())+"."+edge.from()+"."+edge.to();
            if(!facts.containsKey("private.route.expedition."+suffix))continue;
            facts.put("private.route.mine."+suffix,new com.holovin.vitia.runtime.WorldModel.Observation(
                com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
            coreFrontierState="FRONTIER_ADVANCE";return true;
        }
        coreFrontierState="NO_SAFE_PRODUCTIVE_RAY";return false;
    }
    private CoreOreTarget probeCoreWall(Mannequin body,Backpack bag){
        return probeCoreWallAt(bag,body.getLocation(),body.getEyeLocation());
    }
    private CoreOreTarget probeCoreWallAt(Backpack bag,Location p,Location eye){
        World w=p.getWorld();
        if(p.getBlockY()>=w.getSeaLevel()-8)return null;
        for(BlockFace face:java.util.List.of(BlockFace.NORTH,BlockFace.EAST,BlockFace.SOUTH,BlockFace.WEST)){
            Block foot=p.getBlock().getRelative(face);
            if(!w.isChunkLoaded(foot.getX()>>4,foot.getZ()>>4))continue;
            Block head=foot.getRelative(BlockFace.UP),floor=foot.getRelative(BlockFace.DOWN);
            if(!floor.getType().isSolid()||floor.getType().hasGravity())continue;
            if(!(coreWall(foot.getType())||foot.isPassable())||!(coreWall(head.getType())||head.isPassable()))continue;
            for(Block b:java.util.List.of(head,foot)){
                if(!coreWall(b.getType()))continue;
                var target=new CoreOreTarget(b,b.getType());
                if(coreOreAt(bag,target,p,eye))return target;
            }
        }
        return null;
    }
    private com.holovin.vitia.runtime.CoreTaskExecutor.Port coreOrePort(Mannequin body,Backpack bag,CoreOreTarget target,java.util.function.BooleanSupplier permitted){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){
                if(!permitted.getAsBoolean()||!coreOreSafe(body,bag,target))return false;
                if(target.frontierCut()){
                    if(workshopIsland==null||expeditionReturning||!coreMineKit(bag))return false;
                    var route=coreWorkReturnRoute(body,workshopIsland);
                    if(!route.reachesShelter()||com.holovin.vitia.runtime.ExpeditionSafety.outboundAllowance(
                        body.getWorld().getTime(),route.steps().size(),true,coreLitMineReturnSteps(body.getLocation(),route))<=0)return false;
                }
                var b=target.block();
                var box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
                return !body.getBoundingBox().overlaps(box)&&body.getNearbyEntities(4,4,4).stream()
                    .noneMatch(e->e instanceof LivingEntity&&e.getBoundingBox().overlaps(box));
            }
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                var b=target.block(); var drops=new ArrayList<>(b.getDrops(bag.tool(Material.IRON_PICKAXE)));
                if(!safe()||drops.isEmpty()||!bag.useToolAll(Material.IRON_PICKAXE,drops))return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                b.setType(Material.AIR,true); coreMineEditBudget.record(System.nanoTime()); countMineEdit(); groundsEdited(b); body.swingMainHand();
                if(b.getType().isAir()&&target.passageRepair())corePassageRepairs++;
                if(b.getType().isAir()&&target.frontierCut())coreFrontierCuts++;
                return b.getType().isAir()?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
            }
            public void interrupt(){}
        };
    }
    private Block coreWheatTarget;
    private boolean coreWheatSafe(Mannequin body, Backpack bag, Block block){
        return org.bukkit.Bukkit.isPrimaryThread()&&body.isValid()&&!body.isDead()
            &&coreWheatAtEye(bag,block,body.getEyeLocation());
    }
    private boolean coreWheatAtEye(Backpack bag,Block block,Location eye){
        return block!=null&&eye.getWorld().equals(block.getWorld())
            &&block.getWorld().isChunkLoaded(block.getX()>>4,block.getZ()>>4)
            &&block.getType()==Material.WHEAT&&block.getBlockData() instanceof org.bukkit.block.data.Ageable age
            &&age.getAge()==age.getMaximumAge()&&bag.plainCapacity(Material.WHEAT)>0
            &&coreMatureCropAllowed(block)&&FarmingBrain.cropVisible(eye,block.getLocation());
    }
    private boolean coreMatureCropAllowed(Block block){
        var p=block.getLocation();
        if(shelterSite==null||!farmArea(p,shelterSite)||p.getBlockY()<=p.getWorld().getMinHeight()
                ||!p.getWorld().getWorldBorder().isInside(p.clone().add(.5,.5,.5))
                ||block.getRelative(0,-1,0).getType()!=Material.FARMLAND)return false;
        if(gardenEditAllowed(p))return true;
        // A mature plant can be reset on its existing farmland in the home
        // buffer. Never authorize terrain edits, reserved structures or paths.
        return Math.abs(p.getBlockX()-shelterSite.getBlockX())<=4&&Math.abs(p.getBlockZ()-shelterSite.getBlockZ())<=4
            &&!(p.getWorld().equals(home.getWorld())&&Math.abs(p.getBlockX()-home.getBlockX())<=1&&Math.abs(p.getBlockZ()-home.getBlockZ())<=1)
            &&(activeWoodwork==null||!activeWoodwork.ownsSupport(p))&&!annexReserved(p)
            &&(pen==null||!pen.protects(p,shelterSite))&&(mine==null||!mine.protectRoute(p))
            &&(workshopIsland==null||!workshopIsland.upperReserved(p))&&!estateReserved(p);
    }
    // A work route is only a hint to Intelligence; every step and transaction
    // remains independently authorized against the live Paper snapshot.
    private void observeWorkApproach(Mannequin body,String domain,java.util.List<Location> targets,
            java.util.function.Predicate<Location> ready,java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt){
        var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
        var here=body.getLocation();var world=here.getWorld();var origin=Cell.of(here);
        if(identity==null||!centered(here,origin))return;
        var local=targets.stream().filter(t->world.equals(t.getWorld())&&here.distanceSquared(t)<=24*24).toList();
        if(local.isEmpty())return;
        for(var to:com.holovin.vitia.runtime.FoodApproach.workHops(origin,
                from->coreNavigationNeighbors(world,from),stand->{
                    var pos=stand.at(world);
                    return local.stream().anyMatch(t->pos.distanceSquared(t)<=16)&&ready.test(pos);
                },stand->local.stream().mapToInt(t->Math.max(0,Math.abs(stand.x()-t.getBlockX())
                    +Math.abs(stand.y()-t.getBlockY())+Math.abs(stand.z()-t.getBlockZ())-2)).min().orElse(0))){
            var edge=identity.edge(world.getUID(),origin.x(),origin.y(),origin.z(),to.x(),to.y(),to.z());
            facts.put("private.route."+domain+"."+identity.world(world.getUID())+"."+edge.from()+"."+edge.to(),
                new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
        }
    }

    private void observeProductiveApproaches(Mannequin body,Backpack bag,
            java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt){
        double eyeHeight=body.getEyeLocation().getY()-body.getLocation().getY();
        if(Boolean.getBoolean("vitia.task.execute")&&coreWheatTarget==null&&corePlantTarget==null&&activeFarming!=null&&bag.plainCapacity(Material.WHEAT)>0){
            var crops=activeFarming.coreRipeWheat(shelterSite,sampledAt);
            observeWorkApproach(body,"maintenance",crops,pos->crops.stream().anyMatch(crop->
                pos.getWorld().equals(crop.getWorld())&&pos.distanceSquared(crop.clone().add(.5,0,.5))<=25
                &&crop.getWorld().isChunkLoaded(crop.getBlockX()>>4,crop.getBlockZ()>>4)
                &&coreWheatAtEye(bag,crop.getBlock(),pos.clone().add(0,eyeHeight,0))),facts,sampledAt);
        }
        if(Boolean.getBoolean("vitia.task.execute")&&corePlantTarget==null&&coreWheatTarget==null&&activeFarming!=null&&bag.count(Material.WHEAT_SEEDS)>0){
            var bare=activeFarming.coreBareWheat(shelterSite,sampledAt);
            observeWorkApproach(body,"maintenance",bare,pos->bare.stream().anyMatch(plot->
                pos.getWorld().equals(plot.getWorld())&&pos.distanceSquared(plot)<=16
                &&plot.getWorld().isChunkLoaded(plot.getBlockX()>>4,plot.getBlockZ()>>4)
                &&corePlantAtEye(bag,plot.getBlock(),pos.clone().add(0,eyeHeight,0))),facts,sampledAt);
        }
        if(Boolean.getBoolean("vitia.task.execute")&&corePlacementTarget==null&&repair!=null){
            var targets=repair.corePlacementTargets(body.getWorld(),bag,shelterSite);
            observeWorkApproach(body,"build",targets,pos->repair.corePlacementReach(body,this,bag,shelterSite,pos,
                pos.clone().add(0,eyeHeight,0)),facts,sampledAt);
        }
        if(Boolean.getBoolean("vitia.craft.execute")&&shelterSite!=null&&workshopIsland!=null
                &&workshopIsland.complete()&&installedWorkbench()&&bag.count(Material.IRON_PICKAXE)==0&&bag.count(Material.IRON_INGOT)>=3
                &&bag.count(Material.STICK)>=2&&bag.plainCapacity(Material.IRON_PICKAXE)>0
                &&shadowWorkbench(body)!=com.holovin.vitia.runtime.WorldModel.Truth.PRESENT){
            observeWorkApproach(body,"craft",java.util.List.of(shelterSite),
                pos->pos.distanceSquared(shelterSite)<=.12&&canStand(pos),facts,sampledAt);
        }
        if(Boolean.getBoolean("vitia.storage.execute")&&Boolean.getBoolean("vitia.craft.execute")){
            for(var material:java.util.List.of(Material.IRON_INGOT,Material.STICK,Material.BAMBOO)){
                if(corePickDurability(bag)>=72||material==Material.BAMBOO&&bag.count(Material.STICK)>=2)continue;
                int count=material==Material.IRON_INGOT?3:material==Material.BAMBOO?4:2;
                if(bag.count(material)>=count||bag.plainCapacity(material)<count)continue;
                var supplies=storage.coreRecipeTargets(shelterSite,bag,material,count);
                if(supplies.stream().noneMatch(t->storage.coreRecipeReach(this,bag,t,body.getLocation(),body.getEyeLocation(),material,count)))
                    observeWorkApproach(body,"craft",supplies,pos->supplies.stream().anyMatch(t->
                        storage.coreRecipeReach(this,bag,t,pos,pos.clone().add(0,eyeHeight,0),material,count)),facts,sampledAt);
            }
            var targets=storage.coreSurplusTargets(shelterSite,bag);
            if(targets.stream().noneMatch(t->storage.coreSurplusReach(this,bag,t,body.getLocation(),body.getEyeLocation())))
                observeWorkApproach(body,"store",targets,pos->targets.stream().anyMatch(t->
                    storage.coreSurplusReach(this,bag,t,pos,pos.clone().add(0,eyeHeight,0))),facts,sampledAt);
        }
    }

    private String lastCoreFoodApproach="NOT_SAMPLED";
    private int lastCoreRipeCandidates,lastCoreEligibleCrops;
    // Publish only the first reversible edge toward a loaded, usable food prerequisite.
    private void observeFoodApproach(Mannequin body,Backpack bag,java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt,java.util.List<Location> stockTargets,boolean harvestEnabled,boolean stockNear,boolean foodDoorWindow){
        var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
        var here=body.getLocation();var world=body.getWorld();var origin=Cell.of(here);
        if(workshopIsland!=null&&(workshopIsland.inside(here)||isHomeDoorCell(here))||bag.count(Material.WHEAT)>=3)
            facts.put(com.holovin.vitia.runtime.FoodAccess.CONSTRAINED,
                new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
        if(identity==null||!centered(here,origin)||bag.foodReserve()>=coreProvisionTarget(bag)||bag.plainCapacity(Material.BREAD)<=0)return;
        boolean ingredients=bag.count(Material.WHEAT)>=3;
        if(!ingredients&&(coreWheatTarget!=null||stockNear||bag.plainCapacity(Material.WHEAT)<=0))return;
        if(!ingredients&&!harvestEnabled&&stockTargets.isEmpty())return;
        if(ingredients&&((localWorkCell(here)&&emergencyBreadTable(body,bag)!=null)||shadowWorkbench(body)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT))return;
        double eyeHeight=body.getEyeLocation().getY()-here.getY();
        var observedCrops=ingredients||!harvestEnabled||activeFarming==null?java.util.List.<Location>of():activeFarming.coreRipeWheat(shelterSite,sampledAt);
        var targets=observedCrops.stream().filter(p->world.equals(p.getWorld())&&world.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)
                &&p.getBlock().getType()==Material.WHEAT&&p.getBlock().getBlockData() instanceof org.bukkit.block.data.Ageable age
                &&age.getAge()==age.getMaximumAge()&&coreMatureCropAllowed(p.getBlock())).toList();
        lastCoreRipeCandidates=observedCrops.size();lastCoreEligibleCrops=targets.size();
        java.util.function.ToIntFunction<Cell> hint=stand->{
            if(ingredients||(targets.isEmpty()&&stockTargets.isEmpty()))return shelterSite!=null&&world.equals(shelterSite.getWorld())
                ?Math.abs(stand.x()-shelterSite.getBlockX())+Math.abs(stand.y()-shelterSite.getBlockY())+Math.abs(stand.z()-shelterSite.getBlockZ()):0;
            int nearest=Integer.MAX_VALUE;
            for(var crop:targets)if(world.equals(crop.getWorld()))nearest=Math.min(nearest,
                Math.abs(stand.x()-crop.getBlockX())+Math.abs(stand.y()-crop.getBlockY())+Math.abs(stand.z()-crop.getBlockZ()));
            for(var chest:stockTargets)if(world.equals(chest.getWorld()))nearest=Math.min(nearest,
                Math.abs(stand.x()-chest.getBlockX())+Math.abs(stand.y()-chest.getBlockY())+Math.abs(stand.z()-chest.getBlockZ()));
            return nearest==Integer.MAX_VALUE?0:Math.max(0,nearest-1);
        };
        boolean constrained=ingredients||!observedCrops.isEmpty()||!stockTargets.isEmpty()
            ||workshopIsland!=null&&(workshopIsland.inside(here)||isHomeDoorCell(here));
        if(constrained)facts.put(com.holovin.vitia.runtime.FoodAccess.CONSTRAINED,
            new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
        var hop=com.holovin.vitia.runtime.FoodApproach.progressHop(origin,from->coreNavigationNeighbors(world,from),stand->{
            var pos=stand.at(world);
            var eye=pos.clone().add(0,eyeHeight,0);
            if(ingredients){
                if(shelterSite!=null&&world.equals(shelterSite.getWorld())&&pos.distanceSquared(shelterSite)<=.12
                    &&workshopIsland!=null&&workshopIsland.complete()
                    &&world.isChunkLoaded((stand.x()+1)>>4,stand.z()>>4)&&installedWorkbench())return true;
                return localWorkCell(pos)&&emergencyBreadTableAt(body,bag,pos,eye)!=null;
            }
            for(var chest:stockTargets)if(storage.coreWheatStockReach(this,bag,chest,pos,eye))return true;
            if(!harvestEnabled)return false;
            // Match the live harvest probe for observed crops, including stands two blocks away.
            // Known targets avoid expanding every search node into a 147-block scan.
            for(var crop:targets)if(world.equals(crop.getWorld())
                    &&coreWheatStandReach(stand.x(),stand.y(),stand.z(),crop.getBlockX(),crop.getBlockY(),crop.getBlockZ())
                    &&world.isChunkLoaded(crop.getBlockX()>>4,crop.getBlockZ()>>4)
                    &&coreWheatAtEye(bag,crop.getBlock(),eye))return true;
            if(!targets.isEmpty()&&hint.applyAsInt(stand)>4)return false;
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)for(int dy=-1;dy<=1;dy++){
                int x=stand.x()+dx,y=stand.y()+dy,z=stand.z()+dz;
                if(y<world.getMinHeight()||y>=world.getMaxHeight()||!world.isChunkLoaded(x>>4,z>>4))continue;
                if(coreWheatAtEye(bag,world.getBlockAt(x,y,z),eye))return true;
            }
            return false;
        },hint);
        lastCoreFoodApproach=hop.isPresent()?"TARGET_ROUTE":ingredients?"NO_VERIFIED_WORKBENCH_ROUTE":
            !observedCrops.isEmpty()&&targets.isEmpty()?"NO_AUTHORIZED_CROP":!targets.isEmpty()?"NO_VERIFIED_CROP_STAND":
            !stockTargets.isEmpty()?"NO_VERIFIED_STOCK_STAND":"NO_OBSERVED_FOOD_TARGET";
        // Closed owned doorway is a prerequisite, not a walkable edge. Only
        // approach a verified stand on the correct side, then resample after opening.
        if(hop.isEmpty()&&foodDoorWindow&&workshopIsland!=null&&doorPair()&&!homeDoorOpen()
                &&workshopIsland.secureShelter()){
            boolean inside=workshopIsland.inside(here);
            if(com.holovin.vitia.runtime.FoodAccess.doorNeeded(ingredients,inside,!targets.isEmpty()||!stockTargets.isEmpty(),installedWorkbench())){
                java.util.function.Predicate<Cell> doorstep=stand->inside?homeInsideDoorstep(stand,workshopIsland):homeDoorstep(stand,workshopIsland);
                if(doorstep.test(origin)){
                    if(homeDoorActionSafe(body,workshopIsland,true,true)
                            &&(!inside||departureRetryAllowed(origin,sampledAt))){
                        coreHomeDoorTarget=true;coreFoodDoorTarget=true;lastCoreFoodApproach="FOOD_DOOR_READY";
                    }else lastCoreFoodApproach="FOOD_DOOR_REFUSED";
                }else{
                    var door=Cell.of(homeDoor);
                    hop=com.holovin.vitia.runtime.FoodApproach.progressHop(origin,from->coreNavigationNeighbors(world,from),doorstep,
                        stand->Math.abs(stand.x()-door.x())+Math.abs(stand.y()-door.y())+Math.abs(stand.z()-door.z()));
                    if(hop.isPresent())lastCoreFoodApproach="FOOD_DOOR_APPROACH";
                }
            }
        }
        hop.ifPresent(to->{
            var edge=identity.edge(world.getUID(),origin.x(),origin.y(),origin.z(),to.x(),to.y(),to.z());
            facts.put("private.route.food."+identity.world(world.getUID())+"."+edge.from()+"."+edge.to(),
                new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
        });
    }
    // Use the physical Core graph, not the legacy mine commute/commitment.
    private String lastCoreMineApproach="NOT_SAMPLED";
    private String coreMineMouth="NOT_SAMPLED";
    private long corePassageRepairs;
    private int coreReturnSteps=-1,coreMineMaxStep=-1,coreReturnLitMineSteps;
    private boolean coreReturnExtended;
    private long coreMineRetryAt;
    private final com.holovin.vitia.runtime.MineProbeHistory coreMineProbes=new com.holovin.vitia.runtime.MineProbeHistory();
    private String coreDeepestMineEdge="NOT_SAMPLED";
    private long coreMineNoJobSince,coreMineProbeCompletions;
    private String coreMineStandReason(Location p){
        if(p==null||shelterSite==null||!p.getWorld().equals(shelterSite.getWorld()))return "WORLD_OR_HOME";
        var w=p.getWorld();int y=p.getBlockY();
        if(!coreMineEnvelope(p))return "OUTSIDE_WORK_RADIUS";
        if(y<=w.getMinHeight()||y+2>=w.getMaxHeight())return "HEIGHT_LIMIT";
        if(!w.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))return "CHUNK_UNLOADED";
        if(!w.getWorldBorder().isInside(p))return "WORLD_BORDER";
        if(corePrivateBuffer(p)&&!coreMineTransit(p))return "PRIVATE_SITE_STRUCTURE_OR_BUFFER";
        if(!coreDryColumn(p))return "FLUID";
        if(!solidFooting(p.clone().add(0,-1,0).getBlock()))return "UNSUPPORTED_FLOOR";
        if(!canStand(p))return "BLOCKED_HEADROOM";
        if(coreDoorOrGate(p))return "CLOSED_OR_UNMANAGED_DOOR";
        return "CLEAR";
    }
    private String coreMinePrivacy(){
        Location entry=mine==null?null:mine.entrance(shelterSite);
        if(entry==null)return "NO_REGISTERED_MOUTH";
        if(!corePrivateBuffer(entry))return "OUTSIDE_BUFFER";
        return (coreMineTransit(entry)?"REGISTERED_TRANSIT":"PROTECTED_GEOMETRY_OR_LEDGER")
            +"_OVERLAPS_"+pirateLedger.secrets.mineBufferOverlaps(entry);
    }
    private boolean coreMineStand(Location p){return coreMineStandReason(p).equals("CLEAR");}

    // One exact natural obstruction on an existing registered shaft cell.
    // The usual route-protection veto remains for every other edit. Do not
    // remove floors, chest/door blocks, crops, private-site buffers or roofs.
    private boolean corePassageRepairAllowed(Block b,Location stand){
        if(mine==null||shelterSite==null||!coreMineStand(stand)||!coreWall(b.getType())
                ||!stand.getWorld().equals(b.getWorld())||!mineEditAllowed(b)
                ||linkProtected(b,false)||estateReserved(b.getLocation())||farmArea(b.getLocation(),shelterSite)
                ||corePrivateBuffer(b.getLocation())||!coreNavigationCell(b.getLocation().add(.5,0,.5)))return false;
        for(var next:mine.coreMineStands(shelterSite,stand)){
            var cell=Cell.of(next);var from=Cell.of(stand);
            if(Math.abs(cell.x()-from.x())+Math.abs(cell.z()-from.z())!=1||Math.abs(cell.y()-from.y())>1
                    ||cell.x()!=b.getX()||cell.z()!=b.getZ()||!coreNavigationCell(next)
                    ||!coreMineEnvelope(next)||!coreDryColumn(next)
                    ||!solidFooting(next.clone().add(0,-1,0).getBlock())
                    ||next.clone().add(0,-1,0).getBlock().getType().hasGravity())continue;
            // A descending edge additionally needs clearance above the lower
            // stand. This is not permission to excavate a new tunnel.
            int h=b.getY()-cell.y();
            String edge=coreNavigationEdgeReason(stand.getWorld(),from,cell);
            if(com.holovin.vitia.runtime.MineApproach.repairClearance(h,cell.y()<from.y(),
                    !canStand(next),edge))return true;
        }
        return false;
    }
    private CoreOreTarget probeCorePassageRepair(Backpack bag,Location stand,Location eye){
        if(mine==null||!coreMineStand(stand))return null;
        var from=Cell.of(stand);
        for(var next:mine.coreMineStands(shelterSite,stand)){
            var cell=Cell.of(next);
            if(Math.abs(cell.x()-from.x())+Math.abs(cell.z()-from.z())!=1||Math.abs(cell.y()-from.y())>1)continue;
            if(!coreNavigationCell(next))continue;
            for(int h=2;h>=0;h--){
                if(cell.y()+h>=stand.getWorld().getMaxHeight())continue;
                Block b=next.clone().add(0,h,0).getBlock();
                var target=new CoreOreTarget(b,b.getType(),true);
                if(coreWall(b.getType())&&coreOreAt(bag,target,stand,eye))return target;
            }
        }
        return null;
    }
    private boolean coreMineEntranceReady(Location entry){
        if(mine==null||entry==null||!coreMineStand(entry))return false;
        var prefix=mine.coreMineStands(shelterSite,entry);
        return prefix.size()>1&&Cell.of(prefix.getFirst()).equals(Cell.of(entry))
            &&coreMineStand(prefix.get(1))&&coreNavigationEdge(entry.getWorld(),Cell.of(entry),Cell.of(prefix.get(1)));
    }
    private boolean coreMineDeparturePossible(Location entry,Mannequin body,Backpack bag){
        if(coreMineEntranceReady(entry))return true;
        if(!mine.coreEntranceRegistration(shelterSite).equals("REGISTERED"))return false;
        // A known exterior prerequisite can reopen an otherwise blocked mouth.
        // Actual departure still requires the live owned door and return proof.
        var w=entry.getWorld();double eyeHeight=body.getEyeLocation().getY()-body.getLocation().getY();
        var prefix=mine.coreMineStands(shelterSite,entry);
        for(int i=0;i<Math.min(prefix.size(),4);i++){
            var p=prefix.get(i);
            if(i+1<prefix.size()&&coreMineStand(p)&&coreNavigationEdge(w,Cell.of(p),Cell.of(prefix.get(i+1))))return true;
            for(int[] d:DIRECTIONS)for(int dy=-1;dy<=1;dy++){
                var stand=Cell.of(p.clone().add(d[0],dy,d[1])).at(w);
                if(coreMineStand(stand)&&probeCorePassageRepair(bag,stand,stand.clone().add(0,eyeHeight,0))!=null)return true;
            }
        }
        return false;
    }
    private void observeMineApproach(Mannequin body,Backpack bag,java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt){
        var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
        var here=body.getLocation();var world=here.getWorld();var origin=Cell.of(here);
        lastCoreMineApproach="CONTEXT_UNAVAILABLE";
        if(identity==null||mine==null||shelterSite==null||!centered(here,origin)||!coreMineKit(bag)
                ||!world.equals(shelterSite.getWorld()))return;
        if(sampledAt<coreMineRetryAt){lastCoreMineApproach="EXHAUSTED_SHIFT_COOLDOWN";return;}
        if(!coreMineEditBudget.available(System.nanoTime())){lastCoreMineApproach="EDIT_WINDOW_WAIT";return;}
        var entry=mine.entrance(shelterSite);
        coreMineMouth=mine.coreEntranceRegistration(shelterSite);
        if(!coreMineMouth.equals("REGISTERED")||entry==null){lastCoreMineApproach=coreMineMouth;return;}
        coreMineMouth=coreMineStandReason(entry);
        // Keep the original ordered candidates, including blocked cells.
        // Validate every edge through the same admission graph. Do not assume
        // a contiguous list of filtered stands is a contiguous staircase.
        var stands=mine.coreMineStands(shelterSite,here);
        var cells=mine.coreMinePrefix(shelterSite,here).stream().map(Cell::of).toList();
        double eyeHeight=body.getEyeLocation().getY()-here.getY();
        var immediateRepair=probeCorePassageRepair(bag,here,body.getEyeLocation());
        var immediateWall=probeCoreWall(body,bag);
        var ore=new java.util.LinkedHashSet<Cell>();
        var repairs=new java.util.LinkedHashSet<Cell>();
        var walls=new java.util.LinkedHashSet<Cell>();
        if(immediateRepair!=null)repairs.add(origin);
        if(immediateWall!=null)walls.add(origin);
        int outbound=com.holovin.vitia.runtime.ExpeditionSafety.outboundAllowance(world.getTime(),coreReturnSteps,coreReturnExtended,coreReturnLitMineSteps);
        if(coreBranchDepth(here)>=0&&observeCoreFrontier(body,bag,facts,sampledAt,outbound)){
            lastCoreMineApproach=coreFrontierState;return;
        }
        var candidates=new java.util.LinkedHashSet<Cell>();
        // Sample actual registered steps and already open lit side recesses.
        // Never load chunks or infer ore from unobserved solid rock.
        for(var p:stands){
            var cell=Cell.of(p);
            if(Math.abs(cell.x()-origin.x())+Math.abs(cell.z()-origin.z())>outbound+1||!coreMineStand(p))continue;
            candidates.add(cell);
            for(var side:coreNavigationNeighbors(world,cell)){
                var q=side.at(world);
                if(mine.coreRegisteredSideStand(shelterSite,q)&&coreMineSideWork(q))candidates.add(side);
            }
        }
        for(var p:mine.coreMappedWorkStands(shelterSite,here)){
            var cell=Cell.of(p);
            if(Math.abs(cell.x()-origin.x())+Math.abs(cell.z()-origin.z())<=outbound&&coreMineSideWork(p))
                candidates.add(cell);
        }
        // A Manhattan lower bound is not authorization, only a cheap scan
        // limit; the bounded search below must still find a reversible route.
        for(var cell:candidates){
            if(Math.abs(cell.x()-origin.x())+Math.abs(cell.z()-origin.z())>outbound)continue;
            var p=cell.at(world);var eye=p.clone().add(0,eyeHeight,0);
            if(!cell.equals(origin)&&probeCoreOreAt(bag,p,eye,2)!=null)ore.add(cell);
            if(!cell.equals(origin)&&probeCoreWallAt(bag,p,eye)!=null)walls.add(cell);
        }
        for(var p:stands){
            String reason=coreMineStandReason(p);
            boolean repairable=reason.equals("BLOCKED_HEADROOM")
                ||reason.equals("CLEAR")&&coreWall(p.clone().add(0,2,0).getBlock().getType());
            if(!repairable)continue;
            for(int[] d:DIRECTIONS)for(int dy=-1;dy<=1;dy++){
                var stand=Cell.of(p.clone().add(d[0],dy,d[1])).at(world);var c=Cell.of(stand);
                if(Math.abs(c.x()-origin.x())+Math.abs(c.z()-origin.z())>outbound)continue;
                if(coreMineStand(stand)&&probeCorePassageRepair(bag,stand,stand.clone().add(0,eyeHeight,0))!=null)
                    repairs.add(c);
            }
        }
        var plan=com.holovin.vitia.runtime.MineApproach.productivePlan(origin,Cell.of(entry),cells,ore,repairs,walls,
            from->coreNavigationNeighbors(world,from).stream().filter(to->coreMineStand(to.at(world)))
                .filter(to->!coreReturnExtended||coreAdjacentShaft(from.at(world),to.at(world))||coreReturnSteps<com.holovin.vitia.runtime.ExpeditionSafety.MAX_STEPS&&from.equals(origin)&&coreWorkEdgeBudget(from.at(world),to.at(world),coreReturnSteps,true,coreReturnLitMineSteps)).toList(),
            (from,to)->Math.abs(from.x()-to.x())+Math.abs(from.y()-to.y())+Math.abs(from.z()-to.z()),outbound);
        if(plan.status()==com.holovin.vitia.runtime.MineApproach.Status.AT_REPAIR)coreWallTarget=immediateRepair;
        if(plan.status()==com.holovin.vitia.runtime.MineApproach.Status.AT_WALL)coreWallTarget=immediateWall;
        int step=mine.coreRegisteredStep(shelterSite,here);
        var nextStand=mine.coreNextRegisteredStand(shelterSite,here);
        String next=nextStand==null?"NO_NEXT_REGISTERED_STEP":coreMineStandReason(nextStand)+"/"
            +coreNavigationEdgeReason(world,origin,Cell.of(nextStand));
        coreMineProbes.observe(step,"ore/repair/wall="+ore.size()+"/"+repairs.size()+"/"+walls.size()
            +" step="+step+" next="+next+" return="+coreReturnSteps+" outbound="+outbound+" tick="+world.getTime()+" decision="+plan.status());
        lastCoreMineApproach=plan.status().name();
        // Do not repeatedly leave home for a shaft with no provable next
        // work. Retreat using the existing home-return authority and resample.
        if(plan.hop().isEmpty()&&coreWallTarget==null&&(step>=0||coreBranchDepth(here)>0)&&coreMineEditBudget.available(System.nanoTime())
                &&plan.status()!=com.holovin.vitia.runtime.MineApproach.Status.AT_ORE){
            expeditionReturning=true;
            coreMineRetryAt=sampledAt+60_000;
        }
        plan.hop().ifPresent(to->{
            var edge=identity.edge(world.getUID(),origin.x(),origin.y(),origin.z(),to.x(),to.y(),to.z());
            String suffix=identity.world(world.getUID())+"."+edge.from()+"."+edge.to();
            if(!facts.containsKey("private.route.expedition."+suffix)){lastCoreMineApproach="NO_RETURN_PROOF";return;}
            facts.put("private.route.mine."+suffix,
                new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
        });
    }
    // A reachable owned/natural timber target has already passed Woodwork checks.
    // Route to its actual work stand, not an arbitrary log or distant coordinate.
    private void observeTimberApproach(Mannequin body,Location stand,java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt){
        var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
        var here=body.getLocation();var world=here.getWorld();var origin=Cell.of(here);
        if(identity==null||!centered(here,origin)||!world.equals(stand.getWorld())||here.distanceSquared(stand)>12*12)return;
        var target=Cell.of(stand);
        for(var to:com.holovin.vitia.runtime.FoodApproach.directedHops(origin,from->coreNavigationNeighbors(world,from),target::equals,
                from->Math.abs(from.x()-target.x())+Math.abs(from.y()-target.y())+Math.abs(from.z()-target.z()))){
            var edge=identity.edge(world.getUID(),origin.x(),origin.y(),origin.z(),to.x(),to.y(),to.z());
            facts.put("private.route.timber."+identity.world(world.getUID())+"."+edge.from()+"."+edge.to(),
                new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
        }
    }
    // A return is a bounded route to an actual secure interior; never open a door,
    // load chunks, traverse dark cells at night or turn a heuristic into authority.
    private Block coreHomeLightTarget;
    private final com.holovin.vitia.runtime.EmergencyReturn<Cell> emergencyReturn=new com.holovin.vitia.runtime.EmergencyReturn<>();
    private final com.holovin.vitia.runtime.EmergencyReturn<Cell> temporaryReturn=new com.holovin.vitia.runtime.EmergencyReturn<>();
    private Cell temporaryHoldTarget;
    private int temporaryBlockedHint;
    private java.util.UUID emergencyReturnWorld;
    private Cell emergencyReturnHome;
    private com.holovin.vitia.runtime.EmergencyReturn.LightPermit<Cell> emergencyLight;
    private String emergencyReturnState="IDLE";
    private int emergencyLights;

    private Boolean coreHomeDoorTarget;
    private Cell lastDepartureDoorCell;
    private long lastDepartureDoorAt;
    private int coreDepartureDoorSuppressed;
    private boolean departureRetryAllowed(Cell cell,long now){
        boolean allowed=com.holovin.vitia.runtime.DeparturePolicy.retry(lastDepartureDoorCell,cell,lastDepartureDoorAt,now);
        if(!allowed)coreDepartureDoorSuppressed++;
        return allowed;
    }

    private boolean coreFoodDoorTarget,coreActiveFoodDoor,coreWorkDoorTarget,coreActiveWorkDoor;
    private int coreHomeLights,coreHomeDoorChanges,corePicksRenewed,coreMineVerified,coreHarvestVerified,corePlantVerified;
    private long coreMineArrivals,coreOreVerified,coreExcavationVerified;
    private boolean homeDoorOpen(){
        return doorPair()&&((Door)homeDoor.getBlock().getBlockData()).isOpen()
            &&((Door)homeDoor.getBlock().getRelative(0,1,0).getBlockData()).isOpen();
    }
    private boolean homeDoorstep(Cell stand,IslandBuilder island){
        if(!doorPair())return false;
        World world=homeDoor.getWorld();var door=Cell.of(homeDoor);
        int dx=door.x()-stand.x(),dz=door.z()-stand.z();
        if(stand.y()!=door.y()||Math.abs(dx)+Math.abs(dz)!=1||island.inside(stand.at(world)))return false;
        var inside=new Cell(door.x()+dx,door.y(),door.z()+dz).at(world);
        return island.inside(inside)&&coreNavigationCell(inside)&&coreDryColumn(inside)&&canStand(inside);
    }
    private boolean homeInsideDoorstep(Cell stand,IslandBuilder island){
        if(!doorPair())return false;
        var door=Cell.of(homeDoor);
        int dx=door.x()-stand.x(),dz=door.z()-stand.z();
        var outside=new Cell(door.x()+dx,door.y(),door.z()+dz);
        var p=outside.at(homeDoor.getWorld());
        return stand.y()==door.y()&&Math.abs(dx)+Math.abs(dz)==1&&island.inside(stand.at(homeDoor.getWorld()))
            &&homeDoorstep(outside,island)&&coreNavigationCell(p)&&canStand(p)&&coreDryColumn(p);
    }
    private boolean homeDoorActionSafe(Mannequin body,IslandBuilder island,boolean open){
        return homeDoorActionSafe(body,island,open,false);
    }
    private boolean homeDoorActionSafe(Mannequin body,IslandBuilder island,boolean open,boolean foodAccess){
        if(!doorPair()||!island.secureShelter()||!body.getWorld().equals(homeDoor.getWorld())
                ||homeDoorOpen()==open||body.getLocation().distanceSquared(homeDoor)>2.25
                ||!canStand(body.getLocation())||!coreDryColumn(body.getLocation())
                ||!open&&!island.inside(body.getLocation()))return false;
        if(open&&!homeDoorstep(Cell.of(body.getLocation()),island)
                &&!(foodAccess&&homeInsideDoorstep(Cell.of(body.getLocation()),island)))return false;
        if(!coreDaylight(body.getWorld().getTime())&&body.getLocation().getBlock().getLightLevel()<8)return false;
        var lower=(Door)homeDoor.getBlock().getBlockData();
        var upper=(Door)homeDoor.getBlock().getRelative(0,1,0).getBlockData();
        if(lower.isPowered()||upper.isPowered()||lower.isOpen()!=upper.isOpen())return false;
        int x=homeDoor.getBlockX(),y=homeDoor.getBlockY(),z=homeDoor.getBlockZ();
        var box=new BoundingBox(x,y,z,x+1,y+2,z+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getWorld().getNearbyEntities(homeDoor.clone().add(0,.5,0),2,2,2)){
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return false;
            if(e instanceof org.bukkit.entity.Player player&&player.getGameMode()!=org.bukkit.GameMode.SPECTATOR
                    &&player.getLocation().distanceSquared(homeDoor)<=4)return false;
        }
        // Only the identified owned wooden door, never a remote door or gate.
        var delta=homeDoor.clone().add(0,.8,0).toVector().subtract(body.getEyeLocation().toVector());
        if(delta.lengthSquared()>9||delta.lengthSquared()<.001)return false;
        var hit=body.getWorld().rayTraceBlocks(body.getEyeLocation(),delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit==null||managedDoorPart(hit.getHitBlock());
    }
    private boolean homeLightSafe(Mannequin body,Backpack bag,Block block){
        return homeLightSafe(body,bag,block,null);
    }
    private static boolean naturalTunnelStone(Material m){
        return switch(m){case STONE,DEEPSLATE,GRANITE,DIORITE,ANDESITE,TUFF -> true;default -> false;};
    }
    private boolean naturalTunnelCell(Location p){
        if(!coreNavigationCell(p)||!coreDryColumn(p)||!canStand(p)
                ||p.getBlockY()+3>=p.getWorld().getMaxHeight()
                ||!naturalTunnelStone(p.clone().add(0,-1,0).getBlock().getType()))return false;
        for(int dy=2;dy<=3;dy++){
            var b=p.clone().add(0,dy,0).getBlock();
            if(naturalTunnelStone(b.getType()))return true;
            if(!b.getType().isAir())return false;
        }
        return false;
    }
    private boolean temporaryTunnelAlcove(World w,Cell cell){
        var p=cell.at(w);
        if(!naturalTunnelCell(p)||p.getBlock().getLightLevel()<8
                ||!naturalTunnelStone(p.clone().add(0,2,0).getBlock().getType()))return false;
        var exits=coreNavigationNeighbors(w,cell);
        if(exits.size()!=1)return false;
        var exit=exits.getFirst();
        for(int[] d:DIRECTIONS){
            if(cell.x()+d[0]==exit.x()&&cell.z()+d[1]==exit.z())continue;
            var wall=p.clone().add(d[0],0,d[1]);
            if(!w.isChunkLoaded(wall.getBlockX()>>4,wall.getBlockZ()>>4)
                    ||!naturalTunnelStone(wall.getBlock().getType())
                    ||!naturalTunnelStone(wall.clone().add(0,1,0).getBlock().getType()))return false;
        }
        return true;
    }
    private boolean emergencyLightSafe(Mannequin body,Block block,
            com.holovin.vitia.runtime.EmergencyReturn.LightPermit<Cell> permit){
        if(permit==null||block==null||shelterSite==null||!expeditionReturning)return false;
        var here=body.getLocation();var w=here.getWorld();var p=block.getLocation().add(.5,0,.5);
        var origin=Cell.of(here);var next=permit.next();var target=Cell.of(p);
        if(!w.equals(shelterSite.getWorld())||!w.equals(block.getWorld())||!centered(here,origin)
                ||!coreReturnEnvelope(here)||!coreReturnEnvelope(p)
                ||!w.getUID().equals(emergencyReturnWorld)||!Cell.of(homeDoor!=null&&w.equals(homeDoor.getWorld())?homeDoor:shelterSite).equals(emergencyReturnHome)
                ||!coreNavigationCell(p))return false;
        // Exact reversible return edge, with a reachable natural support near both ends.
        boolean authorized=privateEditAllowed(block)&&naturalTunnelCell(here)&&naturalTunnelCell(p)
            &&(target.equals(next)||coreNavigationEdge(w,origin,target))
            &&p.distanceSquared(next.at(w))<=4
            &&w.getPlayers().stream().noneMatch(player->player.getLocation().distanceSquared(p)<=16);
        boolean reversible=coreNavigationEdge(w,origin,next);
        return permit.valid(origin,target,System.currentTimeMillis(),true,reversible,
            reversible&&(here.getBlock().getLightLevel()<8||next.at(w).getBlock().getLightLevel()<8),authorized);
    }
    private boolean coreMineLightSafe(Mannequin body,Backpack bag,Location p){
        if(mine==null||expeditionReturning||!coreMineKit(bag)||bag.count(Material.TORCH)<=6
                ||!coreMineStand(p)||!naturalTunnelCell(p)||protectedGround(p)||farmArea(p,shelterSite)
                ||estateReserved(p)||!coreDaylight(p.getWorld().getTime())
                ||!coreNavigationEdge(p.getWorld(),Cell.of(body.getLocation()),Cell.of(p)))return false;
        // A registered shaft stand, exact reversible edge and a current
        // complete return proof. Never use a remembered route as authorization.
        boolean branch=coreBranchStand(p)&&coreDeepAdjacent(body.getLocation(),p)
            &&coreBranchDepth(p)==coreBranchDepth(body.getLocation())+1&&privateEditAllowed(p.getBlock());
        if(workshopIsland==null||!branch&&(!mine.protectRoute(p)
                ||mine.coreMineStands(shelterSite,body.getLocation()).stream().noneMatch(q->Cell.of(q).equals(Cell.of(p)))))return false;
        var route=coreWorkReturnRoute(body,workshopIsland);
        return route.reachesShelter()&&com.holovin.vitia.runtime.ExpeditionSafety.daylightBudget(p.getWorld().getTime(),route.steps().size(),coreDeepStand(body.getLocation()),coreLitMineReturnSteps(body.getLocation(),route))
            &&(!branch||com.holovin.vitia.runtime.ExpeditionSafety.outboundAllowance(p.getWorld().getTime(),route.steps().size(),true,coreLitMineReturnSteps(body.getLocation(),route))>0);
    }
    private boolean homeLightSafe(Mannequin body,Backpack bag,Block block,
            com.holovin.vitia.runtime.EmergencyReturn.LightPermit<Cell> permit){
        if(block==null||bag.count(Material.TORCH)<=1||!body.getWorld().equals(block.getWorld()))return false;
        var p=block.getLocation().add(.5,0,.5);
        // Only empty, supported, visible cells in the local owned work area.
        boolean ownedDoorstep=homeDoor!=null&&homeDoor.getWorld().equals(p.getWorld())
            &&p.getBlockY()==homeDoor.getBlockY()&&Math.abs(p.getBlockX()-homeDoor.getBlockX())+Math.abs(p.getBlockZ()-homeDoor.getBlockZ())==1
            &&workshopIsland!=null&&!workshopIsland.inside(p)&&!farmArea(p,shelterSite)&&!estateReserved(p)
            &&!linkProtected(block)&&(pen==null||!pen.protects(p,shelterSite));
        if(!coreNavigationCell(p)||corePrivateBuffer(p)&&!(coreMineTransit(p)&&(mine.coreRegisteredStand(shelterSite,p)||emergencyLightSafe(body,block,permit)))||(!(localWorkCell(p)&&(privateEditAllowed(block)||ownedDoorstep))&&!coreMineLightSafe(body,bag,p)&&!emergencyLightSafe(body,block,permit))||!torchPosition(block)||!canStand(p)
                ||!coreDryColumn(p)||!torchVisible(body.getEyeLocation(),block))return false;
        var box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+1,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return false;
        return true;
    }
    private Block probeHomeLight(Mannequin body,Backpack bag,Cell origin,Cell next){
        World w=body.getWorld();
        // Prefer lighting the next verified stand; a nearby support can light a dark origin.
        var candidates=new java.util.LinkedHashSet<Cell>();
        candidates.add(next);
        for(var c:coreNavigationNeighbors(w,origin))candidates.add(c);
        for(var c:candidates)if(homeLightSafe(body,bag,c.at(w).getBlock()))return c.at(w).getBlock();
        return null;
    }
    private Block probeEmergencyLight(Mannequin body,Backpack bag,Cell origin,Cell next){
        var w=body.getWorld();
        var candidates=new java.util.LinkedHashSet<Cell>();
        candidates.add(next);candidates.addAll(coreNavigationNeighbors(w,origin));
        for(var c:candidates){
            var block=c.at(w).getBlock();
            var permit=new com.holovin.vitia.runtime.EmergencyReturn.LightPermit<>(origin,next,c,System.currentTimeMillis());
            if(homeLightSafe(body,bag,block,permit)){
                emergencyLight=permit;return block;
            }
        }
        return null;
    }
    private com.holovin.vitia.runtime.ExpeditionSafety.Route<Cell> expeditionRoute(Mannequin body,IslandBuilder island,boolean lit){
        return expeditionRoute(body,island,lit,false);
    }
    private com.holovin.vitia.runtime.ExpeditionSafety.Route<Cell> expeditionRoute(Mannequin body,IslandBuilder island,boolean lit,boolean retreat){
        var here=body.getLocation();var world=here.getWorld();var origin=Cell.of(here);
        if(shelterSite==null||!world.equals(shelterSite.getWorld())||!centered(here,origin)
                ||!coreReturnEnvelope(here))return new com.holovin.vitia.runtime.ExpeditionSafety.Route<>(java.util.List.of(),false);
        var target=Cell.of(homeDoor!=null&&world.equals(homeDoor.getWorld())?homeDoor:shelterSite);
        boolean known=island.secureShelter()&&doorPair(),inside=known&&island.inside(here);
        boolean open=known&&homeDoorOpen();
        java.util.function.Function<Cell,java.util.List<Cell>> neighbors=from->coreNavigationNeighbors(world,from).stream()
            .filter(to->to.at(world).distanceSquared(shelterSite)<=64*64
                ||coreDeepAdjacent(from.at(world),to.at(world)))
            .filter(to->!lit||from.at(world).getBlock().getLightLevel()>=8&&to.at(world).getBlock().getLightLevel()>=8).toList();
        java.util.function.Predicate<Cell> shelter=stand->known&&coreNavigationCell(stand.at(world))
                &&(inside||open?island.inside(stand.at(world)):homeDoorstep(stand,island));
        java.util.function.ToIntFunction<Cell> hint=from->Math.abs(from.x()-target.x())+Math.abs(from.y()-target.y())+Math.abs(from.z()-target.z());
        // A registered staircase is a deterministic proof, avoiding repeated
        // general graph searches at depth. Its surface tail remains bounded.
        if(coreDeepStand(here)){
            var chain=com.holovin.vitia.runtime.ExpeditionSafety.viaVerifiedMineChain(origin,
                cell->java.util.Optional.ofNullable(corePreviousDeepStand(cell.at(world))).map(Cell::of),
                (a,b)->coreDeepAdjacent(a.at(world),b.at(world))&&coreNavigationEdge(world,a,b)
                    &&(!lit||a.at(world).getBlock().getLightLevel()>=8&&b.at(world).getBlock().getLightLevel()>=8),
                cell->neighbors.apply(cell).stream().filter(to->to.at(world).distanceSquared(shelterSite)<=64*64
                    &&mine.coreRegisteredStep(shelterSite,to.at(world))<=0).toList(),shelter,hint);
            if(chain.reachesShelter())return chain;
        }
        return retreat?com.holovin.vitia.runtime.ExpeditionSafety.retreat(origin,neighbors,shelter,hint)
            :com.holovin.vitia.runtime.ExpeditionSafety.search(origin,neighbors,shelter,hint);
    }
    private int coreBranchDepth(Location p){
        var end=mine==null?null:mine.coreTerminalStand(shelterSite);
        if(end==null||!end.getWorld().equals(p.getWorld())||p.distanceSquared(shelterSite)>128*128)return -1;
        return com.holovin.vitia.runtime.DeepMineFrontier.distance(p.getBlockX()-end.getBlockX(),
            p.getBlockY()-end.getBlockY(),p.getBlockZ()-end.getBlockZ());
    }
    private boolean coreBranchAdjacent(Location a,Location b){
        var end=mine==null?null:mine.coreTerminalStand(shelterSite);
        return end!=null&&end.getWorld().equals(a.getWorld())&&end.getWorld().equals(b.getWorld())
            &&coreBranchDepth(a)>=0&&coreBranchDepth(b)>=0
            &&com.holovin.vitia.runtime.DeepMineFrontier.adjacent(a.getBlockX()-end.getBlockX(),a.getBlockY()-end.getBlockY(),a.getBlockZ()-end.getBlockZ(),
                b.getBlockX()-end.getBlockX(),b.getBlockY()-end.getBlockY(),b.getBlockZ()-end.getBlockZ());
    }
    private boolean coreBranchStand(Location p){
        return coreBranchDepth(p)>0&&coreFrontierColumn(p)&&naturalTunnelCell(p)&&canStand(p)
            &&!corePrivateBuffer(p)&&!coreDoorOrGate(p);
    }
    private boolean coreDeepStand(Location p){
        return coreRegisteredShaft(p)||coreBranchStand(p);
    }
    private boolean coreDeepAdjacent(Location a,Location b){
        return coreAdjacentShaft(a,b)||coreBranchAdjacent(a,b)&&coreDeepStand(a)&&coreDeepStand(b);
    }
    private Location corePreviousDeepStand(Location p){
        if(coreRegisteredShaft(p))return mine.corePreviousRegisteredStand(shelterSite,p);
        if(!coreBranchStand(p))return null;
        var end=mine.coreTerminalStand(shelterSite);
        return p.clone().add(Integer.signum(end.getBlockX()-p.getBlockX()),0,Integer.signum(end.getBlockZ()-p.getBlockZ()));
    }
    private boolean coreRegisteredShaft(Location p){
        return mine!=null&&mine.coreRegisteredStand(shelterSite,p);
    }
    private boolean coreReturnEnvelope(Location p){
        return shelterSite!=null&&shelterSite.getWorld().equals(p.getWorld())
            &&(p.distanceSquared(shelterSite)<=64*64||coreDeepStand(p));
    }
    private boolean coreAdjacentShaft(Location a,Location b){
        return coreRegisteredShaft(a)&&coreRegisteredShaft(b)
            &&Math.abs(mine.coreRegisteredStep(shelterSite,a)-mine.coreRegisteredStep(shelterSite,b))==1;
    }
    private com.holovin.vitia.runtime.ExpeditionSafety.Route<Cell> coreWorkReturnRoute(Mannequin body,IslandBuilder island){
        return expeditionRoute(body,island,coreDeepStand(body.getLocation()));
    }
    private int coreLitMineReturnSteps(Location here,com.holovin.vitia.runtime.ExpeditionSafety.Route<Cell> route){
        if(!route.reachesShelter()||!coreDeepStand(here))return 0;
        int verified=0;var from=here;var world=here.getWorld();
        for(var step:route.steps()){
            var to=step.at(world);
            if(!coreDeepAdjacent(from,to)||from.getBlock().getLightLevel()<8||to.getBlock().getLightLevel()<8)break;
            verified++;from=to;
        }
        return verified;
    }
    private boolean coreWorkEdgeBudget(Location from,Location to,int steps,boolean registeredMine,int litMineSteps){
        // Longer work excursions are legal only along the exact lit staircase or its bounded terminal ray.
        // Ordinary edges retain their original budget and work radius.
        boolean shaftEdge=registeredMine&&coreDeepAdjacent(from,to)
            &&from.getBlock().getLightLevel()>=8&&to.getBlock().getLightLevel()>=8;
        if(!shaftEdge&&(from.distanceSquared(shelterSite)>64*64||to.distanceSquared(shelterSite)>64*64))return false;
        return com.holovin.vitia.runtime.ExpeditionSafety.outboundAllowance(from.getWorld().getTime(),steps,shaftEdge,shaftEdge?litMineSteps:0)>0;
    }

    private String lastExpeditionProof="NOT_SAMPLED";
    private boolean expeditionReturning;
    private boolean observeExpedition(Mannequin body,IslandBuilder island,java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt){
        var policy=com.holovin.vitia.runtime.ExpeditionSafety.POLICY;
        var present=com.holovin.vitia.runtime.WorldModel.Truth.PRESENT;
        facts.put(policy,new com.holovin.vitia.runtime.WorldModel.Observation(present,sampledAt,3000));
        var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
        var here=body.getLocation();var world=here.getWorld();var from=Cell.of(here);
        var route=coreWorkReturnRoute(body,island);
        coreReturnExtended=coreDeepStand(here);
        coreReturnSteps=route.reachesShelter()?route.steps().size():-1;
        coreReturnLitMineSteps=coreLitMineReturnSteps(here,route);
        boolean ready=identity!=null&&route.reachesShelter()&&shelterSite!=null&&world.equals(shelterSite.getWorld())
            &&coreMineEnvelope(here)
            &&com.holovin.vitia.runtime.ExpeditionSafety.daylightBudget(world.getTime(),route.steps().size(),coreReturnExtended,coreReturnLitMineSteps);
        lastExpeditionProof=ready?"VERIFIED_RETURN_"+route.steps().size():identity==null?"IDENTITY_UNAVAILABLE":
            !route.reachesShelter()?"NO_COMPLETE_RETURN":!coreMineEnvelope(here)?"OUTSIDE_WORK_RADIUS":
                "DAYLIGHT_BUDGET return="+route.steps().size()+" tick="+world.getTime();
        if(expeditionReturning){lastExpeditionProof="RETURN_COMMITTED";return false;}
        if(!ready)return false;
        // The current return route plus the reverse of a new edge is a concrete
        // retreat hypothesis. Recheck the edge at execution and refresh every step.
        for(var to:coreNavigationNeighbors(world,from)){
            var stand=to.at(world);
            if(!coreMineEnvelope(stand)||!coreWorkEdgeBudget(here,stand,coreReturnSteps,coreReturnExtended,coreReturnLitMineSteps))continue;
            // An indoor proof does not authorize exiting through an open door unless
            // that same open doorway can be traversed in reverse.
            var edge=identity.edge(world.getUID(),from.x(),from.y(),from.z(),to.x(),to.y(),to.z());
            facts.put(com.holovin.vitia.runtime.ExpeditionSafety.fact(identity.world(world.getUID()),edge.from(),edge.to()),
                new com.holovin.vitia.runtime.WorldModel.Observation(present,sampledAt,3000));
        }
        return true;
    }
    private boolean observeHomeApproach(Mannequin body,Backpack bag,IslandBuilder island,java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt){
        emergencyReturnState="IDLE";
        var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
        var here=body.getLocation();var world=body.getWorld();var origin=Cell.of(here);
        if(identity==null||shelterSite==null||!centered(here,origin)||!world.equals(shelterSite.getWorld())
                ||!coreReturnEnvelope(here))return false;
        boolean known=island.secureShelter()&&doorPair();
        boolean daylight=coreDaylight(world.getTime()),open=known&&homeDoorOpen();
        if(known&&island.inside(here)){
            if(!open)return false;
            if(homeDoorActionSafe(body,island,false)){coreHomeDoorTarget=false;return false;}
            var door=Cell.of(homeDoor);
            var plan=com.holovin.vitia.runtime.HomePreparation.plan(origin,from->coreNavigationNeighbors(world,from),
                stand->homeInsideDoorstep(stand,island),from->Math.abs(from.x()-door.x())+Math.abs(from.y()-door.y())+Math.abs(from.z()-door.z()),
                (from,to)->daylight||from.at(world).getBlock().getLightLevel()>=8&&to.at(world).getBlock().getLightLevel()>=8);
            for(var to:plan.steps()){
                var edge=identity.edge(world.getUID(),origin.x(),origin.y(),origin.z(),to.x(),to.y(),to.z());
                facts.put(com.holovin.vitia.runtime.HomeReturn.fact(identity.world(world.getUID()),edge.from(),edge.to()),
                    new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
            }
            if(plan.steps().isEmpty()&&plan.light().isPresent())coreHomeLightTarget=probeHomeLight(body,bag,origin,plan.light().get());
            return !plan.steps().isEmpty();
        }
        boolean doorstep=known&&homeDoorstep(origin,island);
        if(!open&&doorstep){
            if(homeDoorActionSafe(body,island,true))coreHomeDoorTarget=true;
            else if(!daylight&&here.getBlock().getLightLevel()<8)coreHomeLightTarget=probeHomeLight(body,bag,origin,origin);
            return false;
        }
        var home=Cell.of(homeDoor!=null&&world.equals(homeDoor.getWorld())?homeDoor:shelterSite);
        if(!world.getUID().equals(emergencyReturnWorld)||!home.equals(emergencyReturnHome)){
            emergencyReturn.clear();temporaryReturn.clear();temporaryHoldTarget=null;
            emergencyReturnWorld=world.getUID();emergencyReturnHome=home;
        }
        java.util.function.ToIntFunction<Cell> homeHint=c->Math.abs(c.x()-home.x())+Math.abs(c.y()-home.y())+Math.abs(c.z()-home.z());
        if(daylight){temporaryReturn.clear();temporaryHoldTarget=null;}
        if(temporaryHoldTarget!=null){
            var litRoute=expeditionRoute(body,island,true,true);
            if(com.holovin.vitia.runtime.EmergencyReturn.resumeFromHold(litRoute,temporaryBlockedHint,homeHint)){
                temporaryReturn.clear();temporaryHoldTarget=null;emergencyReturn.commit(origin,litRoute.steps());
            }else if(temporaryHoldTarget.equals(origin)&&temporaryTunnelAlcove(world,origin)){
                emergencyReturnState="TEMPORARY_LIT_ALCOVE_HOLD";return false;
            }else{
                var holdEdge=temporaryReturn.next(origin,(from,to)->coreNavigationEdge(world,from,to)
                    &&naturalTunnelCell(from.at(world))&&naturalTunnelCell(to.at(world))
                    &&from.at(world).getBlock().getLightLevel()>=8&&to.at(world).getBlock().getLightLevel()>=8);
                if(holdEdge.isPresent()){
                    var to=holdEdge.get();
                    var edge=identity.edge(world.getUID(),origin.x(),origin.y(),origin.z(),to.x(),to.y(),to.z());
                    facts.put(com.holovin.vitia.runtime.HomeReturn.fact(identity.world(world.getUID()),edge.from(),edge.to()),
                        new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
                    emergencyReturnState="TEMPORARY_LIT_ALCOVE_APPROACH";return true;
                }
                temporaryReturn.clear();temporaryHoldTarget=null;
            }
        }
        // Keep a detour committed until an observed arrival, not a planned move.
        var next=emergencyReturn.next(origin,(from,to)->coreNavigationEdge(world,from,to));
        if(next.isEmpty()){
            var bright=expeditionRoute(body,island,true,true);
            var geometric=bright.reachesShelter()?bright:expeditionRoute(body,island,false,true);
            var possible=geometric.reachesShelter()||!geometric.steps().isEmpty()?geometric:bright;
            emergencyReturn.commit(origin,possible.steps());
            next=emergencyReturn.next(origin,(from,to)->coreNavigationEdge(world,from,to));
        }
        var steps=next.stream().toList();
        emergencyReturnState=steps.isEmpty()?"NO_LOADED_RETURN_PROGRESS":"GEOMETRIC_RETURN";
        if(!steps.isEmpty()){
            var to=steps.getFirst();
            // Underground darkness is real even at noon.
            if((!daylight||naturalTunnelCell(here)||naturalTunnelCell(to.at(world)))
                    &&(here.getBlock().getLightLevel()<8||to.at(world).getBlock().getLightLevel()<8)){
                coreHomeLightTarget=probeEmergencyLight(body,bag,origin,to);
                emergencyReturnState=coreHomeLightTarget!=null?"AUTHORIZED_LIGHT":"NO_AUTHORIZED_LIGHT_SITE";
                steps=java.util.List.of();
            }else emergencyReturnState="VERIFIED_EDGE";
        }
        // No blind march or excavation. If retreat and lighting are unavailable,
        // select an already lit, reversible natural alcove within four edges.
        // Never call it a sealed home/refuge; retry home on each fresh sample.
        if(steps.isEmpty()&&coreHomeLightTarget==null&&expeditionReturning&&!daylight&&naturalTunnelCell(here)){
            java.util.function.Predicate<Cell> hold=c->temporaryTunnelAlcove(world,c);
            if(hold.test(origin)){
                temporaryHoldTarget=origin;temporaryBlockedHint=homeHint.applyAsInt(origin);
                emergencyReturn.clear();emergencyReturnState="TEMPORARY_LIT_ALCOVE_HOLD";
            }
            else{
                var refuge=com.holovin.vitia.runtime.EmergencyReturn.temporaryHold(origin,
                    from->coreNavigationNeighbors(world,from).stream()
                        .filter(to->naturalTunnelCell(from.at(world))&&naturalTunnelCell(to.at(world))
                            &&from.at(world).getBlock().getLightLevel()>=8&&to.at(world).getBlock().getLightLevel()>=8
                            &&coreReturnEnvelope(to.at(world))).toList(),hold);
                if(!refuge.isEmpty()){
                    steps=refuge.stream().limit(1).toList();
                    temporaryReturn.commit(origin,refuge);temporaryHoldTarget=refuge.getLast();temporaryBlockedHint=homeHint.applyAsInt(origin);
                    emergencyReturn.clear();emergencyReturnState="TEMPORARY_LIT_ALCOVE_APPROACH";
                }
            }
        }
        // If the room is unloaded, a partial route permits only a measured
        // homeward step, never a new expedition or unverified shelter arrival.
        for(var to:steps){
            var edge=identity.edge(world.getUID(),origin.x(),origin.y(),origin.z(),to.x(),to.y(),to.z());
            facts.put(com.holovin.vitia.runtime.HomeReturn.fact(identity.world(world.getUID()),edge.from(),edge.to()),
                new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
        }
        return !steps.isEmpty();
    }
    private com.holovin.vitia.runtime.CoreTaskExecutor.Port homePreparationPort(Mannequin body,Backpack bag,IslandBuilder island,Block torch,Boolean door,boolean foodAccess){
        var permit=emergencyLight;
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return door!=null?homeDoorActionSafe(body,island,door,foodAccess):homeLightSafe(body,bag,torch,permit);}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe())return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                if(door!=null){
                    if(door)openHomeDoor();else closeHomeDoor(body);
                    if(door&&foodAccess&&homeDoorOpen()&&island.inside(body.getLocation())){
                        lastDepartureDoorCell=Cell.of(body.getLocation());lastDepartureDoorAt=System.currentTimeMillis();
                    }
                    return homeDoorOpen()==door?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                }
                int before=bag.count(Material.TORCH);
                if(!placeWorkTorch(body,bag,torch))return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                boolean verified=torch.getType()==Material.TORCH&&bag.count(Material.TORCH)==before-1;
                if(verified&&permit!=null)emergencyLights++;
                return verified?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
            }
            public void interrupt(){}
        };
    }
    static int coreProvisionTarget(Backpack bag){return corePickDurability(bag)>=72&&bag.usedSlots()<=21?55:30;}
    static int corePickDurability(Backpack bag){
        ItemStack pick=bag.tool(Material.IRON_PICKAXE);
        return pick!=null&&pick.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable d
            ?Material.IRON_PICKAXE.getMaxDurability()-d.getDamage():0;
    }
    private static boolean corePlainWornPick(Backpack bag){
        ItemStack pick=bag.tool(Material.IRON_PICKAXE);
        if(pick==null||!(pick.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable damage))return false;
        var plain=new ItemStack(Material.IRON_PICKAXE);
        var meta=(org.bukkit.inventory.meta.Damageable)plain.getItemMeta();meta.setDamage(damage.getDamage());plain.setItemMeta(meta);
        return pick.isSimilar(plain);
    }
    private static boolean coreMineKit(Backpack bag){
        return bag!=null&&com.holovin.vitia.runtime.ExpeditionSafety.mineKitReady(corePickDurability(bag),bag.foodReserve(),bag.count(Material.TORCH),27-bag.usedSlots());
    }
    private boolean coreRenewPickSafe(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        return coreShelteredInventorySafeForTask(body,bag,needs,island,gear)&&body.getHealth()>=16&&needs.health()>=16&&needs.food()>=16
            &&bag.count(Material.IRON_PICKAXE)==1&&corePlainWornPick(bag)&&corePickDurability(bag)>0&&corePickDurability(bag)<72
            &&bag.count(Material.IRON_INGOT)>=3&&bag.count(Material.STICK)>=2
            &&shadowWorkbench(body)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT;
    }
    private boolean coreShelteredInventorySafeForTask(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        if(!coreRefugeOperationSafe(body,bag,needs,island,gear)||forestReturning||forestTrip)return false;
        var here=body.getLocation();
        return localWorkCell(here)&&coreNavigationCell(here)&&canStand(here)&&island.secureInterior(here)
            &&(pirateLedger==null||!pirateLedger.secrets.refugeSheltered(here)&&!pirateLedger.secrets.refugeOwns(here,this));
    }
    private com.holovin.vitia.runtime.CoreTaskExecutor.Port renewPickPort(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return coreRenewPickSafe(body,bag,needs,island,gear);}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe())return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                int iron=bag.count(Material.IRON_INGOT),sticks=bag.count(Material.STICK);
                // Keep inventory capacity atomic; only replace a single worn plain pick.
                if(!bag.replaceWornTool(Material.IRON_PICKAXE,Map.of(Material.IRON_INGOT,3,Material.STICK,2),Material.IRON_PICKAXE,71))return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                return corePickDurability(bag)==Material.IRON_PICKAXE.getMaxDurability()&&bag.count(Material.IRON_INGOT)==iron-3&&bag.count(Material.STICK)==sticks-2
                    ?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
            }
            public void interrupt(){}
        };
    }
    static boolean coreWheatStandReach(int x,int y,int z,int cropX,int cropY,int cropZ){
        return Math.abs(x-cropX)<=4&&Math.abs(y-cropY)<=2&&Math.abs(z-cropZ)<=4;
    }
    private Block probeCoreWheat(Mannequin body,Backpack bag){
        var here=body.getLocation();var world=body.getWorld();
        if(activeFarming!=null){
            var candidates=activeFarming.coreRipeWheat(shelterSite,System.currentTimeMillis()).stream()
                .filter(p->world.equals(p.getWorld())&&coreWheatStandReach(here.getBlockX(),here.getBlockY(),here.getBlockZ(),p.getBlockX(),p.getBlockY(),p.getBlockZ()))
                .sorted(java.util.Comparator.comparingDouble(here::distanceSquared)).toList();
            for(var p:candidates)if(world.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)&&coreWheatSafe(body,bag,p.getBlock()))return p.getBlock();
        }
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)for(int dy=-1;dy<=1;dy++){
            int x=here.getBlockX()+dx,y=here.getBlockY()+dy,z=here.getBlockZ()+dz;
            if(y<world.getMinHeight()||y>=world.getMaxHeight()||!world.isChunkLoaded(x>>4,z>>4))continue;
            Block block=world.getBlockAt(x,y,z);if(coreWheatSafe(body,bag,block))return block;
        }
        return null;
    }
    private com.holovin.vitia.runtime.CoreTaskExecutor.Port coreWheatPort(Mannequin body,Backpack bag,Block block){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return coreWheatSafe(body,bag,block);}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe())return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                int before=bag.count(Material.WHEAT);
                // One wheat per mature crop; reset growth to retain the planted seed.
                if(!bag.add(new ItemStack(Material.WHEAT)))return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                var age=(org.bukkit.block.data.Ageable)block.getBlockData();age.setAge(0);block.setBlockData(age,false);
                body.swingMainHand();
                return bag.count(Material.WHEAT)==before+1&&block.getBlockData() instanceof org.bukkit.block.data.Ageable after&&after.getAge()==0
                    ?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
            }
            public void interrupt(){}
        };
    }
    private SecretBases.Base coreRefugeTarget;
    private SecretBases.CoreRefugeCut coreRefugeCut;
    private SecretBases.CoreRefugeSeal coreRefugeSeal;
    private SecretBases.CoreRefugeOpen coreRefugeOpen;
    private RepairBrain.CorePlacement corePlacementTarget;
    private Block corePlantTarget;
    private boolean corePlantSafe(Mannequin body, Backpack bag, Block block){
        return org.bukkit.Bukkit.isPrimaryThread()&&body.isValid()&&!body.isDead()&&corePlantAtEye(bag,block,body.getEyeLocation());
    }
    private boolean corePlantAtEye(Backpack bag,Block block,Location eye){
        if(block==null||!eye.getWorld().equals(block.getWorld())||!block.getWorld().isChunkLoaded(block.getX()>>4,block.getZ()>>4)
            ||!farmArea(block.getLocation(),shelterSite)||!gardenEditAllowed(block.getLocation())
            ||!block.getType().isAir()||block.getY()<=block.getWorld().getMinHeight()
            ||block.getRelative(org.bukkit.block.BlockFace.DOWN).getType()!=Material.FARMLAND
            ||!gardenEditAllowed(block.getRelative(org.bukkit.block.BlockFace.DOWN).getLocation())
            ||bag.count(Material.WHEAT_SEEDS)<1)return false;
        var delta=block.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()>9||delta.lengthSquared()<.0001)return false;
        var hit=block.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit==null||block.equals(hit.getHitBlock());
    }
    private Block probeCorePlant(Mannequin body,Backpack bag){
        if(activeFarming==null)return null;
        for(var pos:activeFarming.coreBareWheat(shelterSite,System.currentTimeMillis())){
            if(!body.getWorld().equals(pos.getWorld())||body.getLocation().distanceSquared(pos)>16
                    ||!pos.getWorld().isChunkLoaded(pos.getBlockX()>>4,pos.getBlockZ()>>4))continue;
            Block block=pos.getBlock();if(corePlantSafe(body,bag,block))return block;
        }
        return null;
    }
    private com.holovin.vitia.runtime.CoreTaskExecutor.Port corePlantPort(Mannequin body,Backpack bag,Block block){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return corePlantSafe(body,bag,block);}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe())return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                int before=bag.count(Material.WHEAT_SEEDS);
                if(!bag.consumePlain(Material.WHEAT_SEEDS,1))return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                block.setType(Material.WHEAT,false);
                body.swingMainHand();
                return bag.count(Material.WHEAT_SEEDS)==before-1&&block.getType()==Material.WHEAT
                    ?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
            }
            public void interrupt(){}
        };
    }
    private Woodwork.TimberJob coreTimberTarget;
    private org.bukkit.entity.LivingEntity coreDefenseTarget;
    private com.holovin.vitia.runtime.BridgeContract.Request coreTaskRequest;
    private com.holovin.vitia.runtime.CraftFeedback coreTaskReceipt;
    com.holovin.vitia.runtime.CraftFeedback takeCoreTaskReceipt(){var receipt=coreTaskReceipt;coreTaskReceipt=null;return receipt;}
    boolean coreTaskBusy(){return coreTask.busy();}
    boolean coreTaskReceiptPending(){return coreTaskReceipt!=null;}
    void cancelCoreTask(){coreTask.cancel().ifPresent(this::reportCoreTask);}
    private void reportCoreTask(com.holovin.vitia.runtime.CoreTaskExecutor.Progress progress){
        if(progress.state()==com.holovin.vitia.runtime.CoreTaskExecutor.State.RUNNING)return;
        var request=coreTaskRequest;coreTaskRequest=null;coreActiveFoodDoor=false;coreActiveWorkDoor=false;
        if(request==null)return;
        var c=request.command();long now=System.currentTimeMillis();
        var result=switch(progress.state()){
            case VERIFIED -> com.holovin.vitia.runtime.BreadExecution.Result.VERIFIED;
            case REFUSED -> com.holovin.vitia.runtime.BreadExecution.Result.REFUSED;
            default -> com.holovin.vitia.runtime.BreadExecution.Result.UNCERTAIN;
        };
        if(progress.state()==com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED){
            switch(c.skill()){
                case com.holovin.vitia.runtime.InventorySkills.HOME_LIGHT -> coreHomeLights++;
                case com.holovin.vitia.runtime.InventorySkills.HOME_DOOR -> coreHomeDoorChanges++;
                case com.holovin.vitia.runtime.InventorySkills.RENEW_PICK -> corePicksRenewed++;
                case com.holovin.vitia.runtime.InventorySkills.MINE -> {coreMineVerified++;coreOreVerified++;}
                case com.holovin.vitia.runtime.InventorySkills.EXCAVATE -> {coreMineVerified++;coreExcavationVerified++;}
                case com.holovin.vitia.runtime.InventorySkills.HARVEST -> coreHarvestVerified++;
                case com.holovin.vitia.runtime.InventorySkills.PLANT -> {corePlantVerified++;if(activeFarming!=null)activeFarming.corePlantVerified();}
                default -> {}
            }
        }
        if(now>=c.deadline())
            result=com.holovin.vitia.runtime.BreadExecution.Result.UNCERTAIN;
        coreTaskReceipt=new com.holovin.vitia.runtime.CraftFeedback(request.protocol(),request.session(),c.id(),c.character(),c.revision(),now,result);
        java.util.logging.Logger.getLogger("Vitia").info("Core task terminal: "+progress);
    }
    boolean serviceCoreTask(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear,ActionLearning learning){
        if(!coreTask.busy())return false;
        var live=latestShadowSnapshot;
        if(live==null){cancelCoreTask();return true;}
        int wheatBefore=bag.count(Material.WHEAT);
        boolean harvest=coreTaskRequest!=null&&com.holovin.vitia.runtime.InventorySkills.HARVEST.equals(coreTaskRequest.command().skill());
        coreTask.tick(live.session(),System.currentTimeMillis(),Boolean.getBoolean("vitia.task.execute")
            &&coreTaskRequest!=null&&coreTaskSafe(coreTaskRequest.command().skill(),body,bag,needs,island,gear)).ifPresent(progress->{
                if(harvest&&progress.state()==com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED){
                    int gained=bag.count(Material.WHEAT)-wheatBefore;
                    if(gained>0){
                        if(activeFarming!=null)activeFarming.coreHarvestVerified();
                        if(learning!=null)learning.coreFood("HARVEST",gained/3.0);
                    }
                }
                reportCoreTask(progress);
            });
        return true;
    }
    boolean beginCoreTask(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear,
            Woodwork woodwork,com.holovin.vitia.runtime.BridgeContract.Request request){
        if(coreTaskReceipt!=null||coreTask.busy())return false;
        if(tryBeginCoreTask(body,bag,needs,island,gear,woodwork,request))return true;
        var live=latestShadowSnapshot;
        long now=System.currentTimeMillis();
        if(live!=null&&coreTask.refuse(request,live,now)){
            var c=request.command();
            coreTaskReceipt=new com.holovin.vitia.runtime.CraftFeedback(request.protocol(),request.session(),c.id(),c.character(),c.revision(),now,
                com.holovin.vitia.runtime.BreadExecution.Result.REFUSED);
        }
        return false;
    }
    private boolean tryBeginCoreTask(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear,
            Woodwork woodwork,com.holovin.vitia.runtime.BridgeContract.Request request){
        var live=latestShadowSnapshot;
        if(live==null||!Boolean.getBoolean("vitia.task.execute")||!coreTaskSafe(request.command().skill(),body,bag,needs,island,gear))return false;
        var skills=new java.util.HashMap<String,com.holovin.vitia.runtime.ActionPlanner.Action>();
        for(var skill:com.holovin.vitia.runtime.InventorySkills.catalog())skills.put(skill.id(),skill);
        com.holovin.vitia.runtime.CoreTaskExecutor.Port port;
        if(com.holovin.vitia.runtime.InventorySkills.HOME_LIGHT.equals(request.command().skill())){
            if(!homeLightSafe(body,bag,coreHomeLightTarget,emergencyLight))return false;
            port=homePreparationPort(body,bag,island,coreHomeLightTarget,null,false);
        }else if(com.holovin.vitia.runtime.InventorySkills.HOME_DOOR.equals(request.command().skill())){
            if(coreHomeDoorTarget==null||!homeDoorActionSafe(body,island,coreHomeDoorTarget,coreFoodDoorTarget||coreWorkDoorTarget))return false;
            port=homePreparationPort(body,bag,island,null,coreHomeDoorTarget,coreFoodDoorTarget||coreWorkDoorTarget);
        }else if(com.holovin.vitia.runtime.InventorySkills.RENEW_PICK.equals(request.command().skill())){
            port=renewPickPort(body,bag,needs,island,gear);
        }else if(com.holovin.vitia.runtime.InventorySkills.DEFEND.equals(request.command().skill())){
            if(coreDefenseTarget==null||!coreDefenseTarget.equals(gear.coreDefenseTarget(body,bag,needs)))return false;
            port=gear.coreDefensePort(body,bag,needs,coreDefenseTarget);
        }else if(com.holovin.vitia.runtime.InventorySkills.REST.equals(request.command().skill())){
            if(pirateLedger==null||!pirateLedger.secrets.coreRestSafe(body)||needs.shouldEat())return false;
            port=pirateLedger.secrets.coreRestPort(body,needs);
        }else if(com.holovin.vitia.runtime.InventorySkills.REFUGE_OPEN.equals(request.command().skill())){
            if(pirateLedger==null||!pirateLedger.secrets.coreRefugeOpenSafe(body,this,bag,coreRefugeOpen))return false;
            port=pirateLedger.secrets.coreRefugeOpenPort(body,this,bag,coreRefugeOpen);
        }else if(com.holovin.vitia.runtime.InventorySkills.REFUGE_SEAL.equals(request.command().skill())){
            if(pirateLedger==null||!pirateLedger.secrets.coreRefugeSealSafe(body,this,bag,coreRefugeSeal))return false;
            port=pirateLedger.secrets.coreRefugeSealPort(body,this,bag,coreRefugeSeal);
        }else if(com.holovin.vitia.runtime.InventorySkills.REFUGE_CUT.equals(request.command().skill())){
            if(pirateLedger==null||!pirateLedger.secrets.coreRefugeCutSafe(body,this,bag,coreRefugeCut))return false;
            port=pirateLedger.secrets.coreRefugeCutPort(body,this,bag,coreRefugeCut);
        }else if(com.holovin.vitia.runtime.InventorySkills.REFUGE_SITE.equals(request.command().skill())){
            if(pirateLedger==null||!pirateLedger.secrets.coreRefugeSiteSafe(body,this,coreRefugeTarget))return false;
            port=pirateLedger.secrets.coreRefugeSitePort(body,this,coreRefugeTarget);
        }else if(com.holovin.vitia.runtime.InventorySkills.PLACE.equals(request.command().skill())){
            if(repair==null||!repair.corePlacementSafe(body,this,bag,shelterSite,corePlacementTarget))return false;
            port=repair.corePlacementPort(body,this,bag,shelterSite,corePlacementTarget);
        }else if(com.holovin.vitia.runtime.InventorySkills.HARVEST.equals(request.command().skill())){
            if(!coreWheatSafe(body,bag,coreWheatTarget))return false;
            port=coreWheatPort(body,bag,coreWheatTarget);
        }else if(com.holovin.vitia.runtime.InventorySkills.PLANT.equals(request.command().skill())){
            if(!corePlantSafe(body,bag,corePlantTarget))return false;
            port=corePlantPort(body,bag,corePlantTarget);
        }else if(com.holovin.vitia.runtime.InventorySkills.MINE.equals(request.command().skill())){
            var target=coreOreTarget;
            if(target==null)return false;
            port=coreOrePort(body,bag,target,()->coreStorageSafe(body,bag,needs,island,gear));
        }else if(com.holovin.vitia.runtime.InventorySkills.EXCAVATE.equals(request.command().skill())){
            var target=coreWallTarget;
            if(target==null)return false;
            port=coreOrePort(body,bag,target,()->coreStorageSafe(body,bag,needs,island,gear));
        }else if(com.holovin.vitia.runtime.InventorySkills.TIMBER.equals(request.command().skill())){
            var target=coreTimberTarget;
            if(target==null||!body.getWorld().equals(target.stand().getWorld())||body.getLocation().distanceSquared(target.stand())>.12)return false;
            port=woodwork.coreTimberPort(body,this,bag,target,()->coreStorageSafe(body,bag,needs,island,gear)
                &&body.getWorld().equals(target.stand().getWorld())&&body.getLocation().distanceSquared(target.stand())<=.12);
        }else return false;
        var admission=coreTask.start(request,live,System.currentTimeMillis(),3000,skills,false,port);
        java.util.logging.Logger.getLogger("Vitia").info("Core task admission: "+request.command().id()+" "+admission);
        if(admission==com.holovin.vitia.runtime.BridgeContract.Admission.ACCEPT){
            coreTaskRequest=request;
            coreActiveFoodDoor=com.holovin.vitia.runtime.InventorySkills.HOME_DOOR.equals(request.command().skill())&&coreFoodDoorTarget;
            coreActiveWorkDoor=com.holovin.vitia.runtime.InventorySkills.HOME_DOOR.equals(request.command().skill())&&coreWorkDoorTarget;
        }
        return admission==com.holovin.vitia.runtime.BridgeContract.Admission.ACCEPT;
    }

    private com.holovin.vitia.runtime.BridgeContract.Snapshot latestShadowSnapshot;
    private final com.holovin.vitia.runtime.CraftTickExecutor craftExecutor=new com.holovin.vitia.runtime.CraftTickExecutor();
    com.holovin.vitia.runtime.CraftFeedback executeCraft(Mannequin body,Backpack bag,SurvivalNeeds needs,
            IslandBuilder island,GearBrain gear,com.holovin.vitia.runtime.BridgeContract.Request request){
        var live=latestShadowSnapshot;
        long now=System.currentTimeMillis();
        if(live==null||coreTask.busy()||!Boolean.getBoolean("vitia.craft.execute"))return null;
        var skills=new java.util.HashMap<String,com.holovin.vitia.runtime.ActionPlanner.Action>();
        for(var skill:com.holovin.vitia.runtime.InventorySkills.catalog())skills.put(skill.id(),skill);
        var outcome=craftExecutor.execute(request,live,now,3000,skills,false,breadPhysicalPort(body,bag,needs,island,gear),()->{
            if(com.holovin.vitia.runtime.InventorySkills.TAKE_WHEAT.equals(request.command().skill())){
                if(!coreFoodStockSafe(body,bag,needs,island,gear))return com.holovin.vitia.runtime.BreadExecution.Result.REFUSED;
                var result=storage.executeCoreWheat(shelterSite,body,this,bag);
                if(result==com.holovin.vitia.runtime.BreadExecution.Result.VERIFIED){body.swingMainHand();setWorkState("withdrew wheat for bread");}
                return result;
            }
            if(!Boolean.getBoolean("vitia.storage.execute")||!coreInventoryStorageSafe(body,bag,needs,island,gear,request.command().skill()))return com.holovin.vitia.runtime.BreadExecution.Result.REFUSED;
            if(com.holovin.vitia.runtime.InventorySkills.TAKE_IRON.equals(request.command().skill()))
                return storage.executeCoreTake(shelterSite,body,this,bag,Material.IRON_INGOT,3);
            if(com.holovin.vitia.runtime.InventorySkills.TAKE_STICKS.equals(request.command().skill()))
                return storage.executeCoreTake(shelterSite,body,this,bag,Material.STICK,2);
            if(com.holovin.vitia.runtime.InventorySkills.TAKE_BAMBOO.equals(request.command().skill()))
                return storage.executeCoreTake(shelterSite,body,this,bag,Material.BAMBOO,4);
            var reserve=new java.util.HashMap<String,Integer>();
            for(var item:bag.snapshot())if(item!=null&&StockAccessPolicy.roomMaterial(item.getType().name()))reserve.put(item.getType().name(),0);
            return com.holovin.vitia.runtime.BreadExecution.Result.valueOf(storage.executeCoreStorage(shelterSite,body,this,bag,reserve).name());
        });
        if(outcome.execution()==null)return null;
        var c=request.command();
        return new com.holovin.vitia.runtime.CraftFeedback(request.protocol(),request.session(),c.id(),c.character(),c.revision(),now,outcome.execution());
    }

    private boolean coreTaskSafe(String skill,Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        if(com.holovin.vitia.runtime.InventorySkills.HOME_DOOR.equals(skill)&&(coreTask.busy()?coreActiveFoodDoor:coreFoodDoorTarget))
            return foodDoorWindow(body,bag,needs,island,gear);
        if(com.holovin.vitia.runtime.InventorySkills.HOME_DOOR.equals(skill)&&(coreTask.busy()?coreActiveWorkDoor:coreWorkDoorTarget))
            return workDepartureWindow(body,bag,needs,island,gear);
        if(com.holovin.vitia.runtime.InventorySkills.HOME_LIGHT.equals(skill)||com.holovin.vitia.runtime.InventorySkills.HOME_DOOR.equals(skill))
            return coreReturnSafe(body,needs,bag,island,gear)&&coreRefugeOperationSafe(body,bag,needs,island,gear);
        if(com.holovin.vitia.runtime.InventorySkills.RENEW_PICK.equals(skill))return coreRenewPickSafe(body,bag,needs,island,gear);
        if(com.holovin.vitia.runtime.InventorySkills.MINE.equals(skill)||com.holovin.vitia.runtime.InventorySkills.EXCAVATE.equals(skill)){
            if(!coreMineKit(bag)||expeditionReturning||!coreStorageSafe(body,bag,needs,island,gear)
                    ||shelterSite==null||!body.getWorld().equals(shelterSite.getWorld())
                    ||!coreMineEnvelope(body.getLocation()))return false;
            var route=coreWorkReturnRoute(body,island);
            return route.reachesShelter()&&com.holovin.vitia.runtime.ExpeditionSafety.daylightBudget(body.getWorld().getTime(),route.steps().size(),coreDeepStand(body.getLocation()),coreLitMineReturnSteps(body.getLocation(),route));
        }
        if(com.holovin.vitia.runtime.InventorySkills.DEFEND.equals(skill))return coreDefenseOperationSafe(body,bag,needs,island,gear);
        if(com.holovin.vitia.runtime.InventorySkills.HARVEST.equals(skill))return coreRefugeOperationSafe(body,bag,needs,island,gear);
        if(com.holovin.vitia.runtime.InventorySkills.REST.equals(skill)||com.holovin.vitia.runtime.InventorySkills.REFUGE_SEAL.equals(skill)||com.holovin.vitia.runtime.InventorySkills.REFUGE_OPEN.equals(skill))
            return coreRefugeOperationSafe(body,bag,needs,island,gear);
        return coreStorageSafe(body,bag,needs,island,gear);
    }

    // Shelter work has its own physical checks; darkness and hunger alone must not veto it.
    private boolean coreRefugeOperationSafe(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        return org.bukkit.Bukkit.isPrimaryThread()&&body!=null&&body.isValid()&&!body.isDead()
            &&bag!=null&&needs!=null&&island!=null&&gear!=null&&!paused
            &&motion==null&&externalCommand==null&&externalTerminal==null&&localRequest==null
            &&miningRequest==null&&directorRequest==null&&!marine.atSea()&&!storage.movingStock()
            &&!swimming&&!climbing&&!touchesWater(body.getLocation())&&expectedPillarLanding==null
            &&gear.creeperThreat(body,false)==null&&gear.threat(body,false)==null;
    }

    private boolean coreDefenseOperationSafe(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        return org.bukkit.Bukkit.isPrimaryThread()&&body!=null&&body.isValid()&&!body.isDead()
            &&bag!=null&&needs!=null&&island!=null&&gear!=null&&!paused
            &&motion==null&&externalCommand==null&&externalTerminal==null&&localRequest==null
            &&miningRequest==null&&directorRequest==null&&!marine.atSea()&&!storage.movingStock()
            &&!swimming&&!climbing&&!touchesWater(body.getLocation())&&expectedPillarLanding==null
            &&gear.creeperThreat(body,false)==null;
    }

    // Food withdrawal uses the existing EAT navigation safety window instead of
    // the ordinary work reserve gate (which hunger can never satisfy).
    private boolean foodDoorWindow(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        return Boolean.getBoolean("vitia.task.execute")&&Boolean.getBoolean("vitia.navigation.execute")
            &&coreRefugeOperationSafe(body,bag,needs,island,gear)
            &&com.holovin.vitia.runtime.FoodAccess.window(
                coreOutdoorWorkAllowed(body.getWorld().getTime(),nightActive,duskDue(body.getLocation(),needs)),
                !body.getWorld().isThundering(),needs.food()<16||bag.foodReserve()<coreProvisionTarget(bag),
                bag.plainCapacity(Material.BREAD)>0,bag.count(Material.WHEAT)>=3||bag.plainCapacity(Material.WHEAT)>0)
            &&!navigationSafetyRequired(body,needs,bag,island,gear,true);
    }
    private boolean workDepartureWindow(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        return Boolean.getBoolean("vitia.task.execute")&&Boolean.getBoolean("vitia.navigation.execute")
            &&!expeditionReturning&&(coreStorageSafe(body,bag,needs,island,gear)
                ||hasRemotePickStock(body,bag)&&corePreparationSafe(body,bag,needs,island,gear))
            &&(island.inside(body.getLocation())||homeDoorOpen()&&isHomeDoorCell(body.getLocation()))&&island.secureShelter()&&doorPair()
            &&com.holovin.vitia.runtime.ExpeditionSafety.daylightBudget(body.getWorld().getTime(),12);
    }
    private boolean hasRemotePickStock(Mannequin body,Backpack bag){
        if(!Boolean.getBoolean("vitia.storage.execute")||!Boolean.getBoolean("vitia.craft.execute"))return false;
        for(var material:java.util.List.of(Material.IRON_INGOT,Material.STICK,Material.BAMBOO)){
            String skill=material==Material.IRON_INGOT?com.holovin.vitia.runtime.InventorySkills.TAKE_IRON:
                material==Material.STICK?com.holovin.vitia.runtime.InventorySkills.TAKE_STICKS:com.holovin.vitia.runtime.InventorySkills.TAKE_BAMBOO;
            int count=material==Material.IRON_INGOT?3:material==Material.STICK?2:4;
            if(!missingPickIngredient(bag,skill)||bag.plainCapacity(material)<count)continue;
            var targets=storage.coreRecipeTargets(shelterSite,bag,material,count);
            if(!targets.isEmpty()&&targets.stream().noneMatch(t->storage.coreRecipeReach(this,bag,t,body.getLocation(),body.getEyeLocation(),material,count)))return true;
        }
        return false;
    }
    private String observedDepartureWork(Mannequin body,Backpack bag,long now){
        if(bag.foodReserve()<30)return hasRemotePickStock(body,bag)?"craft":null;
        if(bag.usedSlots()>21&&Boolean.getBoolean("vitia.storage.execute")&&Boolean.getBoolean("vitia.craft.execute")){
            var targets=storage.coreSurplusTargets(shelterSite,bag);
            if(targets.stream().anyMatch(t->storage.coreSurplusReach(this,bag,t,body.getLocation(),body.getEyeLocation())))return null;
            if(!targets.isEmpty())return "store";
        }
        if(mine!=null&&coreMineKit(bag)&&now>=coreMineRetryAt){
            var entry=mine.entrance(shelterSite);
            if(entry!=null&&entry.getWorld().equals(body.getWorld())&&entry.distanceSquared(shelterSite)<=24*24
                    &&coreMineDeparturePossible(entry,body,bag))return "mine";
        }
        if(hasRemotePickStock(body,bag))return "craft";
        if(activeFarming!=null&&((bag.plainCapacity(Material.WHEAT)>0&&!activeFarming.coreRipeWheat(shelterSite,now).isEmpty())
                ||bag.count(Material.WHEAT_SEEDS)>0&&!activeFarming.coreBareWheat(shelterSite,now).isEmpty()))return "maintenance";
        return null;
    }
    private void observeWorkDeparture(Mannequin body,IslandBuilder island,String domain,java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt){
        var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
        var here=body.getLocation();var world=here.getWorld();var origin=Cell.of(here);
        if(identity==null||!centered(here,origin))return;
        boolean open=homeDoorOpen();
        if(!open&&homeInsideDoorstep(origin,island)){
            if(homeDoorActionSafe(body,island,true,true)&&departureRetryAllowed(origin,sampledAt)){
                coreHomeDoorTarget=true;coreWorkDoorTarget=true;
            }
            return;
        }
        var door=Cell.of(homeDoor);
        // Once open, continue the same work route THROUGH the doorway.
        // Each live edge remains subject to geometry and reversible retreat.
        com.holovin.vitia.runtime.DeparturePolicy.next(origin,open,from->coreNavigationNeighbors(world,from),
            stand->homeInsideDoorstep(stand,island),stand->homeDoorstep(stand,island),
            stand->Math.abs(stand.x()-door.x())+Math.abs(stand.y()-door.y())+Math.abs(stand.z()-door.z()))
            .ifPresent(to->{
                var edge=identity.edge(world.getUID(),origin.x(),origin.y(),origin.z(),to.x(),to.y(),to.z());
                facts.put("private.route."+domain+"."+identity.world(world.getUID())+"."+edge.from()+"."+edge.to(),
                    new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000));
                if(domain.equals("craft")){
                    var present=new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000);
                    facts.put(com.holovin.vitia.runtime.PreparationAccess.WINDOW,present);
                    facts.put(com.holovin.vitia.runtime.PreparationAccess.fact(identity.world(world.getUID()),edge.from(),edge.to()),present);
                }
            });
    }
    private boolean coreFoodStockSafe(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        return Boolean.getBoolean("vitia.storage.execute")&&Boolean.getBoolean("vitia.craft.execute")
            &&!coreTask.busy()&&coreRefugeOperationSafe(body,bag,needs,island,gear)
            &&(needs.food()<16||bag.foodReserve()<coreProvisionTarget(bag))
            &&bag.plainCapacity(Material.BREAD)>0
            &&(coreShelteredInventorySafe(body,bag,needs,island,gear)||!navigationSafetyRequired(body,needs,bag,island,gear,true));
    }

    // This exception is for stationary inventory transactions only, never routes or block work.
    private boolean coreShelteredInventorySafe(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        if(!coreRefugeOperationSafe(body,bag,needs,island,gear)||coreTask.busy()||forestReturning||forestTrip)return false;
        var here=body.getLocation();
        return localWorkCell(here)&&coreNavigationCell(here)&&canStand(here)&&island.secureInterior(here)
            &&(pirateLedger==null||!pirateLedger.secrets.refugeSheltered(here)&&!pirateLedger.secrets.refugeOwns(here,this));
    }
    private boolean corePreparationTravelSafe(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        return bag!=null&&needs!=null&&body!=null&&body.isValid()&&!body.isDead()&&!expeditionReturning
            &&corePickDurability(bag)>0&&corePickDurability(bag)<72&&corePlainWornPick(bag)
            &&body.getHealth()>=16&&needs.health()>=16&&needs.food()>=16
            &&shelterSite!=null&&body.getWorld().equals(shelterSite.getWorld())&&body.getLocation().distanceSquared(shelterSite)<=24*24
            &&coreOutdoorWorkAllowed(body.getWorld().getTime(),nightActive,duskDue(body.getLocation(),needs))
            &&!navigationSafetyRequired(body,needs,bag,island,gear,true);
    }
    private boolean corePreparationSafe(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        if(!coreRefugeOperationSafe(body,bag,needs,island,gear)||!corePreparationTravelSafe(body,bag,needs,island,gear))return false;
        var route=expeditionRoute(body,island,false);
        return route.reachesShelter()&&com.holovin.vitia.runtime.ExpeditionSafety.daylightBudget(body.getWorld().getTime(),route.steps().size());
    }
    private boolean missingPickIngredient(Backpack bag,String skill){
        return com.holovin.vitia.runtime.PreparationAccess.missingIngredient(skill,corePickDurability(bag)>0&&corePickDurability(bag)<72
            &&corePlainWornPick(bag),bag.count(Material.IRON_INGOT),bag.count(Material.STICK),bag.count(Material.BAMBOO));
    }
    private void observePickPreparation(Mannequin body,Backpack bag,
            java.util.Map<String,com.holovin.vitia.runtime.WorldModel.Observation> facts,long sampledAt){
        if(!Boolean.getBoolean("vitia.storage.execute")||!Boolean.getBoolean("vitia.craft.execute"))return;
        var eyeHeight=body.getEyeLocation().getY()-body.getLocation().getY();
        var present=new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,sampledAt,3000);
        facts.put(com.holovin.vitia.runtime.PreparationAccess.WINDOW,present);
        for(var material:java.util.List.of(Material.IRON_INGOT,Material.STICK,Material.BAMBOO)){
            String skill=material==Material.IRON_INGOT?com.holovin.vitia.runtime.InventorySkills.TAKE_IRON:
                material==Material.STICK?com.holovin.vitia.runtime.InventorySkills.TAKE_STICKS:com.holovin.vitia.runtime.InventorySkills.TAKE_BAMBOO;
            int count=material==Material.IRON_INGOT?3:material==Material.STICK?2:4;
            if(!missingPickIngredient(bag,skill)||bag.plainCapacity(material)<count)continue;
            var targets=storage.coreRecipeTargets(shelterSite,bag,material,count);
            if(targets.isEmpty())continue;
            if(targets.stream().anyMatch(t->storage.coreRecipeReach(this,bag,t,body.getLocation(),body.getEyeLocation(),material,count)))return;
            // Keep the ingredient-specific route distinct from generic work.
            var routeFacts=new java.util.HashMap<String,com.holovin.vitia.runtime.WorldModel.Observation>();
            observeWorkApproach(body,"craft",targets,pos->targets.stream().anyMatch(t->
                storage.coreRecipeReach(this,bag,t,pos,pos.clone().add(0,eyeHeight,0),material,count)),routeFacts,sampledAt);
            if(!routeFacts.isEmpty()){
                for(var entry:routeFacts.entrySet()){
                    facts.put(entry.getKey(),entry.getValue());
                    facts.put(entry.getKey().replace("private.route.craft.","private.route.preparation."),entry.getValue());
                }
                return;
            }
        }
    }
    private boolean coreInventoryStorageSafe(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear,String skill){
        if(corePickDurability(bag)>=72&&java.util.Set.of(com.holovin.vitia.runtime.InventorySkills.TAKE_IRON,
                com.holovin.vitia.runtime.InventorySkills.TAKE_STICKS,com.holovin.vitia.runtime.InventorySkills.TAKE_BAMBOO).contains(skill))return false;
        if(coreStorageSafe(body,bag,needs,island,gear))return true;
        if(missingPickIngredient(bag,skill)&&corePreparationSafe(body,bag,needs,island,gear))return true;
        return coreShelteredInventorySafe(body,bag,needs,island,gear)&&body.getHealth()>=16&&needs.health()>=16
            &&needs.food()>=16&&(bag.foodReserve()>=30||com.holovin.vitia.runtime.InventorySkills.STOW.equals(skill)&&bag.usedSlots()>21
                ||com.holovin.vitia.runtime.InventorySkills.TAKE_BAMBOO.equals(skill)&&corePickDurability(bag)>0&&corePickDurability(bag)<72&&bag.count(Material.STICK)<2&&bag.count(Material.BAMBOO)<4
                ||com.holovin.vitia.runtime.InventorySkills.TAKE_STICKS.equals(skill)&&corePickDurability(bag)>0&&corePickDurability(bag)<72&&bag.count(Material.STICK)<2
                ||com.holovin.vitia.runtime.InventorySkills.TAKE_IRON.equals(skill)&&corePickDurability(bag)>0&&corePickDurability(bag)<72&&bag.count(Material.IRON_INGOT)<3);
    }
    private boolean coreStorageSafe(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        return motion==null&&externalCommand==null&&externalTerminal==null&&localRequest==null&&miningRequest==null&&directorRequest==null
            &&!navigationSafetyRequired(body,needs,bag,island,gear);
    }

    String inspectNavigationCommand(Mannequin body,com.holovin.vitia.runtime.NavigationCommand command,
                                    GoalInbox inbox){
        long now=System.currentTimeMillis();
        var snapshot=latestShadowSnapshot;
        var intent=inbox.navigationIntent(now);
        if(snapshot==null||intent.isEmpty())return "NO_CONTEXT";
        var admission=command.admit(snapshot,intent.get(),now,java.util.Set.of(),motion!=null||paused||storage.movingStock());
        // Shadow permission is deliberately empty. Never execute from this path.
        return admission.name()+":"+(resolveNavigationStep(body,command).isPresent()?"GEOMETRY_OK":"GEOMETRY_UNAVAILABLE");
    }
    private String lastCoreNavigationReason="";
    private String lastCoreReturnReason="NOT_SAMPLED";
    void publishCoreAffordances(GoalInbox inbox){
        if(inbox==null)return;
        long now=System.currentTimeMillis();
        Reason blocked=switch(lastCoreNavigationReason){
            case "BUSY" -> Reason.CONTROLLER_BUSY;
            case "DISABLED" -> Reason.DISABLED;
            case "CLEAR" -> Reason.NO_VERIFIED_JOB;
            case "BODY_RESERVE" -> Reason.LOW_RESERVE;
            case "STORM" -> Reason.STORM;
            case "NIGHT_OR_DUSK" -> Reason.NIGHT;
            default -> Reason.SAFETY;
        };
        var physical=PhysicalCapabilities.core(latestShadowSnapshot,now,blocked);
        // OBSERVE is a strategic state, not an executable WorkDomain. Intelligence 1.2.10 rejects
        // the ENTIRE affordance packet if any unsupported goal (including OBSERVE) is present.
        inbox.capabilities(physical.offers(),physical);
        var live=latestShadowSnapshot;
        boolean idle=live!=null&&com.holovin.vitia.runtime.CoreAffordances.fresh(live,now)
            &&!coreTask.busy()&&coreTaskReceipt==null&&motion==null&&externalCommand==null&&externalTerminal==null;
        boolean prep=live!=null&&(live.permitted().contains(com.holovin.vitia.runtime.InventorySkills.HOME_DOOR)
            ||live.permitted().contains(com.holovin.vitia.runtime.InventorySkills.HOME_LIGHT));
        boolean exhausted=expeditionReturning||lastCoreMineApproach.equals("NO_VERIFIED_PATH")
            ||lastCoreMineApproach.equals("NO_WORK_ON_PREFIX")||lastCoreMineApproach.equals("RETURN_BUDGET")
            ||lastCoreMineApproach.equals("EXHAUSTED_SHIFT_COOLDOWN");
        if(idle&&!prep&&exhausted&&!physical.offers().contains(GoalInbox.Intent.MINE)){
            if(coreMineNoJobSince==0)coreMineNoJobSince=live.sampledAt();
            if(live.sampledAt()-coreMineNoJobSince>=8000&&inbox.completeMiningProbe(live.sampledAt()))coreMineProbeCompletions++;
        }else coreMineNoJobSince=0;
    }
    private long coreExploreArrivals;
    private final CoreNavigationMetrics coreNavigationMetrics=new CoreNavigationMetrics();
    private final java.util.Set<String> coreExploreDestinations=new java.util.HashSet<>();
    private void recordCoreExploreArrival(GoalInbox inbox,com.holovin.vitia.runtime.NavigationCommand command,
            com.holovin.vitia.runtime.NavigationFeedback feedback){
        coreNavigationMetrics.finished(command.id(),feedback.observedAt(),feedback.outcome());
        if(command.goal()==com.holovin.vitia.runtime.IntelligenceIntent.Goal.MINE&&feedback.outcome()==com.holovin.vitia.runtime.NavigationFeedback.Outcome.ARRIVED)coreMineArrivals++;
        if(command.cursor()==com.holovin.vitia.runtime.HomeReturn.CURSOR
                ||command.goal()!=com.holovin.vitia.runtime.IntelligenceIntent.Goal.EXPLORE)return;
        boolean arrived=feedback.outcome()==com.holovin.vitia.runtime.NavigationFeedback.Outcome.ARRIVED;
        if(arrived){
            coreExploreArrivals++;
            // Bounded process-local diagnostic; persistent route learning stays in SQLite.
            if(coreExploreDestinations.size()<10000)coreExploreDestinations.add(command.to());
        }
        if(inbox!=null)inbox.measuredCoreArrival(command.cursor(),command.issued(),command.id(),arrived,feedback.observedAt());
    }
    String coreNavigationTiming(){return coreNavigationMetrics.describe(System.currentTimeMillis());}
    String coreFoodDiagnostics(){
        var s=latestShadowSnapshot;long now=System.currentTimeMillis();
        if(s==null||now<s.sampledAt()||now-s.sampledAt()>=3000)return "Core food: STALE";
        return "Core food: route="+lastCoreFoodApproach+" | navigation="+lastCoreNavigationReason
            +" | ripe candidates/authorized="+lastCoreRipeCandidates+"/"+lastCoreEligibleCrops
            +" | mine arrivals/verified ore cuts/wall cuts="+coreMineArrivals+"/"+coreOreVerified+"/"+coreExcavationVerified
            +" | mine max verified body step="+coreMineMaxStep+" | last mine work probe="+coreMineProbes.latest()+" | last underground mine probe="+coreMineProbes.underground()+" | deepest mine work probe="+coreMineProbes.deepest()+" | deepest mine edge="+coreDeepestMineEdge+" | return steps="+coreReturnSteps+" | outbound allowance="+com.holovin.vitia.runtime.ExpeditionSafety.outboundAllowance(observedDayTime,coreReturnSteps,coreReturnExtended,coreReturnLitMineSteps)+" | lit mine return steps="+coreReturnLitMineSteps+" | return policy="+(coreReturnExtended?"REGISTERED_MINE":"ORDINARY")+" | frontier state="+coreFrontierState+" | frontier verified cuts="+coreFrontierCuts+" | mine no-work completions="+coreMineProbeCompletions+" | mine edit window="+coreMineEditBudget.used(System.nanoTime())+" | mine approach="+lastCoreMineApproach+" | mine mouth="+coreMineMouth+" | mine privacy="+coreMinePrivacy()+" | verified passage repairs="+corePassageRepairs+" | home return="+lastCoreReturnReason+" | expedition="+lastExpeditionProof+" | sheltered="+s.world().truth("body.sheltered",now)
            +" | emergency return="+emergencyReturnState+" | committed edges="+emergencyReturn.remaining()+" | verified emergency lights="+emergencyLights
            +" | precipitation="+s.world().truth("world.storm",now)+" | thunder="+s.world().truth("world.thunder",now)
             +" | skills="+new java.util.TreeSet<>(s.permitted())+" | snapshot age ms="+(now-s.sampledAt())
            +" | Core EXPLORE step arrivals (process)="+coreExploreArrivals+" | distinct destinations (cap 10000)="+coreExploreDestinations.size()
            +" | verified home lights/door changes/pick renewals/mine blocks/harvests="+coreHomeLights+"/"+coreHomeDoorChanges+"/"+corePicksRenewed+"/"+coreMineVerified+"/"+coreHarvestVerified
            +" | departure door retries suppressed="+coreDepartureDoorSuppressed+" | verified harvested crops reseeded="+coreHarvestVerified+" | verified bare farmland replants="+corePlantVerified+" | task busy="+coreTask.busy()+" | motion="+(motion!=null)+" | navigation receipt="+(externalTerminal!=null);
    }
    // Normalize only a tiny, physically clear displacement inside the current cell.
    // No doors, block changes, chunk loading or autonomous travel.
    private void normalizeCorePosition(Mannequin body,Backpack bag,SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        if(!Boolean.getBoolean("vitia.navigation.execute")||coreTask.busy()||motion!=null
                ||externalCommand!=null||externalTerminal!=null||localRequest!=null||miningRequest!=null
                ||directorRequest!=null||!surveyReturn.isEmpty()||idleReturn||harvestReturn)return;
        if(!org.bukkit.Bukkit.isPrimaryThread()||body==null||!body.isValid()||body.isDead()||paused
                ||needs==null||bag==null||island==null||gear==null||marine.atSea()||storage.movingStock()
                ||swimming||climbing||expectedPillarLanding!=null||forestReturning||forestTrip)return;
        if(!coreNavigationCell(body.getLocation())||gear.creeperThreat(body,island.secureInterior(body.getLocation()))!=null
                ||gear.threat(body,island.secureInterior(body.getLocation()))!=null)return;
        Location here=body.getLocation();Cell cell=Cell.of(here);Location next=cell.at(here.getWorld());
        if(centered(here,cell)||Math.abs(here.getY()-next.getY())>.01||here.distanceSquared(next)>.5001||!canStand(here)||!canStand(next)
                ||touchesWater(here)||touchesWater(next)||isHomeDoorCell(here)||isHomeDoorCell(next)
                ||managedGardenGate(here.getBlock())||managedGardenGate(next.getBlock()))return;
        for(int i=1;i<=4;i++){
            Location p=here.clone().add((next.getX()-here.getX())*i/4.0,(next.getY()-here.getY())*i/4.0,(next.getZ()-here.getZ())*i/4.0);
            if(!coreNavigationCell(p)||!canStand(p))return;
        }
        next.setYaw(here.getYaw());next.setPitch(here.getPitch());
        if(body.teleport(next))java.util.logging.Logger.getLogger("Vitia").info("Core position normalized");
    }

    /** Bind existing physical state without invoking the retired decision loop. */
    void bindCorePhysicalContext(Backpack backpack, IslandBuilder island, Woodwork woodwork, FarmingBrain farming, WorldMemory memory){
        trailBag=backpack;
        activeWoodwork=woodwork;
        activeFarming=farming;
        resourceMemory=memory;
        workshopIsland=island;
        shelterSite=island==null?null:island.site();
        homeDoor=island==null?null:island.doorway();
    }

    void sampleShadow(Mannequin entity, Backpack backpack, SurvivalNeeds needs, IslandBuilder island, GearBrain gear, Woodwork woodwork, FarmingBrain farming, WorldMemory memory,boolean craftReceiptIdle) {
        long now=System.currentTimeMillis();
        if(!shadowSampleCadence.acquire(now))return;
        try {
            if(!shadowConfigured){
                shadowConfigured=true;
                String path=System.getProperty("vitia.shadow.snapshot");
                if(path!=null&&!path.isBlank()){
                    shadowObserver=new PaperObserver("vitia");
                    shadowPublisher=new ShadowSnapshotPublisher(java.nio.file.Path.of(path));
                    String keyDirectory=System.getProperty("vitia.shadow.identity.directory");
                    if(keyDirectory!=null&&!keyDirectory.isBlank()){
                        shadowIdentity=java.util.concurrent.CompletableFuture.supplyAsync(()->{
                            try{return com.holovin.vitia.runtime.PrivateIdentityKey.loadOrCreate(java.nio.file.Path.of(keyDirectory));}
                            catch(java.io.IOException|RuntimeException e){
                                java.util.logging.Logger.getLogger("Vitia").warning("Private route identity unavailable");
                                return null;
                            }
                        });
                    }
                }
            }
            if(shadowPublisher!=null){
                // Refresh the loaded shelter and owned garden before advertising capabilities.
                if(island!=null)island.refresh();
                bindCorePhysicalContext(backpack,island,woodwork,farming,memory);
                if(mine!=null){
                    mine.refreshCoreMappedStands(shelterSite);
                    if(entity!=null&&entity.isValid()&&!entity.isDead()){
                        var here=entity.getLocation();var origin=Cell.of(here);
                        int step=mine.coreRegisteredStep(shelterSite,here);
                        if(step>=0&&step>=coreMineMaxStep&&centered(here,origin)){
                            coreMineMaxStep=step;
                            var next=mine.coreNextRegisteredStand(shelterSite,here);
                            coreDeepestMineEdge="step="+step+" next="+(next==null?"END_OF_REGISTERED_SHAFT":
                                coreMineStandReason(next)+"/"+coreNavigationEdgeReason(here.getWorld(),origin,Cell.of(next)));
                        }
                    }
                }
                // The retired decision loop no longer updates these report-only
                // observations. Read actual world time without invoking its policy.
                if(entity!=null&&entity.isValid()&&!entity.isDead()){
                    var world=entity.getWorld();long time=world.getTime();
                    if(!world.getUID().equals(observedDayWorld)||time!=observedDayTime){
                        observedDayWorld=world.getUID();observedDayTime=time;dayTimeChangedAt=now;
                    }
                    duskDue(entity.getLocation(),needs);
                }
                if(farming!=null&&shelterSite!=null)farming.observe(shelterSite);
                normalizeCorePosition(entity,backpack,needs,island,gear);
                latestShadowSnapshot=shadowObserver.sample(entity,backpack,needs,shadowWorkbench(entity),storage.shadowRecipeStock(shelterSite,entity,this,backpack),shadowObstacles(entity));
                var observed=latestShadowSnapshot;
                boolean enabled=Boolean.getBoolean("vitia.navigation.execute");
                boolean idle=!coreTask.busy()&&motion==null&&externalCommand==null&&externalTerminal==null
                    &&localRequest==null&&miningRequest==null&&directorRequest==null
                    &&surveyReturn.isEmpty()&&!idleReturn&&!harvestReturn;
                var facts=new java.util.HashMap<>(observed.world().observations());
                boolean sheltered=island.secureInterior(entity.getLocation());
                if(lastDepartureDoorCell!=null&&!island.inside(entity.getLocation())&&!isHomeDoorCell(entity.getLocation())){
                    lastDepartureDoorCell=null;lastDepartureDoorAt=0;
                }
                boolean foodWorkshop=backpack.foodReserve()<coreProvisionTarget(backpack)&&backpack.count(Material.WHEAT)>=3
                    &&shadowWorkbench(entity)!=com.holovin.vitia.runtime.WorldModel.Truth.PRESENT&&emergencyBreadTable(entity,backpack)==null;
                boolean equipmentWorkshop=corePickDurability(backpack)>0&&corePickDurability(backpack)<72&&corePlainWornPick(backpack)
                    &&backpack.count(Material.IRON_INGOT)>=3&&backpack.count(Material.STICK)>=2&&!sheltered;
                boolean foodDoorWindow=foodDoorWindow(entity,backpack,needs,island,gear);
                boolean departingForFood=foodDoorWindow&&backpack.count(Material.WHEAT)<3
                    &&(island.inside(entity.getLocation())||isHomeDoorCell(entity.getLocation()));
                if(sheltered){expeditionReturning=false;emergencyReturn.clear();temporaryReturn.clear();temporaryHoldTarget=null;emergencyReturnState="SHELTERED";}
                String departureWork=enabled&&idle&&workDepartureWindow(entity,backpack,needs,island,gear)
                    ?observedDepartureWork(entity,backpack,observed.sampledAt()):null;
                boolean departingForWork=departureWork!=null;
                boolean expeditionReady=enabled&&idle&&coreDaylight(entity.getWorld().getTime())
                    &&observeExpedition(entity,island,facts,observed.sampledAt());
                if(enabled&&idle&&!sheltered&&!departingForFood&&!departingForWork&&!expeditionReady)expeditionReturning=true;
                boolean returnWindow=expeditionReturning||!coreDaylight(entity.getWorld().getTime())||duskDue(entity.getLocation(),needs)||foodWorkshop||equipmentWorkshop
                    ||enabled&&idle&&!sheltered&&!departingForFood&&!departingForWork&&!expeditionReady
                    ||island.inside(entity.getLocation())&&!sheltered&&!departingForFood&&!departingForWork;
                facts.put("body.sheltered",new com.holovin.vitia.runtime.WorldModel.Observation(sheltered?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put("home.return.window",new com.holovin.vitia.runtime.WorldModel.Observation(returnWindow?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                lastCoreReturnReason=!enabled?"DISABLED":!idle?"BUSY":sheltered?"SHELTERED":!returnWindow?"OUTSIDE_WINDOW":
                    navigationSafetyReason(entity,needs,backpack,island,gear,false,true);
                coreHomeLightTarget=null;coreFrontierLight=false;emergencyLight=null;coreHomeDoorTarget=null;coreFoodDoorTarget=false;coreWorkDoorTarget=false;
                boolean returnRoute=lastCoreReturnReason.equals("CLEAR")&&observeHomeApproach(entity,backpack,island,facts,observed.sampledAt());
                boolean prepareHome=Boolean.getBoolean("vitia.task.execute")&&lastCoreReturnReason.equals("CLEAR");
                facts.put("home.light.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    prepareHome&&coreHomeLightTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));

                if(lastCoreReturnReason.equals("CLEAR"))lastCoreReturnReason=returnRoute?"VERIFIED_ROUTE":coreHomeDoorTarget!=null?"DOOR_PREREQUISITE":coreHomeLightTarget!=null?"LIGHT_PREREQUISITE":emergencyReturnState.equals("IDLE")?"NO_VERIFIED_LIT_ROUTE":emergencyReturnState;
                facts.put("workbench.portable_site",new com.holovin.vitia.runtime.WorldModel.Observation(
                    emergencyBreadTable(entity,backpack)!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,
                    observed.sampledAt(),3000));
                facts.put("body.food.critical",new com.holovin.vitia.runtime.WorldModel.Observation(
                    needs.food()<=6?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,
                    observed.sampledAt(),3000));
                facts.put("navigation.external.idle",new com.holovin.vitia.runtime.WorldModel.Observation(
                    externalCommand==null&&externalTerminal==null&&motion==null
                    ?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,
                    observed.sampledAt(),3000));
                facts.put("craft.external.idle",new com.holovin.vitia.runtime.WorldModel.Observation(
                    !coreTask.busy()&&coreTaskReceipt==null&&craftReceiptIdle
                    ?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,
                    observed.sampledAt(),3000));
                lastCoreFoodApproach="NOT_SEARCHING";lastCoreRipeCandidates=0;lastCoreEligibleCrops=0;
                if(island.inside(entity.getLocation())||isHomeDoorCell(entity.getLocation())||backpack.count(Material.WHEAT)>=3)
                    facts.put(com.holovin.vitia.runtime.FoodAccess.CONSTRAINED,new com.holovin.vitia.runtime.WorldModel.Observation(
                        com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,observed.sampledAt(),3000));
                coreWheatTarget=Boolean.getBoolean("vitia.task.execute")&&idle&&coreRefugeOperationSafe(entity,backpack,needs,island,gear)?probeCoreWheat(entity,backpack):null;
                boolean stockSafe=idle&&coreFoodStockSafe(entity,backpack,needs,island,gear);
                var stockTargets=stockSafe?storage.coreWheatStockTargets(shelterSite,this,backpack):java.util.List.<Location>of();
                boolean stockNear=stockTargets.stream().anyMatch(p->storage.coreWheatStockReach(this,backpack,p,entity.getLocation(),entity.getEyeLocation()));
                facts.put("storage.wheat_recipe.near",new com.holovin.vitia.runtime.WorldModel.Observation(
                    stockNear?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                if(enabled&&idle&&(Boolean.getBoolean("vitia.task.execute")||stockSafe)
                    &&coreRefugeOperationSafe(entity,backpack,needs,island,gear)
                    &&(needs.food()<16||backpack.foodReserve()<coreProvisionTarget(backpack)))observeFoodApproach(entity,backpack,facts,observed.sampledAt(),stockTargets,Boolean.getBoolean("vitia.task.execute"),stockNear,foodDoorWindow);
                if(departingForWork&&expeditionReady&&!returnWindow&&coreHomeDoorTarget==null)
                    observeWorkDeparture(entity,island,departureWork,facts,observed.sampledAt());
                facts.put("home.door.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    (prepareHome||coreFoodDoorTarget||coreWorkDoorTarget)&&coreHomeDoorTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put(com.holovin.vitia.runtime.FoodAccess.DOOR,
                    new com.holovin.vitia.runtime.WorldModel.Observation(coreFoodDoorTarget?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                corePlantTarget=null;
                coreRefugeTarget=null;
                coreRefugeCut=null;
                coreDefenseTarget=Boolean.getBoolean("vitia.task.execute")&&idle&&coreDefenseOperationSafe(entity,backpack,needs,island,gear)?gear.coreDefenseTarget(entity,backpack,needs):null;
                facts.put("defense.melee.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(coreDefenseTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                boolean restReady=Boolean.getBoolean("vitia.task.execute")&&idle&&pirateLedger!=null&&coreRefugeOperationSafe(entity,backpack,needs,island,gear)&&!needs.shouldEat()&&pirateLedger.secrets.coreRestSafe(entity);
                facts.put("refuge.rest.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(restReady?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                coreRefugeOpen=null;
                if(Boolean.getBoolean("vitia.task.execute")&&idle&&pirateLedger!=null&&coreRefugeOperationSafe(entity,backpack,needs,island,gear))coreRefugeOpen=pirateLedger.secrets.probeCoreRefugeOpen(entity,this,backpack);
                coreRefugeSeal=null;
                if(Boolean.getBoolean("vitia.task.execute")&&idle&&pirateLedger!=null&&coreRefugeOperationSafe(entity,backpack,needs,island,gear))coreRefugeSeal=pirateLedger.secrets.probeCoreRefugeSeal(entity,this,backpack);
                corePlacementTarget=null;
                coreTimberTarget=null;
                coreOreTarget=null;
                coreWallTarget=null;
                coreMineMouth="NOT_SAMPLED";
                lastCoreMineApproach=!idle?"BUSY":!coreMineKit(backpack)?"KIT_NOT_READY":!expeditionReady?"NO_RETURN_PROOF":returnWindow?"RETURN_WINDOW":
                    !Boolean.getBoolean("vitia.task.execute")?"TASK_DISABLED":backpack.usedSlots()>=26?"CAPACITY":
                    !coreStorageSafe(entity,backpack,needs,island,gear)?"PHYSICAL_SAFETY":"WORK_GATE";
                if(Boolean.getBoolean("vitia.task.execute")&&idle&&backpack.usedSlots()<26
                        &&coreStorageSafe(entity,backpack,needs,island,gear)){
                    corePlantTarget=probeCorePlant(entity,backpack);
                    if(pirateLedger!=null){
                        coreRefugeCut=pirateLedger.secrets.probeCoreRefugeCut(entity,this,backpack);
                        if(coreRefugeCut==null)coreRefugeTarget=pirateLedger.secrets.probeCoreRefuge(entity,this);
                    }
                    if(repair!=null)corePlacementTarget=repair.probeCorePlacement(entity,this,backpack,shelterSite);
                    if(expeditionReady&&!returnWindow&&coreMineKit(backpack)){
                        coreOreTarget=probeCoreOre(entity,backpack);
                        if(coreOreTarget!=null)lastCoreMineApproach="ORE_IN_REACH";
                        else if(enabled)observeMineApproach(entity,backpack,facts,observed.sampledAt());
                        else coreWallTarget=probeCoreWall(entity,backpack);
                    }
                    var candidate=woodwork.probeTimber(entity,this,memory);
                    if(candidate!=null&&entity.getLocation().distanceSquared(candidate.stand())<=.12)coreTimberTarget=candidate;
                    else if(enabled&&candidate!=null)observeTimberApproach(entity,candidate.stand(),facts,observed.sampledAt());
                }
                if(enabled&&idle&&expeditionReady&&!returnWindow&&corePreparationSafe(entity,backpack,needs,island,gear))
                    observePickPreparation(entity,backpack,facts,observed.sampledAt());
                if(enabled&&idle&&coreStorageSafe(entity,backpack,needs,island,gear))
                    observeProductiveApproaches(entity,backpack,facts,observed.sampledAt());
                boolean prepareCommute=coreFrontierLight;
                if(expeditionReady&&!returnWindow&&Boolean.getBoolean("vitia.task.execute")&&coreHomeLightTarget==null
                        &&backpack.count(Material.TORCH)>5&&corePickDurability(backpack)>=72
                        &&coreStorageSafe(entity,backpack,needs,island,gear)){
                    var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
                    var world=entity.getWorld();var from=Cell.of(entity.getLocation());
                    if(identity!=null)for(var to:coreNavigationNeighbors(world,from)){
                        var edge=identity.edge(world.getUID(),from.x(),from.y(),from.z(),to.x(),to.y(),to.z());
                        String suffix=identity.world(world.getUID())+"."+edge.from()+"."+edge.to();
                        if(!facts.containsKey("private.route.mine."+suffix)||!facts.containsKey("private.route.expedition."+suffix))continue;
                        var block=to.at(world).getBlock();
                        if(block.getLightFromBlocks()<8&&homeLightSafe(entity,backpack,block)){
                            coreHomeLightTarget=block;prepareCommute=true;break;
                        }
                    }
                }
                if(prepareCommute)facts.put("home.light.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,observed.sampledAt(),3000));
                facts.put("refuge.open.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    coreRefugeOpen!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put("refuge.seal.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    coreRefugeSeal!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put("refuge.cut.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    coreRefugeCut!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put("refuge.site.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    coreRefugeTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put("build.placement.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    corePlacementTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put("farm.plant.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    corePlantTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put("farm.wheat.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    coreWheatTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put("timber.target.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(
                    coreTimberTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,
                    observed.sampledAt(),3000));
                facts.put("mining.wall.access",new com.holovin.vitia.runtime.WorldModel.Observation(
                    coreWallTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                facts.put("mining.target.access",new com.holovin.vitia.runtime.WorldModel.Observation(
                    coreOreTarget!=null?com.holovin.vitia.runtime.WorldModel.Truth.PRESENT:com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,observed.sampledAt(),3000));
                observed=new com.holovin.vitia.runtime.BridgeContract.Snapshot(observed.protocol(),observed.session(),
                    new com.holovin.vitia.runtime.WorldModel(observed.world().character(),observed.world().revision(),facts),
                    observed.permitted(),observed.sampledAt());
                boolean foodRecovery=needs.food()<16||backpack.foodReserve()<coreProvisionTarget(backpack);
                // Critical hunger is published below through the same fresh snapshot.
                String navigationReason=!enabled?"DISABLED":!idle?"BUSY":navigationSafetyReason(entity,needs,backpack,island,gear,foodRecovery);
                if(!navigationReason.equals(lastCoreNavigationReason)){
                    lastCoreNavigationReason=navigationReason;
                    java.util.logging.Logger.getLogger("Vitia").info("Core navigation safety="+navigationReason+" foodRecovery="+foodRecovery);
                }
                var permitted=com.holovin.vitia.runtime.NavigationPermission.evaluate(enabled,
                    enabled&&idle&&!navigationSafetyRequired(entity,needs,backpack,island,gear,foodRecovery),
                    idle,observed,System.currentTimeMillis(),foodRecovery);
                var allowed=new java.util.HashSet<>(permitted);
                if(returnRoute)allowed.add(com.holovin.vitia.runtime.HomeReturn.SKILL);
                if((prepareHome||prepareCommute)&&coreHomeLightTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.HOME_LIGHT);
                if((prepareHome||coreFoodDoorTarget||coreWorkDoorTarget)&&coreHomeDoorTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.HOME_DOOR);
                if(Boolean.getBoolean("vitia.task.execute")&&idle&&coreRenewPickSafe(entity,backpack,needs,island,gear))
                    allowed.add(com.holovin.vitia.runtime.InventorySkills.RENEW_PICK);
                if(coreDefenseTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.DEFEND);
                if(restReady)allowed.add(com.holovin.vitia.runtime.InventorySkills.REST);
                if(coreRefugeOpen!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.REFUGE_OPEN);
                if(coreRefugeSeal!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.REFUGE_SEAL);
                if(coreRefugeCut!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.REFUGE_CUT);
                if(coreRefugeTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.REFUGE_SITE);
                if(corePlacementTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.PLACE);
                if(corePlantTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.PLANT);
                if(coreWheatTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.HARVEST);
                if(stockNear)allowed.add(com.holovin.vitia.runtime.InventorySkills.TAKE_WHEAT);
                if(coreWallTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.EXCAVATE);
                if(coreOreTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.MINE);
                if(coreTimberTarget!=null)allowed.add(com.holovin.vitia.runtime.InventorySkills.TIMBER);
                if(Boolean.getBoolean("vitia.craft.execute")&&idle){
                    var port=breadPhysicalPort(entity,backpack,needs,island,gear);
                    for(var skill:java.util.List.of(com.holovin.vitia.runtime.InventorySkills.EAT_BREAD,com.holovin.vitia.runtime.InventorySkills.CRAFT_PICK,com.holovin.vitia.runtime.InventorySkills.CRAFT_BREAD,com.holovin.vitia.runtime.InventorySkills.PORTABLE_BREAD,com.holovin.vitia.runtime.InventorySkills.PLANKS,com.holovin.vitia.runtime.InventorySkills.STICKS,com.holovin.vitia.runtime.InventorySkills.BAMBOO_STICKS))
                        if(port.safe(skill))allowed.add(skill);
                }
                if(Boolean.getBoolean("vitia.storage.execute")&&Boolean.getBoolean("vitia.craft.execute")&&idle){
                    var model=observed.world();long at=observed.sampledAt();
                    var present=com.holovin.vitia.runtime.WorldModel.Truth.PRESENT;
                    if(coreInventoryStorageSafe(entity,backpack,needs,island,gear,com.holovin.vitia.runtime.InventorySkills.STOW)&&model.truth("storage.room_recipe_one_stack",at)==present)
                        allowed.add(com.holovin.vitia.runtime.InventorySkills.STOW);
                    if(coreInventoryStorageSafe(entity,backpack,needs,island,gear,com.holovin.vitia.runtime.InventorySkills.TAKE_IRON)&&model.truth("storage.iron3.near",at)==present&&backpack.plainCapacity(Material.IRON_INGOT)>=3)
                        allowed.add(com.holovin.vitia.runtime.InventorySkills.TAKE_IRON);
                    if(coreInventoryStorageSafe(entity,backpack,needs,island,gear,com.holovin.vitia.runtime.InventorySkills.TAKE_STICKS)&&model.truth("storage.stick2.near",at)==present&&backpack.plainCapacity(Material.STICK)>=2)
                        allowed.add(com.holovin.vitia.runtime.InventorySkills.TAKE_STICKS);
                    if(coreInventoryStorageSafe(entity,backpack,needs,island,gear,com.holovin.vitia.runtime.InventorySkills.TAKE_BAMBOO)&&model.truth("storage.bamboo4.near",at)==present&&backpack.plainCapacity(Material.BAMBOO)>=4)
                        allowed.add(com.holovin.vitia.runtime.InventorySkills.TAKE_BAMBOO);
                }
                latestShadowSnapshot=new com.holovin.vitia.runtime.BridgeContract.Snapshot(
                    observed.protocol(),observed.session(),observed.world(),allowed,observed.sampledAt());
                shadowPublisher.publish(latestShadowSnapshot);
            }
        }catch(RuntimeException e){
            shadowPublisher=null;latestShadowSnapshot=null;
            java.util.logging.Logger.getLogger("Vitia").warning("Shadow observer disabled: "+e.getClass().getSimpleName());
        }
    }

    void tick(Mannequin entity, Perception perception, SurvivalNeeds needs, Woodwork woodwork, Backpack backpack,
              IslandBuilder island, java.util.function.Predicate<Location> saveSite, ForagingBrain foraging, FarmingBrain farming, CookingBrain cooking, LivestockBrain livestock, RenewalBrain renewal, WorldMemory memory, LifePlanner planner, GearBrain gear, CraftingBrain crafting) {
        planner.observeWorldTime(entity.getWorld().getTime());
        planner.gateway().beginTick();
        try{
            tickBody(entity,perception,needs,woodwork,backpack,island,saveSite,foraging,farming,cooking,livestock,renewal,memory,planner,gear,crafting);
        }finally{planner.gateway().endTick();}
    }

    private void tickBody(Mannequin entity, Perception perception, SurvivalNeeds needs, Woodwork woodwork, Backpack backpack,
              IslandBuilder island, java.util.function.Predicate<Location> saveSite, ForagingBrain foraging, FarmingBrain farming, CookingBrain cooking, LivestockBrain livestock, RenewalBrain renewal, WorldMemory memory, LifePlanner planner, GearBrain gear, CraftingBrain crafting) {
        if(marine.atSea()){
            clock++;
            marine.sail(entity,this,backpack,needs,gear,paused);
            planner.observe(LifePlanner.Goal.EXPLORE,true,0);
            return;
        }
        boolean physicsWaiting=checkPhysics(entity);
        if(paused||motion!=null){planner.gateway().blocked(paused?Reason.PAUSED:Reason.MOTION);return;}
        // Landing recovery must run even when the ordinary physics gate
        // reports a fall; otherwise a frozen mannequin can never recover.
        if(physicsWaiting&&expectedPillarLanding==null&&unsupportedPillarLanding(entity,island==null?null:island.site())==null)return;
        clock++;
        if (moveCooldown > 0) moveCooldown--;
        Location current = entity.getLocation();
        if (!contains(current)) { state = "outside arrival world"; return; }
        trailBag=backpack;activeWoodwork=woodwork;activeFarming=farming;observeWorkProgress(backpack);
        resourceMemory=memory;activeRenewal=renewal;
        shelterSite=island==null?null:island.site();workshopIsland=island;
        if(shelterSite!=null)farming.observe(shelterSite);
        if(island!=null){if(war!=null)war.attachHome(island);island.defensiveMode(war!=null&&war.fortifiedMode());island.refresh();}
        homeDoor=island==null?null:island.doorway();
        if(!surfaceReturnRestored&&shelterSite!=null){
            surfaceReturnRestored=true;
            if(current.distanceSquared(shelterSite)>24*24&&(mine==null||!mine.inMine(shelterSite,current))){
                forestReturning=true;forestReturnDeadline=System.currentTimeMillis()+180000;
                forestState="restored surface return after restart";homewardFailures=3;
            }
        }
        if(recoverPillar(entity,backpack,planner))return;
        if(physicsWaiting)return;
        if(recoverGroundEdge(entity))return;
        if(pirateLedger!=null)pirateLedger.secrets.recoverOccupiedRefuge(current,this);
        if(pirateLedger!=null&&pirateLedger.secrets.refugeOwns(current,this))clearBurial();
        else if(escapeBurial(entity,backpack,planner))return;
        long dayTime=current.getWorld().getTime();
        long timeNow=System.currentTimeMillis();
        if(!current.getWorld().getUID().equals(observedDayWorld)||dayTime!=observedDayTime){
            observedDayWorld=current.getWorld().getUID();observedDayTime=dayTime;dayTimeChangedAt=timeNow;
        }
        // A dusk return is a commitment, not a threshold that moves as we
        // approach home. Release it at dawn; start it according to actual distance.
        if(!duskWindow(dayTime)&&nightActive){
            dawnReleases++;nightActive=false;nightMineShift=false;litMineRoute.clear();dropFocus();clearRoute();homeward.clear();nextHomeward=0;
        }
        boolean nightWindow=nightActive||duskDue(current,needs);
        if(!nightWindow||shelterSite==null||backpack.foodReserve()>0||needs.food()>=14)nightFoodTrip=false;
        else if(needs.food()<=12)nightFoodTrip=true;
        boolean curfew=nightWindow&&shelterSite!=null&&!nightFoodTrip;
        if(curfew&&!nightActive){
            nightActive=true;dropFocus();clearRoute();cancelTrail();cancelSurvey("dusk return");
            explorationRoute.clear();crossing.clear();climbRoute.clear();rescueRoute.clear();
            if(herd!=null)herd.interrupt(this);
            woodwork.interrupt();nightMineRetry=0;homeward.clear();returnVisits.clear();nextHomeward=0;
            repairSupplyTrip=false;homewardFailures=0;
            if(forestTrip)beginForestReturn(woodwork,"dusk return");
            if(forestReturning)forestBlocker="dusk";
        }
        // Physics can displace the body by a fraction of a block. Detect water
        // independently of the stricter grid-cell test used by the route planner.
        // A vine immediately above water is a grip, not a submerged body.
        // Test the actual centered grip before applying water recovery.
        Location grid=Cell.of(current).at(current.getWorld());
        boolean gripAtGrid=canClimb(grid)&&!canStand(grid);
        boolean wetBody=touchesWater(current)&&!(gripAtGrid&&current.distanceSquared(grid)<.16);
        swimming=canSwim(current)||wetBody;
        if(!swimming)waterState="dry";
        closeHomeDoor(entity);
        closeGardenGate(entity);
        if(!swimming)resetWaterWatch();
        // Mixed shore return owns escape before the nearest-shore routine can
        // choose the same tiny landing. Immediate threats still preempt dry work.
        // Surface work can oscillate between the same puddle and tiny
        // landing even without a homeward commitment. Keep its watch across
        // dry ticks; actual connected escape still preempts ordinary work.
        if(shelterSite!=null&&clock-lastDangerAt>=40
                &&(swimming||gripAtGrid||shoreLoopOrigin!=null||shoreWatchSince!=0)
                &&gear.creeperThreat(entity,false)==null&&gear.threat(entity,false)==null
                &&recoverShoreReturn(entity,backpack,planner)){
            planner.observe(rescueOwnsReturn(entity.getLocation(),shelterSite)?LifePlanner.Goal.REST:LifePlanner.Goal.EXPLORE,true,0);return;
        }
        if(swimming&&waterEmergency(entity,backpack)){planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;}
        if(wetBody&&(!canSwim(current)||!centered(current,Cell.of(current)))){
            cancelTrail();
            if(recoverSurface(entity)){
                // Preserve a previously validated rescue step across a small
                // water-current correction, if the corrected cell still connects.
                Cell corrected=Cell.of(entity.getLocation());
                moveCooldown=0;
                if(waterEmergency(entity,backpack)){planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;}
                if(!rescueRoute.isEmpty()&&!legal(current.getWorld(),corrected,rescueRoute.peekFirst()))rescueRoute.clear();
                if(!crossing.isEmpty()&&!legal(current.getWorld(),corrected,crossing.peekFirst()))crossing.clear();
                if(!route.isEmpty()&&!legal(current.getWorld(),corrected,route.peekFirst()))route.clear();
                if(!explorationRoute.isEmpty()&&!legal(current.getWorld(),corrected,explorationRoute.peekFirst()))explorationRoute.clear();
                if(!(curfew&&followHomeward(entity))&&!followRescue(entity)&&!followCrossing(entity)&&!followHomeward(entity)
                        &&!continueTransit(entity)&&!leaveWater(entity)
                        &&!(findMixedExit(entity.getLocation())&&followRescue(entity)))guideOpenWater(entity);
                planner.observe(LifePlanner.Goal.EXPLORE,true,0);
                return;
            }
            entity.setGravity(true);
            rescueState="no safe surface in current column";
            waterState="wet; no clear local surface";
            state="seeking water surface";
            planner.observe(LifePlanner.Goal.EXPLORE,true,0);
            return;
        }
        Location centeredClimb=Cell.of(current).at(current.getWorld());
        if(!centered(current,Cell.of(current))&&canClimb(centeredClimb)&&!canStand(centeredClimb)
                &&current.distanceSquared(centeredClimb)<.16){
            entity.setGravity(false);centeredClimb.setYaw(current.getYaw());centeredClimb.setPitch(current.getPitch());
            if(entity.teleport(centeredClimb)){climbing=true;state="climbing";moveCooldown=4;return;}
        }
        climbing=canClimb(current)&&!canStand(current);
        entity.setGravity(!swimming&&!climbing);

        boolean sheltered=island!=null&&island.secureInterior(current);
        if(mine!=null&&!mineRestartChecked&&shelterSite!=null){
            mineRestartChecked=true;mine.recoverReturnAfterRestart(shelterSite,current);
        }
        if(mine!=null&&!swimming&&!climbing)mine.reconcileCaveExit(shelterSite,current,this);
        boolean underground=mine!=null&&mine.inMine(shelterSite,current);
        // Nutrition and durability may commit an exit even when a cave
        // route or watchdog would otherwise return before survival checks.
        if(underground)mine.mustExit(shelterSite,current,backpack,needs);
        // A verified, closed one-cell refuge is a legitimate place to wait;
        // do not send its occupant out to fight a creature beyond the plug.
        if(pirateLedger!=null&&pirateLedger.secrets.refugeSheltered(current)&&!swimming&&!climbing&&moveCooldown==0
                &&pirateLedger.secrets.step(entity,this,backpack,needs.food()<6||needs.health()<8)){
            planner.gateway().blocked(pirateLedger.secrets.refugeHolding()?Reason.REFUGE_HOLD:Reason.REFUGE_WORK);
            planner.observe(LifePlanner.Goal.REST,true,0);return;
        }
        Location creeper=gear.creeperThreat(entity,sheltered||underground);
        Location threat = creeper!=null?creeper:gear.threat(entity,sheltered||underground);
        // Tactical defense precedes a non-emergency retreat, but only on the
        // verified return corridor and never against a creeper.
        if(underground&&creeper==null&&threat!=null
                &&!mine.mustExit(shelterSite,current,backpack,needs)
                &&gear.engageMineHostiles(entity,this,backpack,needs,mine,shelterSite)){
            mine.noteCombat();lastDangerAt=clock;dropFocus();cancelSurvey("defending mine workplace");explorationRoute.clear();
            planner.observe(LifePlanner.Goal.MINE,true,0);return;
        }
        if(underground&&creeper==null&&threat==null&&clock-lastDangerAt>=40&&mine.recoverLocally(entity,this,backpack,needs)){
            planner.observe(LifePlanner.Goal.MINE,true,0);return;
        }
        if(underground&&mine.checkMineSafety(entity,this,backpack,shelterSite,threat)){
            if(threat!=null)lastDangerAt=clock;
            dropFocus();cancelSurvey("committed underground return");explorationRoute.clear();
            planner.observe(LifePlanner.Goal.MINE,true,0);return;
        }
        if(!underground&&mine!=null)mine.checkMineSafety(entity,this,backpack,shelterSite,null);
        if (threat != null && contains(threat)) {
            marine.requestReturn();
            lastDangerAt=clock;
            // Do not run out of a closed shelter just because a non-creeper
            // attacker is visible outside. An attacker inside still needs defense.
            if(sheltered&&creeper==null&&island!=null&&!island.inside(threat)){
                closeHomeDoor(entity);dropFocus();clearRoute();
                state="sheltering from nearby threat";decision="visible external danger";
                nightState="holding secure shelter while threat remains";
                planner.observe(LifePlanner.Goal.EVADE,true,0);return;
            }
            idleReturn=false;harvestReturn=false;idleSince=0;
            if(herd!=null)herd.interrupt(this);
            if(!curfew||creeper!=null)homeward.clear();
            dropFocus();interruptLandscape();if(mine!=null)mine.interrupt();if(repair!=null)repair.interrupt();cancelSurvey("interrupted by danger");decision="danger interrupts current goal";
            crossing.clear();explorationRoute.clear();climbRoute.clear();rescueRoute.clear();cancelTrail();
            // Underground tactics already declined this encounter or committed to an exit.
            // Keep close self-defense below, without restarting an ordinary pursuit.
            if(!underground&&creeper==null&&gear.engageHostiles(entity,this,backpack,needs,!sheltered&&!swimming&&!climbing
                    &&DefensePolicy.hasNonNegativeNeeds(needs.health(),needs.food()))){
                interruptOtherJobs(LifePlanner.Goal.SUPPLY,woodwork,foraging,farming,cooking,livestock,renewal,memory,gear);
                decision="engaging hostile mob";planner.observe(LifePlanner.Goal.SUPPLY,true,0);
                stepsRemaining=0;return;
            }
            if(curfew&&creeper==null&&island!=null&&shelterSite!=null&&island.secureShelter()&&!sheltered&&threat.distanceSquared(shelterSite)>36){
                if(moveCooldown>0){planner.observe(LifePlanner.Goal.EVADE,true,0);return;}
                if(followHomeward(entity,threat)){
                    nightState="retreating toward shelter while avoiding threat";
                    planner.observe(LifePlanner.Goal.EVADE,true,0);return;
                }
            }
            if(creeper==null&&(gear.defend(entity,this,backpack,needs)||(!underground&&!curfew&&gear.spiderThreat(entity,this,backpack,needs)))){
                interruptOtherJobs(LifePlanner.Goal.SUPPLY,woodwork,foraging,farming,cooking,livestock,renewal,memory,gear);
                planner.observe(LifePlanner.Goal.SUPPLY,true,0);
                stepsRemaining=0;return;
            }
            gear.retreat();
            gear.interrupt();
            woodwork.interrupt();
            foraging.interrupt();
            farming.interrupt();
            cooking.interrupt();
            livestock.interrupt();
            renewal.interrupt();
            memory.interrupt();
            Location safe=island==null?null:island.site();
            if(creeper==null&&island!=null&&island.secureShelter()&&safe!=null&&safe.getWorld().equals(current.getWorld())
                    &&current.distanceSquared(safe)<=144&&threat.distanceSquared(safe)>current.distanceSquared(threat)+4
                    &&current.distanceSquared(safe)>.12&&approach(entity,safe)){
                state="retreating to home";planner.observe(LifePlanner.Goal.EVADE,true,0);stepsRemaining=0;return;
            }
            clearRoute();homeward.clear();
            evade(entity, threat, creeper!=null&&!sheltered?safe:null);
            planner.observe(LifePlanner.Goal.EVADE,true,0);
            stepsRemaining = 0;
            return;
        }
        gear.endCombat();
        // Keep the mine's return commitment ahead of surface homeward,
        // exploration and job selection, including intermediate detour cells.
        if(mine!=null&&!swimming&&!climbing&&mine.recoverCaveRoute(entity,this,backpack,shelterSite)){
            idleReturn=false;harvestReturn=false;homeward.clear();
            planner.observe(LifePlanner.Goal.MINE,true,0);return;
        }
        updateHomeEmergency(island,current);
        if(!homeEmergency&&!curfew&&sheltered&&clock-lastDangerAt<80&&needs.food()>5){
            closeHomeDoor(entity);clearRoute();
            state="checking safety after danger";decision="short threat recovery";
            nightState="daytime threat recovery";planner.observe(LifePlanner.Goal.EVADE,true,0);return;
        }
        // Do not probe a different job while the last physical step is cooling down.
        if(moveCooldown>0){planner.gateway().blocked(Reason.MOTION);planner.observe(planner.active(),true,0);return;}
        if(!swimming&&!climbing&&pirateLedger!=null&&(pirateLedger.secrets.homeActive()||pirateLedger.secrets.refugeOwnsInterior(current,this))){
            boolean urgent=pirateLedger.secrets.refugeActive()&&!pirateLedger.secrets.refugeCacheWork()?needs.food()<6||needs.health()<8||clock-lastDangerAt<40
                    :(homeEmergency&&island!=null&&island.complete())||curfew||needs.food()<12||needs.health()<12||clock-lastDangerAt<80;
            if(pirateLedger.secrets.step(entity,this,backpack,urgent)){
                if(pirateLedger.secrets.refugeActive())planner.gateway().blocked(pirateLedger.secrets.refugeHolding()?Reason.REFUGE_HOLD:Reason.REFUGE_WORK);
                planner.observe(LifePlanner.Goal.STORAGE,true,0);return;
            }
        }
        // Shelter is a survival need, not a fully equipped cache or optional
        // construction project. Empty inventory and dusk are not prerequisites.
        if(!underground&&!swimming&&!climbing&&pirateLedger!=null&&!marine.active()
                &&clock-lastDangerAt>=40&&needs.food()>=6&&needs.health()>=8
                &&current.distanceSquared(shelterSite==null?home:shelterSite)<=24*24
                &&pirateLedger.secrets.refugePriority(entity,this,backpack,shelterSite==null?home:shelterSite,true)){
            planner.gateway().blocked(Reason.REFUGE_WORK);
            dropFocus();cancelSurvey("starter survival refuge");explorationRoute.clear();
            decision="starter survival refuge before optional building";planner.observe(LifePlanner.Goal.BUILD,true,0);return;
        }
        if(!underground&&!swimming&&!climbing&&marine.active()&&marine.continueOnLand(entity,this,backpack,needs,gear,homeEmergency||curfew||clock-lastDangerAt<80)){
            planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;
        }
        if(!underground&&!swimming&&!climbing&&war!=null&&island!=null&&needs.health()>=8&&needs.food()>4&&war.defendHome(entity,this,backpack,gear,island)){
            planner.observe(LifePlanner.Goal.REPAIR,true,0);return;
        }
        if(!homeEmergency&&!curfew&&clock-lastDangerAt>=80&&yieldToGuest(entity,island)){
            planner.observe(LifePlanner.Goal.REST,true,0);return;
        }
        if(woodwork.onStair(current)){
            long before=backpack.revision();
            if(woodwork.leaveStair(entity,this)){
                planner.observe(LifePlanner.Goal.WOOD,true,backpack.revision()-before);return;
            }
        }
        // Complete a small terrain edit before probing a different objective.
        if(curfew&&!trapTrail&&trailDestination!=null)cancelTrail();
        if(!terrainLink.isEmpty()){
            boolean mineLink=terrainLinkMineAccess,timberLink=terrainLinkTimberAccess;
            if(clock-lastDangerAt<80||needs.food()<10||homeEmergency
                    ||!SupplyPolicy.continueTerrainLink(curfew,terrainLinkReturn,forestTrip||forestReturning,mineLink||timberLink))cancelTerrainLink();
            else if(workTerrainLink(entity)){
                planner.observe(mineLink?LifePlanner.Goal.MINE:terrainLinkReturn?LifePlanner.Goal.REST:LifePlanner.Goal.WOOD,true,0);return;
            }
        }
        if(trailDestination!=null){
            boolean escaping=trapTrail;Cell intended=trailDestination;
            long before=backpack.revision();
            if(workTrail(entity)){
                if(escaping&&trapTrail)trapState="clearing escape passage";
                planner.observe(planner.active(),true,backpack.revision()-before);
                return;
            }
            if(escaping){
                failedCuts.entrySet().removeIf(e->e.getValue()<=clock);
                if(failedCuts.size()>=24)failedCuts.remove(failedCuts.keySet().iterator().next());
                failedCuts.put(intended,clock+300);
                trapState="cut failed: "+trailState;
                nextTrapProbe=clock+10;
            }
        }
        // A return commitment owns navigation before generic transit/exploration.
        if(homeEmergency&&!repairSupplyTrip&&shelterSite!=null&&current.distanceSquared(shelterSite)>12*12){
            if(followHomeward(entity)){emergencyState="committed return home";planner.observe(LifePlanner.Goal.REPAIR,true,0);return;}
        }else if(!homeward.isEmpty()&&(shelterSite==null||!homeEmergency&&!curfew&&!idleReturn&&!forestReturning)){homeward.clear();homewardState="return no longer required";}
        if(mine!=null&&threat==null&&!underground&&!swimming&&!climbing&&mine.surfaceReturnStalled(shelterSite,current)){
            if(!idleReturn||idleReturnUntil<=0)idleReturnUntil=System.currentTimeMillis()+90000;
            idleReturn=true;homewardFailures=Math.max(homewardFailures,3);
            if(followHomeward(entity)||returnRescue(entity,backpack,shelterSite,planner)){
                decision="alternate surface mine return";planner.observe(LifePlanner.Goal.MINE,true,0);return;
            }
        }
        if(mine!=null&&threat==null&&mine.returnCommitted(shelterSite,current)){
            endDirectedMining(planner);
            if(!underground?mine.resumeSurfaceReturn(entity,this,shelterSite):mine.exitForFood(entity,this,shelterSite)){
                decision="committed verified mine return";planner.observe(LifePlanner.Goal.MINE,true,0);return;
            }
        }
        // Refresh once before the day/night planners. Existing trips and
        // emergency returns always retain their own survival checks.
        boolean travelStock=storage.travelStock(shelterSite,backpack.foodReserve());
        if(mine!=null)mine.travelStock(travelStock);
        if(mine!=null&&mine.mustExit(shelterSite,current,backpack,needs)&&moveCooldown<=0){
            if(mine.exitForFood(entity,this,shelterSite)){
                survivalPolicy="leaving mine for food";planner.observe(LifePlanner.Goal.MINE,true,0);return;
            }
        }
        if(curfew&&mine!=null&&mine.inMine(shelterSite,current)&&mine.leaveAtNight(entity,this,shelterSite)){
            planner.observe(LifePlanner.Goal.MINE,true,0);return;
        }
        // Physical escape is a survival action, not an ordinary daytime job.
        // Immediate threats, falling, water and the dedicated mine exit retain priority.
        boolean mineApproachOwned=mine!=null&&mine.workingMineApproach(shelterSite,current,this);
        boolean dryOutside=!mineApproachOwned&&!underground&&!swimming&&!climbing&&!sheltered&&shelterSite!=null
                &&!forestTrip&&!repairSupplyTrip&&clock-lastDangerAt>=40;
        boolean returnRequired=curfew||homeEmergency||idleReturn||forestReturning;
        if(!underground&&!swimming&&!climbing&&!sheltered&&shelterSite!=null&&clock-lastDangerAt>=80
                &&returnRequired&&returnRescue(entity,backpack,shelterSite,planner))return;
        if(dryOutside){
            if(dryRestRecovery(entity,backpack,shelterSite,planner,returnRequired)){
                if(curfew)nightState="emergency dry escape before curfew return";
                return;
            }
        }else resetDryWatch();
        if(curfew&&island!=null&&!island.inside(current)&&followHomeward(entity)){
            nightState="committed return to shelter";planner.observe(LifePlanner.Goal.REST,true,0);return;
        }
        // A low pocket outside the verified shaft can trap ordinary homeward/explore jobs.
        // Never interrupt the dedicated mine, water, forest or danger routines.
        if(!mineApproachOwned&&!underground&&!homeEmergency&&!forestTrip&&!forestReturning&&!swimming&&!climbing
                &&clock-lastDangerAt>=80&&needs.health()>=8&&needs.food()>0
                &&recoverLowGround(entity,planner))return;
        if(underground||homeEmergency||forestTrip||forestReturning||swimming||climbing){
            lowGroundRoute.clear();lowGroundSince=0;bestLowGroundMetric=Double.POSITIVE_INFINITY;lowGroundState="safety routine owns movement";
        }
        if(idleReturn){
            boolean released=shelterSite!=null&&idleReturnUntil>0&&clock-lastDangerAt>=80
                    &&(mine==null||!mine.returnCommitted(shelterSite,current))
                    &&PhysicalCapabilities.releaseIdleReturn(System.currentTimeMillis()>=idleReturnUntil,!homeEmergency&&!curfew&&!underground&&!swimming&&!climbing
                    && !forestReturning,current.distanceSquared(shelterSite)<=12*12,
                    neighbors(current.getWorld(),Cell.of(current)).stream().anyMatch(cell->surveyEdge(current.getWorld(),Cell.of(current),cell,shelterSite)));
            if(released||curfew||homeEmergency||shelterSite==null||(!harvestReturn&&needs.food()<=6&&backpack.foodReserve()==0)
                    ||island.inside(current)||(harvestReturn&&current.distanceSquared(shelterSite)<=10*10)){
                idleReturn=false;harvestReturn=false;idleSince=0;
                if(!curfew&&!homeEmergency)homeward.clear();
            }else if(followHomeward(entity)){
                decision="returning to settlement after exhausted search";
                planner.observe(LifePlanner.Goal.REST,true,0);return;
            }
        }
        // A verified rescue route is more important than food hunting in water.
        if(rescueRoute.isEmpty()&&!escapingPocket.isEmpty()){
            escapingPocket.clear();pocketState="exit interrupted";
        }
        if(!rescueRoute.isEmpty()){
            if(followRescue(entity)){
                planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;
            }
        }
        // Finish a committed shore crossing before restarting ordinary jobs.
        if(!crossing.isEmpty()){
            if(followCrossing(entity)){
                planner.observe(LifePlanner.Goal.EXPLORE,true,0);
                return;
            }
        }
        if(!climbRoute.isEmpty()){
            if(followClimb(entity)){
                planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;
            }
        }
        // Search water and attached vines together, before ordinary jobs.
        // Do not repeatedly abandon a feasible exit to hunt a passing fish.
        if(swimming||climbing){
            LifePlanner.Goal transitGoal=committedGoal==null?LifePlanner.Goal.EXPLORE:committedGoal;
            if(continueTransit(entity)){
                // Transit does not renew the entire work commitment forever.
                planner.observe(transitGoal,true,0);return;
            }
            deferFailedEntry();
            if(swimming&&leaveWater(entity)){planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;}
            if(routeTarget!=null){
                Location failed=routeTarget.clone();boolean wood=routeWood;
                rejectTarget(failed,wood);dropFocus();
            }
            if(clock>=nextRescue){
                nextRescue=clock+30;
                rescueAttempts++;
                if(findMixedExit(current)&&followRescue(entity)){
                    planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;
                }
                rescueFailures++;
                // A circular BFS cannot reach a distant bank within a small
                // node budget. Advance a validated directed segment instead.
                if(swimming&&guideOpenWater(entity)){
                    planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;
                }
                rescueState="no verified exit; retrying";
            }
            // Only fish while waiting for the next search, never while a
            // verified escape route exists. Search resumes after 30 calls.
            if(swimming&&needs.food()<=12&&!backpack.has(Material.FISHING_ROD)){
                long before=backpack.revision();
                if(foraging.surfaceFish(entity,this,backpack)){
                    planner.observe(LifePlanner.Goal.FOOD,true,backpack.revision()-before);return;
                }
            }
            state=swimming?"afloat; searching for reachable shore":"clinging to vines; searching for landing";
            planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;
        }
        rescueState="on dry land";
        if(cliffRecovery(entity,planner))return;
        // Small dry pockets can have legal neighboring cells but no usable
        // land route. Check connected land before choosing normal tasks.
        if(!underground&&!mineApproachOwned&&clock>=nextPocketProbe&&centered(current,Cell.of(current))&&canStand(current)){
            nextPocketProbe=clock+40;
            if(findPocketExit(current)){
                dropFocus();cancelSurvey("escaping water-enclosed pocket");
                interruptOtherJobs(LifePlanner.Goal.EXPLORE,woodwork,foraging,farming,cooking,livestock,renewal,memory,gear);
                if(followRescue(entity)){
                    planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;
                }
            }
        }
        // An actual geometric trap must take precedence over ordinary jobs.
        // Probe infrequently; use the existing bounded material-backed editor.
        if(!underground&&!mineApproachOwned&&clock>=nextTrapProbe&&centered(current,Cell.of(current))&&canStand(current)){
            nextTrapProbe=clock+30;
            if(neighbors(current.getWorld(),Cell.of(current)).isEmpty()){
                trapAttempts++;
                dropFocus();cancelSurvey("isolated on land");clearRoute();explorationRoute.clear();
                if(beginTrail(entity,null,false,true)){
                    trapState="opening emergency passage";
                    planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;
                }
                if(buildSupport(entity,null,false)){
                    trapState="building emergency support";
                    planner.observe(LifePlanner.Goal.EXPLORE,true,0);return;
                }
                trapState="no safe edit available: "+trailState;
            }else if(!trapTrail)trapState="legal exit available";
        }
        boolean settled=island!=null && island.complete();
        Location shelter=island==null?null:island.site();
        if(homeEmergency&&(forestTrip||forestReturning)){forestTrip=false;forestReturning=false;forestRoute.clear();forestHeading=null;forestBlocker="home emergency";forestState="interrupted by home emergency";}
        if(homeEmergency&&emergencyHome(entity,island,backpack,woodwork,needs,planner,saveSite,farming,foraging,cooking))return;
        if(!homeEmergency&&settled&&needs.recovering()&&needs.food()>=18&&island.secureShelter()){
            if(island.secureInterior(current)){
                dropFocus();clearRoute();cancelSurvey("recovering after injury");explorationRoute.clear();
                closeHomeDoor(entity);state="recovering health in shelter";decision="injury recovery";
                planner.observe(LifePlanner.Goal.REST,true,0);return;
            }
            if(current.distanceSquared(shelter)<=144&&approach(entity,shelter)){
                state="returning to recover health";decision="injury recovery";
                planner.observe(LifePlanner.Goal.REST,true,0);return;
            }
        }
        if(settled){int target=Math.max(storage.foodTarget(shelter),needs.dailyFoodBudget()+5);if(mine!=null&&mine.wantsPreparation(shelter))target=Math.max(target,SupplyPolicy.TRAVEL_NUTRITION);farming.foodTarget(target);foraging.foodTarget(target);}
        storage.reserveExpedition(settled&&backpack.foodReserve()>=StorageBrain.CARRY_FOOD&&mine!=null&&mine.wantsPreparation(shelter));
        // Food reserve gets a dedicated early turn, before optional projects.
        if(needs.food()<=8&&settled&&!homeEmergency&&backpack.foodReserve()<30&&clock-lastDangerAt>=40
                &&(!curfew||island.secureInterior(current))){
            long before=backpack.revision();
            if(!curfew&&storage.stock(shelter,Material.BREAD)>0&&storage.takeSupply(entity,this,backpack,shelter,Material.BREAD,6)){
                decision="emergency pantry refill";planner.observe(LifePlanner.Goal.STORAGE,true,backpack.revision()-before);return;
            }
            if((!curfew||backpack.count(Material.WHEAT)>=3)&&farming.tick(entity,this,backpack,needs,shelter)){
                decision="survival harvest before optional work";planner.observe(LifePlanner.Goal.FARM,true,backpack.revision()-before);return;
            }
            if(!curfew&&backpack.foodReserve()<15&&!farming.hasRipe()&&foraging.tick(entity,this,backpack,needs)){
                decision="emergency real food or fishing";planner.observe(LifePlanner.Goal.FOOD,true,backpack.revision()-before);return;
            }
        }
        if(!homeEmergency&&forestReturning&&!underground&&!swimming&&!climbing&&shelter!=null&&clock-lastDangerAt>=80
                &&forestExpedition(entity,shelter,backpack,needs,woodwork,planner))return;
        if(!homeEmergency&&nightRoutine(entity,island,backpack,woodwork,needs,planner,saveSite)){
            planner.gateway().blocked(Reason.NIGHT);return;
        }
        state=decision="waiting for Intelligence";
        if(miningRequest!=null){
            if(!homeEmergency&&!curfew&&!nightWindow&&!swimming&&!climbing&&!marine.active()&&clock-lastDangerAt>=80&&settled&&shelter!=null){
                directedMining(entity,shelter,needs,backpack,planner,woodwork,island);return;
            }
            endDirectedMining(planner);
        }
        if(underground){
            planner.gateway().blocked(Reason.MINE_EXIT);
            mine.exitForFood(entity,this,shelter);
            return;
        }
        if(needs.food()<=8){
            planner.gateway().blocked(Reason.EMERGENCY_FOOD);
            if(!curfew)foraging.tick(entity,this,backpack,needs);
            return;
        }
        if(!settled||shelter==null){planner.gateway().blocked(Reason.NO_SETTLEMENT);return;}
        if(clock-lastDangerAt<80){planner.gateway().blocked(Reason.RECENT_DANGER);return;}
        if(homeEmergency||swimming||climbing||marine.active())return;
        if(nightWindow){planner.gateway().blocked(Reason.NIGHT);return;}
        if(forestReturning||idleReturn){planner.gateway().blocked(Reason.RETURNING);return;}
        physicalWork(entity,shelter,needs,backpack,planner,woodwork,farming,foraging,memory,crafting,cooking);
    }

    private final ArrayDeque<Cell> surveyReturn=new ArrayDeque<>();
    private DirectorFrontier.Survey<Cell> widerSearch;
    private Cell scanCell;
    private long nextPhysicalScan;
    private Woodwork.TimberJob timberJob;
    private StorageBrain.Upkeep stockJob;
    private StorageBrain.ReserveFood foodJob;
    private Reason foodAccess=Reason.NO_FOOD_SOURCE;
    private boolean breadReady;
    private boolean cropReady,gradeReady,mineWork,buildWork,craftWork;
    private long scanRevision;
    private int directedLogs,directedHarvests,directedTransfers,directedEdits,verifiedReturns;
    String physicalOutcomes(){
        return "Directed logs/harvests/items transferred/terrain edits/survey returns this session: "
            +directedLogs+"/"+directedHarvests+"/"+directedTransfers+"/"+directedEdits+"/"+verifiedReturns
            +"\nReserve provisioning: "+storage.reserveAccessState()+" | Bread recipe reachable: "+breadReady;
    }
    private GoalInbox.Request localRequest;
    private GoalInbox.Request miningRequest;
    private int miningBaseline;
    private static final long DIRECTED_MINE_WORK_MS=174_000;

    private void endDirectedMining(LifePlanner planner){
        if(miningRequest==null)return;
        if(mine!=null)planner.gateway().completeMine(miningRequest,Math.min(256,Math.max(0,mine.directedMined()-miningBaseline)));
        miningRequest=null;scanCell=null;
    }
    private void directedMining(Mannequin body,Location site,SurvivalNeeds needs,Backpack bag,LifePlanner planner,Woodwork wood,IslandBuilder island){
        planner.gateway().blocked(Reason.REQUEST_ACTIVE);
        boolean committed=site!=null&&mine!=null&&(mine.inMine(site,body.getLocation())||mine.transitPending(site,body.getLocation()));
        boolean stop=mine==null||site==null||!planner.gateway().authorized(miningRequest)||needs.health()<16||needs.food()<12
                ||System.currentTimeMillis()-miningRequest.issued()>=DIRECTED_MINE_WORK_MS||mine.directedMined()-miningBaseline>=16;
        long before=bag.revision();
        if(!stop){
            boolean departing=committed||mine.readyDeparture(site,body.getLocation(),bag,needs);
            boolean work=departing?mine.tick(body,this,bag,site,needs,island,wood)
                :mine.prepareExpedition(body,this,bag,site,needs,island,wood);
            if(work){
                decision=departing?"Intelligence: mining expedition":"Intelligence: preparing mining loadout";
                // Inventory changes during preparation are not mined resources.
                if(departing)planner.observe(LifePlanner.Goal.MINE,true,bag.revision()-before);
                return;
            }
        }
        endDirectedMining(planner);
        if(committed)mine.exitForFood(body,this,site);
        decision="Intelligence: mining shift ended";
    }
    private static final String SURVEY_RETURN="returning from verified survey";

    // Core owns territory decisions. Physical movement remains local, loaded and reversible.
    private boolean corePrivateBuffer(Location p){
        return pirateLedger!=null&&pirateLedger.secrets.railExcluded(p);
    }
    private boolean coreMineTransit(Location p){
        return mine!=null&&pirateLedger!=null&&pirateLedger.secrets.mineTransitAllowed(p,mine.coreRegisteredAccess(shelterSite,p));
    }
    private boolean coreMineSideWork(Location p){
        return mine!=null&&(mine.coreRegisteredSideStand(shelterSite,p)||mine.coreRegisteredMappedStand(shelterSite,p))&&!corePrivateBuffer(p)
            &&naturalTunnelCell(p)&&p.getBlock().getLightLevel()>=8;
    }
    private boolean coreMineEnvelope(Location p){
        return shelterSite!=null&&shelterSite.getWorld().equals(p.getWorld())
            &&(p.distanceSquared(shelterSite)<=24*24||mine!=null&&(mine.coreRegisteredStand(shelterSite,p)||coreMineSideWork(p)||coreBranchStand(p)));
    }
    private boolean coreMineOnlyEdge(Location a,Location b){
        return corePrivateBuffer(a)||corePrivateBuffer(b)||coreBranchDepth(a)>0||coreBranchDepth(b)>0||mine!=null&&shelterSite!=null&&shelterSite.getWorld().equals(a.getWorld())
            &&(mine.coreRegisteredStep(shelterSite,a)>0||mine.coreRegisteredStep(shelterSite,b)>0
                ||a.distanceSquared(shelterSite)>24*24&&(mine.coreRegisteredStand(shelterSite,a)||mine.coreRegisteredSideStand(shelterSite,a)||mine.coreRegisteredMappedStand(shelterSite,a))
                ||b.distanceSquared(shelterSite)>24*24&&(mine.coreRegisteredStand(shelterSite,b)||mine.coreRegisteredSideStand(shelterSite,b)||mine.coreRegisteredMappedStand(shelterSite,b)));
    }
    private boolean coreNavigationCell(Location p){
        World w=p.getWorld();
        return w!=null&&p.getBlockY()>w.getMinHeight()&&p.getBlockY()+1<w.getMaxHeight()
            &&w.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)&&w.getWorldBorder().isInside(p)
            &&(!corePrivateBuffer(p)||coreMineTransit(p));
    }
    private String coreNavigationEdgeReason(World w,Cell from,Cell to){
        Location a=from.at(w),b=to.at(w);
        if(!coreNavigationCell(a)||!coreNavigationCell(b))return "CELL_UNAVAILABLE";
        if(Math.abs(from.y()-to.y())>1||Math.abs(from.x()-to.x())+Math.abs(from.z()-to.z())!=1)return "NOT_ADJACENT";
        if(!canStand(a))return "ORIGIN_STAND";
        if(!canStand(b))return "TARGET_STAND";
        if(!coreDryColumn(a)||!coreDryColumn(b))return "WATER";
        // Light is a risk observation, not a physical collision constraint.
        if(coreDoorOrGate(a)||coreDoorOrGate(b)||!coreOpenDoorSweep(a,b))return "DOOR_OR_GATE";
        if(from.y()!=to.y()){
            var lower=from.y()<to.y()?a:b;
            var upperClearance=lower.clone().add(0,1,0);
            if(coreDoorOrGate(upperClearance))return "DOOR_OR_GATE";
            if(!coreDryColumn(upperClearance))return "WATER";
        }else{
            for(int i=1;i<4;i++){
                var intermediate=a.clone().add((b.getX()-a.getX())*i/4.0,0,(b.getZ()-a.getZ())*i/4.0);
                if(!canStand(intermediate))return "INTERMEDIATE_STAND";
            }
        }
        if(!legal(w,from,to))return "FORWARD_GEOMETRY";
        if(!legal(w,to,from))return "RETURN_GEOMETRY";
        return "CLEAR";
    }
    private boolean coreDryColumn(Location p){
        var world=p.getWorld();int y=p.getBlockY();
        if(y<=world.getMinHeight()||y+1>=world.getMaxHeight()||!world.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))return false;
        return !waterCell(p.getBlock())&&!waterCell(p.clone().add(0,1,0).getBlock())&&!waterCell(p.clone().add(0,-1,0).getBlock());
    }
    private boolean coreDoorOrGate(Location p){
        if(p.getBlockY()+1>=p.getWorld().getMaxHeight())return true;
        var feet=p.getBlock().getBlockData();var head=p.clone().add(0,1,0).getBlock().getBlockData();
        if(isHomeDoorCell(p)&&feet instanceof Door bottom&&head instanceof Door top)
            return !bottom.isOpen()||!top.isOpen();
        return feet instanceof Door||feet instanceof Gate||head instanceof Door||head instanceof Gate;
    }
    // A managed door is passable to legacy movement even when closed. Core
    // must independently check the live pair and the entire swept body box.
    private boolean coreOpenDoorSweep(Location a,Location b){
        if(!isHomeDoorCell(a)&&!isHomeDoorCell(b))return true;
        if(a.getBlockY()!=b.getBlockY())return false;
        Location door=isHomeDoorCell(a)?a:b;
        if(coreDoorOrGate(door))return false;
        var sweep=new BoundingBox(Math.min(a.getX(),b.getX())-HALF_WIDTH,a.getY(),
            Math.min(a.getZ(),b.getZ())-HALF_WIDTH,Math.max(a.getX(),b.getX())+HALF_WIDTH,
            a.getY()+2,Math.max(a.getZ(),b.getZ())+HALF_WIDTH);
        return CoreDoorTraversal.clear(sweep,door.getBlock().getBoundingBox(),door.clone().add(0,1,0).getBlock().getBoundingBox());
    }
    // Same enumerator for observation, search and live command resolution.
    // Generic cardinal moves keep their original first-height rule; exact
    // registered stairs must not disappear behind a different height choice.
    private java.util.List<Cell> coreNavigationNeighbors(World world,Cell from){
        var next=new java.util.LinkedHashSet<Cell>();
        if(mine!=null){
            var here=from.at(world);
            var deeper=mine.coreNextRegisteredStand(shelterSite,here);
            var shallower=mine.corePreviousRegisteredStand(shelterSite,here);
            if(deeper!=null&&coreNavigationEdge(world,from,Cell.of(deeper)))next.add(Cell.of(deeper));
            if(shallower!=null&&coreNavigationEdge(world,from,Cell.of(shallower)))next.add(Cell.of(shallower));
        }
        for(int[] d:DIRECTIONS)for(int dy:new int[]{0,-1,1}){
            var to=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
            if(coreNavigationEdge(world,from,to)){next.add(to);break;}
        }
        return java.util.List.copyOf(next);
    }
    private boolean coreNavigationEdge(World w,Cell from,Cell to){
        return coreNavigationEdgeReason(w,from,to).equals("CLEAR");
    }

    boolean localWorkCell(Location p){
        return shelterSite!=null&&shelterSite.getWorld().equals(p.getWorld())&&inWorkArea(p)
                &&p.distanceSquared(shelterSite)<=24*24&&p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)
                &&(mine==null||!mine.inMine(shelterSite,p)&&!mine.protectRoute(p))
                &&(pirateLedger==null||!pirateLedger.secrets.railExcluded(p));
    }

    // The existing stock-access engineer may inspect or repair a real food
    // chest only inside the daytime safety boundary and an authorized EAT.
    boolean reserveAccessWindow(Location here,Location chest){
        return localWorkCell(here)&&localWorkCell(chest)&&canStand(here)
                &&!homeEmergency&&!swimming&&!climbing&&clock-lastDangerAt>=80
                &&!here.getWorld().isThundering()&&StockAccessPolicy.workTime(here.getWorld().getTime());
    }

    // A portable table is a survival prerequisite, not ordinary construction.
    private Block emergencyBreadTable(Mannequin body,Backpack bag){
        return emergencyBreadTableAt(body,bag,body.getLocation(),body.getEyeLocation());
    }
    private Block emergencyBreadTableAt(Mannequin body,Backpack bag,Location stand,Location eye){
        if(bag.count(Material.WHEAT)<3||!bag.has(Material.CRAFTING_TABLE)
                ||bag.plainCapacity(Material.BREAD)<=0||!canStand(stand))return null;
        Cell from=Cell.of(stand);World world=body.getWorld();
        for(int[] d:DIRECTIONS){
            Location candidate=from.at(world).add(d[0],0,d[1]);
            if(!world.isChunkLoaded(candidate.getBlockX()>>4,candidate.getBlockZ()>>4))continue;
            Block block=candidate.getBlock();
            if(block.getType().isAir()&&fieldTableSafe(block,body)
                    &&solidFooting(block.getRelative(0,-1,0))
                    &&landscapeVisible(eye,block,true))return block;
        }
        return null;
    }
    static boolean coreDaylight(long time){return time>=0&&(time<12000||time>=23000&&time<24000);}
    static boolean coreOutdoorWorkAllowed(long time,boolean committed,boolean dusk){return coreDaylight(time)&&!committed&&!dusk;}

    // Stationary recipes may run in a verified closed room. Portable tables still edit the world.
    static boolean coreCraftTimeAllowed(String skill,double food,boolean night,boolean thunder,long time,boolean sheltered){
        boolean portable=com.holovin.vitia.runtime.InventorySkills.PORTABLE_BREAD.equals(skill);
        boolean bread=com.holovin.vitia.runtime.InventorySkills.CRAFT_BREAD.equals(skill);
        if((bread||portable)&&food<=6)return !thunder||sheltered;
        if(sheltered&&!portable&&(bread||food>=16&&java.util.Set.of(com.holovin.vitia.runtime.InventorySkills.CRAFT_PICK,
                com.holovin.vitia.runtime.InventorySkills.PLANKS,com.holovin.vitia.runtime.InventorySkills.STICKS,com.holovin.vitia.runtime.InventorySkills.BAMBOO_STICKS).contains(skill)))return true;
        return !thunder&&coreOutdoorWorkAllowed(time,night,false);
    }

    // Caller must reserve a scoped command before invoking.
    com.holovin.vitia.runtime.BreadExecution.Port breadPhysicalPort(Mannequin body,Backpack bag,
            SurvivalNeeds needs,IslandBuilder island,GearBrain gear){
        if(!org.bukkit.Bukkit.isPrimaryThread())throw new IllegalStateException("Paper thread required");
        return new com.holovin.vitia.runtime.BreadExecution.Port(){
            public com.holovin.vitia.runtime.BreadExecution.Stock stock(){
                return new com.holovin.vitia.runtime.BreadExecution.Stock(bag.count(Material.WHEAT),
                    bag.count(Material.BREAD),bag.count(Material.CRAFTING_TABLE));
            }
            public boolean safe(String skill){
                if(com.holovin.vitia.runtime.InventorySkills.EAT_BREAD.equals(skill))return org.bukkit.Bukkit.isPrimaryThread()&&body!=null&&body.isValid()&&!body.isDead()&&!paused&&needs!=null&&needs.food()<16&&bag.count(Material.BREAD)>0&&!coreTask.busy()&&motion==null&&externalCommand==null&&externalTerminal==null;
                if(!org.bukkit.Bukkit.isPrimaryThread()||body==null||!body.isValid()||body.isDead()
                    ||paused||needs==null||island==null||gear==null||shelterSite==null
                    ||motion!=null||externalCommand!=null||externalTerminal!=null||localRequest!=null
                    ||miningRequest!=null||directorRequest!=null||storage.movingStock()
                    ||marine.atSea()||swimming||climbing||forestReturning||forestTrip||expectedPillarLanding!=null)return false;
                var here=body.getLocation();
                if(!here.getWorld().equals(shelterSite.getWorld())||!localWorkCell(here)||!canStand(here)
                    ||touchesWater(here))return false;
                if(pirateLedger!=null&&(pirateLedger.secrets.refugeSheltered(here)||pirateLedger.secrets.refugeOwns(here,WanderController.this)))return false;
                boolean sheltered=island.secureInterior(here);
                if(!coreCraftTimeAllowed(skill,needs.food(),nightActive||duskDue(here,needs),here.getWorld().isThundering(),here.getWorld().getTime(),sheltered))return false;
                if(gear.creeperThreat(body,sheltered)!=null||gear.threat(body,sheltered)!=null
                    )return false;
                if(com.holovin.vitia.runtime.InventorySkills.CRAFT_PICK.equals(skill))return bag.count(Material.IRON_PICKAXE)==0&&bag.count(Material.IRON_INGOT)>=3&&bag.count(Material.STICK)>=2&&bag.plainCapacity(Material.IRON_PICKAXE)>0&&shadowWorkbench(body)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT;
                if(com.holovin.vitia.runtime.InventorySkills.PLANKS.equals(skill))return bag.count(Material.OAK_LOG)>=1&&bag.plainCapacity(Material.OAK_PLANKS)>=4;
                if(com.holovin.vitia.runtime.InventorySkills.STICKS.equals(skill))return bag.count(Material.OAK_PLANKS)>=2&&bag.plainCapacity(Material.STICK)>=4;
                if(com.holovin.vitia.runtime.InventorySkills.BAMBOO_STICKS.equals(skill))return bag.count(Material.BAMBOO)>=4&&bag.plainCapacity(Material.STICK)>=2;
                if(bag.count(Material.WHEAT)<3||bag.plainCapacity(Material.BREAD)<=0)return false;
                return com.holovin.vitia.runtime.InventorySkills.PORTABLE_BREAD.equals(skill)
                    ?emergencyBreadTable(body,bag)!=null
                    :com.holovin.vitia.runtime.InventorySkills.CRAFT_BREAD.equals(skill)
                        &&shadowWorkbench(body)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT;
            }
            public com.holovin.vitia.runtime.BreadExecution.Result resource(String skill){
                if(com.holovin.vitia.runtime.InventorySkills.EAT_BREAD.equals(skill)){
                    if(!safe(skill))return com.holovin.vitia.runtime.BreadExecution.Result.REFUSED;
                    int before=bag.count(Material.BREAD); double hunger=needs.food();
                    if(!bag.consumePlain(Material.BREAD,1))return com.holovin.vitia.runtime.BreadExecution.Result.REFUSED;
                    needs.eat(5);
                    return bag.count(Material.BREAD)==before-1&&needs.food()==Math.min(20,hunger+5)
                        ?com.holovin.vitia.runtime.BreadExecution.Result.VERIFIED:com.holovin.vitia.runtime.BreadExecution.Result.UNCERTAIN;
                }
                if(com.holovin.vitia.runtime.InventorySkills.CRAFT_PICK.equals(skill)){
                    return com.holovin.vitia.runtime.ResourceCraft.pick(new com.holovin.vitia.runtime.ResourceCraft.PickPort(){
                        public boolean safe(){return safeResourceCraft(skill);}
                        public com.holovin.vitia.runtime.ResourceCraft.PickStock stock(){return new com.holovin.vitia.runtime.ResourceCraft.PickStock(bag.count(Material.IRON_INGOT),bag.count(Material.STICK),bag.count(Material.IRON_PICKAXE));}
                        public boolean craft(){return bag.craft(Map.of(Material.IRON_INGOT,3,Material.STICK,2),new ItemStack(Material.IRON_PICKAXE));}
                    });
                }
                boolean planks=com.holovin.vitia.runtime.InventorySkills.PLANKS.equals(skill);
                boolean bamboo=com.holovin.vitia.runtime.InventorySkills.BAMBOO_STICKS.equals(skill);
                Material input=planks?Material.OAK_LOG:bamboo?Material.BAMBOO:Material.OAK_PLANKS;
                Material output=planks?Material.OAK_PLANKS:Material.STICK;
                int count=planks?1:bamboo?4:2;
                int produced=bamboo?2:4;
                return com.holovin.vitia.runtime.ResourceCraft.execute(count,produced,new com.holovin.vitia.runtime.ResourceCraft.Port(){
                    public boolean safe(){return (planks||bamboo||com.holovin.vitia.runtime.InventorySkills.STICKS.equals(skill))&&breadSafe();}
                    private boolean breadSafe(){return safeResourceCraft(skill);}
                    public int input(){return bag.count(input);}
                    public int output(){return bag.count(output);}
                    public boolean craft(){return bag.craft(Map.of(input,count),new ItemStack(output,produced));}
                });
            }
            private boolean safeResourceCraft(String skill){return safe(skill);}
            public boolean craftOne(String skill){
                if(!safe(skill))return false;
                if(com.holovin.vitia.runtime.InventorySkills.PORTABLE_BREAD.equals(skill))return emergencyBread(body,bag);
                boolean crafted=bag.craft(Map.of(Material.WHEAT,3),new ItemStack(Material.BREAD,1));
                if(crafted){body.swingMainHand();setWorkState("crafted bread at verified workbench");}
                return crafted;
            }
        };
    }
    private boolean emergencyBread(Mannequin body,Backpack bag){
        Block table=emergencyBreadTable(body,bag);
        if(table==null||!bag.consumePlain(Material.CRAFTING_TABLE,1))return false;
        table.setType(Material.CRAFTING_TABLE,false);
        boolean crafted=false;
        try{
            crafted=bag.craft(Map.of(Material.WHEAT,3),new ItemStack(Material.BREAD,1));
        }finally{
            // Recover only our own unchanged temporary block, and never duplicate it.
            if(table.getType()==Material.CRAFTING_TABLE&&bag.addAll(List.of(new ItemStack(Material.CRAFTING_TABLE))))
                table.setType(Material.AIR,false);
        }
        if(crafted){body.swingMainHand();setWorkState("crafted emergency bread at portable table");}
        return crafted;
    }

    private boolean provisionFood(Mannequin body,Location site,Backpack bag,FarmingBrain farm){
        if(foodJob!=null&&!foodJob.recovery())return storage.refillReserve(body,this,bag,foodJob);
        if(farm.probeBread(site,body.getLocation(),this,bag))
            return farm.provisionBread(body,this,bag,site);
        if(emergencyBread(body,bag))return true;
        if(cropReady){
            // A wheat cut may increase ingredients, not nutrition. Continue
            // under the same authorization toward an actual bread/food gain.
            if(farm.probeHarvest(site,body.getLocation(),this,bag))
                return farm.maintainHarvest(body,this,bag,site);
            cropReady=false;
        }
        return foodJob!=null&&storage.refillReserve(body,this,bag,foodJob);
    }
    private void clearPhysicalOrder(){
        if(localRequest!=null&&localRequest.intent()==GoalInbox.Intent.EAT
                &&foodJob!=null&&foodJob.recovery())cancelStockAccess();
        localRequest=null;scanCell=null;
    }

    private boolean surveyEdge(World w,Cell from,Cell to,Location site){
        Location a=from.at(w),b=to.at(w);
        return inWorkArea(a)&&inWorkArea(b)&&a.distanceSquared(site)<=32*32&&b.distanceSquared(site)<=32*32
                &&w.isChunkLoaded(from.x()>>4,from.z()>>4)&&w.isChunkLoaded(to.x()>>4,to.z()>>4)
                &&Math.abs(from.y()-to.y())<=1&&Math.abs(to.y()-site.getBlockY())<=3
                &&canStand(a)&&canStand(b)&&a.getBlock().getLightLevel()>=8&&b.getBlock().getLightLevel()>=8
                &&(mine==null||!mine.inMine(site,b)&&!mine.protectRoute(b)&&!mine.protectRoute(a))
                &&(pirateLedger==null||!pirateLedger.secrets.railExcluded(b)&&!pirateLedger.secrets.railExcluded(a))
                &&legal(w,from,to)&&legal(w,to,from)&&progressEdge(w,from,to)&&progressEdge(w,to,from);
    }

    private Reason frontier(Location here,Location site,SurvivalNeeds needs,Backpack bag){
        World w=here.getWorld();Cell from=Cell.of(here);
        if(storage.movingStock())return Reason.STOCK_IN_TRANSIT;
        if(needs.health()<16)return Reason.LOW_HEALTH;
        if(needs.food()<16)return Reason.FOOD_WINDOW;
        if(bag.foodReserve()<StorageBrain.CARRY_FOOD)return Reason.LOW_RESERVE;
        if(w.hasStorm())return Reason.STORM;
        if(w.getTime()>=8500&&w.getTime()<23000)return Reason.TOO_LATE;
        if(!centered(here,from)||!canStand(here))return Reason.INVALID_STAND;
        if(directorRequest==null){
            if(!from.equals(directorPlanOrigin)){
                directorPlanOrigin=from;directorPath.clear();directorTarget=null;
                widerSearch=null;nextDirectorPlan=0;
            }
            if(directorTarget==null){
                if(clock<nextDirectorPlan)return Reason.NO_REVERSIBLE_FRONTIER;
                if(widerSearch==null)widerSearch=new DirectorFrontier.Survey<>(from);
                directorPath.addAll(widerSearch.advance(
                    a->neighbors(w,a).stream().filter(b->surveyEdge(w,a,b,site)).toList(),
                    b->w.isChunkLoaded(b.x()>>4,b.z()>>4)&&unexplored(b,w)));
                if(!widerSearch.finished())return Reason.SEARCHING;
                widerSearch=null;directorTarget=directorPath.peekLast();
                if(directorTarget==null){nextDirectorPlan=clock+100;return Reason.NO_REVERSIBLE_FRONTIER;}
            }
        }
        if(shadowPublisher!=null&&directorRequest!=null&&directorPlanner!=null
                &&directorPlanner.explorationPending(directorRequest)&&!directorPath.isEmpty()
                &&from.equals(directorExpected)&&!surveyEdge(w,from,directorPath.peekFirst(),site)){
            var next=directorPath.peekFirst();
            if(next.y()==from.y()){
                String direction=next.x()==from.x()+1&&next.z()==from.z()?"east":
                    next.x()==from.x()-1&&next.z()==from.z()?"west":
                    next.z()==from.z()+1&&next.x()==from.x()?"south":
                    next.z()==from.z()-1&&next.x()==from.x()?"north":null;
                if(direction!=null){
                    shadowBlockedEdge=new com.holovin.vitia.runtime.BlockedEdgeEvent(
                        directorRequest.cursor(),directorRequest.issued(),direction,System.currentTimeMillis());
                    shadowPrivateEdge=null;
                    var identity=shadowIdentity==null?null:shadowIdentity.getNow(null);
                    if(identity!=null){
                        var edge=identity.edge(w.getUID(),from.x(),from.y(),from.z(),next.x(),next.y(),next.z());
                        shadowPrivateEdge="private."+shadowBlockedEdge.fact()+"."+identity.world(w.getUID())+"."+edge.from()+"."+edge.to();
                    }
                }
            }
        }
        if(directorTarget==null||directorPath.isEmpty()||!w.isChunkLoaded(directorTarget.x()>>4,directorTarget.z()>>4)
                ||!unexplored(directorTarget,w)||!surveyEdge(w,from,directorPath.peekFirst(),site)){
            clearDirectorSurvey(true);
            return Reason.NO_REVERSIBLE_FRONTIER;
        }
        return Reason.READY;
    }

    private void surveyMove(Mannequin body,LifePlanner planner,GoalInbox.Request order){
        Cell from=Cell.of(body.getLocation());
        if(!planner.gateway().explorationPending(order)||directorRequest!=null&&!from.equals(directorExpected)){
            clearDirectorSurvey(true);return;
        }
        directorRequest=order;directorPlanner=planner;
        directorExpected=directorPath.removeFirst();
        if(!move(body,from,directorExpected,DIRECTOR_SURVEY_ACTION)){clearDirectorSurvey(true);return;}
        decision="Intelligence: verified survey";
        planner.observe(LifePlanner.Goal.EXPLORE,true,0);
    }

    private void physicalWork(Mannequin body,Location site,SurvivalNeeds needs,Backpack bag,LifePlanner planner,
                              Woodwork wood,FarmingBrain farm,ForagingBrain forage,WorldMemory memory,CraftingBrain crafting,CookingBrain cooking){
        Location here=body.getLocation();Cell from=Cell.of(here);
        int provisionTarget=mine!=null&&mine.wantsPreparation(site)?Math.max(StorageBrain.CARRY_FOOD,SupplyPolicy.TRAVEL_NUTRITION):StorageBrain.CARRY_FOOD;
        if(directorRequest!=null){
            planner.gateway().blocked(Reason.REQUEST_ACTIVE);
            if(!planner.gateway().explorationPending(directorRequest)||frontier(here,site,needs,bag)!=Reason.READY)
                clearDirectorSurvey(true);
            else{surveyMove(body,planner,directorRequest);return;}
        }
        // Only confirmed outbound arrivals add a breadcrumb. Safety may preempt at any tick.
        if(!surveyReturn.isEmpty()){
            planner.gateway().blocked(Reason.RETURNING);
            decision="returning from survey";
            Cell step=surveyReturn.peekFirst();
            if(surveyEdge(here.getWorld(),from,step,site)&&move(body,from,step,SURVEY_RETURN))return;
            surveyReturn.clear();
            idleReturn=true;idleReturnUntil=System.currentTimeMillis()+45000;
            return;
        }
        if(here.distanceSquared(site)>24*24){
            planner.gateway().blocked(Reason.OUTSIDE_LOCAL_AREA);
            idleReturn=true;idleReturnUntil=System.currentTimeMillis()+45000;
            return;
        }
        if(!planner.gateway().directorEnabled()){planner.gateway().blocked(Reason.MAILBOX_OFF);return;}
        if(!canStand(here)){planner.gateway().blocked(Reason.INVALID_STAND);return;}
        if(!centered(here,from)){
            planner.gateway().blocked(Reason.RECOVERY);
            center(body,from);return;
        }
        if(localRequest!=null&&!planner.gateway().authorized(localRequest))clearPhysicalOrder();
        if(localRequest==null){
            Reason exploration=frontier(here,site,needs,bag);
            if(!from.equals(scanCell)||clock>=nextPhysicalScan||bag.revision()!=scanRevision){
                scanCell=from;nextPhysicalScan=clock+40;scanRevision=bag.revision();
                timberJob=null;stockJob=null;foodJob=null;cropReady=false;gradeReady=false;breadReady=false;
                foodAccess=Reason.NO_FOOD_SOURCE;
                mineWork=mine!=null&&mine.wantsPreparation(site);
                buildWork=workshopIsland.directedBuildOpportunity(bag);
                craftWork=crafting.directedOpportunity(this,bag);
                if(PhysicalCapabilities.provisioning(needs.food(),needs.health(),bag.foodReserve(),provisionTarget)){
                    foodJob=storage.probeReserveFood(body,this,bag,site);
                    breadReady=farm.probeBread(site,here,this,bag)||emergencyBreadTable(body,bag)!=null;
                    // A low carried reserve is a reason to check ripe crops,
                    // not a reason to hide them from the external mind.
                    cropReady=farm.probeHarvest(site,here,this,bag);
                    foodAccess=foodJob!=null||breadReady||cropReady?Reason.READY:
                        storage.pantryNutrition(site)>0||farm.hasRipe()||bag.count(Material.WHEAT)>=3
                            ?Reason.NO_VERIFIED_ROUTE:Reason.NO_FOOD_SOURCE;
                }
                if(needs.health()>=14&&needs.food()>=16){
                    stockJob=storage.probeUpkeep(body,this,bag,site);
                    if(bag.foodReserve()>=30){
                        if(bag.usedSlots()<26)timberJob=wood.probeTimber(body,this,memory);
                        if(!cropReady)cropReady=farm.probeHarvest(site,here,this,bag);
                        gradeReady=bag.foodReserve()>=65&&groundBudgetAvailable()
                            &&here.distanceSquared(site)<=(GROUNDS_RADIUS+2)*(GROUNDS_RADIUS+2)
                            &&prepareLandscape(body,site,bag,true);
                    }
                }
            }
            var sample=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(needs.food(),needs.health(),
                bag.foodReserve(),bag.usedSlots(),timberJob!=null,cropReady,stockJob!=null,gradeReady,exploration,foodAccess),provisionTarget)
                    .future(mineWork,buildWork,crafting.enabled(),craftWork)
                    .mining(mine==null?Reason.NO_MINE_WORK:mine.directedReason(site,here,bag,needs))
                    .work(needs.health()<14?Reason.LOW_HEALTH:needs.food()<16?Reason.FOOD_WINDOW:bag.foodReserve()<30?Reason.LOW_RESERVE:buildWork?Reason.READY:Reason.NO_BUILD_WORK,
                          needs.health()<14?Reason.LOW_HEALTH:needs.food()<16?Reason.FOOD_WINDOW:bag.foodReserve()<30?Reason.LOW_RESERVE:craftWork?Reason.READY:Reason.NO_RECIPE,true);
            var request=planner.gateway().physicalOrder(sample,needs.food(),needs.health());
            if(request==null){
                // Reposition the body only when the mind has no advertised work.
                // This is a bounded sensor recovery, not an autonomous work order.
                if(sample.offers().isEmpty()&&clock>=nextIdleProbe&&needs.health()>=16
                        &&needs.food()>=16&&bag.foodReserve()>=30&&!here.getWorld().hasStorm()
                        &&here.getWorld().getTime()<8500){
                    nextIdleProbe=clock+200;
                    World w=here.getWorld();
                    var recovery=DirectorFrontier.route(from,
                        a->neighbors(w,a).stream()
                            .filter(b->localWorkCell(b.at(w))&&surveyEdge(w,a,b,site)).toList(),
                        b->!idleProbeVisited.contains(b));
                    Cell next=recovery.isEmpty()?null:recovery.getFirst();
                    if(next==null&&!idleProbeVisited.isEmpty()){
                        // Exhaustion is temporary: revisit after a bounded pause.
                        idleProbeVisited.clear();
                    }
                    if(next!=null){
                        idleProbeVisited.add(from);
                        if(idleProbeVisited.size()>64)idleProbeVisited.clear();
                        if(move(body,from,next,"idle sensor reposition")){
                            scanCell=null;decision="rechecking local work from safe stand";
                        }
                    }
                }
                return;
            }
            if(!planner.gateway().authorized(request))return;
            idleProbeVisited.clear();
            if(request.intent()==GoalInbox.Intent.EXPLORE){
                if(!DirectorFrontier.revalidate(from,directorPath,(a,b)->surveyEdge(here.getWorld(),a,b,site))){
                    planner.gateway().explorationResult(request,false);clearDirectorSurvey(false);return;
                }
                surveyMove(body,planner,request);return;
            }
            if(request.intent()==GoalInbox.Intent.MINE){
                miningRequest=request;miningBaseline=mine.directedMined();
                directedMining(body,site,needs,bag,planner,wood,workshopIsland);return;
            }
            localRequest=request;
        }
        planner.gateway().blocked(Reason.REQUEST_ACTIVE);
        var order=localRequest;
        double food=needs.food();int reserve=bag.foodReserve();
        boolean eating=order.intent()==GoalInbox.Intent.EAT;
        if(needs.health()<14||(eating?!PhysicalCapabilities.provisioning(food,needs.health(),reserve,provisionTarget):
                food<16||reserve<30&&(order.intent()==GoalInbox.Intent.GATHER||order.intent()==GoalInbox.Intent.BUILD||order.intent()==GoalInbox.Intent.CRAFT))){
            if(order.intent().work())planner.gateway().completeWork(order,0);else planner.gateway().completeOrder(order,false,0,0,0);clearPhysicalOrder();return;
        }
        long before=bag.revision();
        int harvested=wood.harvestedLogs(),logs=carriedLogs(bag),crops=farm.harvested();
        int transfers=storage.transferred(),edits=landFills+landCuts+landPlants;
        int buildings=workshopIsland.directedChanges(),recipes=crafting.directedProducts();
        boolean acting=switch(order.intent()){
            case EAT -> provisionFood(body,site,bag,farm);
            case GATHER -> timberJob!=null&&reserve>=30&&wood.gather(body,this,bag,timberJob);
            case BUILD -> workshopIsland.renovate(body,this,bag,wood)||workshopIsland.expand(body,this,bag,wood);
            case CRAFT -> crafting.renewShovel(body,this,bag)||crafting.tick(body,this,bag,wood,cooking);
            case STORE -> stockJob!=null&&storage.upkeep(body,this,bag,stockJob);
            case MAINTAIN -> cropReady?farm.maintainHarvest(body,this,bag,site)
                    :gradeReady&&landscapeJob!=null&&landscape(body,site,bag);
            default -> false;
        };
        int gained=wood.harvestedLogs()>harvested?Math.max(0,carriedLogs(bag)-logs):0;
        directedLogs+=gained;
        directedHarvests+=farm.harvested()-crops;
        directedTransfers+=storage.transferred()-transfers;
        directedEdits+=landFills+landCuts+landPlants-edits;
        boolean changed=storage.transferred()>transfers||farm.harvested()>crops||landFills+landCuts+landPlants>edits;
        int units=switch(order.intent()){
            case BUILD -> workshopIsland.directedChanges()-buildings;
            case CRAFT -> crafting.directedProducts()-recipes;
            case STORE -> storage.transferred()-transfers;
            default -> 0;
        };
        boolean completed=order.intent().work()?units>0:PhysicalCapabilities.completed(order.intent(),gained,changed,needs.food()-food,bag.foodReserve()-reserve);
        decision="Intelligence: "+order.intent();
        if(!acting||completed){
            decision+=" "+(completed?"verified outcome":"unavailable");
            if(order.intent().work())planner.gateway().completeWork(order,Math.min(256,Math.max(0,units)));
            else if(order.intent()==GoalInbox.Intent.MAINTAIN)planner.gateway().completeMaintenance(order,changed);
            else planner.gateway().completeOrder(order,completed,needs.food()-food,bag.foodReserve()-reserve,gained);
            clearPhysicalOrder();
        }
        planner.observe(eating?LifePlanner.Goal.FOOD:order.intent()==GoalInbox.Intent.GATHER?LifePlanner.Goal.WOOD:
            order.intent()==GoalInbox.Intent.BUILD?LifePlanner.Goal.BUILD:order.intent()==GoalInbox.Intent.CRAFT?LifePlanner.Goal.WORKSHOP:
            order.intent()==GoalInbox.Intent.STORE?LifePlanner.Goal.STORAGE:cropReady?LifePlanner.Goal.FARM:LifePlanner.Goal.LANDSCAPE,
            acting,bag.revision()-before);
    }

    private final ArrayDeque<Cell> directorPath=new ArrayDeque<>();
    private GoalInbox.Request directorRequest;
    private LifePlanner directorPlanner;
    private Cell directorExpected,directorTarget,directorPlanOrigin;
    private long nextDirectorPlan;
    private long nextIdleProbe;
    private final java.util.Set<Cell> idleProbeVisited=new java.util.HashSet<>();
    private static final String DIRECTOR_SURVEY_ACTION="director surveying frontier";

    private void clearDirectorSurvey(boolean failed){
        if(failed&&directorRequest!=null&&directorPlanner!=null)directorPlanner.explorationResult(directorRequest,false);
        directorRequest=null;directorPlanner=null;directorExpected=null;directorTarget=null;
        directorPath.clear();directorPlanOrigin=null;
    }

    private boolean directorStep(World w,Cell from,Cell to,Location shelter){
        Location a=from.at(w),b=to.at(w);
        return Math.abs(from.y()-to.y())<=1
                &&a.distanceSquared(shelter)<=24*24&&b.distanceSquared(shelter)<=24*24
                &&Math.abs(to.y()-shelter.getBlockY())<=3
                &&canStand(a)&&canStand(b)&&b.getBlock().getLightLevel()>=8
                &&(mine==null||!mine.inMine(shelter,b))
                &&legal(w,from,to)&&legal(w,to,from)&&progressEdge(w,from,to)&&progressEdge(w,to,from);
    }


    // Local and standby jobs may need many movement/work ticks for one edit.
    // Use real inventory or controller progress, never a successful approach,
    // to decide when to rotate. Safety and higher-priority work still preempt.
    private int localGroundProgress(){
        return groundsEdits+homeStepsBuilt+landCuts+landFills+landPlants+topsoilPlaced;
    }

    // Choose tools by material. Soft soil remains hand-breakable so an
    // unarmed NPC can still escape a trap or bootstrap its workshop.
    private static Material softTool(Backpack bag,Material m){
        return switch(m.name()){
            case "DIRT","GRASS_BLOCK","COARSE_DIRT","ROOTED_DIRT","PODZOL","SAND","RED_SAND","GRAVEL","CLAY","MYCELIUM","MUD" -> CraftingBrain.bestTool(bag,"SHOVEL");
            case "BAMBOO","BAMBOO_SAPLING" -> CraftingBrain.bestTool(bag,"SWORD");
            default -> null;
        };
    }
    private static int workDuration(Material tool,int hand,int wood,int stone,int iron){
        if(tool==null)return hand;
        String n=tool.name();
        return n.startsWith("WOODEN_")?wood:n.startsWith("STONE_")?stone:iron;
    }

    private static boolean landscapeSoil(Material m){
        return switch(m){
            case GRASS_BLOCK,DIRT,COARSE_DIRT,ROOTED_DIRT,PODZOL,SAND,RED_SAND,GRAVEL -> true;
            default -> false;
        };
    }
    private static boolean landscapePlant(Material m){
        return m==Material.BAMBOO||m==Material.BAMBOO_SAPLING||m==Material.SHORT_GRASS
                ||m==Material.FERN||m==Material.VINE;
    }
    private static boolean landscapeGround(Material m){
        return landscapeSoil(m)||m==Material.STONE||m==Material.SANDSTONE
                ||m==Material.COBBLESTONE||m==Material.ANDESITE||m==Material.DIORITE
                ||m==Material.GRANITE;
    }
    private Material landscapingFill(Backpack bag){
        // Keep four dirt blocks available to the crop controller.
        if(bag.count(Material.DIRT)>4)return Material.DIRT;
        if(bag.count(Material.COARSE_DIRT)>0)return Material.COARSE_DIRT;
        return null;
    }
    private boolean landscapeValid(Block block,Location site,Material expected,Material fill){
        World w=block.getWorld();int x=block.getX(),y=block.getY(),z=block.getZ();
        int level=site.getBlockY();
        if(!groundsCell(block.getLocation(),site)||farmArea(block.getLocation(),site)||!gardenEditAllowed(block.getLocation())||linkProtected(block)
                ||!w.getWorldBorder().isInside(block.getLocation().add(.5,.5,.5))
                ||y-2<w.getMinHeight()||level+7>=w.getMaxHeight()
                ||!w.isChunkLoaded(x>>4,z>>4)||block.getType()!=expected)return false;
        boolean planting=landscapePlant(expected);
        Block base=block.getRelative(0,-1,0);
        if(fill!=null){
            if(y<level-5||y>=level||!expected.isAir()||!landscapeGround(base.getType())||!solidFooting(base))return false;
            if(base.getType().hasGravity()&&!stableSandSupport(base))return false;
        }else if(!planting){
            if(y<level||y>level+4||!landscapeSoil(expected)||!landscapeGround(base.getType())||!solidFooting(base)||!safeEdit(block))return false;
        }else if(y<level-1||y>level+4||!landscapeGround(base.getType())||!solidFooting(base))return false;
        // Work from the exposed surface only. Do not remove floors, trees,
        // crop supports, furniture or buildings. Never drain or bury water.
        for(int h=1;h<=Math.max(2,level+6-y);h++){
            Material above=block.getRelative(0,h,0).getType();
            if(!above.isAir()&&!(expected==Material.BAMBOO&&above==Material.BAMBOO))return false;
        }
        int connected=0;
        int feet=fill!=null?y+1:y;
        for(int[] d:DIRECTIONS){
            int a=x+d[0],c=z+d[1];
            if(!w.isChunkLoaded(a>>4,c>>4))return false;
            for(int h=y-1;h<=y+2;h++){
                Block near=w.getBlockAt(a,h,c);
                if(hazardous(near)||near.isLiquid()||near.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return false;
            }
            for(int h=-1;h<=1;h++)if(canStand(new Location(w,a+.5,feet+h,c+.5))){connected++;break;}
        }
        return connected>=1;
    }
    private boolean landscapeVisible(Location eye,Block block,boolean fill){
        World w=eye.getWorld();
        if(!w.equals(block.getWorld()))return false;
        Vector delta=block.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        for(int x=Math.min(eye.getBlockX(),block.getX())>>4;x<=Math.max(eye.getBlockX(),block.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),block.getZ())>>4;z<=Math.max(eye.getBlockZ(),block.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit==null||!fill&&hit.getHitBlock()!=null&&hit.getHitBlock().equals(block);
    }
    // Dedicated, bounded courtyard job: the desired ground surface is
    // house feet Y - 1. Never create a borrow pit inside the courtyard.
    private static final int YARD_RADIUS=12;
    private record YardJob(Location target,Location stand,Material expected,int kind,double score){}
    private YardJob yardJob;
    private long nextYardSurvey,yardDeadline;
    private int yardFills,yardCuts,yardTopsoil;
    private int yardSurveyOffset;
    private String yardState="surveying home-level courtyard";
    private boolean yardColumn(Block b,Location site){
        int dx=b.getX()-site.getBlockX(),dz=b.getZ()-site.getBlockZ();
        if(Math.max(Math.abs(dx),Math.abs(dz))>YARD_RADIUS||burialProtected(b))return false;
        World w=b.getWorld();
        if(Math.abs(b.getX()-home.getBlockX())<=1&&Math.abs(b.getZ()-home.getBlockZ())<=1)return false;
        // Respect live crops at every legacy/new planting height, water
        // sources, doors, furniture, scaffolding and the actual building.
        for(int y=site.getBlockY()-4;y<=site.getBlockY()+4;y++){
            Block q=w.getBlockAt(b.getX(),y,b.getZ());Material m=q.getType();
            if(m==Material.FARMLAND||m==Material.WHEAT||m==Material.CARROTS||m==Material.POTATOES
                    ||m==Material.BEETROOTS||m==Material.SWEET_BERRY_BUSH||m==Material.WATER
                    ||m==Material.LAVA||q.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return false;
        }
        return true;
    }
    private boolean yardValid(Block b,Location site,int kind,Material expected){
        if(!b.getType().equals(expected)||!yardColumn(b,site))return false;
        int target=site.getBlockY()-1,y=b.getY();
        if(y<target-5||y>target+4)return false;
        // Exposed columns only: do not excavate tunnels or cover an object.
        for(int h=1;h<=Math.max(2,target+5-y);h++)if(!b.getRelative(0,h,0).getType().isAir())return false;
        Block below=b.getRelative(0,-1,0);
        if(!safeEmergencyFoundation(below))return false;
        if(kind==0){
            if(!expected.isAir()||y>target)return false;
        }else if(kind==1){
            if(y<=target||!landscapeSoil(expected))return false;
        }else{
            if(y!=target||!(stableSandSupport(b)||naturalTopsoilBase(b)||expected==Material.COARSE_DIRT||expected==Material.GRAVEL))return false;
        }
        int flat=0;World w=b.getWorld();
        for(int[] d:DIRECTIONS){
            int x=b.getX()+d[0],z=b.getZ()+d[1];
            if(!w.isChunkLoaded(x>>4,z>>4))return false;
            Block n=w.getBlockAt(x,y,z),up=n.getRelative(0,1,0);
            if(n.getType()==Material.LAVA||up.getType()==Material.LAVA||up.getType().hasGravity())return false;
            if(kind==1&&(hazardous(n)||hazardous(up)||n.getType()==Material.FARMLAND||up.getType()==Material.WHEAT||up.getType()==Material.CARROTS))return false;
            if(canStand(new Location(w,x+.5,target+1,z+.5)))flat++;
        }
        // A deep hollow is filled upward from its actual base. No detached
        // floating dirt, and no removal of a useful flat surface.
        return kind==0||flat>=1;
    }
    private boolean homesteadOrder(Mannequin body,IslandBuilder island,Backpack bag,Location site){
        long now=System.currentTimeMillis();Location here=body.getLocation();World w=here.getWorld();
        if(site==null||!w.equals(site.getWorld())||here.distanceSquared(site)>24*24)return false;
        if(yardJob==null){
            if(now<nextYardSurvey)return false;
            nextYardSurvey=now+2500;yardState="surveying dry courtyard hollows and ridges";
            java.util.List<Location> stands=new ArrayList<>(gardenReachable(here));
            stands.sort(Comparator.comparingDouble(q->q.distanceSquared(here)));
            // Rotate through the reachable set without increasing the per-probe budget.
            if(yardSurveyOffset>=stands.size())yardSurveyOffset=0;
            int start=yardSurveyOffset;
            yardSurveyOffset=Math.min(start+200,stands.size());
            YardJob best=null;
            for(Location stand:stands.subList(start,yardSurveyOffset)){
                if(targetDeferred(stand,false)||stand.getBlockY()<site.getBlockY()-2)continue;
                for(int[] d:DIRECTIONS)for(int h=-3;h<=2;h++){
                    Block b=stand.getBlock().getRelative(d[0],h,d[1]);Material m=b.getType();
                    int kind=m.isAir()?0:b.getY()>=site.getBlockY()?1:2;
                    if(!yardValid(b,site,kind,m)||!repairStandSafe(stand,b)||!landscapeVisible(stand.clone().add(0,1.62,0),b,kind==0))continue;
                    double radius=Math.max(Math.abs(b.getX()-site.getBlockX()),Math.abs(b.getZ()-site.getBlockZ()));
                    boolean available=kind==1||bag.count(Material.DIRT)>0||kind==0&&b.getY()<site.getBlockY()-1&&(bag.count(Material.COBBLESTONE)>8||bag.count(Material.COBBLED_DEEPSLATE)>8);
                    double score=radius*3+here.distanceSquared(stand)*.15+(kind==2?30:kind==1?3:0)+(available?0:1000);
                    if(kind==1&&bag.count(Material.DIRT)<8&&(m==Material.DIRT||m==Material.GRASS_BLOCK))score-=25;
                    if(best==null||score<best.score())best=new YardJob(b.getLocation(),stand,m,kind,score);
                }
            }
            yardJob=best;yardDeadline=now+25000;
            if(best==null){yardState="no reachable dry courtyard edit";return paveUsedPath(body,site,bag);}
        }
        YardJob job=yardJob;
        if(now>=yardDeadline||!w.isChunkLoaded(job.target().getBlockX()>>4,job.target().getBlockZ()>>4)){yardJob=null;return false;}
        Block b=job.target().getBlock();
        if(!yardValid(b,site,job.kind(),job.expected())||!repairStandSafe(job.stand(),b)){yardJob=null;return false;}
        Material fill=null;
        if(job.kind()!=1){
            if(job.kind()==0&&b.getY()<site.getBlockY()-1){
                fill=MaterialEconomy.support(bag,16);
            }
            if(fill==null&&bag.count(Material.DIRT)>0)fill=Material.DIRT;
            if(fill==null){
                yardState="collecting soil outside courtyard";
                if(job.kind()==0&&b.getY()<site.getBlockY()-1){
                    if(MaterialEconomy.supportCount(bag)+storedBuildingStone()>16&&fetchBuildingStone(body,bag,24))return true;
                }
                if(fetchSupply(body,bag,Material.DIRT,8)||island.gatherGardenSoil(body,this,bag))return true;
                yardJob=null;nextYardSurvey=now+8000;return false;
            }
        }
        if(here.distanceSquared(job.stand())>.12){
            if(approachSupply(body,job.stand())){yardState="walking to courtyard work";setWorkState(yardState);return true;}
            yardJob=null;return false;
        }
        if(!landscapeVisible(body.getEyeLocation(),b,job.kind()==0)||burialOccupied(body,b)
                ||body.getBoundingBox().overlaps(new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1))){yardJob=null;return false;}
        if(job.kind()==0){
            if(!bag.consumePlain(fill,1)){yardJob=null;return false;}
            b.setType(fill,true);yardFills++;yardState="filled courtyard hollow";
        }else if(job.kind()==1){
            Material shovel=softTool(bag,b.getType());
            var drops=new ArrayList<>(shovel==null?b.getDrops():b.getDrops(bag.tool(shovel)));
            if(!(shovel==null?(drops.isEmpty()||bag.addAll(drops)):bag.useToolAll(shovel,drops))){yardJob=null;return false;}
            b.setType(Material.AIR,true);yardCuts++;yardState="lowered raised courtyard soil";
        }else{
            // Same-height material exchange, preserving all existing paving.
            if(!bag.craft(Map.of(Material.DIRT,1),new ItemStack(b.getType(),1))){yardJob=null;return false;}
            b.setType(Material.DIRT,false);yardTopsoil++;yardState="covered natural ground with dirt";
        }
        groundsEdited(b);body.swingMainHand();yardJob=null;nextYardSurvey=now+800;
        setWorkState("landscaping: "+yardState);return true;
    }
    private boolean naturalTopsoilBase(Block b){
        return switch(b.getType()){
            case STONE,ANDESITE,DIORITE,GRANITE,DEEPSLATE,TUFF -> solidFooting(b);
            default -> false;
        };
    }
    private boolean topsoilCandidate(Location stand,Location site){
        World w=stand.getWorld();int x=stand.getBlockX(),y=stand.getBlockY(),z=stand.getBlockZ();
        if(!groundsCell(stand,site)||farmArea(stand,site)||y!=site.getBlockY()||!canStand(stand)||!gardenEditAllowed(stand))return false;
        Block floor=w.getBlockAt(x,y-1,z);
        if(!gardenEditAllowed(floor.getLocation())||linkProtected(floor)||!(stableSandSupport(floor)||naturalTopsoilBase(floor))||!stand.getBlock().getType().isAir()
                ||!stand.clone().add(0,1,0).getBlock().getType().isAir())return false;
        int flat=0,dirt=0;
        for(int[] d:DIRECTIONS){
            int a=x+d[0],b=z+d[1];
            if(!w.isChunkLoaded(a>>4,b>>4))return false;
            Block side=w.getBlockAt(a,y-1,b),above=w.getBlockAt(a,y,b);
            if(hazardous(side)||hazardous(above))return false;
            if(canStand(new Location(w,a+.5,y,b+.5)))flat++;
            if(side.getType()==Material.DIRT||side.getType()==Material.GRASS_BLOCK||side.getType()==Material.FARMLAND)dirt++;
        }
        // Extend existing soil patches, not random squares or new islands.
        return flat>=1;
    }
    private boolean spreadTopsoil(Mannequin body,Location site,Backpack bag){
        if(!optionalGroundAllowed())return false;
        if(clock<nextTopsoil)return false;
        nextTopsoil=clock+20;
        Location here=body.getLocation();World w=here.getWorld();
        if(topsoilTarget!=null&&(!topsoilTarget.getWorld().equals(w)||!topsoilCandidate(topsoilTarget,site)))topsoilTarget=null;
        if(topsoilTarget==null){
            double best=Double.POSITIVE_INFINITY;
            for(Location q:gardenReachable(here)){
                if(!topsoilCandidate(q,site))continue;
                double n=here.distanceSquared(q);if(n<best){best=n;topsoilTarget=q;}
            }
        }
        if(topsoilTarget==null)return false;
        if(bag.count(Material.DIRT)<=6){
            if(storage.takeGroundDirt(body,this,bag,site)){nextTopsoil=clock+2;return true;}
            landscapeState="topsoil needs dirt";return false;
        }
        if(here.distanceSquared(topsoilTarget)>.12){
            if(approachSupply(body,topsoilTarget)){nextTopsoil=clock+2;setWorkState("walking to soil patch");return true;}
            topsoilTarget=null;return false;
        }
        Block floor=topsoilTarget.getBlock().getRelative(0,-1,0);
        BoundingBox area=new BoundingBox(floor.getX(),floor.getY(),floor.getZ(),floor.getX()+1,floor.getY()+2,floor.getZ()+1);
        for(var e:body.getNearbyEntities(3,3,3))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(area)){topsoilTarget=null;return false;}
        if(!bag.craft(Map.of(Material.DIRT,1),new ItemStack(floor.getType(),1))){topsoilTarget=null;return false;}
        floor.setType(Material.DIRT,false);topsoilTarget=null;topsoilPlaced++;body.swingMainHand();groundsEdited(floor);
        setWorkState("spread dirt on supported settlement ground");return true;
    }

    // Real supported fill of shallow coves, one block at a time.
    private static final int LEVEL_WATER_SEARCH=12;
    private record ShoreJob(Block block,Location stand,double score){}
    private boolean shoreColumn(Block b,Location site){
        World w=b.getWorld();int x=b.getX(),y=b.getY(),z=b.getZ(),level=site.getBlockY();
        if(!groundsCell(b.getLocation(),site)||farmArea(b.getLocation(),site)||y<level-LEVEL_WATER_SEARCH||y>=level||y-1<=w.getMinHeight()||level+2>=w.getMaxHeight()
                ||!w.isChunkLoaded(x>>4,z>>4)||!gardenEditAllowed(b.getLocation())||!w.getWorldBorder().isInside(b.getLocation().add(.5,.5,.5)))return false;
        Block bottom=b.getRelative(0,-1,0);
        if(b.getType()!=Material.WATER&&!b.getType().isAir())return false;
        boolean supported=solidFooting(bottom)&&(!bottom.getType().hasGravity()||stableSandSupport(bottom));
        boolean connected=false;
        for(int[] d:DIRECTIONS){
            int a=x+d[0],c=z+d[1];if(!w.isChunkLoaded(a>>4,c>>4))return false;
            Block side=w.getBlockAt(a,y,c);
            if(solidFooting(side)&&!side.getType().hasGravity())connected=true;
        }
        // A solid connected platform is legal over water or an open cavity.
        // Air placement is limited to the walking surface above actual water.
        if(b.getType().isAir()&&(y!=level-1||bottom.getType()!=Material.WATER))return false;
        if(!supported&&!connected)return false;
        for(int h=y;h<=level+1;h++){
            Block upper=w.getBlockAt(x,h,z);
            if(!gardenEditAllowed(upper.getLocation()))return false;
            if(h>=level?!upper.getType().isAir():!upper.getType().isAir()&&upper.getType()!=Material.WATER)return false;
        }
        // Never replace water near irrigated crop plots.
        for(int dx=-4;dx<=4;dx++)for(int dz=-4;dz<=4;dz++){
            int a=x+dx,c=z+dz;
            if(!w.isChunkLoaded(a>>4,c>>4))return false;
            for(int h=Math.max(w.getMinHeight()+1,level-6);h<=level+1;h++){
                Material t=w.getBlockAt(a,h,c).getType();
                if(t==Material.FARMLAND||t==Material.WHEAT||t==Material.CARROTS||t==Material.POTATOES||t==Material.BEETROOTS)return false;
            }
        }
        int banks=0;
        for(int[] d:DIRECTIONS){
            int a=x+d[0],c=z+d[1];
            for(int h=y;h<=level;h++){
                Block side=w.getBlockAt(a,h,c);
                if(side.getType()==Material.LAVA||side.getType()==Material.MAGMA_BLOCK||side.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return false;
            }
            for(int h=level-2;h<=level;h++)if(canStand(new Location(w,a+.5,h,c+.5))){banks++;break;}
        }
        return banks>=1&&(supported||connected);
    }
    private boolean reclaimShore(Mannequin body,Location site,Backpack bag){
        if(!optionalGroundAllowed())return false;
        if(clock<nextShoreProbe||moveCooldown>0)return false;
        nextShoreProbe=clock+40;
        Location here=body.getLocation();World w=here.getWorld();
        ShoreJob best=null;
        java.util.Map<Block,Boolean> checked=new java.util.HashMap<>();
        for(Location stand:gardenReachable(here)){
            if(!groundsCell(stand,site)||targetDeferred(stand,false))continue;
            for(int[] d:DIRECTIONS)for(int h=-3;h<=0;h++){
                Block block=stand.getBlock().getRelative(d[0],h,d[1]);
                if((block.getType()!=Material.WATER&&!block.getType().isAir())||!landscapeVisible(stand.clone().add(0,1.62,0),block,true)||!repairStandSafe(stand,block))continue;
                if(!checked.computeIfAbsent(block,q->shoreColumn(q,site)))continue;
                double score=here.distanceSquared(stand)+block.getLocation().distanceSquared(site)*.3;
                if(best==null||score<best.score())best=new ShoreJob(block,stand,score);
            }
        }
        if(best==null)return false;
        Block block=best.block();
        Material material=bag.count(Material.DIRT)>8?Material.DIRT:null;
        if(material==null){
            for(Material m:new Material[]{Material.COBBLESTONE,Material.COBBLED_DEEPSLATE,Material.SANDSTONE,Material.ANDESITE,Material.DIORITE,Material.GRANITE})
                if(bag.count(m)>16){material=m;break;}
        }
        if(material==null)return fetchGroundDirt(body,bag,site);
        if(here.distanceSquared(best.stand())>.12){
            if(approachSupply(body,best.stand())){nextShoreProbe=clock+2;setWorkState("walking to shallow shoreline fill");return true;}
            return false;
        }
        if(!shoreColumn(block,site)||!landscapeVisible(body.getEyeLocation(),block,true))return false;
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+1,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var entity:w.getNearbyEntities(box))if(entity instanceof LivingEntity)return false;
        if(!bag.consumePlain(material,1))return false;
        block.setType(material,true);shoreFills++;body.swingMainHand();groundsEdited(block);
        nextShoreProbe=clock+15;setWorkState("reclaiming shallow island shoreline");return true;
    }
    private boolean surveyOuterGrounds(Mannequin body,Location site){
        if(!optionalGroundAllowed())return false;
        long now=System.currentTimeMillis();
        if(now<nextGroundsSurvey)return false;
        nextGroundsSurvey=now+15000;
        Location here=body.getLocation(),best=null;double score=Double.NEGATIVE_INFINITY;
        for(Location q:gardenReachable(here)){
            double d=q.distanceSquared(here),radius=q.distanceSquared(site);
            if(!groundsCell(q,site)||d<25||d>12*12||radius<INNER_GROUNDS*INNER_GROUNDS/4
                    ||targetDeferred(q,false)||!gardenEditAllowed(q))continue;
            double n=Math.sqrt(radius)*.6-visitWeight(Cell.of(q),here.getWorld())*6-d*.03;
            if(n>score){best=q;score=n;}
        }
        if(best==null||!approachSupply(body,best))return false;
        groundsSurvey=best;groundsSurveyUntil=now+20000;groundsSurveys++;setWorkState("surveying island development area");return true;
    }
    private boolean prepareLandscape(Mannequin body,Location site,Backpack bag,boolean probeOnly){
        Location here=body.getLocation();
        if(landscapeJob==null){
            if(clock<nextLandscape)return false;
            nextLandscape=clock+60;
            LandscapeJob best=null,needsDirt=null;
            Material fill=landscapingFill(bag);
            java.util.Set<Location> reachable=gardenReachable(here);
            // Inspect only reachable work positions and adjacent columns.
            // Recompute from the real terrain; completed work persists in the world.
            for(Location stand:reachable){
                if(targetDeferred(stand,false))continue;
                for(int[] d:DIRECTIONS)for(int h=-2;h<=2;h++){
                    Block block=stand.getBlock().getRelative(d[0],h,d[1]);Material expected=block.getType();
                    if(!groundsCell(block.getLocation(),site))continue;
                    if(probeOnly&&(!localWorkCell(stand)||!localWorkCell(block.getLocation())))continue;
                    Material replacement=expected.isAir()?(fill==null?Material.DIRT:fill):null;
                    if(!expected.isAir()&&!landscapeSoil(expected)&&!landscapePlant(expected))continue;
                    if(!landscapeValid(block,site,expected,replacement)||!repairStandSafe(stand,block)
                            ||!landscapeVisible(stand.clone().add(0,1.62,0),block,replacement!=null))continue;
                    double radius=block.getLocation().distanceSquared(site);
                    double score=radius*.35+here.distanceSquared(stand)+(replacement!=null?3:0)-(expected==Material.DIRT||expected==Material.GRASS_BLOCK?bag.count(Material.DIRT)<8?20:0:0);
                    LandscapeJob candidate=new LandscapeJob(block.getLocation(),stand,expected,replacement,score);
                    if(expected.isAir()&&fill==null){if(needsDirt==null||score<needsDirt.score())needsDirt=candidate;}
                    else if(best==null||score<best.score())best=candidate;
                }
            }
            if(!probeOnly&&best==null&&needsDirt!=null&&fetchGroundDirt(body,bag,site)){nextLandscape=clock+2;landscapeState="fetching fill dirt";return true;}
            landscapeJob=best;landscapeWork=0;
            if(best==null){landscapeState="no suitable local grading job";return false;}
        }
        return true;
    }
    private boolean landscape(Mannequin body,Location site,Backpack bag){
        if(!optionalGroundAllowed())return false;
        Location here=body.getLocation();World w=here.getWorld();
        if(site==null||!site.getWorld().equals(w)||here.distanceSquared(site)>(GROUNDS_RADIUS+2)*(GROUNDS_RADIUS+2))return false;
        // Grounds work is paced by movement, tool use and work ticks, not
        // the emergency path-edit budget. No total plot edit quota.
        if(!prepareLandscape(body,site,bag,false))return false;
        if(landscapeJob==null)return true; // fetching fill dirt
        LandscapeJob job=landscapeJob;
        if(!w.isChunkLoaded(job.block().getBlockX()>>4,job.block().getBlockZ()>>4)){
            interruptLandscape();return false;
        }
        Block block=job.block().getBlock();
        if(!landscapeValid(block,site,job.expected(),job.fill())||!repairStandSafe(job.stand(),block)
                ||job.fill()!=null&&bag.count(job.fill())<=(job.fill()==Material.DIRT?4:0)){
            interruptLandscape();landscapeState="site or materials changed";return false;
        }
        if(here.distanceSquared(job.stand())>.12){
            landscapeWork=0;landscapeState="walking to grade terrain";
            if(approachSupply(body,job.stand())){setWorkState(landscapeState);return true;}
            interruptLandscape();landscapeState="grading position inaccessible";return false;
        }
        if(!landscapeVisible(body.getEyeLocation(),block,job.fill()!=null)){
            interruptLandscape();return false;
        }
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+2,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box)){interruptLandscape();return false;}
        for(var e:body.getNearbyEntities(5,5,5))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){
            interruptLandscape();landscapeState="grading area occupied";return false;
        }
        landscapeState=job.fill()!=null?"filling dry hollow":landscapePlant(job.expected())?"clearing vegetation":"leveling raised soil";
        setWorkState("landscaping: "+landscapeState);
        Material tool=job.fill()!=null?null:softTool(bag,job.expected());
        if(tool!=landscapeTool){landscapeTool=tool;landscapeWork=0;}
        if(landscapeWork%6==0)body.swingMainHand();
        if(++landscapeWork<(job.fill()!=null?15:workDuration(tool,24,16,12,8)))return true;
        if(job.fill()!=null){
            if(!bag.consumePlain(job.fill(),1)){interruptLandscape();return false;}
            block.setType(job.fill(),true);landFills++;
        }else{
            // The real server loot result is stored before removing the
            // block. Physics can drop additional bamboo from above; pickup
            // of actual item entities handles those separately.
            var drops=new ArrayList<>(tool==null?block.getDrops():block.getDrops(bag.tool(tool)));
            boolean stored=tool==null?(drops.isEmpty()||bag.addAll(drops)):bag.useToolAll(tool,drops);
            if(!stored){interruptLandscape();landscapeState="tool or backpack unavailable";return false;}
            block.setType(Material.AIR,true);
            if(tool!=null&&tool.name().endsWith("_SHOVEL"))shovelCuts++;
            if(landscapePlant(job.expected()))landPlants++;else landCuts++;
        }
        body.swingMainHand();groundsEdited(block);interruptLandscape();nextLandscape=clock+10;
        clearRoute();explorationRoute.clear();
        landscapeState="terrain improved";setWorkState("landscaping: completed edit");return true;
    }

    // Short, open-ended three-cell border sections: fence, gate, fence.
    // Stable positions relative to the shelter, with no sealed enclosure.
    private static final String[] FENCE_WOODS={"OAK","SPRUCE","BIRCH","JUNGLE","ACACIA","DARK_OAK","MANGROVE","CHERRY","PALE_OAK"};
    private record FencePlan(Block block,String wood,boolean gate,double score){}
    private boolean fenceGarden(Mannequin body,Location site,Backpack bag){
        if(clock<nextFence||site==null||moveCooldown>0)return false;
        nextFence=clock+100;
        Location here=body.getLocation();World w=here.getWorld();
        if(!site.getWorld().equals(w)||!centered(here,Cell.of(here))||!canStand(here)
                ||here.distanceSquared(site)>144||w.getTime()>=13000&&w.getTime()<23000)return false;
        int hx=site.getBlockX(),hy=site.getBlockY(),hz=site.getBlockZ();
        FencePlan best=null;
        for(int dx:new int[]{-4,4})for(int dz:new int[]{-7,7})for(int h=-1;h<=1;h++){
            int cx=hx+dx,y=hy+h,z=hz+dz;
            if(y<=w.getMinHeight()||y+2>=w.getMaxHeight())continue;
            boolean suitable=true,hasCrop=false;
            String wood=null;
            // Keep each end and both sides accessible at the same height.
            for(int a=-2;a<=2&&suitable;a++)for(int c=-1;c<=1;c++){
                int x=cx+a,zz=z+c;
                if(!w.isChunkLoaded(x>>4,zz>>4)){suitable=false;break;}
                Location p=new Location(w,x+.5,y,zz+.5);
                if(!w.getWorldBorder().isInside(p)){suitable=false;break;}
                Block block=w.getBlockAt(x,y,zz);
                if(c!=0||Math.abs(a)==2){
                    if(!canStand(p)){suitable=false;break;}
                    continue;
                }
                Block floor=w.getBlockAt(x,y-1,zz);
                if(!floor.getType().isOccluding()||hazardous(floor)||floor.getType().hasGravity()
                        ||!w.getBlockAt(x,y+1,zz).getType().isAir()
                        ||!w.getBlockAt(x,y+2,zz).getType().isAir()
                        ||home.getWorld().equals(w)&&Math.abs(x-home.getBlockX())<=1&&Math.abs(zz-home.getBlockZ())<=1){
                    suitable=false;break;
                }
                if(block.getType().isAir())continue;
                String name=block.getType().name(),suffix=a==0?"_FENCE_GATE":"_FENCE";
                if(!name.endsWith(suffix)){suitable=false;break;}
                String existing=name.substring(0,name.length()-suffix.length());
                if(!java.util.Arrays.asList(FENCE_WOODS).contains(existing)||wood!=null&&!wood.equals(existing)){
                    suitable=false;break;
                }
                wood=existing;
            }
            if(!suitable)continue;
            // Require a real crop on the garden-facing side, not arbitrary fences.
            for(int a=-1;a<=1;a++)for(int c=2;c<=3;c++){
                int x=cx+a,zz=z-Integer.signum(dz)*c;
                if(!w.isChunkLoaded(x>>4,zz>>4))continue;
                Material crop=w.getBlockAt(x,y,zz).getType();
                if(crop==Material.WHEAT||crop==Material.CARROTS||crop==Material.SWEET_BERRY_BUSH)hasCrop=true;
            }
            if(!hasCrop)continue;
            if(wood==null){
                int stock=0;
                for(String candidate:FENCE_WOODS){
                    int n=bag.count(Material.valueOf(candidate+"_FENCE"))*10
                            +bag.count(Material.valueOf(candidate+"_FENCE_GATE"))*10
                            +bag.count(Material.valueOf(candidate+"_PLANKS"));
                    if(n>stock){stock=n;wood=candidate;}
                }
            }
            if(wood==null)continue;
            Block left=w.getBlockAt(cx-1,y,z),right=w.getBlockAt(cx+1,y,z),gate=w.getBlockAt(cx,y,z);
            // Install the two posts before the gate. Both ends remain open.
            for(Block block:new Block[]{left,right,gate}){
                if(!block.getType().isAir())continue;
                if(block.equals(gate)&&(left.getType().isAir()||right.getType().isAir()))continue;
                double d=here.distanceSquared(block.getLocation().add(.5,.5,.5));
                if(d>6.25||d<.5)continue;
                if(best==null||d<best.score())best=new FencePlan(block,wood,block.equals(gate),d);
            }
        }
        if(best==null){fenceState="waiting for accessible crop border";return false;}
        Block block=best.block();
        Material item=Material.valueOf(best.wood()+(best.gate()?"_FENCE_GATE":"_FENCE"));
        if(bag.count(item)==0){
            Material planks=Material.valueOf(best.wood()+"_PLANKS");
            int sticks=best.gate()?4:2,boards=best.gate()?2:4;
            if(bag.count(Material.STICK)<sticks){
                if(bag.count(planks)<8){fenceState="saving wood for survival";return false;}
                boolean ok=bag.craft(Map.of(planks,2),new ItemStack(Material.STICK,4));
                if(ok){state="crafting garden fence";fenceState="crafted sticks";moveCooldown=5;}
                return ok;
            }
            if(bag.count(planks)<boards+6){fenceState="saving wood for survival";return false;}
            boolean ok=bag.craft(Map.of(planks,boards,Material.STICK,sticks),new ItemStack(item,best.gate()?1:3));
            if(ok){state="crafting garden fence";fenceState="crafted "+item.name();moveCooldown=5;}
            return ok;
        }
        // Verify reach, collision and the current block before consuming supplies.
        if(!block.getType().isAir())return false;
        Location eye=body.getEyeLocation(),center=block.getLocation().add(.5,.5,.5);
        Vector delta=center.toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.length()>3)return false;
        for(int x=Math.min(eye.getBlockX(),block.getX())>>4;x<=Math.max(eye.getBlockX(),block.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),block.getZ())>>4;z<=Math.max(eye.getBlockZ(),block.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        if(w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true)!=null)return false;
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+2,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return false;
        if(!bag.consumePlain(item,1))return false;
        if(best.gate()){
            Gate data=(Gate)item.createBlockData();
            data.setFacing(BlockFace.NORTH);data.setOpen(false);data.setPowered(false);
            block.setBlockData(data,true);gatesPlaced++;
        }else{block.setType(item,true);fencesPlaced++;}
        Location look=here.clone().setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());
        body.swingMainHand();clearRoute();explorationRoute.clear();
        fenceState="installed "+item.name();state="building garden fence";moveCooldown=10;return true;
    }

    private boolean managedGardenGate(Block block){
        if(pen!=null&&pen.managedGate(block,shelterSite))return true;
        if(shelterSite==null||!shelterSite.getWorld().equals(block.getWorld())
                ||Math.abs(block.getX()-shelterSite.getBlockX())!=4
                ||Math.abs(block.getZ()-shelterSite.getBlockZ())!=7
                ||Math.abs(block.getY()-shelterSite.getBlockY())>1
                ||!(block.getBlockData() instanceof Gate gate)
                ||(gate.getFacing()!=BlockFace.NORTH&&gate.getFacing()!=BlockFace.SOUTH))return false;
        String n=block.getType().name();
        if(!n.endsWith("_FENCE_GATE"))return false;
        String wood=n.substring(0,n.length()-"_FENCE_GATE".length());
        if(!java.util.Arrays.asList(FENCE_WOODS).contains(wood))return false;
        World w=block.getWorld();int x=block.getX(),y=block.getY(),z=block.getZ();
        if(!w.isChunkLoaded((x-1)>>4,z>>4)||!w.isChunkLoaded((x+1)>>4,z>>4))return false;
        Material fence=Material.valueOf(wood+"_FENCE");
        return w.getBlockAt(x-1,y,z).getType()==fence&&w.getBlockAt(x+1,y,z).getType()==fence;
    }

    private boolean openGardenGate(Location p){
        World w=p.getWorld();
        if(!w.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))return false;
        Block block=p.getBlock();
        if(!managedGardenGate(block))return true;
        Gate data=(Gate)block.getBlockData();
        if(data.isOpen())return true;
        data.setOpen(true);block.setBlockData(data,true);
        openedGardenGate=block.getLocation();gateUses++;
        return true;
    }

    private void closeGardenGate(Mannequin body){
        if(openedGardenGate==null)return;
        Location p=openedGardenGate;World w=p.getWorld();
        if(heldPenGate!=null&&heldPenGate.equals(p)&&System.currentTimeMillis()<holdPenGateUntil)return;
        if(!w.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))return;
        Block block=p.getBlock();
        if(!managedGardenGate(block)){openedGardenGate=null;return;}
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+2,block.getZ()+1);
        if(body.getWorld().equals(w)&&body.getBoundingBox().overlaps(box))return;
        for(var e:w.getNearbyEntities(p.clone().add(.5,.5,.5),2,2,2))
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return;
        Gate data=(Gate)block.getBlockData();
        if(!data.isPowered()&&data.isOpen()){data.setOpen(false);block.setBlockData(data,true);}
        openedGardenGate=null;
    }

    // Place real torches on known garden aisles, never on farmland or crops.
    // Only fallback work with a safe food reserve reaches this routine.
    // Only bridge a one-cell water gap with dry land at both ends.
    private boolean bridgeLocalWater(Mannequin body,Location site,Backpack bag){
        if(clock<nextLocalBridge||moveCooldown>0)return false;
        nextLocalBridge=clock+100;
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here);
        if(!site.getWorld().equals(w)||!centered(here,from)||!canStand(here)||here.distanceSquared(site)>100)return false;
        Material m=bag.count(Material.COBBLESTONE)>2?Material.COBBLESTONE:
                bag.count(Material.COBBLED_DEEPSLATE)>2?Material.COBBLED_DEEPSLATE:
                bag.count(Material.SANDSTONE)>0?Material.SANDSTONE:
                bag.count(Material.DIRT)>2?Material.DIRT:null;
        if(m==null){localBridgeState="saving building materials";return false;}
        if(!solidFooting(w.getBlockAt(from.x(),from.y()-1,from.z())))return false;
        for(int[] d:DIRECTIONS){
            Cell gap=new Cell(from.x()+d[0],from.y(),from.z()+d[1]);
            Cell far=new Cell(from.x()+2*d[0],from.y(),from.z()+2*d[1]);
            Location p=gap.at(w),q=far.at(w);
            if(p.distanceSquared(site)>100||q.distanceSquared(site)>144||protectedGround(p)
                    ||!w.getWorldBorder().isInside(p)||!canStand(q)||!clearColumn(w,gap.x(),gap.y(),gap.z()))continue;
            if(visitWeight(from,w)<2||visitWeight(far,w)<2)continue;
            Block block=w.getBlockAt(gap.x(),gap.y()-1,gap.z());
            if(block.getType()!=Material.WATER||protectedGround(block.getLocation())
                    ||!w.getBlockAt(gap.x(),gap.y(),gap.z()).getType().isAir()
                    ||!w.getBlockAt(gap.x(),gap.y()+1,gap.z()).getType().isAir())continue;
            boolean safe=true;
            for(int[] side:DIRECTIONS){
                int x=gap.x()+side[0],z=gap.z()+side[1];
                if(!w.isChunkLoaded(x>>4,z>>4)){safe=false;break;}
                Material floor=w.getBlockAt(x,gap.y()-1,z).getType();
                Material feet=w.getBlockAt(x,gap.y(),z).getType();
                if(floor==Material.FARMLAND||feet==Material.WHEAT||feet==Material.CARROTS||feet==Material.SWEET_BERRY_BUSH){safe=false;break;}
            }
            if(!safe)continue;
            BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+1,block.getZ()+1);
            if(body.getBoundingBox().overlaps(box))continue;
            for(var entity:body.getNearbyEntities(3,3,3))if(entity instanceof LivingEntity&&entity.getBoundingBox().overlaps(box)){safe=false;break;}
            if(!safe||!bag.consumePlain(m,1))continue;
            block.setType(m,true);body.swingMainHand();localBridges++;gapsBridged++;
            clearRoute();explorationRoute.clear();penTerrainChanged();
            localBridgeState="bridged one-cell water gap at "+block.getX()+","+block.getY()+","+block.getZ();
            state="building local bridge";moveCooldown=5;return true;
        }
        localBridgeState="no useful safe one-cell crossing";return false;
    }
    private boolean stableSandSupport(Block floor){
        if(floor.getType()!=Material.SAND&&floor.getType()!=Material.RED_SAND)return false;
        for(int i=1;i<=4;i++){
            Block b=floor.getRelative(0,-i,0);
            if(b.getY()<=b.getWorld().getMinHeight()||hazardous(b)||b.isLiquid()||!b.getType().isOccluding())return false;
            if(!b.getType().hasGravity())return true;
        }
        return false;
    }
    private boolean lightGarden(Mannequin body,Location site,Backpack bag){
        if(mine!=null&&!mine.canSpareTorch(bag)){lightingState="preserving mine expedition torch reserve";return false;}
        if(clock<nextLighting||site==null||moveCooldown>0)return false;
        nextLighting=clock+80;
        Location here=body.getLocation();World w=here.getWorld();
        if(!site.getWorld().equals(w)||!canStand(here)||!centered(here,Cell.of(here))
                ||here.distanceSquared(site)>144)return false;
        if(w.getTime()>=13000&&w.getTime()<23000)return false;
        int hx=site.getBlockX(),hy=site.getBlockY(),hz=site.getBlockZ();
        Block best=null;Location bestStand=null;double score=Double.POSITIVE_INFINITY;
        // Try the current stand first; when exhausted, inspect verified dry stands.
        List<Location> stands=new ArrayList<>();stands.add(Cell.of(here).at(w));
        if(bag.count(Material.TORCH)>2)stands.addAll(gardenReachable(here));
        for(Location stand:stands)for(int[] d:DIRECTIONS){
            if(stand.distanceSquared(site)>144||stand.distanceSquared(here)>144)continue;
            int x=stand.getBlockX()+d[0],y=stand.getBlockY(),z=stand.getBlockZ()+d[1];
            int dx=x-hx,dz=z-hz,radius=Math.max(Math.abs(dx),Math.abs(dz));
            if(radius<3||radius>12||Math.abs(y-hy)>2||Math.floorMod(dx,2)!=0
                    ||y<=w.getMinHeight()||y+1>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))continue;
            Location p=new Location(w,x+.5,y,z+.5);
            if(!w.getWorldBorder().isInside(p)||!canStand(p)||!FarmingBrain.aisle(p,site))continue;
            if(home.getWorld().equals(w)&&Math.abs(x-home.getBlockX())<=1&&Math.abs(z-home.getBlockZ())<=1)continue;
            Block block=w.getBlockAt(x,y,z),floor=w.getBlockAt(x,y-1,z);
            if(!block.getType().isAir()||!w.getBlockAt(x,y+1,z).getType().isAir()
                    ||!floor.getType().isOccluding()||hazardous(floor)||floor.getType().hasGravity()&&!stableSandSupport(floor))continue;
            if(block.getLightFromBlocks()>=8)continue;
            boolean useful=dx==0&&dz<=-3;
            for(int sx:new int[]{-1,1})for(int sz=-1;sz<=1;sz++){
                if(!w.isChunkLoaded((x+sx)>>4,(z+sz)>>4))continue;
                Material crop=w.getBlockAt(x+sx,y,z+sz).getType();
                if(crop==Material.WHEAT||crop==Material.CARROTS||crop==Material.SWEET_BERRY_BUSH)useful=true;
            }
            if(!useful)continue;
            BoundingBox box=new BoundingBox(x,y,z,x+1,y+1,z+1);
            if(body.getBoundingBox().overlaps(box))continue;
            boolean occupied=false;
            for(var e:body.getNearbyEntities(3,3,3))
                if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){occupied=true;break;}
            if(occupied)continue;
            // Do not place beside a liquid or another torch; inspect only loaded blocks.
            boolean safe=true;
            for(int[] side:DIRECTIONS){
                int a=x+side[0],c=z+side[1];
                if(!w.isChunkLoaded(a>>4,c>>4)){safe=false;break;}
                Block near=w.getBlockAt(a,y,c);
                if(near.isLiquid()||waterCell(near)||near.getType()==Material.TORCH||
                        near.getType()==Material.WALL_TORCH){safe=false;break;}
            }
            if(!safe)continue;
            double s=stand.distanceSquared(here)*2+block.getLightFromBlocks()-Math.min(10,visitWeight(Cell.of(p),w))*.2;
            if(s<score&&torchVisible(stand.clone().add(0,1.62,0),block)){score=s;best=block;bestStand=stand;}
        }
        if(best==null){lightingState="waiting for a useful dark aisle";return false;}
        int existing=0;
        for(int a=-12;a<=12;a++)for(int c=-12;c<=12;c++){
            if(Math.max(Math.abs(a),Math.abs(c))<3)continue;
            int x=hx+a,z=hz+c;if(!w.isChunkLoaded(x>>4,z>>4))continue;
            for(int dy=-2;dy<=2;dy++){
                int y=hy+dy;if(y<w.getMinHeight()||y>=w.getMaxHeight())continue;
                Material m=w.getBlockAt(x,y,z).getType();
                if(m==Material.TORCH||m==Material.WALL_TORCH)existing++;
            }
        }
        if(existing>=8){lightingState="local light limit reached";return false;}
        if(bestStand!=null&&here.distanceSquared(bestStand)>.12){
            if(approachSupply(body,bestStand)){
                nextLighting=clock+5;lightingState="walking to verified dark garden aisle";setWorkState(lightingState);return true;
            }
            lightingState="garden lighting approach unavailable";return false;
        }
        if(bag.count(Material.TORCH)<=1){
            Material fuel=bag.count(Material.CHARCOAL)>0?Material.CHARCOAL:
                    bag.count(Material.COAL)>0?Material.COAL:null;
            if(fuel==null){lightingState="waiting for coal or charcoal";return false;}
            boolean made;
            if(bag.count(Material.STICK)==0){
                Material planks=null;
                for(Material m:new Material[]{Material.OAK_PLANKS,Material.SPRUCE_PLANKS,Material.BIRCH_PLANKS,
                        Material.JUNGLE_PLANKS,Material.ACACIA_PLANKS,Material.DARK_OAK_PLANKS,Material.MANGROVE_PLANKS,
                        Material.CHERRY_PLANKS,Material.PALE_OAK_PLANKS})if(bag.count(m)>=2){planks=m;break;}
                if(planks==null){lightingState="waiting for stick materials";return false;}
                made=bag.craft(Map.of(planks,2),new ItemStack(Material.STICK,4));
                lightingState=made?"crafted sticks for lighting":"stick recipe unavailable";
            }else{
                made=bag.craft(Map.of(fuel,1,Material.STICK,1),new ItemStack(Material.TORCH,4));
                lightingState=made?"crafted outdoor torches":"torch recipe unavailable";
            }
            if(made){state="crafting garden lights";moveCooldown=5;}
            return made;
        }
        if(!best.getType().isAir()||!torchVisible(body.getEyeLocation(),best)||!bag.consumePlain(Material.TORCH,1)){
            lightingState="torch placement unavailable";return false;
        }
        Location look=here.clone().setDirection(best.getLocation().add(.5,.4,.5).toVector().subtract(body.getEyeLocation().toVector()));
        body.setRotation(look.getYaw(),look.getPitch());
        best.setType(Material.TORCH,true);
        body.swingMainHand();placedLights++;
        lightingState="placed torch at "+best.getX()+","+best.getY()+","+best.getZ();
        state="lighting garden path";moveCooldown=10;return true;
    }

    private boolean pavingCandidate(Location here,Location site){
        World w=here.getWorld();
        int x=here.getBlockX(),y=here.getBlockY(),z=here.getBlockZ();
        int dx=x-site.getBlockX(),dz=z-site.getBlockZ();
        int radius=Math.max(Math.abs(dx),Math.abs(dz));
        if(!groundsCell(here,site)||y!=site.getBlockY()||burialProtected(here.getBlock()))return false;
        if(home.getWorld().equals(w)&&Math.abs(x-home.getBlockX())<=1&&Math.abs(z-home.getBlockZ())<=1)return false;
        if(radius<=12&&!FarmingBrain.aisle(here,site))return false;
        // A path is useful only after actual repeated travel, not merely because
        // the location happens to be empty. Prefer the actual garden and door.
        if(visitWeight(Cell.of(here),w)<4)return false;
        Location mineEntry=mine==null?null:mine.entrance(site);
        boolean relevant=dx==0&&dz<=-3;
        if(mineEntry!=null&&mineEntry.getWorld().equals(w)&&here.distance(site)+here.distance(mineEntry)<=site.distance(mineEntry)+8)relevant=true;
        for(int sx:new int[]{-1,1})for(int sz=-1;sz<=1;sz++){
            if(!w.isChunkLoaded((x+sx)>>4,(z+sz)>>4))continue;
            Material crop=w.getBlockAt(x+sx,y,z+sz).getType();
            if(crop==Material.WHEAT||crop==Material.CARROTS||crop==Material.SWEET_BERRY_BUSH)relevant=true;
        }
        if(!relevant&&visitWeight(Cell.of(here),w)<8)return false;
        Block floor=w.getBlockAt(x,y-1,z);
        if(floor.getType()!=Material.GRASS_BLOCK&&floor.getType()!=Material.DIRT
                &&floor.getType()!=Material.COARSE_DIRT&&!stableSandSupport(floor))return false;
        // Leave the soil below all plants, even grass and flowers, intact.
        if(!w.getBlockAt(x,y,z).getType().isAir()||!yardColumn(floor,site)||mine!=null&&mine.protectRoute(here))return false;
        return true;
    }

    // Improve a well-used aisle in place. Keep full-height blocks so the
    // integer-height navigation and old terrain memory remain valid.
    private boolean paveUsedPath(Mannequin body,Location site,Backpack bag){
        if(clock<nextPaving||site==null||moveCooldown>0)return false;
        nextPaving=clock+100;
        Location here=body.getLocation();World w=here.getWorld();
        if(!site.getWorld().equals(w)||!centered(here,Cell.of(here))||!canStand(here))return false;
        if(w.getTime()>=13000&&w.getTime()<23000)return false;
        boolean currentCandidate=pavingCandidate(here,site);
        if(!currentCandidate&&System.currentTimeMillis()>=groundsShiftUntil&&(idleSince==0||System.currentTimeMillis()-idleSince<30000))return false;
        Material stone=bag.count(Material.COBBLESTONE)>8?Material.COBBLESTONE:
                bag.count(Material.COBBLED_DEEPSLATE)>8?Material.COBBLED_DEEPSLATE:null;
        if(stone==null){pavingState="saving stone for tools and furnace";return false;}
        // No plot-wide paving quota: each well-used route pays for its blocks.
        if(!currentCandidate){
            // After sustained idle time, walk to a useful already traveled aisle.
            Location best=null;double score=Double.POSITIVE_INFINITY;
            for(Location q:gardenReachable(here)){
                if(q.distanceSquared(here)<.12||!pavingCandidate(q,site))continue;
                double n=here.distanceSquared(q);
                if(n<score){score=n;best=q;}
            }
            if(best!=null&&approachSupply(body,best)){
                nextPaving=clock+5;pavingState="walking to used settlement aisle";setWorkState(pavingState);return true;
            }
            pavingState="no reachable useful paving stand";return false;
        }
        int x=here.getBlockX(),y=here.getBlockY(),z=here.getBlockZ();
        Block floor=w.getBlockAt(x,y-1,z);
        BoundingBox occupied=new BoundingBox(x,y-1,z,x+1,y+1,z+1);
        for(var e:body.getNearbyEntities(3,3,3))
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(occupied))return false;
        // Replace a full support with a full support, with no intermediate hole.
        Material recovered=floor.getType()==Material.GRASS_BLOCK?Material.DIRT:floor.getType();
        if(!bag.craft(Map.of(stone,1),new ItemStack(recovered,1))){pavingState="material or storage unavailable";return false;}
        floor.setType(stone,false);gardenEdited(floor);penTerrainChanged();
        body.swingMainHand();pavedCells++;
        pavingState="paved used settlement route";state="paving settlement path";moveCooldown=10;
        return true;
    }

    // Explore a connected vine/ladder route with a real, dry landing.
    // The local budget is deliberately small; no scanning whole mountains.
    private boolean findClimbExit(Location here,boolean rescue){
        World w=here.getWorld();Cell start=Cell.of(here);
        if(!centered(here,start))return false;
        if(!canClimb(here)&&neighbors(w,start).stream().noneMatch(n->canClimb(n.at(w))))return false;
        climbRoute.clear();
        ArrayDeque<Node> pending=new ArrayDeque<>();
        java.util.HashSet<Cell> seen=new java.util.HashSet<>();
        Node root=new Node(start,null,0,0),best=null;
        pending.add(root);seen.add(start);
        double bestScore=Double.POSITIVE_INFINITY;
        int scanned=0;
        while(!pending.isEmpty()&&scanned++<160){
            Node n=pending.removeFirst();
            for(Cell to:neighbors(w,n.cell())){
                if(!rescue&&!progressEdge(w,n.cell(),to))continue;
                if(Math.abs(to.x()-start.x())>6||Math.abs(to.z()-start.z())>6||
                        Math.abs(to.y()-start.y())>24||!seen.add(to))continue;
                Location p=to.at(w);
                Node step=new Node(to,n,n.cost()+1,0);
                if(canStand(p)&&n!=root){
                    int rise=to.y()-start.y();
                    if(rescue||(rise>=2&&newLanding(to,w))){
                        double score=step.cost()+visitWeight(to,w)*(rescue?.1:2.0)-(rescue?0:Math.min(8,rise)*.5);
                        if(score<bestScore){best=step;bestScore=score;}
                    }
                }
                if(canClimb(p)&&step.cost()<36)pending.addLast(step);
            }
            if(best!=null&&rescue&&n.cost()>best.cost()+3)break;
        }
        if(best==null)return false;
        climbRoute.addAll(unwind(best));clearRoute();explorationRoute.clear();
        return !climbRoute.isEmpty();
    }

    private boolean followClimb(Mannequin body){
        if(climbRoute.isEmpty())return false;
        Location here=body.getLocation();Cell from=Cell.of(here);
        if(!centered(here,from)){
            if(center(body,from))return true;
            climbRoute.clear();return false;
        }
        if(!progressEdge(here.getWorld(),from,climbRoute.peekFirst())||!move(body,from,climbRoute.peekFirst(),"climbing route")){
            climbRoute.clear();nextClimb=clock+20;return false;
        }
        climbRoute.removeFirst();
        if(climbRoute.isEmpty())nextClimb=clock+150;
        return true;
    }

    // One-block stepping stones and raised steps: use actual backpack supplies.
    // Require a useful onward landing, support/attachment, headroom and loaded chunks.
    private Material supportMaterial(){
        if(trailBag==null)return null;
        for(Material m:new Material[]{Material.SANDSTONE,Material.COBBLESTONE,Material.COBBLED_DEEPSLATE,Material.DIRT,
                Material.STONE,Material.ANDESITE,Material.DIORITE,Material.GRANITE,Material.TUFF,
                Material.COARSE_DIRT,Material.ROOTED_DIRT})
            if(trailBag.count(m)>0)return m;
        // Keep a small wood reserve for survival recipes.
        for(Material m:new Material[]{Material.OAK_PLANKS,Material.SPRUCE_PLANKS,Material.BIRCH_PLANKS,
                Material.JUNGLE_PLANKS,Material.ACACIA_PLANKS,Material.DARK_OAK_PLANKS,Material.MANGROVE_PLANKS,
                Material.CHERRY_PLANKS,Material.PALE_OAK_PLANKS})if(trailBag.count(m)>6)return m;
        return null;
    }

    // A short, straight, reversible link: 1-3 placed floor blocks and
    // an existing dry landing. Plan the entire link before spending materials.
    private void cancelTerrainLink(){terrainLink.clear();terrainLinkFrom=null;terrainLinkMineAccess=false;terrainLinkTimberAccess=false;}
    private boolean linkProtected(Block b){return linkProtected(b,true);}
    private boolean linkProtected(Block b,boolean protectMineRoute){
        Location p=b.getLocation();World w=b.getWorld();
        if(protectedGround(p)||protectMineRoute&&mine!=null&&mine.protectRoute(p))return true;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            int x=b.getX()+dx,z=b.getZ()+dz;
            if(!w.isChunkLoaded(x>>4,z>>4))return true;
            for(int dy=-1;dy<=2;dy++){
                int y=b.getY()+dy;if(y<w.getMinHeight()||y>=w.getMaxHeight())return true;
                Material t=w.getBlockAt(x,y,z).getType();
                if(t==Material.FARMLAND||t==Material.WHEAT||t==Material.CARROTS||t==Material.POTATOES
                        ||t==Material.BEETROOTS||t==Material.SWEET_BERRY_BUSH)return true;
            }
        }
        return false;
    }
    private boolean linkAir(Block b,boolean bridge){
        World w=b.getWorld();int x=b.getX(),y=b.getY(),z=b.getZ();
        if(y<=w.getMinHeight()+1||y+2>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4)
                ||!b.getType().isAir()||linkProtected(b)||!w.getWorldBorder().isInside(b.getLocation().add(.5,.5,.5)))return false;
        for(int[] d:new int[][]{{0,-1,0},{0,1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}}){
            int a=x+d[0],h=y+d[1],c=z+d[2];if(!w.isChunkLoaded(a>>4,c>>4))return false;
            Block n=w.getBlockAt(a,h,c);
            if(bridge&&d[1]==-1&&n.getType()==Material.WATER)continue;
            if(hazardous(n)||n.getType().hasGravity()||n.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return false;
        }
        return true;
    }
    private boolean startTerrainLink(Mannequin body,Location target,boolean returning){
        if(!terrainLink.isEmpty()||trailBag==null||!mineBudgetAvailable())return false;
        Location here=body.getLocation();World w=here.getWorld();Cell start=Cell.of(here);
        if(!centered(here,start)||!canStand(here)||!w.getBlockAt(start.x(),start.y()-1,start.z()).getType().isOccluding())return false;
        Material material=supportMaterial();if(material==null)return false;
        List<Cell> best=null;double bestScore=Double.POSITIVE_INFINITY;
        for(int[] dir:DIRECTIONS)for(int rise:new int[]{0,1}){
            ArrayList<Cell> candidate=new ArrayList<>();int edits=0;Cell prev=start;
            for(int n=1;n<=4;n++){
                Cell q=new Cell(start.x()+dir[0]*n,start.y()+rise*n,start.z()+dir[1]*n);
                Location pos=q.at(w);
                if(q.y()<=w.getMinHeight()+1||q.y()+2>=w.getMaxHeight()||!w.isChunkLoaded(q.x()>>4,q.z()>>4)
                        ||!w.getWorldBorder().isInside(pos)||!clearColumn(w,q.x(),q.y(),q.z()))break;
                if(rise==1&&!clearColumn(w,prev.x(),prev.y()+1,prev.z()))break;
                Block floor=w.getBlockAt(q.x(),q.y()-1,q.z());
                candidate.add(q);
                if(canStand(pos)){
                    if(edits>0&&(target==null||heuristic(q,target)<heuristic(start,target))
                            &&(target!=null||visitWeight(q,w)<3)){
                        double score=edits*4+n+visitWeight(q,w)*2+(target==null?0:heuristic(q,target)*2);
                        if(score<bestScore){bestScore=score;best=new ArrayList<>(candidate);}
                    }
                    break;
                }
                if(n==4||!linkAir(floor,rise==0)||++edits>3||edits>trailBag.count(material))break;
                // Raised steps must be supported by natural solid ground;
                // flat bridge blocks attach to the previous verified floor.
                if(rise==1&&!solidFooting(floor.getRelative(0,-1,0)))break;
                prev=q;
            }
        }
        if(best==null){terrainLinkState="no safe multi-block link";return false;}
        terrainLink.addAll(best);terrainLinkFrom=start;terrainLinkReturn=returning;
        terrainLinkState="planned short reversible link";
        return workTerrainLink(body);
    }
    private boolean workTerrainLink(Mannequin body){
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here),to=terrainLink.peekFirst();
        if(to==null)return false;
        if(!centered(here,from)||!from.equals(terrainLinkFrom)||!canStand(here)||!w.isChunkLoaded(to.x()>>4,to.z()>>4)){
            cancelTerrainLink();terrainLinkState="link interrupted";return false;
        }
        if(!canStand(to.at(w))){
            if(!mineBudgetAvailable()){terrainLinkState="waiting for terrain edit budget";state=terrainLinkState;return true;}
            boolean raised=to.y()>from.y();Block b=w.getBlockAt(to.x(),to.y()-1,to.z());
            Material material=supportMaterial();
            if(material==null||!clearColumn(w,to.x(),to.y(),to.z())||!linkAir(b,!raised)
                    ||raised&&(!solidFooting(b.getRelative(0,-1,0))||!clearColumn(w,from.x(),from.y()+1,from.z()))
                    ||!raised&&!w.getBlockAt(from.x(),from.y()-1,from.z()).getType().isOccluding()){
                cancelTerrainLink();terrainLinkState="link conditions changed";return false;
            }
            BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
            if(body.getBoundingBox().overlaps(box)){cancelTerrainLink();return false;}
            for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){cancelTerrainLink();return false;}
            if(!trailBag.consumePlain(material,1)){cancelTerrainLink();return false;}
            body.swingMainHand();b.setType(material,false);countMineEdit();terrainLinkBlocks++;
            if(raised)stepsBuilt++;else gapsBridged++;
            terrainLinkState=raised?"building staircase link":"building short bridge link";
        }
        if(!legal(w,from,to)||!legal(w,to,from)||!move(body,from,to,"building path")){
            cancelTerrainLink();terrainLinkState="link step unavailable";return false;
        }
        terrainLink.removeFirst();terrainLinkFrom=to;state=terrainLinkState;
        if(terrainLink.isEmpty()){terrainLinksFinished++;terrainLinkState="link traversed";terrainLinkFrom=null;terrainLinkMineAccess=false;terrainLinkTimberAccess=false;timberGraphUntil=0;timberPath.clear();}
        return true;
    }

    private record SupportPlan(Cell landing,Cell onward,Block block,boolean raised,double score){}

    boolean penAccessSupport(Mannequin body,Location target){
        if(!mineBudgetAvailable())return false;
        int before=stepsBuilt+gapsBridged;
        if(!buildSupport(body,target,true))return false;
        if(stepsBuilt+gapsBridged>before){countMineEdit();groundsEdits++;timberGraphUntil=0;}
        return true;
    }
    private boolean buildSupport(Mannequin body,Location target,boolean resourceTarget){
        if(clock<nextSupport||trailBag==null||moveCooldown>0)return false;
        nextSupport=clock+60;
        Location here=body.getLocation();World w=here.getWorld();
        Cell from=Cell.of(here);
        if(!centered(here,from)||!canStand(here))return false;
        if(target!=null&&(!w.equals(target.getWorld())||here.distanceSquared(target)>144))return false;
        Material material=supportMaterial();
        if(material==null){supportState="no spare building blocks";return false;}
        SupportPlan best=null;
        for(int[] d:DIRECTIONS)for(int rise:new int[]{0,1}){
            int x=from.x()+d[0],z=from.z()+d[1],y=from.y()+rise;
            Cell to=new Cell(x,y,z);
            if(y<=w.getMinHeight()||y+2>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4)
                    ||protectedGround(to.at(w))||!w.getWorldBorder().isInside(to.at(w))
                    ||legal(w,from,to)||!clearColumn(w,x,y,z))continue;
            Block block=w.getBlockAt(x,y-1,z);
            if(!block.getType().isAir())continue;
            if(resourceTarget&&target!=null&&block.getX()==target.getBlockX()&&block.getY()==target.getBlockY()
                    &&block.getZ()==target.getBlockZ())continue;
            if(rise==1){
                if(!canStand(new Cell(x,y-1,z).at(w))||!clearColumn(w,from.x(),from.y()+1,from.z()))continue;
                // The new block forms a stair to an otherwise two-block-high ledge.
            }else{
                // A short bridge attaches to the solid support beneath our own feet.
                Block anchor=w.getBlockAt(from.x(),from.y()-1,from.z());
                if(!anchor.getType().isOccluding()||hazardous(anchor))continue;
            }
            if(!safeSupport(block))continue;
            for(int dy:new int[]{0,1,-1}){
                if(rise==1&&dy!=1)continue; // do not pile blocks onto already flat ground
                Cell onward=new Cell(x+d[0],y+dy,z+d[1]);
                if(!canStand(onward.at(w)))continue;
                if(dy>0&&!clearColumn(w,x,y+1,z))continue;
                if(dy<0&&!clearColumn(w,onward.x(),y,onward.z()))continue;
                if(target!=null&&heuristic(onward,target)>=heuristic(from,target))continue;
                int visited=visitWeight(onward,w);
                if(target==null&&visited>=3)continue;
                double score=(rise==1?2:0)+visited*3+(target==null?0:heuristic(onward,target));
                if(best==null||score<best.score())best=new SupportPlan(to,onward,block,rise==1,score);
            }
        }
        if(best==null){supportState="no useful one-block construction";return false;}
        Block place=best.block();
        if(!safeSupport(place))return false;
        BoundingBox box=new BoundingBox(place.getX(),place.getY(),place.getZ(),place.getX()+1,place.getY()+1,place.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getNearbyEntities(4,4,4))
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){supportState="placement occupied";return false;}
        if(!trailBag.consumePlain(material,1)){supportState="building material unavailable";return false;}
        Location look=here.clone().setDirection(place.getLocation().add(.5,.5,.5).toVector().subtract(body.getEyeLocation().toVector()));
        body.setRotation(look.getYaw(),look.getPitch());
        body.swingMainHand();
        place.setType(material,false);
        if(best.raised())stepsBuilt++;else gapsBridged++;
        supportState=best.raised()?"built step":"bridged gap";
        // Never move before verifying the actual result. A failed movement
        // leaves the consumed block in the world for later use.
        clearRoute();explorationRoute.clear();
        if(move(body,from,best.landing(),"building path")){
            routeHistory.clear();
            state="building path";
            return true;
        }
        moveCooldown=5;state="building path";return true;
    }

    private boolean safeSupport(Block block){
        World w=block.getWorld();int x=block.getX(),y=block.getY(),z=block.getZ();
        if(!block.getType().isAir()||linkProtected(block)
                ||!w.getWorldBorder().isInside(block.getLocation().add(.5,.5,.5)))return false;
        for(int[] d:new int[][]{{0,-1,0},{0,1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}}){
            int a=x+d[0],h=y+d[1],c=z+d[2];
            if(h<w.getMinHeight()||h>=w.getMaxHeight()||!w.isChunkLoaded(a>>4,c>>4))return false;
            Block near=w.getBlockAt(a,h,c);
            if(hazardous(near)||near.getType().hasGravity()
                    ||(near.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged()))return false;
        }
        return true;
    }

    // Local, resource-backed passage clearing. Ordinary A* is always tried first.
    // No floor removal, deep shafts, arbitrary demolition or unloaded chunk access.
    private void cancelTrail(){
        trailOrigin=null;trailDestination=null;trailBlock=null;trailExcluded=null;trailKind=null;trailTool=null;trailProgress=0;trapTrail=false;
    }

    boolean annexReserved(Location p){return estateReserved(p)||workshopIsland!=null&&workshopIsland.annexReserved(p);}
    boolean irrigationAllowed(Location p){return !protectedGround(p);}
    // Scoped to new exterior air cells around the known home. A general
    // protectedGround check would forbid any home enlargement at all.
    boolean homeResizeExteriorAllowed(Block b){
        Location p=b.getLocation();
        if(shelterSite==null||!p.getWorld().equals(shelterSite.getWorld())
                ||p.distanceSquared(shelterSite)>12*12||!p.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4)
                ||!p.getWorld().getWorldBorder().isInside(p.clone().add(.5,.5,.5)))return false;
        if(estateReserved(p)||scaffoldBlock(p)||pen!=null&&pen.protects(p,shelterSite)
                ||mine!=null&&mine.protectRoute(p)||workshopIsland!=null&&workshopIsland.upperReserved(p))return false;
        if(workshopIsland!=null&&workshopIsland.annexReserved(p))return false;
        int y=shelterSite.getBlockY();
        for(int h=-1;h<=2;h++){
            Block n=p.getWorld().getBlockAt(b.getX(),y+h,b.getZ());
            if(n.isLiquid()||accessCrop(n.getType())||n.getType()==Material.FARMLAND
                    ||StorageBrain.registered(n.getLocation()))return false;
        }
        return b.getType().isAir()||IslandBuilder.shellMaterial(b.getType());
    }

    private Woodwork activeWoodwork;
    private FarmingBrain activeFarming;
    private boolean farmArea(Location p,Location site){return activeFarming!=null&&activeFarming.gardenArea(p,site);}
    boolean scaffoldPlacement(Mannequin body,Backpack bag,Block target,Material material){return activeWoodwork!=null&&activeWoodwork.requestPlacement(body,this,bag,target,material);}
    boolean preserveRoomOpening(Block block){return workshopIsland!=null&&workshopIsland.preserveRoomOpening(block);}
    boolean scaffoldBlock(Location p){return activeWoodwork!=null&&activeWoodwork.ownsSupport(p);}
    void scaffoldPlacementDone(Block block,Material material){if(repair!=null)repair.scaffoldPlaced(block,material);if(workshopIsland!=null)workshopIsland.upperScaffoldDone(block);}
    private boolean treeApproach;
    // Bounded exact dry routes, shared by every candidate at the current
    // position. No partial approach to an unverified remote timber stand.
    // A real supported step outside the front wall can connect a two-block
    // height difference. Do not edit the wall, crops, furniture or mine.
    private boolean homeAccessStep(Mannequin body,Backpack bag,Location site){
        if(clock<nextAccessProbe||!mineBudgetAvailable())return false;
        nextAccessProbe=clock+30;
        Location here=body.getLocation();World w=here.getWorld();
        if(here.distanceSquared(site)>100||timberDistance(here,site)!=Integer.MAX_VALUE)return false;
        Material material=supportMaterial();if(material==null)return false;
        int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        Block best=null;Location work=null;int score=Integer.MAX_VALUE;
        for(int dx=-2;dx<=2;dx++)for(int dz=-4;dz<=-2;dz++){
            Location low=new Location(w,x+dx+.5,y-2,z+dz+.5);
            if(!canStand(low))continue;
            Block b=low.getBlock();
            if(!b.getType().isAir()||!b.getRelative(0,1,0).getType().isAir()||!b.getRelative(0,2,0).getType().isAir()
                    ||!b.getRelative(0,-1,0).getType().isOccluding()||scaffoldBlock(low)||annexReserved(low)
                    ||mine!=null&&mine.protectRoute(low)||pen!=null&&pen.protects(low,site))continue;
            boolean high=false;
            for(int[] d:DIRECTIONS){Location q=low.clone().add(d[0],2,d[1]);if(canStand(q)&&q.distanceSquared(site)<low.distanceSquared(site))high=true;}
            if(!high)continue;
            for(int[] d:DIRECTIONS){
                Location q=low.clone().add(d[0],0,d[1]);
                if(!canStand(q)||!clearColumn(w,q.getBlockX(),q.getBlockY()+1,q.getBlockZ())||!repairStandSafe(q,b))continue;
                int n=timberDistance(here,q);if(n>=score)continue;
                var eye=q.clone().add(0,1.62,0);var delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
                if(delta.lengthSquared()>9||w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),org.bukkit.FluidCollisionMode.NEVER,true)!=null)continue;
                best=b;work=q;score=n;
            }
        }
        if(best==null)return false;
        if(here.distanceSquared(work)>.12){nextAccessProbe=clock;return approachSupply(body,work);}
        org.bukkit.util.BoundingBox box=new org.bukkit.util.BoundingBox(best.getX(),best.getY(),best.getZ(),best.getX()+1,best.getY()+1,best.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var entity:body.getNearbyEntities(4,4,4))if(entity instanceof org.bukkit.entity.LivingEntity&&entity.getBoundingBox().overlaps(box))return false;
        if(!best.getType().isAir()||!bag.consumePlain(material,1))return false;
        best.setType(material,true);body.swingMainHand();homeStepsBuilt++;countMineEdit();gardenEdited(best);penTerrainChanged();
        timberGraphUntil=0;timberPath.clear();blockedGoals.clear();setWorkState("built home access step");return true;
    }
    private void buildTimberGraph(Location here){
        World w=here.getWorld();Cell start=Cell.of(here);
        if(start.equals(timberOrigin)&&w.equals(timberWorld)&&clock<timberGraphUntil)return;
        timberOrigin=start;timberWorld=w;timberGraphUntil=clock+10;timberGraph.clear();
        if(!canStand(start.at(w)))return;
        ArrayDeque<Node> pending=new ArrayDeque<>();
        Node root=new Node(start,null,0,0);pending.add(root);timberGraph.put(start,root);
        while(!pending.isEmpty()&&timberGraph.size()<800){
            Node n=pending.removeFirst();Cell from=n.cell();
            if(n.cost()>=32)continue;
            for(Cell to:neighbors(w,from)){
                if(Math.abs(to.x()-start.x())>18||Math.abs(to.z()-start.z())>18||Math.abs(to.y()-start.y())>8
                        ||timberGraph.containsKey(to)||!canStand(to.at(w))||!legal(w,to,from)||!progressEdge(w,from,to))continue;
                Node next=new Node(to,n,n.cost()+1,0);timberGraph.put(to,next);pending.addLast(next);
                if(timberGraph.size()>=800)break;
            }
        }
    }
    int timberDistance(Location here,Location target){
        if(!here.getWorld().equals(target.getWorld()))return Integer.MAX_VALUE;
        buildTimberGraph(here);Node n=timberGraph.get(Cell.of(target));return n==null?Integer.MAX_VALUE:n.cost();
    }
    // One snapshot of the same reversible graph used by approachProject.
    // Nearest by path cost first, with stable tie breaking across probes.
    List<Location> projectStands(Location here){
        buildTimberGraph(here);
        return timberGraph.values().stream().sorted(java.util.Comparator.comparingInt(Node::cost)
                .thenComparingInt(n->n.cell().x()).thenComparingInt(n->n.cell().z()).thenComparingInt(n->n.cell().y()))
                .map(n->n.cell().at(here.getWorld())).toList();
    }
    int timberStandDistance(Location here,Location target){
        int cost=timberDistance(here,target);
        return cost!=Integer.MAX_VALUE?cost:here.distanceSquared(target)<=100?mineCommuteDistance(here,target):Integer.MAX_VALUE;
    }
    boolean approachTimberStand(Mannequin body,Location target){
        if(approachSupply(body,target))return true;
        Location here=body.getLocation();
        if(here.distanceSquared(target)>100)return false;
        Node route=mineCommuteNode(here,target);
        if(route==null)return false;
        List<Cell> path=unwind(route);
        return !path.isEmpty()&&mineReturnStep(body,path.getFirst().at(here.getWorld()));
    }
    boolean approachSupply(Mannequin body,Location target){
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here);
        if(!w.equals(target.getWorld()))return false;
        if(moveCooldown>0)return true;
        if(!centered(here,from))return center(body,from);
        Cell key=Cell.of(target);
        if(from.equals(key)){timberPath.clear();return false;}
        if(!key.equals(timberPathTarget)||!from.equals(timberPathFrom)||!w.equals(timberPathWorld))timberPath.clear();
        if(timberPath.isEmpty()){
            buildTimberGraph(here);Node n=timberGraph.get(key);
            if(n==null)return false;
            timberPath.addAll(unwind(n));timberPathTarget=key;timberPathWorld=w;timberPathFrom=from;
        }
        Cell to=timberPath.peekFirst();
        if(to==null||!legal(w,from,to)||!legal(w,to,from)||!progressEdge(w,from,to)||!canStand(to.at(w))){
            timberPath.clear();timberGraphUntil=0;return false;
        }
        clearRoute();
        if(!move(body,from,to,"walking verified timber route")){timberPath.clear();return false;}
        timberPath.removeFirst();timberPathFrom=to;return true;
    }
    // Dedicated chest routes are dry, reversible, bounded and cached per
    // origin. Do not inherit temporary timber-goal exclusions.
    private final java.util.Map<Cell,Node> stockGraph=new java.util.HashMap<>();
    private AccessPlan stockAccessPlan;
    private Cell stockAccessChest;
    private World stockAccessWorld;
    private int stockAccessIndex,stockAccessPlans,stockAccessCuts,stockAccessFills,stockAccessCompleted;
    private int stockInspectionMoves,stockAccessPauses,stockAccessRequests;
    private Cell stockInspectionChest,stockInspectionStand;
    private World stockInspectionWorld;
    private final WorkApproach stockInspectionLease=new WorkApproach();
    private double stockBestInspectionDistance=Double.POSITIVE_INFINITY;
    private String stockGuard="not requested";
    private long stockAccessUntil,nextStockAccessPlan;
    private String stockAccessState="waiting for access request";
    private int stockWaterCollected,stockWaterPlugged;
    private Cell stockPlugSource,stockPlugStand;
    private World stockPlugWorld;
    private final WorkApproach stockPlugLease=new WorkApproach();
    private String stockPlugState="not inspected";
    private String stockPlugOutcome="no floor source filled";
    private static final BlockFace[] STOCK_ANCHORS={BlockFace.DOWN,BlockFace.NORTH,BlockFace.SOUTH,BlockFace.EAST,BlockFace.WEST};
    private boolean stockAnchor(Block b){
        return b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4)
                &&StockAccessPolicy.stableAnchor(b.getType().isOccluding(),b.getType().hasGravity(),hazardous(b));
    }
    private boolean hasStockAnchor(Block source){
        for(BlockFace face:STOCK_ANCHORS)if(stockAnchor(source.getRelative(face)))return true;
        return false;
    }
    private String stockAnchorDetail(Block source){
        var parts=new ArrayList<String>();
        for(BlockFace face:STOCK_ANCHORS){
            Block n=source.getRelative(face);
            parts.add(face+"="+(n.getWorld().isChunkLoaded(n.getX()>>4,n.getZ()>>4)?n.getType().name():"unloaded"));
        }
        return String.join(",",parts);
    }
    private boolean stockPlacementVisible(Location eye,Block source){
        // Water is replaceable. A visible source adjacent to a real solid
        // anchor is a valid local simulated placement, even without support
        // below. Also accept an actual ray to the exposed anchor face.
        if(!hasStockAnchor(source))return false;
        if(stockWaterVisible(eye,source))return true;
        World world=source.getWorld();
        for(BlockFace face:STOCK_ANCHORS){
            Block anchor=source.getRelative(face);if(!stockAnchor(anchor))continue;
            BlockFace exposed=face.getOppositeFace();
            Location hitPoint=anchor.getLocation().add(.5,.5,.5).add(exposed.getDirection().multiply(.499));
            Vector delta=hitPoint.toVector().subtract(eye.toVector());
            if(delta.lengthSquared()<.001||delta.lengthSquared()>9)continue;
            boolean loaded=true;
            for(int x=Math.min(eye.getBlockX(),anchor.getX())>>4;x<=Math.max(eye.getBlockX(),anchor.getX())>>4;x++)
                for(int z=Math.min(eye.getBlockZ(),anchor.getZ())>>4;z<=Math.max(eye.getBlockZ(),anchor.getZ())>>4;z++)
                    if(!world.isChunkLoaded(x,z))loaded=false;
            if(!loaded)continue;
            var hit=world.rayTraceBlocks(eye,delta.clone().normalize(),delta.length()+.01,FluidCollisionMode.NEVER,true);
            if(hit!=null&&anchor.equals(hit.getHitBlock())&&exposed==hit.getHitBlockFace())return true;
        }
        return false;
    }
    private int reachableStockStands(Location here,Location chest){
        buildStockGraph(here);
        int count=0;
        for(Cell cell:stockGraph.keySet()){
            Location stand=cell.at(here.getWorld());
            if(stand.distanceSquared(chest)<=16&&repairStandSafe(stand,chest.getBlock())
                    &&EstateBrain.view(stand,chest.getBlock(),true))count++;
        }
        return count;
    }
    // A floor-level source should be replaced with footing, not emptied
    // into an unsupported hole. Use carried dirt or planks if stone is gone.
    private Material stockPlugMaterial(){
        Material stone=MaterialEconomy.support(trailBag,0);
        if(stone!=null&&solidPlugMaterial(stone))return stone;
        if(trailBag.count(Material.DIRT)>0)return Material.DIRT;
        for(Material mat:Woodwork.BOARD_TYPES)if(trailBag.count(mat)>0&&solidPlugMaterial(mat))return mat;
        return null;
    }
    private boolean solidPlugMaterial(Material mat){
        return mat.isOccluding()&&!mat.hasGravity()&&StockAccessPolicy.plugMaterial(mat.name(),MaterialEconomy.stone(mat));
    }
    private String stockPlugBlocker(Block source,Location chest){
        World w=source.getWorld();Location p=source.getLocation();
        if(!stockWaterSource(source))return "not ordinary source water";
        if(!w.equals(chest.getWorld())||!StorageBrain.registered(chest)||p.distanceSquared(chest)>16)return "outside owned chest approach";
        // This is a water-to-solid FLOOR replacement only. Broad estate and
        // garden planning footprints are not immutable structures. Keep the
        // actual house, stairs, pen, annex and underground routes protected.
        // Irrigation is checked against every affected farmland cell below.
        if(activeWoodwork!=null&&activeWoodwork.ownsSupport(p))return "protected timber support";
        if(workshopIsland!=null&&workshopIsland.upperReserved(p))return "protected upper stairs";
        if(workshopIsland!=null&&workshopIsland.annexReserved(p))return "protected house annex";
        if(pen!=null&&pen.protects(p,shelterSite))return "protected livestock pen";
        if(p.getWorld().equals(home.getWorld())&&Math.abs(p.getBlockX()-home.getBlockX())<=1
                &&Math.abs(p.getBlockZ()-home.getBlockZ())<=1)return "protected original home";
        if(shelterSite==null||!p.getWorld().equals(shelterSite.getWorld())
                ||Math.abs(p.getBlockX()-shelterSite.getBlockX())<=4&&Math.abs(p.getBlockZ()-shelterSite.getBlockZ())<=4)
            return "protected shelter buffer";
        if(mine!=null&&mine.protectRoute(p))return "protected mine or remembered approach";
        if(!StockAccessPolicy.stockFloorLevel(p.getBlockY(),chest.getBlockY()))return "not at owned chest floor level";
        if(!w.getWorldBorder().isInside(p.clone().add(.5,.5,.5)))return "world border";
        // Non-gravity blocks can attach to a horizontal solid neighbor.
        if(!hasStockAnchor(source))return "no stable lower or side anchor ["+stockAnchorDetail(source)+"]";
        if(!clearColumn(w,source.getX(),source.getY()+1,source.getZ()))return "no dry headroom above source";
        for(int h=1;h<=2;h++){
            Block above=source.getRelative(0,h,0);
            if(!above.getType().isAir())return "floor is under a plant or structure";
        }
        // A doorway is an intermediate goal, not the chest interaction
        // position. The registered warehouse entrance is authoritative
        // geometry; verify a short approach to that entrance instead of
        // requiring a ray from the water square directly to the chest.
        Location landing=p.clone().add(.5,1,.5);
        Location entry=estate==null?null:estate.stockEntrance(shelterSite,chest);
        boolean entryLane=entry!=null&&landing.getBlockY()==entry.getBlockY()
                &&StockAccessPolicy.entranceLane(landing.getBlockX()-entry.getBlockX(),landing.getBlockZ()-entry.getBlockZ());
        if(!entryLane&&!EstateBrain.view(landing,chest.getBlock(),true))return "outside registered entrance lane and no direct chest view";
        int x=source.getX(),y=source.getY(),z=source.getZ();
        // Keep connected water bodies and waterlogged blocks intact.
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)for(int dy=-1;dy<=1;dy++){
            if(dx==0&&dy==0&&dz==0)continue;
            int a=x+dx,b=y+dy,d=z+dz;
            if(b<w.getMinHeight()||b>=w.getMaxHeight()||!w.isChunkLoaded(a>>4,d>>4))return "unloaded water surroundings";
            Block n=w.getBlockAt(a,b,d);
            if(stockWaterSource(n)||n.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return "connected source or waterlogged block";
        }
        // Check the actual hydration relationship. A different independent
        // source must remain for every affected farmland block.
        for(int dx=-4;dx<=4;dx++)for(int dz=-4;dz<=4;dz++){
            int a=x+dx,d=z+dz;
            if(!w.isChunkLoaded(a>>4,d>>4))return "unloaded irrigation surroundings";
            for(int fy=y-1;fy<=y;fy++){
                if(fy<w.getMinHeight()||fy>=w.getMaxHeight())return "irrigation bounds";
                if(w.getBlockAt(a,fy,d).getType()!=Material.FARMLAND)continue;
                boolean alternative=false;
                for(int sx=-4;sx<=4&&!alternative;sx++)for(int sz=-4;sz<=4&&!alternative;sz++){
                    int wx=a+sx,wz=d+sz;
                    if(!w.isChunkLoaded(wx>>4,wz>>4))continue;
                    for(int wy=fy;wy<=fy+1;wy++){
                        if(wy>=w.getMaxHeight()||(wx==x&&wy==y&&wz==z))continue;
                        if(stockWaterSource(w.getBlockAt(wx,wy,wz))){alternative=true;break;}
                    }
                }
                if(!alternative)return "needed for farmland hydration";
            }
        }
        return null;
    }
    Location stockVisibleWorkStand(Location here,Block target,Block second){
        buildStockGraph(here);
        Location best=null;int cost=Integer.MAX_VALUE;
        for(Node n:stockGraph.values()){
            Location stand=n.cell().at(here.getWorld());
            if(n.cost()>=cost||stand.distanceSquared(target.getLocation().add(.5,.5,.5))>12
                    ||!repairStandSafe(stand,target)||!EstateBrain.view(stand,target,true)
                    ||second!=null&&!EstateBrain.view(stand,second,true))continue;
            best=stand;cost=n.cost();
        }
        return best;
    }
    boolean stockComposterBlocksApproach(Location here,Location old,Location entry,Location chest){
        buildStockGraph(here);
        if(reachableStockStands(here,chest)>0||canStand(old)||!clearColumn(old.getWorld(),old.getBlockX(),old.getBlockY()+1,old.getBlockZ())
                ||!solidFooting(old.getBlock().getRelative(BlockFace.DOWN)))return false;
        World world=old.getWorld();Cell obstacle=Cell.of(old);
        boolean from=false,toward=false;
        for(int[] d:DIRECTIONS){
            Cell q=new Cell(obstacle.x()+d[0],obstacle.y(),obstacle.z()+d[1]);
            if(stockGraph.containsKey(q))from=true;
            Location next=q.at(world);
            if(canStand(next)&&next.distanceSquared(entry)<old.distanceSquared(entry)
                    &&!stockGraph.containsKey(q))toward=true;
        }
        return from&&toward;
    }
    private int stockEntranceWidened;
    private String stockEntranceState="not inspected";
    private int stockServiceCuts;
    private final WorkApproach stockServiceLease=new WorkApproach();
    private boolean openOwnedStockServicePanel(Mannequin body,Location chest){
        if(estate==null||trailBag==null)return false;
        Location here=body.getLocation();World world=here.getWorld();
        buildStockGraph(here);
        Block best=null;Location work=null;int score=Integer.MAX_VALUE;
        int panels=0,reachable=0;
        for(Location panel:estate.stockServicePanels(shelterSite,chest)){
            panels++;
            Block low=panel.getBlock(),high=low.getRelative(BlockFace.UP);
            Block roof=high.getRelative(BlockFace.UP);
            if((!low.getType().isAir()&&!IslandBuilder.shellMaterial(low.getType()))
                    ||(!high.getType().isAir()&&!IslandBuilder.shellMaterial(high.getType()))
                    ||low.getType().isAir()&&high.getType().isAir()
                    ||!solidFooting(low.getRelative(BlockFace.DOWN))
                    ||!IslandBuilder.shellMaterial(roof.getType())||roof.getType().hasGravity())continue;
            if(mine!=null&&(mine.protectRoute(low.getLocation())||mine.protectRoute(high.getLocation()))
                    ||scaffoldBlock(low.getLocation())||scaffoldBlock(high.getLocation())
                    ||pen!=null&&(pen.protects(low.getLocation(),shelterSite)||pen.protects(high.getLocation(),shelterSite)))continue;
            // Directly outside the chest-facing wall, not necessarily
            // outside the old north doorway. The intact wall is allowed
            // to hide the chest completely until the hatch is opened.
            int dx=panel.getBlockX()-chest.getBlockX(),dz=panel.getBlockZ()-chest.getBlockZ();
            for(int lateral=-1;lateral<=1;lateral++)for(int dy=-1;dy<=1;dy++){
                Location stand=panel.clone().add(dx-dz*lateral,dy,dz+dx*lateral);
                Node n=stockGraph.get(Cell.of(stand));if(n==null)continue;
                if(!repairStandSafe(stand,low)||stand.distanceSquared(chest)>9)continue;
                // Prefer the upper block first, leaving a stable lintel and
                // allowing a partial hatch to work without further edits.
                Block cut=!high.getType().isAir()&&EstateBrain.view(stand,high,true)?high:
                        !low.getType().isAir()&&EstateBrain.view(stand,low,true)?low:null;
                if(cut==null)continue;
                Material tool=CraftingBrain.bestTool(trailBag,cut.getType().name().endsWith("_PLANKS")?"AXE":"PICKAXE");
                if(tool==null&&!cut.getType().name().endsWith("_PLANKS"))continue;
                reachable++;
                int cost=n.cost()*4+Math.abs(lateral)*5+Math.abs(dy)*3+(cut.equals(high)?0:2);
                if(cost<score){score=cost;best=cut;work=stand;}
            }
        }
        if(best==null){stockEntranceState="service hatch survey: "+panels+" owned chest-facing panels; "+reachable+" reachable work stands";return false;}
        if(here.distanceSquared(work)>.12){
            if(stockServiceLease.allowed(Cell.of(best.getLocation())+"@"+Cell.of(work),here.distanceSquared(work),System.currentTimeMillis())
                    &&approachStock(body,work)){
                stockEntranceState="committed alternative service hatch at "+Cell.of(best.getLocation());setWorkState(stockEntranceState);return true;
            }
            stockEntranceState="service hatch approach stalled";return false;
        }
        if(!EstateBrain.view(here,best,true)||!repairStandSafe(here,best))return false;
        BoundingBox area=new BoundingBox(best.getX(),best.getY(),best.getZ(),best.getX()+1,best.getY()+1,best.getZ()+1);
        if(body.getBoundingBox().overlaps(area)||world.getNearbyEntities(area).stream().anyMatch(x->x instanceof LivingEntity))return false;
        if(!mineBudgetAvailable())return true;
        Material tool=CraftingBrain.bestTool(trailBag,best.getType().name().endsWith("_PLANKS")?"AXE":"PICKAXE");
        if(tool==null&&!best.getType().name().endsWith("_PLANKS"))return false;
        var drops=new ArrayList<ItemStack>(tool==null?best.getDrops():best.getDrops(trailBag.tool(tool)));
        if(drops.isEmpty()||!(tool==null?trailBag.addAll(drops):trailBag.useToolAll(tool,drops)))return false;
        best.setType(Material.AIR,true);countMineEdit();groundsEdited(best);
        stockServiceCuts++;stockServiceLease.reset();
        int stands=reachableStockStands(here,chest);
        stockEntranceState="cut owned service hatch "+Cell.of(best.getLocation())+"; verified chest stands="+stands;
        body.swingMainHand();setWorkState(stockEntranceState);cancelStockAccess();return true;
    }
    private boolean widenOwnedStockEntrance(Mannequin body,Location chest){
        if(estate==null||trailBag==null)return false;
        Location here=body.getLocation(),opening=estate.stockSideOpening(shelterSite,chest);
        if(opening==null){stockEntranceState="no recorded completed warehouse side wall";return false;}
        World world=here.getWorld();Block low=opening.getBlock(),high=low.getRelative(BlockFace.UP);
        if(!IslandBuilder.shellMaterial(low.getType())||!IslandBuilder.shellMaterial(high.getType())
                ||low.getType().name().endsWith("_PLANKS")!=high.getType().name().endsWith("_PLANKS")
                ||!solidFooting(low.getRelative(BlockFace.DOWN))||!solidFooting(high.getRelative(BlockFace.UP))
                ||high.getRelative(BlockFace.UP).getType().hasGravity())return false;
        if(mine!=null&&(mine.protectRoute(low.getLocation())||mine.protectRoute(high.getLocation()))
                ||scaffoldBlock(low.getLocation())||scaffoldBlock(high.getLocation()))return false;
        // Widen only if a real, reachable exterior position is blocked
        // from the intended chest by exactly the owned side-wall column.
        buildStockGraph(here);
        Location best=null;int cost=Integer.MAX_VALUE;
        for(Node n:stockGraph.values()){
            Location stand=n.cell().at(world);
            if(n.cost()>=cost||stand.getBlockZ()>=opening.getBlockZ()||stand.distanceSquared(opening)>9
                    ||!repairStandSafe(stand,low)||!EstateBrain.view(stand,low,true)||!EstateBrain.view(stand,high,true)
                    ||!stockWallObstructsChest(stand,chest,low,high))continue;
            cost=n.cost();best=stand;
        }
        if(best==null){stockEntranceState="no verified exterior stand blocked by owned side wall";return false;}
        if(here.distanceSquared(best)>.12){
            if(approachStock(body,best)){stockEntranceState="walking to widen owned warehouse entrance";setWorkState(stockEntranceState);return true;}
            return false;
        }
        if(!stockWallObstructsChest(here,chest,low,high)||!EstateBrain.view(here,low,true)||!EstateBrain.view(here,high,true))return false;
        for(Block b:List.of(low,high)){
            BoundingBox area=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
            if(body.getBoundingBox().overlaps(area)||world.getNearbyEntities(area).stream().anyMatch(x->x instanceof LivingEntity))return false;
        }
        if(!mineBudgetAvailable(2))return true;
        Material tool=CraftingBrain.bestTool(trailBag,low.getType().name().endsWith("_PLANKS")?"AXE":"PICKAXE");
        if(tool==null&&!low.getType().name().endsWith("_PLANKS"))return false;
        var drops=new ArrayList<ItemStack>(tool==null?low.getDrops():low.getDrops(trailBag.tool(tool)));
        var upper=tool==null?high.getDrops():high.getDrops(trailBag.tool(tool));
        if(drops.isEmpty()||upper.isEmpty())return false;
        drops.addAll(upper);
        if(!(tool==null?trailBag.addAll(drops):trailBag.useToolAll(tool,drops)))return false;
        low.setType(Material.AIR,false);high.setType(Material.AIR,true);
        countMineEdit();countMineEdit();groundsEdited(low);groundsEdited(high);
        stockEntranceWidened++;stockEntranceState="widened completed owned warehouse; actual visible stands="+reachableStockStands(here,chest);
        body.swingMainHand();setWorkState(stockEntranceState);cancelStockAccess();return true;
    }
    private boolean stockWallObstructsChest(Location stand,Location chest,Block low,Block high){
        Location eye=stand.clone().add(0,1.62,0);
        Vector delta=chest.getBlock().getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        var hit=stand.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit!=null&&(low.equals(hit.getHitBlock())||high.equals(hit.getHitBlock()));
    }
    private boolean stockPlugEdge(Location stand,Block source){
        World w=stand.getWorld();Cell from=Cell.of(stand),to=Cell.of(source.getLocation().add(0,1,0));
        if(!canStand(stand)||Math.abs(from.x()-to.x())+Math.abs(from.z()-to.z())!=1||Math.abs(from.y()-to.y())>1)return false;
        // The lower endpoint requires additional headroom for a reversible step.
        Cell lower=from.y()<to.y()?from:to;
        return from.y()==to.y()||clearColumn(w,lower.x(),lower.y()+1,lower.z());
    }
    private void resetStockPlug(){stockPlugSource=null;stockPlugStand=null;stockPlugLease.reset();}
    private boolean plugStockApproach(Mannequin body,Location chest){
        Location here=body.getLocation();World w=here.getWorld();
        Material material=stockPlugMaterial();
        if(material==null){stockPlugState="no solid carried plug material";return false;}
        buildStockGraph(here);
        if(stockPlugSource!=null&&(!w.equals(stockPlugWorld)||stockPlugStand==null
                ||stockPlugBlocker(stockPlugSource.at(w).getBlock(),chest)!=null
                ||!stockPlugEdge(stockPlugStand.at(w),stockPlugSource.at(w).getBlock())
                ||!stockGraph.containsKey(stockPlugStand)))resetStockPlug();
        if(stockPlugSource==null){
            int best=Integer.MAX_VALUE,sources=0;
            List<String> refusals=new ArrayList<>();
            for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)for(int dy=-2;dy<=1;dy++){
                int x=chest.getBlockX()+dx,y=chest.getBlockY()+dy,z=chest.getBlockZ()+dz;
                if(y<=w.getMinHeight()||y+2>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))continue;
                Block source=w.getBlockAt(x,y,z);if(!stockWaterSource(source))continue;sources++;
                String reason=stockPlugBlocker(source,chest);
                if(reason!=null){
                    if(refusals.size()<12)refusals.add(x+","+y+","+z+"="+reason);
                    continue;
                }
                boolean reachable=false;
                for(int[] d:DIRECTIONS)for(int sy=0;sy<=2;sy++){
                    Cell cell=new Cell(x+d[0],y+sy,z+d[1]);
                    Node node=stockGraph.get(cell);if(node==null)continue;
                    Location stand=cell.at(w);
                    if(!stockPlugEdge(stand,source)||!stockPlacementVisible(stand.clone().add(0,1.62,0),source))continue;
                    reachable=true;
                    if(node.cost()>=best)continue;
                    stockPlugSource=Cell.of(source.getLocation());stockPlugStand=cell;stockPlugWorld=w;best=node.cost();
                }
                if(!reachable&&refusals.size()<12)refusals.add(x+","+y+","+z+"=no reachable reversible placement stand ["+stockAnchorDetail(source)+"]");
            }
            if(stockPlugSource==null){stockPlugState="sources="+sources+"; "+refusals;return false;}
        }
        Block source=stockPlugSource.at(w).getBlock();Location stand=stockPlugStand.at(w);
        if(here.distanceSquared(stand)>.12){
            if(stockPlugLease.allowed(stockPlugStand.toString(),here.distanceSquared(stand),System.currentTimeMillis())&&approachStock(body,stand)){
                stockPlugState="walking to fill floor source "+stockPlugSource;setWorkState(stockPlugState);return true;
            }
            resetStockPlug();stockPlugState="placement approach stalled";return false;
        }
        if(!mineBudgetAvailable()){stockPlugState="waiting for edit budget";return true;}
        String blocker=stockPlugBlocker(source,chest);
        if(blocker!=null||!stockPlugEdge(here,source)||!stockPlacementVisible(body.getEyeLocation(),source)){
            resetStockPlug();stockPlugState=blocker!=null?blocker:"placement geometry changed";return false;
        }
        BoundingBox box=new BoundingBox(source.getX(),source.getY(),source.getZ(),source.getX()+1,source.getY()+1,source.getZ()+1);
        if(body.getBoundingBox().overlaps(box)||w.getNearbyEntities(box).stream().anyMatch(e->e instanceof LivingEntity)){resetStockPlug();stockPlugState="occupied source";return false;}
        int before=reachableStockStands(here,chest);
        String anchors=stockAnchorDetail(source);
        if(!trailBag.consumePlain(material,1)){resetStockPlug();stockPlugState="plug material unavailable";return false;}
        source.setType(material,true);stockWaterPlugged++;countMineEdit();groundsEdited(source);
        int after=reachableStockStands(here,chest);
        Location landing=source.getLocation().add(.5,1,.5);
        boolean landingReachable=stockGraph.containsKey(Cell.of(landing))&&canStand(landing);
        stockPlugOutcome="source "+source.getX()+","+source.getY()+","+source.getZ()
                +" actual="+source.getType()+"; chest "+Cell.of(chest)+"; reachable visible stands before/after="+before+"/"+after
                +"; filled floor reachable="+landingReachable+"; anchors before=["+anchors+"]";
        stockPlugState="filled source "+source.getX()+","+source.getY()+","+source.getZ()+" with "+material;
        resetStockPlug();cancelStockAccess();body.swingMainHand();setWorkState(stockPlugState);return true;
    }
    private String stockWaterState="not inspected";
    private boolean stockWaterSource(Block b){
        return b.getType()==Material.WATER&&b.getBlockData() instanceof org.bukkit.block.data.Levelled l&&l.getLevel()==0;
    }
    private boolean stockWaterSafe(Block b,Location chest){
        Location p=b.getLocation();World w=b.getWorld();
        if(!stockWaterSource(b)||!w.equals(chest.getWorld())||p.distanceSquared(chest)>16
                ||!StorageBrain.registered(chest)||protectedGround(p)||farmArea(p,shelterSite)
                ||mine!=null&&mine.protectRoute(p)||!w.getWorldBorder().isInside(p.clone().add(.5,.5,.5))
                ||!solidFooting(b.getRelative(0,-1,0))||!clearColumn(w,b.getX(),b.getY()+1,b.getZ()))return false;
        // Never take irrigation water (vanilla hydration range is four
        // horizontal blocks), a waterlogged construction, or a connected pool.
        for(int dx=-4;dx<=4;dx++)for(int dz=-4;dz<=4;dz++)for(int dy=-1;dy<=1;dy++){
            int x=b.getX()+dx,y=b.getY()+dy,z=b.getZ()+dz;
            if(y<w.getMinHeight()||y>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))return false;
            Block n=w.getBlockAt(x,y,z);
            if(accessCrop(n.getType()))return false;
            if(Math.abs(dx)+Math.abs(dz)<=2&&(dx!=0||dy!=0||dz!=0)
                    &&(stockWaterSource(n)||n.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged()))return false;
        }
        // Only a source at the future standing position, directly in reach
        // of the actual chest. Water outside that approach is not a target.
        Location landing=p.clone().add(.5,0,.5);
        return EstateBrain.view(landing,chest.getBlock(),true);
    }
    private boolean stockWaterVisible(Location eye,Block b){
        Vector delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        World w=b.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.SOURCE_ONLY,false);
        return hit!=null&&b.equals(hit.getHitBlock());
    }
    // A real bucket exchange from a safe, reachable dry stand. Do not
    // displace water by placing blocks or remove any crop water.
    private boolean drainStockApproach(Mannequin body,Location chest){
        Location here=body.getLocation();World w=here.getWorld();
        stockWaterState="checking isolated sources beside owned chest";
        if(trailBag==null||!trailBag.has(Material.BUCKET)){stockWaterState="no empty bucket";return false;}
        buildStockGraph(here);
        Block best=null;Location work=null;int length=Integer.MAX_VALUE;int sources=0;
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)for(int dy=-2;dy<=2;dy++){
            int x=chest.getBlockX()+dx,y=chest.getBlockY()+dy,z=chest.getBlockZ()+dz;
            if(y<=w.getMinHeight()||y+2>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))continue;
            Block water=w.getBlockAt(x,y,z);if(!stockWaterSource(water))continue;sources++;
            if(!stockWaterSafe(water,chest))continue;
            for(int[] d:DIRECTIONS)for(int sy=-1;sy<=1;sy++){
                Cell cell=new Cell(x+d[0],y+sy,z+d[1]);
                Node node=stockGraph.get(cell);if(node==null||node.cost()>=length)continue;
                Location stand=cell.at(w);
                if(!repairStandSafe(stand,water)||!stockWaterVisible(stand.clone().add(0,1.62,0),water))continue;
                // The lower endpoint must have clearance for a reversible step.
                if(sy<0&&!clearColumn(w,cell.x(),cell.y()+1,cell.z()))continue;
                if(sy>0&&!clearColumn(w,x,y+1,z))continue;
                best=water;work=stand;length=node.cost();
            }
        }
        if(best==null){stockWaterState="sources in loaded approach area="+sources+"; no verified isolated removable source/stand";return false;}
        if(here.distanceSquared(work)>.12){
            if(approachStock(body,work)){stockWaterState="walking to safe bucket position";setWorkState(stockWaterState);return true;}
            stockWaterState="bucket work position unreachable";return false;
        }
        if(!mineBudgetAvailable()){stockWaterState="waiting for safe edit budget";return true;}
        if(!stockWaterSafe(best,chest)||!stockWaterVisible(body.getEyeLocation(),best))return false;
        BoundingBox box=new BoundingBox(best.getX(),best.getY(),best.getZ(),best.getX()+1,best.getY()+1,best.getZ()+1);
        if(body.getBoundingBox().overlaps(box)||w.getNearbyEntities(box).stream().anyMatch(e->e instanceof LivingEntity))return false;
        if(!trailBag.craft(Map.of(Material.BUCKET,1),new ItemStack(Material.WATER_BUCKET,1)))return false;
        best.setType(Material.AIR,true);stockWaterCollected++;cancelStockAccess();countMineEdit();groundsEdited(best);
        stockWaterState="collected isolated approach water; verifying new route";
        body.swingMainHand();setWorkState(stockWaterState);return true;
    }
    String stockAccessDescription(){return stockAccessState+" | plans/cuts/fills/completed: "+stockAccessPlans+"/"+stockAccessCuts+"/"+stockAccessFills+"/"+stockAccessCompleted+" | Water collected: "+stockWaterCollected+" | Water plugged: "+stockWaterPlugged+" | Plug approach: "+stockPlugState+" | Last plug result: "+stockPlugOutcome+" | Entrance widened: "+stockEntranceWidened+" | Service hatch cuts: "+stockServiceCuts+" | Entrance work: "+stockEntranceState+" | Water approach: "+stockWaterState+" | Guard: "+stockGuard+" | Requests/pauses/inspection moves: "+stockAccessRequests+"/"+stockAccessPauses+"/"+stockInspectionMoves;}
    boolean stockAccessActive(Location chest){
        return stockAccessPlan!=null&&stockAccessWorld.equals(chest.getWorld())&&Cell.of(chest).equals(stockAccessChest)&&System.currentTimeMillis()<stockAccessUntil;
    }
    void cancelStockAccess(){
        stockAccessPlan=null;stockAccessIndex=0;stockInspectionChest=null;stockInspectionStand=null;
        stockBestInspectionDistance=Double.POSITIVE_INFINITY;stockInspectionLease.reset();resetStockPlug();
    }
    private int pauseStockAccess(String reason){
        stockGuard=reason;stockAccessPauses++;return 3;
    }
    private int failStockAccess(String reason){stockGuard=reason;stockAccessState=reason;return 0;}
    private boolean inspectStockApproach(Mannequin body,Location chest){
        Location here=body.getLocation();World world=here.getWorld();
        Cell target=Cell.of(chest);
        if(!target.equals(stockInspectionChest)||!world.equals(stockInspectionWorld)){
            stockInspectionChest=target;stockInspectionWorld=world;stockInspectionStand=null;
            stockBestInspectionDistance=here.distanceSquared(chest);stockInspectionLease.reset();
        }
        buildStockGraph(here);
        stockBestInspectionDistance=Math.min(stockBestInspectionDistance,here.distanceSquared(chest));
        if(stockInspectionStand!=null){
            Location work=stockInspectionStand.at(world);
            if(Cell.of(here).equals(stockInspectionStand)){stockInspectionStand=null;stockInspectionLease.reset();}
            else if(stockGraph.containsKey(stockInspectionStand)&&stockInspectionLease.allowed(stockInspectionStand.toString(),here.distanceSquared(work),System.currentTimeMillis())
                    &&approachStock(body,work)){stockInspectionMoves++;stockAccessState="walking to committed stock inspection stand";setWorkState(stockAccessState);return true;}
            else {stockInspectionStand=null;stockInspectionLease.reset();}
        }
        Node best=null;double score=Double.POSITIVE_INFINITY;
        for(Node n:stockGraph.values()){
            Location pos=n.cell().at(world);
            double distance=pos.distanceSquared(chest);
            if(!StockAccessPolicy.closer(stockBestInspectionDistance,distance)||distance>18*18
                    ||pos.distanceSquared(shelterSite)>24*24||n.cost()==0)continue;
            double value=distance+n.cost()*.15;
            if(value<score){score=value;best=n;}
        }
        if(best==null)return false;
        stockInspectionStand=best.cell();Location work=stockInspectionStand.at(world);
        if(!stockInspectionLease.allowed(stockInspectionStand.toString(),here.distanceSquared(work),System.currentTimeMillis())
                ||!approachStock(body,work)){stockInspectionStand=null;return false;}
        stockInspectionMoves++;stockAccessState="approaching owned chest to inspect physical obstruction";setWorkState(stockAccessState);return true;
    }
    private boolean stockEditSafe(Block block,Location chest,boolean fill){
        Location p=block.getLocation();World world=p.getWorld();
        if(!accessEditable(block,chest,fill)||linkProtected(block)||estateReserved(p)
                ||p.distanceSquared(chest)>64||farmArea(p,shelterSite))return false;
        // Never undermine a chest, wall, crafted block or another object.
        // Work only in a small natural-ground corridor outside the estate.
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)for(int dy=-1;dy<=3;dy++){
            int x=block.getX()+dx,y=block.getY()+dy,z=block.getZ()+dz;
            if(y<world.getMinHeight()||y>=world.getMaxHeight()||!world.isChunkLoaded(x>>4,z>>4))return false;
            Block n=world.getBlockAt(x,y,z);Material mat=n.getType();
            if(hazardous(n)||accessCrop(mat)||StorageBrain.registered(n.getLocation())
                    ||mat.name().endsWith("_PLANKS")||mat.name().endsWith("_DOOR")
                    ||mat.name().endsWith("_FENCE")||mat.name().endsWith("_FENCE_GATE")
                    ||mat.name().contains("CHEST")||mat.name().contains("BRICK")
                    ||mat==Material.CRAFTING_TABLE||mat==Material.FURNACE||mat==Material.COMPOSTER)return false;
        }
        return true;
    }
    private AccessPlan planStockAccess(Location here,Location chest){
        World world=here.getWorld();Block target=chest.getBlock();buildStockGraph(here);
        var goals=new java.util.HashSet<Cell>();
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-1;dy<=2;dy++){
            if(dx==0&&dz==0)continue;
            Cell q=new Cell(chest.getBlockX()+dx,chest.getBlockY()+dy,chest.getBlockZ()+dz);
            Location pos=q.at(world);
            if(!world.isChunkLoaded(q.x()>>4,q.z()>>4)||!clearColumn(world,q.x(),q.y(),q.z())
                    ||!EstateBrain.view(pos,target,true))continue;
            if(canStand(pos)||stockEditSafe(world.getBlockAt(q.x(),q.y()-1,q.z()),chest,true))goals.add(q);
        }
        if(goals.isEmpty())return null;
        java.util.PriorityQueue<AccessPlan> queue=new java.util.PriorityQueue<>(java.util.Comparator.comparingInt(AccessPlan::cost));
        Map<Cell,Integer> best=new HashMap<>();
        stockGraph.values().stream().filter(n->n.cell().at(world).distanceSquared(chest)<=64)
                .sorted(java.util.Comparator.comparingDouble(n->n.cell().at(world).distanceSquared(chest)+n.cost()*.15))
                .limit(18).forEach(n->{queue.add(new AccessPlan(List.of(n.cell()),List.of(),n.cost()));best.put(n.cell(),n.cost());});
        int scanned=0;
        while(!queue.isEmpty()&&scanned++<360){
            AccessPlan plan=queue.remove();Cell from=plan.path().getLast();
            if(goals.contains(from))return plan;
            if(plan.path().size()>=7)continue;
            for(int[] d:DIRECTIONS)for(int dy:new int[]{0,1,-1}){
                Cell q=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
                if(q.y()<world.getMinHeight()+2||q.y()>world.getMaxHeight()-4||q.at(world).distanceSquared(chest)>64
                        ||plan.path().stream().anyMatch(cell->cell.x()==q.x()&&cell.z()==q.z()))continue;
                List<AccessEdit> edits=accessEdgeEdits(world,from,q,chest,plan.edits());
                if(edits==null||edits.size()>6||edits.stream().anyMatch(e->!stockEditSafe(world.getBlockAt(e.block().x(),e.block().y(),e.block().z()),chest,e.fill())))continue;
                long fills=edits.stream().filter(AccessEdit::fill).count();
                if(fills>MaterialEconomy.supportCount(trailBag))continue;
                int cost=plan.cost()+1+8*(edits.size()-plan.edits().size());
                if(cost>=best.getOrDefault(q,Integer.MAX_VALUE))continue;
                best.put(q,cost);
                List<Cell> path=new ArrayList<>(plan.path());path.add(q);queue.add(new AccessPlan(path,edits,cost));
            }
        }
        return null;
    }
    // 0 unavailable, 1 committed work/movement, 2 physically verified stand.
    int repairStockAccess(Mannequin body,Location chest){
        Location here=body.getLocation();World world=here.getWorld();long now=System.currentTimeMillis();
        stockAccessRequests++;
        if(shelterSite==null||trailBag==null)return failStockAccess("no settlement/backpack");
        if(!world.equals(chest.getWorld())||!StorageBrain.registered(chest))return failStockAccess("chest not loaded/owned");
        if(here.distanceSquared(shelterSite)>24*24||chest.distanceSquared(shelterSite)>24*24)return failStockAccess("outside local work boundary");
        if(world.isThundering()||!StockAccessPolicy.workTime(world.getTime()))return pauseStockAccess("weather or night safety");
        if(!canStand(Cell.of(here).at(world)))return pauseStockAccess("body has no verified dry footing; allow survival recovery");
        stockGuard="eligible";
        if(!stockAccessActive(chest)){
            // If already physically in interaction range, report success
            // independently of the route cache and old chest cooldowns.
            if(repairStandSafe(here,chest.getBlock())&&EstateBrain.view(here,chest.getBlock(),true)){
                cancelStockAccess();stockAccessCompleted++;stockAccessState="already at verified visible stock stand";return 2;
            }
            // Directly travel to any real reachable chest interaction
            // position before spending more materials or altering a wall.
            Location visible=stockVisibleWorkStand(here,chest.getBlock(),null);
            if(visible!=null&&approachStock(body,visible)){
                stockAccessState="walking through verified warehouse approach";setWorkState(stockAccessState);return 1;
            }
            // Access is the objective; a new service opening can bypass
            // irrigation and composter entirely. No chest ray prerequisite.
            if(openOwnedStockServicePanel(body,chest))return 1;
            if(plugStockApproach(body,chest))return 1;
            if(estate!=null&&estate.moveComposterFromEntrance(body,this,trailBag,shelterSite,chest)){
                stockEntranceState="working on relocation of obstructing owned composter";return 1;
            }
            if(widenOwnedStockEntrance(body,chest))return 1;
            if(drainStockApproach(body,chest))return 1;
            // Try real route construction before another inspection walk.
            // For a recorded completed warehouse, the service-hatch scan
            // already considered the reachable exterior stands.
            stockAccessPlan=null;stockAccessIndex=0;
            if(now<nextStockAccessPlan)return pauseStockAccess("bounded planning cooldown");
            nextStockAccessPlan=now+3000;
            stockAccessPlan=planStockAccess(here,chest);
            if(stockAccessPlan==null){
                if(estate!=null&&!estate.stockServicePanels(shelterSite,chest).isEmpty()){
                    stockAccessState="no viable completed-warehouse hatch or natural route; release stock target";return 0;
                }
                if(inspectStockApproach(body,chest))return 1;
                stockAccessState="no bounded protected-safe route to visible chest stand";return 0;
            }
            stockAccessChest=Cell.of(chest);stockAccessWorld=world;stockAccessUntil=now+120000;stockAccessPlans++;
        }
        List<Cell> path=stockAccessPlan.path();Cell from=path.get(stockAccessIndex);
        if(!Cell.of(here).equals(from)){
            if(approachStock(body,from.at(world))){stockAccessState="walking to committed stock work cell";setWorkState(stockAccessState);return 1;}
            cancelStockAccess();stockAccessState="stock work cell unreachable";return 0;
        }
        if(moveCooldown>0)return 1;
        if(!centered(here,from))return center(body,from)?1:0;
        if(stockAccessIndex==path.size()-1){
            if(!canStand(here)||!EstateBrain.view(here,chest.getBlock(),true)){cancelStockAccess();stockAccessState="finished route has no visible chest";return 0;}
            stockAccessCompleted++;cancelStockAccess();stockAccessState="reached and verified stock chest stand";setWorkState(stockAccessState);return 2;
        }
        Cell to=path.get(stockAccessIndex+1);
        if(mineEdge(here,to.at(world))){
            if(!mineReturnStep(body,to.at(world))){cancelStockAccess();stockAccessState="stock route movement rejected";return 0;}
            if(Cell.of(body.getLocation()).equals(to))stockAccessIndex++;
            stockAccessState="walking engineered stock route";setWorkState(stockAccessState);return 1;
        }
        List<AccessEdit> edits=accessEdgeEdits(world,from,to,chest,List.of());
        if(edits==null||edits.isEmpty()){cancelStockAccess();stockAccessState="stock route changed; replanning";return 0;}
        if(!mineBudgetAvailable()){stockAccessState="waiting for bounded edit budget";return 1;}
        var ordered=new ArrayList<>(edits);ordered.sort(java.util.Comparator.comparing(AccessEdit::fill).thenComparingInt(e->-e.block().y()));
        for(AccessEdit edit:ordered){
            Cell cell=edit.block();Block block=world.getBlockAt(cell.x(),cell.y(),cell.z());
            if(!stockEditSafe(block,chest,edit.fill())||!landscapeVisible(body.getEyeLocation(),block,edit.fill()))continue;
            BoundingBox area=new BoundingBox(cell.x(),cell.y(),cell.z(),cell.x()+1,cell.y()+1,cell.z()+1);
            if(body.getBoundingBox().overlaps(area)||world.getNearbyEntities(area).stream().anyMatch(e->e instanceof LivingEntity))continue;
            if(edit.fill()){
                Material material=MaterialEconomy.support(trailBag,0);
                if(material==null||!trailBag.consumePlain(material,1))continue;
                block.setType(material,false);stockAccessFills++;
            }else{
                Material material=block.getType();
                Material tool=SupplyPolicy.approachStone(material.name())?pickFor(material):CraftingBrain.bestTool(trailBag,"SHOVEL");
                if(tool==null||!trailBag.useToolAll(tool,new ArrayList<>(block.getDrops(trailBag.tool(tool)))))continue;
                block.setType(Material.AIR,true);stockAccessCuts++;
            }
            body.swingMainHand();countMineEdit();groundsEdited(block);stockGraphUntil=0;
            stockAccessState=edit.fill()?"building supported stock access step":"clearing natural stock route headroom";
            setWorkState(stockAccessState);return 1;
        }
        cancelStockAccess();stockAccessState="no safely visible permitted stock route edit";return 0;
    }
    private Cell stockOrigin;
    private World stockWorld;
    private long stockGraphUntil;
    private void buildStockGraph(Location here){
        World world=here.getWorld();Cell origin=Cell.of(here);
        if(origin.equals(stockOrigin)&&world.equals(stockWorld)&&clock<stockGraphUntil)return;
        stockOrigin=origin;stockWorld=world;stockGraphUntil=clock+10;stockGraph.clear();
        if(!canStand(origin.at(world)))return;
        ArrayDeque<Node> pending=new ArrayDeque<>();
        Node root=new Node(origin,null,0,0);stockGraph.put(origin,root);pending.add(root);
        while(!pending.isEmpty()&&stockGraph.size()<1200){
            Node n=pending.removeFirst();if(n.cost()>=48)continue;
            Cell from=n.cell();
            for(int[] d:DIRECTIONS)for(int dy:new int[]{0,1,-1}){
                Cell q=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
                if(Math.abs(q.x()-origin.x())>24||Math.abs(q.z()-origin.z())>24||Math.abs(q.y()-origin.y())>6
                        ||stockGraph.containsKey(q)||!world.isChunkLoaded(q.x()>>4,q.z()>>4)
                        ||!mineEdge(from.at(world),q.at(world)))continue;
                Node next=new Node(q,n,n.cost()+1,0);stockGraph.put(q,next);pending.addLast(next);
                if(stockGraph.size()>=1200)break;
            }
        }
    }
    int stockDistance(Location here,Location target){
        if(!here.getWorld().equals(target.getWorld()))return Integer.MAX_VALUE;
        buildStockGraph(here);Node n=stockGraph.get(Cell.of(target));return n==null?Integer.MAX_VALUE:n.cost();
    }
    private final ArrayDeque<String> stockRouteTrace=new ArrayDeque<>();
    private String lastStockRouteEvent="";
    private void traceStockRoute(String event){
        if(event.equals(lastStockRouteEvent))return;
        lastStockRouteEvent=event;
        if(stockRouteTrace.size()>=32)stockRouteTrace.removeFirst();
        stockRouteTrace.addLast(java.time.Instant.now()+" "+event);
    }
    boolean approachStock(Mannequin body,Location target){
        Location here=body.getLocation();
        if(!here.getWorld().equals(target.getWorld()))return false;
        if(moveCooldown>0)return true;
        buildStockGraph(here);
        Node n=stockGraph.get(Cell.of(target));if(n==null){
            traceStockRoute("no route "+Cell.of(here)+" -> "+Cell.of(target)+" graph="+stockGraph.size());return false;
        }
        if(Cell.of(here).equals(Cell.of(target))){
            if(centered(here,Cell.of(here)))return false;
            boolean previous=mineAccessMove;mineAccessMove=true;
            try{return center(body,Cell.of(here));}finally{mineAccessMove=previous;}
        }
        List<Cell> path=unwind(n);if(path.isEmpty())return false;
        if(mineReturnStep(body,path.getFirst().at(here.getWorld()))){
            traceStockRoute("route step "+Cell.of(here)+" -> "+Cell.of(body.getLocation())+" target="+Cell.of(target)+" remaining="+path.size());return true;
        }
        traceStockRoute("step rejected "+Cell.of(here)+" -> "+path.getFirst()+" target="+Cell.of(target));
        stockGraphUntil=0;return false;
    }
    boolean approachProject(Mannequin body,Location target){
        boolean previous=mineAccessMove;mineAccessMove=true;
        try{return approachSupply(body,target);}finally{mineAccessMove=previous;}
    }
    boolean approachTree(Mannequin body,Location target){
        treeApproach=true;try{return approach(body,target,false);}finally{treeApproach=false;}
    }
    private boolean mineAccessMove,mineRestartChecked;
    private Cell entranceReturnCell;
    private long entranceReturnSince,nextEntranceRepair;
    private final ArrayDeque<Cell> entranceEscape=new ArrayDeque<>();
    private int entranceEscapePlans,entranceEscapeSteps,entranceEscapeEdits;
    private String entranceEscapeState="idle";
    void clearEntranceRecovery(){entranceEscape.clear();entranceReturnCell=null;entranceReturnSince=0;nextEntranceRepair=0;}
    String mineAccessDescription(){return "Entrance recovery: "+entranceEscapeState+" | Entrance recovery plans/steps/edits: "+entranceEscapePlans+"/"+entranceEscapeSteps+"/"+entranceEscapeEdits;}
    // Surface return owns this route only after the actual mine staircase ends.
    // Revalidate physical edges, but do not let stale exploration loop filters
    // prevent an essential uphill escape.
    boolean recoverMineEntrance(Mannequin body,Location entry,Location site){
        Location here=body.getLocation();World w=here.getWorld();
        if(entry==null||site==null||!w.equals(entry.getWorld())||!w.equals(site.getWorld())
                ||here.distanceSquared(entry)>12*12||!canStand(Cell.of(here).at(w))){entranceEscape.clear();entranceReturnCell=null;return false;}
        Cell from=Cell.of(here);long now=System.currentTimeMillis();
        if(!from.equals(entranceReturnCell)){entranceReturnCell=from;entranceReturnSince=now;}
        if(moveCooldown>0)return true;
        if(!centered(here,from)){mineAccessMove=true;try{return center(body,from);}finally{mineAccessMove=false;}}
        if(!entranceEscape.isEmpty()){
            Cell next=entranceEscape.peekFirst();
            if(mineEdge(here,next.at(w))){
                mineAccessMove=true;
                try{if(move(body,from,next,"escaping water or cliff")){
                    entranceEscape.removeFirst();entranceEscapeSteps++;entranceEscapeState="following verified entrance escape";return true;
                }}finally{mineAccessMove=false;}
            }
            entranceEscape.clear();nextEntranceRepair=0;
        }
        if(now<nextEntranceRepair)return false;
        nextEntranceRepair=now+2000;
        ArrayDeque<Node> pending=new ArrayDeque<>();java.util.Set<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(from,null,0,0));seen.add(from);
        Node best=null;double score=Double.NEGATIVE_INFINITY;int scanned=0;
        while(!pending.isEmpty()&&scanned++<900){
            Node n=pending.removeFirst();Cell p=n.cell();Location pos=p.at(w);
            if(n.cost()>0&&p.y()>=site.getBlockY()-1&&pos.distanceSquared(site)<here.distanceSquared(site)){
                double value=-Math.sqrt(pos.distanceSquared(site))*2-n.cost()*.3;
                if(value>score){best=n;score=value;}
                if(p.equals(Cell.of(site)))break;
            }
            if(n.cost()>=32)continue;
            for(int[] d:DIRECTIONS)for(int dy:new int[]{0,1,-1}){
                Cell q=new Cell(p.x()+d[0],p.y()+dy,p.z()+d[1]);
                if(Math.abs(q.x()-from.x())>24||Math.abs(q.z()-from.z())>24||q.y()<entry.getBlockY()-1
                        ||q.y()>site.getBlockY()+4||seen.contains(q)||mine!=null&&mine.protectRoute(q.at(w))
                        ||!mineEdge(pos,q.at(w)))continue;
                seen.add(q);pending.addLast(new Node(q,n,n.cost()+1,0));
            }
        }
        if(best!=null){
            entranceEscape.addAll(unwind(best));entranceEscapePlans++;homeward.clear();clearRoute();
            entranceEscapeState="verified uphill entrance route";
            return recoverMineEntrance(body,entry,site);
        }
        if(now-entranceReturnSince<15000)return false;
        // A bounded real edit outside the protected staircase is preferable
        // to repeatedly claiming that a route was planned.
        Vector delta=site.toVector().subtract(here.toVector());
        Location nearby=delta.lengthSquared()>100?here.clone().add(delta.normalize().multiply(8)):site;
        if(buildSupport(body,nearby,false)||beginTrail(body,nearby,false,true)){
            entranceEscapeEdits++;entranceEscapeState="engineering uphill entrance escape";homeward.clear();nextHomeward=0;return true;
        }
        entranceEscapeState="no safe entrance repair found; retrying";return false;
    }
    // Exact grid transitions near a mine: do not interpolate or retain a
    // previous velocity through the entrance. All ordinary collision checks remain.
    private Node mineCommuteNode(Location start,Location target){
        if(!start.getWorld().equals(target.getWorld())||start.distanceSquared(target)>32*32)return null;
        World world=start.getWorld();Cell origin=Cell.of(start),goal=Cell.of(target);
        if(!canStand(origin.at(world))||!canStand(goal.at(world)))return null;
        ArrayDeque<Node> pending=new ArrayDeque<>();java.util.Set<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(origin,null,0,0));seen.add(origin);
        int scanned=0,minY=Math.min(origin.y(),goal.y())-1,maxY=Math.max(origin.y(),goal.y())+4;
        while(!pending.isEmpty()&&scanned++<1200){
            Node n=pending.removeFirst();Cell from=n.cell();
            if(from.equals(goal))return n;
            if(n.cost()>=48)continue;
            for(int[] d:DIRECTIONS)for(int dy:new int[]{0,1,-1}){
                Cell q=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
                if(q.y()<minY||q.y()>maxY||Math.abs(q.x()-origin.x())>24||Math.abs(q.z()-origin.z())>24
                        ||seen.contains(q)||!world.isChunkLoaded(q.x()>>4,q.z()>>4)||!mineEdge(from.at(world),q.at(world)))continue;
                seen.add(q);pending.addLast(new Node(q,n,n.cost()+1,0));
            }
        }
        return null;
    }
    int mineCommuteDistance(Location from,Location to){
        int ordinary=timberDistance(from,to);
        if(ordinary!=Integer.MAX_VALUE)return ordinary;
        Node n=mineCommuteNode(from,to);return n==null?Integer.MAX_VALUE:n.cost();
    }
    boolean approachMineAccess(Mannequin body,Location target){
        Location here=body.getLocation();
        if(!here.getWorld().equals(target.getWorld()))return false;
        mineAccessMove=true;
        try{
            if(Cell.of(here).equals(Cell.of(target))){
                if(centered(here,Cell.of(here)))return false;
                return center(body,Cell.of(here));
            }
            if(approachSupply(body,target))return true;
            Node route=mineCommuteNode(here,target);
            if(route==null)return false;
            List<Cell> steps=unwind(route);if(steps.isEmpty())return false;
            return mineReturnStep(body,steps.getFirst().at(here.getWorld()));
        }finally{mineAccessMove=false;}
    }
    boolean mineEdge(Location a,Location b){
        if(!a.getWorld().equals(b.getWorld())||!canStand(a)||!canStand(b))return false;
        Cell from=Cell.of(a),to=Cell.of(b);return Math.abs(from.x()-to.x())+Math.abs(from.z()-to.z())==1&&Math.abs(from.y()-to.y())<=1&&legal(a.getWorld(),from,to)&&legal(a.getWorld(),to,from);
    }
    boolean mineStep(Mannequin body,Location target){
        Location here=body.getLocation();if(!here.getWorld().equals(target.getWorld()))return false;
        if(moveCooldown>0)return true;
        Cell from=Cell.of(here),to=Cell.of(target);World world=here.getWorld();
        if(!centered(here,from)){mineAccessMove=true;try{return center(body,from);}finally{mineAccessMove=false;}}
        if(from.equals(to))return true;
        if(Math.abs(to.x()-from.x())+Math.abs(to.z()-from.z())!=1||Math.abs(to.y()-from.y())>1
                ||!canStand(here)||!canStand(target)||!legal(world,from,to)||!legal(world,to,from))return false;
        clearRoute();mineAccessMove=true;try{return move(body,from,to,"walking verified mine stair");}finally{mineAccessMove=false;}
    }
    // The committed cave bypass is already verified in both directions.
    // Avoid ordinary target/dead-end heuristics, but never bypass collision.
    boolean followSavedMineExit(Mannequin body,Location site,List<Location> saved){
        Location here=body.getLocation();World world=here.getWorld();
        if(site==null||!world.equals(site.getWorld()))return false;
        if(moveCooldown>0)return true;
        if(Cell.of(here).equals(Cell.of(site))){
            if(centered(here,Cell.of(here)))return false;
            mineAccessMove=true;try{return center(body,Cell.of(here));}finally{mineAccessMove=false;}
        }
        Node direct=mineCommuteNode(here,site);
        if(direct!=null){
            List<Cell> path=unwind(direct);
            if(!path.isEmpty())return mineReturnStep(body,path.getFirst().at(world));
        }
        // Prefer saved work cells that actually connect to home and can be
        // reached from the present location. No unsafe one-way shortcuts.
        Node best=null;int cost=Integer.MAX_VALUE;
        for(Location cell:saved){
            if(!world.equals(cell.getWorld())||Cell.of(here).equals(Cell.of(cell)))continue;
            Node first=mineCommuteNode(here,cell);
            if(first==null)continue;
            Node rest=mineCommuteNode(cell,site);
            if(rest!=null&&first.cost()+rest.cost()<cost){best=first;cost=first.cost()+rest.cost();}
        }
        if(best==null)return false;
        List<Cell> path=unwind(best);
        return !path.isEmpty()&&mineReturnStep(body,path.getFirst().at(world));
    }
    // Emergency exit repair edits only a specific known adjacent walking
    // edge, never the shaft floor under the body or a speculative tunnel.
    boolean repairVerifiedMineReturn(Mannequin body,Location target,Location site){
        Location here=body.getLocation();World world=here.getWorld();
        if(trailBag==null||target==null||site==null||!world.equals(target.getWorld())||!world.equals(site.getWorld()))return false;
        Cell from=Cell.of(here),to=Cell.of(target);
        if(!SupplyPolicy.adjacentReturnStep(to.x()-from.x(),to.y()-from.y(),to.z()-from.z())
                ||!canStand(here)||!world.isChunkLoaded(to.x()>>4,to.z()>>4))return false;
        if(moveCooldown>0)return true;
        if(!centered(here,from))return center(body,from);
        if(!mineBudgetAvailable())return true;
        List<Block> clearance=new ArrayList<>();
        if(to.y()>from.y())clearance.add(world.getBlockAt(from.x(),from.y()+2,from.z()));
        int height=to.y()<from.y()?3:2;
        for(int h=height-1;h>=0;h--)clearance.add(world.getBlockAt(to.x(),to.y()+h,to.z()));
        for(Block block:clearance){
            if(passable(block))continue;
            if(!mineEditAllowed(block)||!SupplyPolicy.approachCutMaterial(block.getType().name())
                    ||!landscapeVisible(body.getEyeLocation(),block,false)||burialOccupied(body,block))return false;
            for(int[] d:new int[][]{{0,1,0},{0,-1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}}){
                int x=block.getX()+d[0],y=block.getY()+d[1],z=block.getZ()+d[2];
                if(y<=world.getMinHeight()||y>=world.getMaxHeight()||!world.isChunkLoaded(x>>4,z>>4))return false;
                Block neighbor=world.getBlockAt(x,y,z);
                if(hazardous(neighbor)||accessCrop(neighbor.getType())||d[1]>0&&neighbor.getType().hasGravity())return false;
                if(d[1]>0&&!passable(neighbor)&&!SupplyPolicy.approachCutMaterial(neighbor.getType().name()))return false;
            }
            Material material=block.getType(),tool=SupplyPolicy.approachStone(material.name())?pickFor(material):CraftingBrain.bestTool(trailBag,"SHOVEL");
            if(tool==null||!trailBag.useToolAll(tool,new ArrayList<>(block.getDrops(trailBag.tool(tool)))))return false;
            block.setType(Material.AIR,true);body.swingMainHand();countMineEdit();groundsEdited(block);accessCuts++;
            accessEngineeringState="cleared known mine return headroom";return true;
        }
        return false;
    }
    boolean mineReturnStep(Mannequin body,Location target){
        Location here=body.getLocation();if(!here.getWorld().equals(target.getWorld()))return false;
        if(moveCooldown>0)return true;
        Cell from=Cell.of(here),to=Cell.of(target);World world=here.getWorld();
        if(!centered(here,from)){mineAccessMove=true;try{return center(body,from);}finally{mineAccessMove=false;}}
        if(!mineEdge(here,target))return false;
        clearRoute();mineAccessMove=true;
        try{return move(body,from,to,"walking verified cave return");}finally{mineAccessMove=false;}
    }
    boolean treeStep(Mannequin body,Location target){
        Location here=body.getLocation();if(!here.getWorld().equals(target.getWorld()))return false;
        if(moveCooldown>0)return true;
        Cell from=Cell.of(here),to=Cell.of(target);
        if(!centered(here,from))return center(body,from);
        if(from.equals(to))return true;
        clearRoute();return move(body,from,to,"walking on temporary tree stairs");
    }
    private boolean protectedGround(Location p){
        if(activeWoodwork!=null&&activeWoodwork.ownsSupport(p))return true;
        if(annexReserved(p))return true;
        if(pen!=null&&pen.protects(p,shelterSite))return true;
        return protectedExceptPen(p);
    }
    private boolean protectedExceptPen(Location p){
        if(workshopIsland!=null&&workshopIsland.upperReserved(p))return true;
        if(activeWoodwork!=null&&activeWoodwork.ownsSupport(p))return true;
        if(annexReserved(p))return true;
        if(p.getWorld().equals(home.getWorld())&&Math.abs(p.getBlockX()-home.getBlockX())<=1
                &&Math.abs(p.getBlockZ()-home.getBlockZ())<=1)return true;
        return shelterSite!=null&&p.getWorld().equals(shelterSite.getWorld())
                &&Math.abs(p.getBlockX()-shelterSite.getBlockX())<=4
                &&Math.abs(p.getBlockZ()-shelterSite.getBlockZ())<=4;
    }

    private Material pickFor(Material material){
        if(trailBag==null)return null;
        for(Material pick:new Material[]{Material.NETHERITE_PICKAXE,Material.DIAMOND_PICKAXE,
                Material.IRON_PICKAXE,Material.STONE_PICKAXE,Material.WOODEN_PICKAXE}){
            if((material==Material.IRON_ORE||material==Material.DEEPSLATE_IRON_ORE)&&pick==Material.WOODEN_PICKAXE)continue;
            if(trailBag.has(pick))return pick;
        }
        return null;
    }

    private boolean rock(Material m){
        return switch(m.name()){
            case "STONE","ANDESITE","DIORITE","GRANITE","DEEPSLATE","TUFF","IRON_ORE","DEEPSLATE_IRON_ORE","SANDSTONE","RED_SANDSTONE" -> true;
            default -> false;
        };
    }

    private boolean clearable(Material m){
        return rock(m)?pickFor(m)!=null:
                org.bukkit.Tag.LEAVES.isTagged(m)||
                switch(m.name()){
                    case "DIRT","GRASS_BLOCK","COARSE_DIRT","ROOTED_DIRT","PODZOL","MOSS_BLOCK",
                         "VINE","BAMBOO","BAMBOO_SAPLING","HANGING_ROOTS","SAND","RED_SAND","GRAVEL" -> true;
                    default -> false;
                };
    }

    private boolean safeEdit(Block block){
        World w=block.getWorld();int x=block.getX(),y=block.getY(),z=block.getZ();
        if(y<=w.getMinHeight()||y+2>=w.getMaxHeight()||linkProtected(block)
                ||!w.getWorldBorder().isInside(block.getLocation().add(.5,.5,.5))
                ||!clearable(block.getType()))return false;
        for(int[] d:new int[][]{{0,1,0},{0,2,0},{0,-1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}}){
            int a=x+d[0],h=y+d[1],c=z+d[2];
            if(!w.isChunkLoaded(a>>4,c>>4)||h<w.getMinHeight()||h>=w.getMaxHeight())return false;
            Block neighbor=w.getBlockAt(a,h,c);
            if(neighbor.isLiquid()||neighbor.getType()==Material.BUBBLE_COLUMN
                    ||(neighbor.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet && wet.isWaterlogged()))return false;
            if(d[1]>0&&neighbor.getType().hasGravity())return false;
        }
        return true;
    }

    private List<Block> obstacles(World w,Cell from,Cell to,Location target){
        List<Block> result=new ArrayList<>(2);
        if(to.y()<from.y()-(trapTrail?3:0)||to.y()>from.y()+1||to.y()<=w.getMinHeight()+1||Math.max(to.y(),from.y())+2>=w.getMaxHeight()
                ||!w.isChunkLoaded(to.x()>>4,to.z()>>4)||protectedGround(to.at(w))
                ||!w.getWorldBorder().isInside(to.at(w)))return result;
        Block support=w.getBlockAt(to.x(),to.y()-1,to.z());
        if(!solidFooting(support))return result;
        if(support.getType().hasGravity()&&!solidFooting(w.getBlockAt(to.x(),to.y()-2,to.z())))return result;
        if(to.y()>from.y()&&!clearColumn(w,from.x(),from.y()+1,from.z()))return result;
        // Top first so the lower edit never removes the support of an upper obstacle.
        for(int h=Math.max(1,from.y()+1-to.y());h>=0;h--){
            Block block=w.getBlockAt(to.x(),to.y()+h,to.z());
            if(passable(block))continue;
            if((target!=null&&block.getX()==target.getBlockX()&&block.getY()==target.getBlockY()&&block.getZ()==target.getBlockZ())||!safeEdit(block))return List.of();
            result.add(block);
            if(result.size()>2)return List.of();
        }
        return result;
    }

    private boolean beginTrail(Mannequin body,Location target,boolean resourceTarget){
        return beginTrail(body,target,resourceTarget,false);
    }

    private boolean beginTrail(Mannequin body,Location target,boolean resourceTarget,boolean emergency){
        return beginTrail(body,target,resourceTarget,emergency,false);
    }

    private boolean beginTrail(Mannequin body,Location target,boolean resourceTarget,boolean emergency,boolean requireExit){
        if(trailDestination!=null||trailBag==null||clock<trailRetry)return false;
        if(clock-trailWindow>=600){trailWindow=clock;trailBudget=0;}
        if(trailBudget>=6)return false;
        Location here=body.getLocation();World w=here.getWorld();
        Cell from=Cell.of(here);
        if(!centered(here,from)||!canStand(here))return false;
        // Only clear toward a nearby goal; long-range jobs must first navigate normally.
        if(target!=null&&(!w.equals(target.getWorld())||here.distanceSquared(target)>144))return false;
        Cell best=null;double score=Double.POSITIVE_INFINITY;
        trapTrail=emergency;
        for(int[] d:DIRECTIONS)for(int dy:emergency?HEIGHTS:new int[]{0,1}){
            Cell to=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
            if(legal(w,from,to)||emergency&&failedCuts.getOrDefault(to,0L)>clock)continue;
            List<Block> blocks=obstacles(w,from,to,resourceTarget?target:null);
            if(blocks.isEmpty()||trailBudget+blocks.size()>6)continue;
            Cell beyond=new Cell(to.x()+d[0],to.y(),to.z()+d[1]);
            boolean exit=canStand(beyond.at(w))||canStand(new Cell(beyond.x(),beyond.y()+1,beyond.z()).at(w))
                    ||canStand(new Cell(beyond.x(),beyond.y()-1,beyond.z()).at(w));
            // Exploration must open onto an existing walkable area; a nearby resource
            // goal can justify a small tunnel even when no far exit is visible.
            if(!exit&&(requireExit||target==null&&!emergency))continue;
            if(target!=null&&heuristic(to,target)>=heuristic(from,target))continue;
            double s=blocks.size()*4+visits.getOrDefault(to,0)*2+(exit?0:emergency?12:4)+Math.abs(dy)
                    +(target==null?visits.getOrDefault(beyond,0)*3:heuristic(to,target));
            if(s<score){score=s;best=to;}
        }
        if(best==null){trapTrail=false;trailState="no safe reachable cut";trailRetry=clock+30;return false;}
        trailOrigin=from;trailDestination=best;trailBlock=null;trailExcluded=resourceTarget&&target!=null?target.clone():null;trailProgress=0;
        trailState="opening a passage";state="clearing path";clearRoute();
        return true;
    }

    private boolean workTrail(Mannequin body){
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here);
        if(!from.equals(trailOrigin)||!centered(here,from)||!canStand(here)){
            cancelTrail();trailState="interrupted";trailRetry=clock+30;return false;
        }
        if(legal(w,from,trailDestination)&&canStand(trailDestination.at(w))){
            Cell to=trailDestination;boolean emergency=trapTrail;cancelTrail();
            if(move(body,from,to,emergency?"escaping dry trap":"walking")){
                trailPassages++;if(emergency){trapEscapes++;trapState="escape passage traversed";}
                trailState="passage opened";trailRetry=clock+20;return true;
            }
            trailState="passage blocked";trailRetry=clock+50;return false;
        }
        List<Block> blocks=obstacles(w,from,trailDestination,trailExcluded);
        if(blocks.isEmpty()||trailBudget>=6){cancelTrail();trailState="unsafe or edit budget reached";trailRetry=clock+80;return false;}
        Block block=blocks.getFirst();
        if(!block.getLocation().equals(trailBlock)||block.getType()!=trailKind){
            trailBlock=block.getLocation();trailKind=block.getType();trailProgress=0;
        }
        trailTool=rock(trailKind)?pickFor(trailKind):softTool(trailBag,trailKind);
        Location eye=body.getEyeLocation(),center=trailBlock.clone().add(.5,.5,.5);
        Vector delta=center.toVector().subtract(eye.toVector());double distance=delta.length();
        if(distance<.01||distance>2.65){cancelTrail();trailRetry=clock+50;return false;}
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),distance,FluidCollisionMode.NEVER,true);
        if(hit==null||hit.getHitBlock()==null||!hit.getHitBlock().getLocation().equals(trailBlock)){
            cancelTrail();trailState="obstacle not reachable";trailRetry=clock+50;return false;
        }
        Location look=here.clone().setDirection(delta);body.setRotation(look.getYaw(),look.getPitch());
        state="clearing path";trailState="clearing "+trailKind.name();
        if(trailProgress%6==0)body.swingMainHand();
        if(++trailProgress<(rock(trailKind)?workDuration(trailTool,40,40,25,18):workDuration(trailTool,24,16,12,8)))return true;
        if(!safeEdit(block)){cancelTrail();trailRetry=clock+80;return false;}
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+2,block.getZ()+1);
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){
            cancelTrail();trailState="living entity in passage";trailRetry=clock+50;return false;
        }
        // Use the server's block loot rather than granting an assumed drop.
        if(rock(trailKind)&&trailTool==null){cancelTrail();trailState="need pickaxe";return false;}
        var drops=new ArrayList<>(trailTool==null?block.getDrops():block.getDrops(trailBag.tool(trailTool)));
        boolean stored=trailTool==null?(drops.isEmpty()||trailBag.addAll(drops)):trailBag.useToolAll(trailTool,drops);
        if(!stored){cancelTrail();trailState="tool or storage unavailable";trailRetry=clock+100;return false;}
        body.swingMainHand();
        block.setType(Material.AIR,true);
        if(trailTool!=null)toolPathCuts++;
        clearedBlocks++;trailBudget++;trailBlock=null;trailKind=null;trailProgress=0;
        trailState="block cleared";moveCooldown=5;return true;
    }

    // Search only connected surface-water cells for a reachable exit. The search
    // is bounded in work and loaded territory, not by an island ownership radius.
    // One bounded search graph includes dry land, water and attached grips.
    // The destination is actual stable land, not another suspended dead end.
    // Continue a verified goal/frontier route through a temporary grip or
    // surface-water waypoint instead of undoing the previous step.
    private boolean continueTransit(Mannequin body){
        Location here=body.getLocation();World w=here.getWorld();
        Cell from=Cell.of(here);
        if(!centered(here,from))return false;
        boolean exploring=!explorationRoute.isEmpty();
        ArrayDeque<Cell> path=exploring?explorationRoute:route;
        if(!exploring&&routeTarget==null)return false;
        if(!exploring&&stepsWithoutProgress>=24)return false;
        if(path.isEmpty()||!canStand(path.peekLast().at(w))){
            path.clear();
            if(!exploring&&routeTarget!=null)path.addAll(plan(w,from,routeTarget,routeWood));
        }
        if(path.isEmpty()||!canStand(path.peekLast().at(w)))return false;
        Cell to=path.peekFirst();
        if(!legal(w,from,to)||!progressEdge(w,from,to)
                ||!move(body,from,to,"continuing planned route")){
            path.clear();return false;
        }
        path.removeFirst();transitSteps++;
        if(!exploring){
            if(routeHistory.size()>=24)routeHistory.removeFirst();
            routeHistory.addLast(from);stepsWithoutProgress++;
            if(routeTarget!=null){
                double remaining=heuristic(to,routeTarget);
                if(remaining+.25<bestTargetDistance){bestTargetDistance=remaining;stepsWithoutProgress=0;}
            }
        }
        rescueState="planned transit, not stuck";
        decision=exploring?"continuing exploration route":"continuing route to target";
        return true;
    }

    // Identify an entire small reachable dry/grip component (not simply
    // the number of neighboring cells). A shoreline exit may be very short
    // and may lead to already visited land: escape is not exploration.
    private boolean findPocketExit(Location here){
        World w=here.getWorld();Cell start=Cell.of(here);
        java.util.Set<Cell> pocket=new java.util.HashSet<>();
        ArrayDeque<Cell> dry=new ArrayDeque<>();
        pocket.add(start);dry.add(start);
        boolean hasWaterExit=false;
        while(!dry.isEmpty()){
            Cell c=dry.removeFirst();
            for(Cell to:neighbors(w,c)){
                Location p=to.at(w);
                if(canSwim(p)){hasWaterExit=true;continue;}
                if(!landOrClimb(p)||!pocket.add(to))continue;
                if(pocket.size()>12){pocketState="ordinary connected land";return false;}
                dry.addLast(to);
            }
        }
        if(!hasWaterExit){pocketState="no water exit in local pocket";return false;}
        pocketAttempts++;
        ArrayDeque<Node> pending=new ArrayDeque<>();
        java.util.Set<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(start,null,0,0));seen.add(start);
        int scanned=0;
        while(!pending.isEmpty()&&scanned++<384){
            Node n=pending.removeFirst();Cell c=n.cell();
            if(n.cost()>0&&!pocket.contains(c)&&canStand(c.at(w))
                    &&usableLanding(w,c,pocket)){
                rescueRoute.clear();rescueRoute.addAll(unwind(n));
                escapingPocket.clear();escapingPocket.addAll(pocket);
                crossing.clear();climbRoute.clear();explorationRoute.clear();clearRoute();
                pocketState="following short exit to connected land";
                rescueState="verified pocket escape";return true;
            }
            if(n.cost()>=32)continue;
            for(Cell to:neighbors(w,c)){
                if(Math.abs(to.x()-start.x())>16||Math.abs(to.z()-start.z())>16
                        ||Math.abs(to.y()-start.y())>12||!seen.add(to))continue;
                pending.addLast(new Node(to,n,n.cost()+1,0));
            }
        }
        pocketState="no verified landing outside pocket";return false;
    }

    // Require at least four connected dry/grip cells outside the old
    // pocket, so that another isolated ledge is not counted as an escape.
    private boolean usableLanding(World w,Cell start,java.util.Set<Cell> pocket){
        java.util.Set<Cell> seen=new java.util.HashSet<>();
        ArrayDeque<Cell> pending=new ArrayDeque<>();
        seen.add(start);pending.add(start);
        int dryCount=0;
        while(!pending.isEmpty()&&seen.size()<=16){
            Cell c=pending.removeFirst();
            if(canStand(c.at(w))&&++dryCount>=4)return true;
            for(Cell to:neighbors(w,c)){
                if(pocket.contains(to)||!landOrClimb(to.at(w))||!seen.add(to))continue;
                pending.addLast(to);
            }
        }
        // Count dry cells already discovered before reaching the work cap.
        return seen.stream().filter(c->canStand(c.at(w))).limit(4).count()>=4;
    }

    private boolean findMixedExit(Location here){
        World w=here.getWorld();Cell start=Cell.of(here);
        if(!centered(here,start)||!(canSwim(here)||canClimb(here)))return false;
        rescueRoute.clear();
        ArrayDeque<Node> pending=new ArrayDeque<>();
        java.util.HashSet<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(start,null,0,0));seen.add(start);
        int scanned=0;
        int budget=rescueFailures>0&&rescueAttempts%4==0?512:256;
        while(!pending.isEmpty()&&scanned++<budget){
            Node n=pending.removeFirst();
            if(n.cost()>0&&canStand(n.cell().at(w))){
                rescueRoute.addAll(unwind(n));
                crossing.clear();climbRoute.clear();explorationRoute.clear();clearRoute();
                rescueState="verified mixed terrain exit";
                return !rescueRoute.isEmpty();
            }
            if(n.cost()>=32)continue;
            List<Cell> adjacent=shoreNeighbors(w,n.cell());
            for(int dy:new int[]{1,-1}){
                Cell q=new Cell(n.cell().x(),n.cell().y()+dy,n.cell().z());
                if(legal(w,n.cell(),q))adjacent.add(q);
            }
            // BFS chooses the nearest valid dry exit. Within the same depth
            // prefer land, then a grip, then water.
            adjacent.sort(Comparator.comparingInt(c->canStand(c.at(w))?0:canClimb(c.at(w))?1:2));
            for(Cell to:adjacent){
                if(Math.abs(to.x()-start.x())>16||Math.abs(to.z()-start.z())>16
                        ||Math.abs(to.y()-start.y())>24||!seen.add(to))continue;
                if(canTravel(to.at(w)))pending.addLast(new Node(to,n,n.cost()+1,0));
            }
        }
        return false;
    }

    private boolean followRescue(Mannequin body){
        if(rescueRoute.isEmpty())return false;
        Location here=body.getLocation();Cell from=Cell.of(here),to=rescueRoute.peekFirst();
        if(!centered(here,from)){
            if(center(body,from))return true;
            rescueRoute.clear();rescueState="off grid during rescue";nextRescue=clock+10;return false;
        }
        if(!move(body,from,to,"escaping water or cliff")){
            rescueRoute.clear();rescueState="exit changed or blocked";nextRescue=clock+10;return false;
        }
        rescueRoute.removeFirst();
        if(rescueRoute.isEmpty()&&canStand(body.getLocation())){
            rescueSuccesses++;rescueState="reached safe land";state="reached shore";
            if(!escapingPocket.isEmpty()){
                if(!escapingPocket.contains(Cell.of(body.getLocation()))){
                    pocketExits++;rememberPocket();pocketState="escaped; old pocket deferred";
                }else{escapingPocket.clear();pocketState="returned to pocket";}
            }
            nextRescue=clock+30;nextCrossing=clock+900;nextClimb=clock+80;
        }else if(rescueRoute.isEmpty()&&canSwim(body.getLocation())){
            rescueState="surface segment complete; searching onward";
            nextRescue=clock;nextWaterGuide=clock;
        }else rescueState="following verified exit";
        return true;
    }

    private boolean findCrossing(Location here,boolean rescue){
        World world=here.getWorld();
        Cell start=Cell.of(here);
        if(!centered(here,start))return false;
        if(!canSwim(here)&&neighbors(world,start).stream().noneMatch(n->canSwim(n.at(world))))return false;
        crossing.clear();
        ArrayDeque<Node> pending=new ArrayDeque<>();
        java.util.HashSet<Cell> seen=new java.util.HashSet<>();
        Node root=new Node(start,null,0,0);
        pending.add(root);seen.add(start);
        Node best=null;double bestScore=Double.POSITIVE_INFINITY;
        int scanned=0;
        while(!pending.isEmpty()&&scanned++<900){
            Node node=pending.removeFirst();
            for(Cell next:shoreNeighbors(world,node.cell())){
                if(!rescue&&!progressEdge(world,node.cell(),next))continue;
                if(Math.abs(next.x()-start.x())>32||Math.abs(next.z()-start.z())>32)continue;
                if(!seen.add(next))continue;
                Node step=new Node(next,node,node.cost()+1,0);
                if(canSwim(next.at(world))){
                    if(step.cost()<64)pending.addLast(step);
                    continue;
                }
                if(node==root || !canStand(next.at(world)))continue;
                // Don't merely step back onto the shore we departed from.
                int dx=next.x()-start.x(),dz=next.z()-start.z();
                if(!rescue&&(step.cost()<9||dx*dx+dz*dz<64||!newLanding(next,world)))continue;
                double score=step.cost()+(rescue?0:Math.min(20,visits.getOrDefault(next,0))*3);
                if(!rescue)for(Cell old:recentLandings){
                    int ax=old.x()-next.x(),az=old.z()-next.z();
                    if(ax*ax+az*az<36)score+=60;
                }
                if(score<bestScore){bestScore=score;best=step;}
            }
            if(best!=null && rescue && node.cost()>best.cost()+3)break;
            if(best!=null && !rescue && node.cost()>best.cost()+12)break;
        }
        if(best==null)return false;
        if(!rescue && bestScore>=best.cost()+60)return false;
        crossing.addAll(unwind(best));
        clearRoute();
        return !crossing.isEmpty();
    }

    private boolean followCrossing(Mannequin body){
        if(crossing.isEmpty())return false;
        Location here=body.getLocation();
        Cell from=Cell.of(here),to=crossing.peekFirst();
        if(!centered(here,from)){
            if(center(body,from))return true;
            crossing.clear();nextCrossing=clock;return false;
        }
        if(!move(body,from,to,"crossing water")){
            crossing.clear();nextCrossing=clock+40;return false;
        }
        crossing.removeFirst();
        if(crossing.isEmpty()&&canStand(body.getLocation())){
            crossings++;
            if(recentLandings.size()>=8)recentLandings.removeFirst();
            recentLandings.addLast(from);
            recentLandings.addLast(to);
            while(recentLandings.size()>8)recentLandings.removeFirst();
            nextCrossing=clock+900;
            state="reached shore";
        }
        return true;
    }

    private void interruptOtherJobs(LifePlanner.Goal goal,Woodwork woodwork,ForagingBrain foraging,
                                    FarmingBrain farming,CookingBrain cooking,LivestockBrain livestock,
                                    RenewalBrain renewal,WorldMemory memory,GearBrain gear){
        if(goal!=LifePlanner.Goal.SUPPLY)gear.interrupt();
        if(goal!=LifePlanner.Goal.REPAIR&&repair!=null)repair.interrupt();
        if(goal!=LifePlanner.Goal.LANDSCAPE)interruptLandscape();
        if(goal!=LifePlanner.Goal.MINE&&mine!=null)mine.interrupt();
        if(goal!=LifePlanner.Goal.FOOD)foraging.interrupt();
        if(goal!=LifePlanner.Goal.FARM)farming.interrupt();
        if(goal!=LifePlanner.Goal.COOK&&goal!=LifePlanner.Goal.WORKSHOP)cooking.interrupt();
        if(goal!=LifePlanner.Goal.HUNT)livestock.interrupt();
        if(goal!=LifePlanner.Goal.HERD&&herd!=null)herd.suspend(this);
        if(goal!=LifePlanner.Goal.RENEW)renewal.interrupt();
        if(goal!=LifePlanner.Goal.MEMORY)memory.interrupt();
        if(goal!=LifePlanner.Goal.WOOD && goal!=LifePlanner.Goal.BUILD && goal!=LifePlanner.Goal.COOK && goal!=LifePlanner.Goal.SUPPLY && goal!=LifePlanner.Goal.WORKSHOP && goal!=LifePlanner.Goal.MINE && goal!=LifePlanner.Goal.PEN && goal!=LifePlanner.Goal.EXPAND && goal!=LifePlanner.Goal.ESTATE)
            woodwork.interrupt();
    }

    private boolean homeEmergency;
    private boolean repairSupplyTrip;
    private long supplyUntil,supplyRetry;
    private final ArrayDeque<Cell> homeward=new ArrayDeque<>();
    private final java.util.LinkedHashMap<Cell,Integer> returnVisits=new java.util.LinkedHashMap<>();
    private long nextHomeward;
    private String homewardState="idle";
    private int homewardPlans,homewardFailures,homewardFailedPlansTotal,homewardDetours,homewardEdits;
    private long nextHomewardEdit,nextHomeSafetyCheck;
    private boolean followHomeward(Mannequin body){return followHomeward(body,null);}
    private boolean followHomeward(Mannequin body,Location threat){
        Location here=body.getLocation();World w=here.getWorld();
        if(repairSupplyTrip||shelterSite==null||!w.equals(shelterSite.getWorld()))return false;
        boolean exact=!homeEmergency&&(forestReturning||idleReturn||nightActive&&!nightFoodTrip);
        if(here.distanceSquared(shelterSite)<=(exact?.12:12*12))return false;
        if(!homeEmergency&&!exact)return false;
        Cell from=Cell.of(here);
        if(moveCooldown>0)return true;
        if(!centered(here,from))return canStand(from.at(w))&&center(body,from);
        if(!canTravel(here))return false;
        if(!homeward.isEmpty()){
            Cell next=homeward.peekFirst();
            if(legal(w,from,next)&&safeHomewardStep(w,from,next,threat)&&move(body,from,next,"escaping water or cliff")){
                homeward.removeFirst();rememberReturn(from);homewardFailures=0;homewardState="following verified home route";return true;
            }
            homeward.clear();
        }
        if(clock<nextHomeward)return false;
        nextHomeward=clock+12;homewardPlans++;
        if(threat==null&&(forestReturning||nightActive)&&followForestBreadcrumb(body,shelterSite))return true;
        if(threat==null&&homewardFailures>=2){
            List<Cell> known=rememberedRoute(here,shelterSite);
            if(!known.isEmpty()){
                homeward.addAll(known);Cell next=homeward.peekFirst();
                if(next!=null&&legal(w,from,next)&&safeHomewardStep(w,from,next,null)&&move(body,from,next,"escaping water or cliff")){
                    homeward.removeFirst();rememberReturn(from);homewardFailures=0;homewardState="following persistent terrain memory";return true;
                }
                homeward.clear();
            }
        }
        // A larger bounded search can look around the cliff or shoreline,
        // not just toward the next locally closest cell. No remote relocation.
        PriorityQueue<Node> pending=new PriorityQueue<>(Comparator.comparingDouble(n->n.cost()+n.estimate()));
        Map<Cell,Integer> costs=new HashMap<>();double startDistance=homeMetric(from);
        Node root=new Node(from,null,0,startDistance),best=null,detour=null;
        pending.add(root);costs.put(from,0);double bestScore=0,detourScore=Double.NEGATIVE_INFINITY;int scanned=0;
        while(!pending.isEmpty()&&scanned++<900){
            Node n=pending.poll();Cell p=n.cell();if(n.cost()!=costs.getOrDefault(p,Integer.MAX_VALUE))continue;
            if(n.parent()!=null&&canStand(p.at(w))){
                double d=homeMetric(p);
                if(exact?p.equals(Cell.of(shelterSite)):p.at(w).distanceSquared(shelterSite)<=12*12){best=n;break;}
                double score=(startDistance-d)*3-n.cost()*.15-returnVisits.getOrDefault(p,0)*5;
                if(score>bestScore&&d<startDistance-.5){best=n;bestScore=score;}
                int seen=returnVisits.getOrDefault(p,0);
                double alternate=(startDistance-d)*.5-n.cost()*.15-seen*12;
                if(threat==null&&seen==0&&n.cost()>=3&&n.cost()<=20&&d<=startDistance+8&&alternate>detourScore){detour=n;detourScore=alternate;}
            }
            for(Cell to:neighbors(w,p)){
                if(Math.abs(to.x()-from.x())>24||Math.abs(to.z()-from.z())>24||Math.abs(to.y()-from.y())>24)continue;
                if(!safeHomewardStep(w,p,to,threat))continue;
                int cost=n.cost()+1+(canSwim(to.at(w))?5:0)+Math.min(12,returnVisits.getOrDefault(to,0)*3);
                if(cost>=costs.getOrDefault(to,Integer.MAX_VALUE))continue;
                costs.put(to,cost);pending.add(new Node(to,n,cost,homeMetric(to)));
            }
        }
        if(best==null){
            homewardFailures++;homewardFailedPlansTotal++;
            if(homewardFailures>=3)nextHomeward=clock+60;
            if(detour==null||homewardFailures<2){homewardState="no improving home route; checking alternate routes";return false;}
            best=detour;homewardDetours++;
        }
        homeward.addAll(unwind(best));
        clearRoute();rescueRoute.clear();crossing.clear();climbRoute.clear();explorationRoute.clear();cancelSurvey("committed home return");dropFocus();
        Cell next=homeward.peekFirst();
        if(next!=null&&legal(w,from,next)&&safeHomewardStep(w,from,next,threat)&&move(body,from,next,"escaping water or cliff")){
            homeward.removeFirst();rememberReturn(from);homewardFailures=0;homewardState="planned homeward segment";return true;
        }
        homeward.clear();
        if(best!=detour){homewardFailures++;homewardFailedPlansTotal++;}
        if(homewardFailures>=3)nextHomeward=clock+60;
        return false;
    }
    private boolean safeHomewardStep(World w,Cell from,Cell to,Location threat){
        if(!progressEdge(w,from,to)&&!(threat==null&&(forestReturning||idleReturn)&&canStand(from.at(w))&&canStand(to.at(w))&&legal(w,to,from)))return false;
        if(threat==null)return true;
        double before=from.at(w).distanceSquared(threat),after=to.at(w).distanceSquared(threat);
        return after>=16||after>before;
    }
    private double homeMetric(Cell c){return Math.abs(c.x()+.5-shelterSite.getX())+Math.abs(c.z()+.5-shelterSite.getZ())+Math.abs(c.y()-shelterSite.getBlockY())*1.4;}
    private void rememberReturn(Cell c){returnVisits.merge(c,1,Integer::sum);while(returnVisits.size()>256)returnVisits.remove(returnVisits.keySet().iterator().next());}
    boolean repairingHome(){return homeEmergency;}
    private String emergencyState="none",cliffState="idle";
    private Cell lastCliffCell;
    private long stillSince,nextCliffSearch,nextEmergencyReturn;
    private int cliffAttempts;
    String emergencyDescription(){return "Home emergency: "+homeEmergency+" | "+emergencyState+" | Cliff rescue: "+cliffState+" | Attempts: "+cliffAttempts+" | Homeward: "+homewardState+" | Steps left: "+homeward.size()+" | Plans: "+homewardPlans+" | Failed plans: "+homewardFailedPlansTotal+" | Consecutive failures: "+homewardFailures+" | Detours: "+homewardDetours+" | Return edits: "+homewardEdits+" | Safety changes: "+homeSafetyChanges+" | Unloaded home checks: "+unloadedHomeChecks+" | Guest yields: "+guestYields+" | Guest door holds: "+guestDoorHolds;}
    private int homeSafetyChanges,unloadedHomeChecks,unsafeHomeChecks;
    private void updateHomeEmergency(IslandBuilder island,Location here){
        if(clock<nextHomeSafetyCheck)return;
        nextHomeSafetyCheck=clock+10;
        Location site=island==null?null:island.site();
        if(site!=null&&site.getWorld().equals(here.getWorld())){
            World world=site.getWorld();
            for(int x=(site.getBlockX()-4)>>4;x<=(site.getBlockX()+5)>>4;x++)
                for(int z=(site.getBlockZ()-4)>>4;z<=(site.getBlockZ()+7)>>4;z++)
                    if(!world.isChunkLoaded(x,z)){unloadedHomeChecks++;return;}
        }
        boolean required=site!=null&&site.getWorld().equals(here.getWorld())&&!island.secureShelter();
        if(required){if(++unsafeHomeChecks<3&&!homeEmergency)return;}else unsafeHomeChecks=0;
        if(required!=homeEmergency){
            homeSafetyChanges++;
            homeEmergency=required;dropFocus();clearRoute();cancelTrail();cancelSurvey("home safety changed");
            explorationRoute.clear();climbRoute.clear();crossing.clear();
            if(herd!=null)herd.interrupt(this);
            if(mine!=null)mine.interrupt();
            if(repair!=null)repair.interrupt();
            emergencyState=required?"shelter not secure":"shelter restored";
            repairSupplyTrip=false;supplyRetry=0;
            nextEmergencyReturn=0;emergencyDestination=null;homeward.clear();returnVisits.clear();nextHomeward=0;
        }
    }
    private boolean cliffRecovery(Mannequin body,LifePlanner planner){
        Location here=body.getLocation();Cell start=Cell.of(here);World w=here.getWorld();
        if(lastCliffCell==null||!lastCliffCell.equals(start)){lastCliffCell=start;stillSince=clock;}
        if(!centered(here,start)||!canStand(here)||shelterSite==null||!shelterSite.getWorld().equals(w))return false;
        int height=start.y()-shelterSite.getBlockY();
        if(height<5||clock-stillSince<100||clock<nextCliffSearch)return false;
        nextCliffSearch=clock+40;cliffAttempts++;
        // Search connected legal cells, including verified short drops and
        // attached vines. A first step uphill is allowed if the path leads down.
        ArrayDeque<Node> pending=new ArrayDeque<>();java.util.HashSet<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(start,null,0,0));seen.add(start);
        Node best=null;double score=0;int scanned=0;
        while(!pending.isEmpty()&&scanned++<640){
            Node n=pending.removeFirst();Cell p=n.cell();
            int descent=start.y()-p.y();
            if(descent>=2&&canStand(p.at(w))&&!neighbors(w,p).isEmpty()){
                double s=descent*5-n.cost()*.6+(heuristic(start,shelterSite)-heuristic(p,shelterSite))*.5-visitWeight(p,w)*.3;
                if(s>score){best=n;score=s;}
                if(descent>=8)break;
            }
            if(n.cost()>=32)continue;
            List<Cell> adjacent=neighbors(w,p);
            adjacent.sort(Comparator.comparingInt(Cell::y));
            for(Cell to:adjacent){
                if(Math.abs(to.x()-start.x())>16||Math.abs(to.z()-start.z())>16||to.y()>start.y()+3||to.y()<start.y()-20||!seen.add(to))continue;
                pending.addLast(new Node(to,n,n.cost()+1,0));
            }
        }
        dropFocus();cancelSurvey("cliff recovery");explorationRoute.clear();clearRoute();
        if(best!=null){
            rescueRoute.clear();rescueRoute.addAll(unwind(best));cliffState="verified downhill route";
            if(followRescue(body)){planner.observe(LifePlanner.Goal.EXPLORE,true,0);return true;}
        }
        if(beginTrail(body,null,false,true)||buildSupport(body,null,false)){
            cliffState="opening a physical escape passage";planner.observe(LifePlanner.Goal.EXPLORE,true,0);return true;
        }
        cliffState="no verified descent; retrying";return false;
    }
    private boolean recoverLowGround(Mannequin body,LifePlanner planner){
        Location here=body.getLocation();
        if(shelterSite==null||!here.getWorld().equals(shelterSite.getWorld())
                ||here.distanceSquared(shelterSite)>36*36){
            lowGroundRoute.clear();lowGroundSince=0;bestLowGroundMetric=Double.POSITIVE_INFINITY;return false;
        }
        World w=here.getWorld();Cell start=Cell.of(here);
        int targetY=shelterSite.getBlockY()-1;
        if(start.y()>=targetY){
            if(!lowGroundRoute.isEmpty()||lowGroundState.equals("following uphill escape"))lowGroundExits++;
            lowGroundRoute.clear();lowGroundSince=0;bestLowGroundMetric=Double.POSITIVE_INFINITY;lowGroundState="on settlement level";return false;
        }
        // A connected productive terrace may be one block below the garden.
        // An isolated terrace with only one exit must not get that exemption.
        if(lowGroundRoute.isEmpty()&&start.y()==targetY-1){
            int dryExits=0;
            for(Cell to:neighbors(w,start))if(canStand(to.at(w))&&legal(w,to,start))dryExits++;
            if(dryExits>=2&&timberDistance(here,shelterSite)!=Integer.MAX_VALUE){
                lowGroundSince=0;bestLowGroundMetric=Double.POSITIVE_INFINITY;return false;
            }
        }
        if(!centered(here,start)||!canStand(here))return false;
        long now=System.currentTimeMillis();
        if(!lowGroundRoute.isEmpty()){
            Cell next=lowGroundRoute.peekFirst();
            if(legal(w,start,next)&&canStand(next.at(w))&&move(body,start,next,"escaping dry trap")){
                lowGroundRoute.removeFirst();
                // Only block the reverse downward edge, never the uphill exit.
                if(next.y()>start.y()&&(mine==null||!mine.protectRoute(start.at(w))&&!mine.protectRoute(next.at(w)))){
                    blockedEntries.entrySet().removeIf(e->e.getValue()<=clock);
                    if(blockedEntries.size()>=64)blockedEntries.remove(blockedEntries.keySet().iterator().next());
                    blockedEntries.put(new Entry(next,start),clock+2400);
                }
                lowGroundState="following uphill escape";decision=lowGroundState;
                planner.observe(LifePlanner.Goal.REST,true,0);return true;
            }
            lowGroundRoute.clear();
        }
        double metric=(targetY-start.y())*4+Math.sqrt(here.distanceSquared(shelterSite))*.25;
        if(lowGroundSince==0||metric+.5<bestLowGroundMetric){lowGroundSince=now;bestLowGroundMetric=metric;}
        if(now-lowGroundSince<25000||now<nextLowGroundSearch)return false;
        nextLowGroundSearch=now+8000;lowGroundRecoveries++;
        ArrayDeque<Node> pending=new ArrayDeque<>();java.util.HashSet<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(start,null,0,0));seen.add(start);
        Node best=null;double score=Double.NEGATIVE_INFINITY;int scanned=0;
        while(!pending.isEmpty()&&scanned++<900){
            Node n=pending.removeFirst();Cell p=n.cell();
            if(n.cost()>0&&p.y()>start.y()&&canStand(p.at(w))){
                double value=(p.y()-start.y())*12-n.cost()*.5-Math.sqrt(p.at(w).distanceSquared(shelterSite))*.3;
                if(value>score){best=n;score=value;}
                if(p.y()>=targetY)break;
            }
            if(n.cost()>=40)continue;
            for(Cell to:neighbors(w,p)){
                if(Math.abs(to.x()-start.x())>24||Math.abs(to.z()-start.z())>24||Math.abs(to.y()-start.y())>16
                        ||!canStand(to.at(w))||mine!=null&&mine.protectRoute(to.at(w))||!seen.add(to))continue;
                pending.addLast(new Node(to,n,n.cost()+1,0));
            }
        }
        dropFocus();cancelSurvey("low ground recovery");clearRoute();explorationRoute.clear();homeward.clear();nextHomeward=0;
        if(best!=null){
            lowGroundRoute.addAll(unwind(best));lowGroundState="following uphill escape";
            return recoverLowGround(body,planner);
        }
        lowGroundState="no verified uphill route";
        if(here.distanceSquared(shelterSite)<=144&&(buildSupport(body,shelterSite,false)||beginTrail(body,shelterSite,false,true))){
            lowGroundState="opening material-backed uphill access";planner.observe(LifePlanner.Goal.REST,true,0);return true;
        }
        return false;
    }
    private Location emergencyDestination;
    private boolean approachDamagedHome(Mannequin body,Location site){
        Location here=body.getLocation();World w=here.getWorld();
        if(emergencyDestination!=null&&w.equals(emergencyDestination.getWorld())&&canStand(emergencyDestination)
                &&here.distanceSquared(emergencyDestination)>.12&&approach(body,emergencyDestination))return true;
        emergencyDestination=null;
        List<Location> stands=new ArrayList<>();
        if(canStand(site))stands.add(site);
        // Prefer the front and sides of the house; a missing interior floor
        // must not prevent travel back to the settlement.
        for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))<2)continue;
            for(int dy=-2;dy<=1;dy++){
                Location p=site.clone().add(dx,dy,dz);
                if(canStand(p)&&!targetDeferred(p,false))stands.add(p);
            }
        }
        stands.sort(Comparator.comparingDouble(p->p.distanceSquared(site)*2+here.distanceSquared(p)*.15));
        for(Location p:stands.stream().limit(4).toList()){
            if(here.distanceSquared(p)<=.12)continue;
            if(approach(body,p)){emergencyDestination=p;return true;}
        }
        return false;
    }
    private boolean emergencyHome(Mannequin body,IslandBuilder island,Backpack bag,Woodwork woodwork,SurvivalNeeds needs,
                                  LifePlanner planner,java.util.function.Predicate<Location> saveSite,FarmingBrain farming,ForagingBrain foraging,CookingBrain cooking){
        Location site=island.site(),here=body.getLocation();long before=bag.revision();
        decision="HOME_EMERGENCY";
        long worldTime=here.getWorld().getTime();
        nightState=worldTime>=12000&&worldTime<23000?"home emergency overrides night routine":"daytime";
        // Critical hunger or injury must not be held hostage by a damaged roof.
        // On this path threat handling has already run. Prefer nearby food.
        if((needs.food()<=8||needs.recovering()&&needs.food()<18&&here.distanceSquared(site)<=12*12)&&bag.foodReserve()==0){
            if(farming.tick(body,this,bag,needs,site)||cooking.tick(body,this,bag,woodwork,needs,island.complete())||foraging.tick(body,this,bag,needs)){
                emergencyState=needs.recovering()?"recovery food for injured body":"critical food";planner.observe(LifePlanner.Goal.FOOD,true,bag.revision()-before);return true;
            }
        }
        if(mine!=null&&mine.inMine(site,here)&&mine.leaveAtNight(body,this,site)){
            emergencyState="leaving mine";planner.observe(LifePlanner.Goal.MINE,true,0);return true;
        }
        double distance=here.distanceSquared(site);
        long now=System.currentTimeMillis();boolean daylight=here.getWorld().getTime()<12000||here.getWorld().getTime()>=23000;
        // A verified, half-built interior passage is a construction task,
        // not missing timber. Resume it even when complete=false.
        if(island.pendingPassageRecovery()){
            repairSupplyTrip=false;
            if(distance>12*12){
                if(followHomeward(body)||approachDamagedHome(body,site)){
                    emergencyState="returning to finish annex passage";planner.observe(LifePlanner.Goal.EXPAND,true,0);return true;
                }
            }else if(island.finishPassage(body,this,bag)){
                emergencyState="finishing verified annex passage";planner.observe(LifePlanner.Goal.EXPAND,true,bag.revision()-before);return true;
            }
            // If inventory pressure is the blocker, permit a real storage
            // transfer when the original chest can still be reached.
            if(distance<=12*12&&bag.usedSlots()>=24&&storage.tick(body,this,bag,island,needs,farming.needsSeeds(bag))){
                emergencyState="making room for passage drops";planner.observe(LifePlanner.Goal.STORAGE,true,bag.revision()-before);return true;
            }
            if(distance<=12*12&&daylight&&needs.food()>8&&bag.foodReserve()<20&&farming.tick(body,this,bag,needs,site)){
                emergencyState="local food while passage access blocked";planner.observe(LifePlanner.Goal.FARM,true,bag.revision()-before);return true;
            }
            emergencyState="verified annex passage pending; retrying access";state=emergencyState;return true;
        }
        if(repairSupplyTrip){
            if(!daylight||now>=supplyUntil||needs.food()<10||needs.health()<10||distance>40*40||bag.usedSlots()>=26||IslandBuilder.plankCount(bag)>=8||woodwork.count()==0||!woodwork.localTo(site,40)){
                repairSupplyTrip=false;supplyRetry=now+10000;homeward.clear();nextHomeward=0;clearRoute();woodwork.interrupt();
            }else{
                if(island.gather(here,this,bag,woodwork)||woodwork.tick(body,this,bag)){
                    emergencyState="daylight repair timber expedition";planner.observe(LifePlanner.Goal.WOOD,true,bag.revision()-before);return true;
                }
                emergencyState="retrying timber access";state=emergencyState;return true;
            }
        }
        if(distance>12*12){
            if(followHomeward(body)){emergencyState="committed return home";planner.observe(LifePlanner.Goal.REPAIR,true,0);return true;}
            if(clock>=nextEmergencyReturn){
                if(approachDamagedHome(body,site)){emergencyState="returning to damaged home";planner.observe(LifePlanner.Goal.REPAIR,true,0);return true;}
                nextEmergencyReturn=clock+30;
            }
            // Never send the stranded body on a new food survey. A failed
            // home route is retried and the independent cliff rescue can run.
            emergencyState="home route blocked; retrying";state=emergencyState;return true;
        }
        if(island.emergencyDoor(body,this,bag,woodwork)){
            emergencyState="installing carried door";planner.observe(LifePlanner.Goal.REPAIR,true,bag.revision()-before);return true;
        }
        if(repair!=null){
            repair.beginHomeInspection();repair.seedHomeFoundation(site);repair.seedShell(island.missingShell());
            if((!island.complete()||repair.needsLocalSupplies(site,bag))&&bag.count(Material.SAND)>=4&&bag.count(Material.SANDSTONE)==0&&IslandBuilder.plankCount(bag)==0
                    &&bag.craft(Map.of(Material.SAND,4),new ItemStack(Material.SANDSTONE,1))){
                emergencyState="crafted sandstone for home repair";setWorkState(emergencyState);return true;
            }
            if(repair.tick(body,this,bag,site)){emergencyState="repairing home foundation and damage";planner.observe(LifePlanner.Goal.REPAIR,true,bag.revision()-before);return true;}
        }
        if(island.complete()?island.needsDoor()&&island.renovate(body,this,bag,woodwork):island.tick(body,this,bag,woodwork,saveSite)){
            emergencyState="restoring house and door";planner.observe(LifePlanner.Goal.REPAIR,true,bag.revision()-before);return true;
        }
        if(woodwork.localTo(site,16)&&woodwork.count()>0&&woodwork.tick(body,this,bag)){
            emergencyState="collecting local repair wood";planner.observe(LifePlanner.Goal.WOOD,true,bag.revision()-before);return true;
        }
        if(island.gather(here,this,bag,woodwork)){
            emergencyState="preparing repair materials";planner.observe(LifePlanner.Goal.REPAIR,true,bag.revision()-before);return true;
        }
        if(daylight&&now>=supplyRetry&&needs.food()>=10&&needs.health()>=10&&woodwork.count()>0&&woodwork.localTo(site,40)){
            repairSupplyTrip=true;supplyUntil=now+90000;homeward.clear();clearRoute();
            emergencyState="starting bounded repair timber expedition";return true;
        }
        // Try reachable cells near the home rather than wandering toward a
        // distant resource. Bound the work to the damaged settlement.
        if(clock>=nextEmergencyReturn){
            if(distance>4&&approachDamagedHome(body,site)){
                emergencyState="returning to repair site";return true;
            }
            nextEmergencyReturn=clock+20;
        }
        if(distance<=12*12&&needs.food()>6&&needs.health()>=4){
            if((!island.missingShell().isEmpty()||repair!=null&&repair.needsLocalSupplies(site,bag))&&IslandBuilder.plankCount(bag)==0&&bag.count(Material.SANDSTONE)==0&&island.gatherRepairSand(body,this,bag)){
                emergencyState="collecting sand for shelter repair";planner.observe(LifePlanner.Goal.REPAIR,true,bag.revision()-before);return true;
            }
            if((daylight||needs.recovering())&&(farming.tick(body,this,bag,needs,site)||cooking.tick(body,this,bag,woodwork,needs,island.complete()))){
                emergencyState="maintaining local food while repair blocked";planner.observe(LifePlanner.Goal.FOOD,true,bag.revision()-before);return true;
            }
        }
        emergencyState="repair blocked; "+island.repairSupplyDescription()+" | "+island.repairBlocker()+(repair==null?"":" | "+repair.describe())+" | "+needs.describe();state=emergencyState;
        planner.observe(LifePlanner.Goal.REPAIR,true,0);
        return true;
    }
    private static boolean duskWindow(long time){return time>=10500&&time<23000;}
    private boolean nightActive;
    private java.util.UUID observedDayWorld;
    private long observedDayTime=-1,dayTimeChangedAt;
    private int dawnReleases;
    private long nightMineRetry,lastDangerAt=-1000,nextStarterMine;
    private long nextNightWork,nextMinePreparation,minePreparationUntil;
    private int nightCrafts,nightStorageActions,nightRoomLights,mineRouteLights,nightMineActions,forestStationaryReturns;
    private String nightWorkState="idle",minePreparationState="waiting for daylight";
    private Cell forestLastPosition;
    private long forestLastMovement;
    private boolean nightMineShift;
    private final ArrayDeque<Cell> litMineRoute=new ArrayDeque<>();
    private int duskReturnTick=13000;
    private String nightState="daytime",duskReason="no shelter";
    private boolean duskDue(Location here,SurvivalNeeds needs){
        long time=here.getWorld().getTime();
        if(shelterSite==null||!here.getWorld().equals(shelterSite.getWorld())){
            duskReason="no shelter";return false;
        }
        double distance=here.distance(shelterSite);
        int start=distance>40?10500:distance>24?11500:distance>8?12500:13000;
        boolean weather=here.getWorld().isThundering()||here.getWorld().hasStorm();
        boolean vulnerable=needs.health()<12||needs.food()<10;
        if(weather||vulnerable)start=Math.max(10500,start-500);
        duskReturnTick=start;
        duskReason=(distance>40?"far from home":distance>24?"away from home":distance>8?"near home":"beside home")
                +(weather?"; storm or rain":"")+(vulnerable?"; vulnerable":"");
        return duskWindow(time)&&time>=start;
    }
    static String reportedNightState(String state,long time,boolean committed,boolean refugeHolding){
        if(refugeHolding)return "refuge hold";
        if("daytime".equals(state)&&(committed||time>=12000&&time<23000))return "night safety pending";
        return state;
    }
    String nightDescription(){return "Night safety: "+reportedNightState(nightState,observedDayTime,nightActive,pirateLedger!=null&&pirateLedger.secrets.refugeHolding())+" | Emergency food trip: "+nightFoodTrip
            +" | Dusk return tick: "+duskReturnTick+" | Dusk risk: "+duskReason
            +" | World time observed: "+observedDayTime+" | World time unchanged seconds: "+(dayTimeChangedAt==0?0:Math.max(0,System.currentTimeMillis()-dayTimeChangedAt)/1000)+" | Dawn releases: "+dawnReleases+" | Night commitment: "+nightActive+" | Recent danger ticks: "+Math.max(0,80-(clock-lastDangerAt))+" | Night work: "+nightWorkState+" | Night crafts: "+nightCrafts+" | Night storage: "+nightStorageActions+" | Night room lights: "+nightRoomLights+" | Night mine actions: "+nightMineActions+" | Mine approach engineering: "+accessEngineeringState+" | Approach plans/cuts/fills/arrivals: "+accessPlans+"/"+accessCuts+"/"+accessFills+"/"+accessVerified+" | Mine preparation: "+minePreparationState+" | Mine route paved: "+mineRoutePaved+" | Mine route lights: "+mineRouteLights+" | Stationary forest returns: "+forestStationaryReturns;}
    private boolean nightRoutine(Mannequin body,IslandBuilder island,Backpack bag,Woodwork woodwork,SurvivalNeeds needs,
                                 LifePlanner planner,java.util.function.Predicate<Location> saveSite){
        boolean night=nightActive||duskDue(body.getLocation(),needs);
        if(!night){nightWorkState="daytime";nightMineShift=false;litMineRoute.clear();if(nightActive){nightActive=false;dropFocus();clearRoute();}nightState="daytime";return false;}
        Location home=island==null?null:island.site();
        if(home==null||!home.getWorld().equals(body.getWorld())){nightState="no home yet";return false;}
        if(!nightActive){
            nightActive=true;dropFocus();clearRoute();cancelTrail();explorationRoute.clear();
            if(herd!=null)herd.interrupt(this);
            woodwork.interrupt();nightMineRetry=0;
        }
        long now=System.currentTimeMillis();Location here=body.getLocation();
        // Return from a mine when its trip ends, even if the night shift is no longer safe.
        if(mine!=null&&mine.inMine(home,here)&&!mine.nightReady(home,here,bag,needs,this)){
            if(mine.leaveAtNight(body,this,home)){
                nightState="leaving mine for shelter";planner.observe(LifePlanner.Goal.MINE,true,0);return true;
            }
        }
        if(woodwork.onStair(here)&&woodwork.leaveStair(body,this)){nightState="descending temporary stairs";return true;}
        if(island.secureShelter()&&island.inside(here)&&storage.takeHomeMeal(body,this,bag,home,needs)){
            nightFoodTrip=false;nightState="refilling food from home chest";planner.observe(LifePlanner.Goal.STORAGE,true,0);return true;
        }
        if(nightFoodTrip){
            // Process real wheat indoors before risking a hungry night trip.
            if(island.secureShelter()&&island.inside(here)&&bag.count(Material.WHEAT)>=3&&island.installedWorkbench()){
                if(here.distanceSquared(home)>.12&&indoorStep(body,island,home)){nightState="walking to craft emergency bread";return true;}
                if(here.distanceSquared(home)<=.12&&bag.craft(Map.of(Material.WHEAT,3),new ItemStack(Material.BREAD))){nightCrafts++;body.swingMainHand();nightState="crafted emergency bread";planner.observe(LifePlanner.Goal.FARM,true,1);return true;}
            }
            nightMineShift=false;litMineRoute.clear();nightState="committed emergency food search";return false;}
        nightMineShift=false;litMineRoute.clear();
        if(island.secureShelter()){
            if(island.inside(here)){
                closeHomeDoor(body);
                if(island.secureInterior(body.getLocation())){
                    // Eat from the backpack using the normal survival timer. Do
                    // not leave a secure shelter merely to refill the reserve.
                    if(needs.food()<=3&&bag.foodReserve()==0){
                        nightState="emergency hunger; seeking food";return false;
                    }
                    if(!nightWorkState.startsWith("waiting"))nightWorkState="resting; no safe useful indoor task";clearRoute();state="sheltering for the night";decision="night safety";
                    nightState="inside closed shelter";planner.observe(LifePlanner.Goal.REST,true,0);return true;
                }
            }
            if(!island.inside(here)&&(followHomeward(body)||homewardFailures<3&&restAtHome(body,home))){nightState="returning to shelter";planner.observe(LifePlanner.Goal.REST,true,0);return true;}
        }else if(here.distanceSquared(home)<=144&&needs.health()>=10&&needs.food()>8){
            // Repair with carried supplies only when no immediate threat was detected.
            long before=bag.revision();
            boolean fixed=repair!=null&&repair.hasWork()&&repair.tick(body,this,bag,home);
            if(!fixed&&IslandBuilder.plankCount(bag)>0)
                fixed=island.complete()?island.needsDoor()&&island.renovate(body,this,bag,woodwork):island.tick(body,this,bag,woodwork,saveSite);
            if(fixed){nightState="repairing damaged shelter";planner.observe(LifePlanner.Goal.REPAIR,true,bag.revision()-before);return true;}
        }
        // A blocked return may justify a bounded, material-backed local edit.
        if(!island.inside(here)&&homewardFailures>=2&&clock>=nextHomewardEdit&&clock-lastDangerAt>=80&&canStand(here)){
            nextHomewardEdit=clock+100;
            Location nearby=home;
            if(here.distanceSquared(home)>144){
                // Project the direction only; the edit still validates every local block.
                Vector d=home.toVector().subtract(here.toVector());
                if(d.lengthSquared()>1)nearby=here.clone().add(d.normalize().multiply(8));
            }
            if(startTerrainLink(body,home,true)||beginTrail(body,nearby,false,true)||buildSupport(body,nearby,false)){
                homewardEdits++;homeward.clear();nextHomeward=0;
                nightState="opening a safe return passage";planner.observe(LifePlanner.Goal.REST,true,0);return true;
            }
        }
        // A failed home route is not permission to start ordinary outdoor work.
        // Retry on the next bounded probe; immediate threats and geometric rescue
        // still run first. Critical hunger alone can release the curfew.
        nightState="shelter route blocked; retrying under curfew";
        state=nightState;decision="night safety";planner.observe(LifePlanner.Goal.REST,true,0);
        return true;
    }
    private boolean indoorStep(Mannequin body,IslandBuilder island,Location target){
        Location here=body.getLocation();World w=here.getWorld();Cell from=Cell.of(here),goal=Cell.of(target);
        if(!island.inside(here)||!island.inside(target)||!canStand(target))return false;
        if(!centered(here,from))return center(body,from);
        if(from.equals(goal))return false;
        ArrayDeque<Node> pending=new ArrayDeque<>();java.util.Set<Cell> seen=new java.util.HashSet<>();
        pending.add(new Node(from,null,0,0));seen.add(from);
        while(!pending.isEmpty()&&seen.size()<=48){
            Node n=pending.removeFirst();
            if(n.cell().equals(goal)){List<Cell> steps=unwind(n);return !steps.isEmpty()&&move(body,from,steps.getFirst(),"walking inside shelter");}
            for(Cell q:neighbors(w,n.cell()))if(island.inside(q.at(w))&&canStand(q.at(w))&&legal(w,q,n.cell())&&seen.add(q))pending.addLast(new Node(q,n,n.cost()+1,0));
        }
        return false;
    }
    private boolean torchPosition(Block block){
        return block.getType().isAir()&&block.getLightFromBlocks()<8
                &&block.getRelative(0,1,0).getType().isAir()&&block.getRelative(0,-1,0).getType().isOccluding()
                &&!hazardous(block.getRelative(0,-1,0));
    }
    // Visibility only. The caller also checks which materials may be replaced.
    boolean torchVisible(Location eye,Block block){
        var delta=block.getLocation().add(.5,.4,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        World world=block.getWorld();
        for(int x=Math.min(eye.getBlockX(),block.getX())>>4;x<=Math.max(eye.getBlockX(),block.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),block.getZ())>>4;z<=Math.max(eye.getBlockZ(),block.getZ())>>4;z++)
                if(!world.isChunkLoaded(x,z))return false;
        return world.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),org.bukkit.FluidCollisionMode.NEVER,true)==null;
    }
    private boolean placeWorkTorch(Mannequin body,Backpack bag,Block block){
        Location p=block.getLocation().add(.5,0,.5);
        if(!body.getWorld().equals(block.getWorld())||!canStand(p)||!torchPosition(block)||!torchVisible(body.getEyeLocation(),block))return false;
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+1,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return false;
        if(!bag.consumePlain(Material.TORCH,1))return false;
        block.setType(Material.TORCH,true);body.swingMainHand();gardenEdited(block);penTerrainChanged();return true;
    }
    private boolean craftingNightSupplies(Backpack bag,Location site){
        if(bag.count(Material.STICK)<8&&IslandBuilder.plankCount(bag)>=6)return true;
        if(bag.count(Material.STICK)>=2&&bag.count(Material.COBBLESTONE)>=3&&CraftingBrain.bestTool(bag,"PICKAXE")==null)return true;
        if(bag.count(Material.STICK)>=2&&bag.count(Material.COBBLESTONE)>=1&&CraftingBrain.bestTool(bag,"SHOVEL")==null)return true;
        if(optionalFuelWork(bag)&&pen!=null&&pen.completedCenter(site)==null&&bag.count(Material.STICK)>=2&&IslandBuilder.plankCount(bag)>=12&&nightFenceCount(bag)<15)return true;
        if(IslandBuilder.plankCount(bag)<12)for(String wood:FENCE_WOODS)if(bag.count(Material.valueOf(wood+"_LOG"))>1)return true;
        return false;
    }
    private int nightFenceCount(Backpack bag){int count=0;for(String wood:FENCE_WOODS)count+=bag.count(Material.valueOf(wood+"_FENCE"));return count;}
    private boolean makeNightSupplies(Backpack bag,Location site){
        if(bag.count(Material.STICK)>=2&&bag.count(Material.COBBLESTONE)>=3&&CraftingBrain.bestTool(bag,"PICKAXE")==null
                &&bag.craft(Map.of(Material.COBBLESTONE,3,Material.STICK,2),new ItemStack(Material.STONE_PICKAXE)))return true;
        if(bag.count(Material.STICK)>=2&&bag.count(Material.COBBLESTONE)>=1&&CraftingBrain.bestTool(bag,"SHOVEL")==null
                &&bag.craft(Map.of(Material.COBBLESTONE,1,Material.STICK,2),new ItemStack(Material.STONE_SHOVEL)))return true;
        for(String wood:FENCE_WOODS){
            Material planks=Material.valueOf(wood+"_PLANKS"),logs=Material.valueOf(wood+"_LOG");
            if(bag.count(Material.STICK)<8&&bag.count(planks)>=6&&bag.craft(Map.of(planks,2),new ItemStack(Material.STICK,4)))return true;
            if(optionalFuelWork(bag)&&pen!=null&&pen.completedCenter(site)==null&&nightFenceCount(bag)<15&&bag.count(planks)>=12&&bag.count(Material.STICK)>=2
                    &&bag.craft(Map.of(planks,4,Material.STICK,2),new ItemStack(Material.valueOf(wood+"_FENCE"),3)))return true;
            if(IslandBuilder.plankCount(bag)<12&&bag.count(logs)>1&&bag.craft(Map.of(logs,1),new ItemStack(planks,4)))return true;
        }
        return false;
    }
    private long nextCommuteProbe,nextSupplyAccessProbe;
    private int timberStandEdits;
    int timberStandEdits(){return timberStandEdits;}
    // Only a short adjacent work position; no floating pillars or blind
    // tunnels. Natural leaf/vegetation clearance, or real supported step.
    boolean prepareTimberStand(Mannequin body,Location target){
        Location here=body.getLocation();World world=here.getWorld();
        if(trailBag==null||shelterSite==null||!world.equals(target.getWorld())||here.distanceSquared(target)>144
                ||world.isThundering()||duskWindow(world.getTime())||!canStand(here)||!mineBudgetAvailable())return false;
        int radius=forestTrip?forestRadius:24;
        if(target.distanceSquared(shelterSite)>radius*radius)return false;
        if(moveCooldown>0)return true;
        Cell from=Cell.of(here);
        if(!centered(here,from))return center(body,from);
        for(int[] d:DIRECTIONS)for(int dy:new int[]{0,1,-1}){
            Cell q=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
            Location stand=q.at(world);
            if(!world.isChunkLoaded(q.x()>>4,q.z()>>4)||stand.distanceSquared(shelterSite)>radius*radius
                    ||here.distance(target)-stand.distance(target)<.3||stand.distanceSquared(target)>25)continue;
            Block feet=stand.getBlock(),head=feet.getRelative(0,1,0),base=feet.getRelative(0,-1,0);
            if(hazardous(feet)||hazardous(head)||hazardous(base)||accessCrop(base.getType())||accessCrop(feet.getType()))continue;
            if(mine!=null&&(mine.protectRoute(feet.getLocation())||mine.protectRoute(head.getLocation())||mine.protectRoute(base.getLocation())))continue;
            for(Block block:new Block[]{head,feet}){
                Material type=block.getType();
                boolean foliage=org.bukkit.Tag.LEAVES.isTagged(type)&&block.getBlockData() instanceof org.bukkit.block.data.type.Leaves leaf&&!leaf.isPersistent();
                if(!foliage&&!type.name().equals("VINE")&&!type.name().equals("SHORT_GRASS")&&!type.name().equals("FERN"))continue;
                if(!mineEditAllowed(block)||!landscapeVisible(body.getEyeLocation(),block,false)||burialOccupied(body,block))continue;
                if(!trailBag.addAll(new ArrayList<>(block.getDrops())))continue;
                block.setType(Material.AIR,true);body.swingMainHand();countMineEdit();penTerrainChanged();timberGraphUntil=0;timberStandEdits++;
                setWorkState("clearing natural foliage at timber work stand");return true;
            }
            if(!passable(feet)||!passable(head)||!base.getType().isAir()||!mineEditAllowed(base)||burialOccupied(body,base)
                    ||!landscapeVisible(body.getEyeLocation(),base,true)||!solidFooting(base.getRelative(0,-1,0)))continue;
            Material material=MaterialEconomy.support(trailBag,8);
            if(material==null||!trailBag.consumePlain(material,1))continue;
            base.setType(material,false);body.swingMainHand();countMineEdit();groundsEdited(base);penTerrainChanged();timberGraphUntil=0;timberStandEdits++;
            setWorkState("built supported timber work step");return true;
        }
        return false;
    }
    boolean repairTimberAccess(Mannequin body,Location target){
        Location here=body.getLocation();World world=here.getWorld();
        if(shelterSite==null||!world.equals(target.getWorld())||here.distanceSquared(target)>144
                ||world.isThundering()||duskWindow(world.getTime())||!canStand(here)
                ||!world.isChunkLoaded(target.getBlockX()>>4,target.getBlockZ()>>4))return false;
        int radius=forestTrip?forestRadius:24;
        if(target.distanceSquared(shelterSite)>radius*radius)return false;
        if(moveCooldown>0)return true;
        if(!centered(here,Cell.of(here)))return center(body,Cell.of(here));
        if(mineBudgetAvailable()&&startTerrainLink(body,target,false)){
            terrainLinkTimberAccess=!terrainLink.isEmpty();setWorkState("building access to committed timber");return true;
        }
        if(mineBudgetAvailable()&&(beginTrail(body,target,true,false,true)||buildSupport(body,target,true))){
            setWorkState("opening safe approach to committed timber");return true;
        }
        Location best=null;double score=Double.POSITIVE_INFINITY;
        for(Location stand:projectStands(here)){
            if(stand.distanceSquared(shelterSite)>radius*radius||targetDeferred(stand,false)
                    ||!SupplyPolicy.accessImproves(here.distance(target),stand.distance(target)))continue;
            double value=stand.distance(target)+timberDistance(here,stand)*.12;
            if(value<score){score=value;best=stand;}
        }
        return best!=null&&approachSupply(body,best);
    }
    private int mineRoutePaved;
    // Restore access from the settlement to a known shaft. Never excavate
    // the shaft itself here; existing editors protect structures and crops.
    // A dedicated short, reversible staircase approach. Unlike generic
    // pathwork, allow one-block DESCENTS and plan both clearance and footing
    // all the way to the existing mouth before editing the first block.
    private record AccessEdit(Cell block,boolean fill){}
    private record AccessPlan(List<Cell> path,List<AccessEdit> edits,int cost){}
    private AccessPlan mineAccessPlan;
    private Cell mineAccessTarget;
    private World mineAccessWorld;
    private long mineAccessPlanUntil,nextAccessEngineering,nextPriorityMineSupply;
    private int accessPlanIndex,accessPlans,accessCuts,accessFills,accessVerified;
    private String accessEngineeringState="not planned";
    private final Map<Cell,Long> accessStandRetry=new HashMap<>();
    private boolean accessCrop(Material m){
        return m==Material.FARMLAND||m==Material.WHEAT||m==Material.CARROTS||m==Material.POTATOES
                ||m==Material.BEETROOTS||m==Material.SWEET_BERRY_BUSH;
    }
    private boolean accessEditable(Block b,Location entry,boolean fill){
        Location p=b.getLocation();World world=b.getWorld();
        if(Math.abs(b.getX()-entry.getBlockX())+Math.abs(b.getZ()-entry.getBlockZ())>7
                ||Math.abs(b.getY()-entry.getBlockY())>6||!mineEditAllowed(b)
                ||mine==null||mine.approachConstructionProtected(p)||accessCrop(b.getType())
                ||!world.getWorldBorder().isInside(p.clone().add(.5,.5,.5)))return false;
        Material mat=b.getType();
        if(fill?!mat.isAir():!SupplyPolicy.approachCutMaterial(mat.name()))return false;
        for(int[] d:new int[][]{{0,1,0},{0,2,0},{0,-1,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1}}){
            int x=b.getX()+d[0],y=b.getY()+d[1],z=b.getZ()+d[2];
            if(y<world.getMinHeight()||y>=world.getMaxHeight()||!world.isChunkLoaded(x>>4,z>>4))return false;
            Block n=world.getBlockAt(x,y,z);
            if(hazardous(n)||accessCrop(n.getType())||d[1]>0&&n.getType().hasGravity())return false;
            if(d[1]==1&&!fill&&!passable(n)&&!SupplyPolicy.approachCutMaterial(n.getType().name()))return false;
        }
        return true;
    }
    private boolean accessVirtualClear(World world,Cell cell,Location entry,Map<Cell,Boolean> edits){
        if(!world.isChunkLoaded(cell.x()>>4,cell.z()>>4))return false;
        Boolean edit=edits.get(cell);if(edit!=null)return !edit;
        Block block=world.getBlockAt(cell.x(),cell.y(),cell.z());
        if(passable(block))return true;
        if(!accessEditable(block,entry,false))return false;
        edits.put(cell,false);return true;
    }
    private List<AccessEdit> accessEdgeEdits(World world,Cell from,Cell to,Location entry,List<AccessEdit> previous){
        if(!world.isChunkLoaded(to.x()>>4,to.z()>>4)||Math.abs(to.y()-from.y())>1)return null;
        Map<Cell,Boolean> changes=new java.util.LinkedHashMap<>();
        for(AccessEdit e:previous)changes.put(e.block(),e.fill());
        Cell floor=new Cell(to.x(),to.y()-1,to.z());
        if(Boolean.FALSE.equals(changes.get(floor)))return null;
        Block footing=world.getBlockAt(floor.x(),floor.y(),floor.z());
        if(!Boolean.TRUE.equals(changes.get(floor))&&!solidFooting(footing)){
            if(!accessEditable(footing,entry,true))return null;
            Block below=footing.getRelative(0,-1,0);
            // A real, stable footing; no floating new pillar into a cave.
            if(!solidFooting(below)&&!(from.y()==to.y()&&solidFooting(world.getBlockAt(from.x(),from.y()-1,from.z()))))return null;
            changes.put(floor,true);
        }
        if(footing.getType().hasGravity()&&!solidFooting(footing.getRelative(0,-1,0)))return null;
        // Top-down clearance; the LOWER column needs one additional block
        // of headroom to make the step reversible in both directions.
        int clearance=to.y()<from.y()?3:2;
        for(int h=clearance-1;h>=0;h--)if(!accessVirtualClear(world,new Cell(to.x(),to.y()+h,to.z()),entry,changes))return null;
        if(to.y()>from.y()&&!accessVirtualClear(world,new Cell(from.x(),from.y()+2,from.z()),entry,changes))return null;
        if(changes.size()>10)return null;
        List<AccessEdit> result=new ArrayList<>();changes.forEach((c,f)->result.add(new AccessEdit(c,f)));
        return result;
    }
    private AccessPlan planMineAccess(Location here,Location entry){
        World world=here.getWorld();Cell goal=Cell.of(entry);
        long now=System.currentTimeMillis();accessStandRetry.values().removeIf(until->until<=now);
        java.util.PriorityQueue<AccessPlan> queue=new java.util.PriorityQueue<>(java.util.Comparator.comparingInt(AccessPlan::cost));
        Map<Cell,Integer> best=new HashMap<>();
        for(Location stand:projectStands(here)){
            Cell c=Cell.of(stand);
            if(stand.distanceSquared(entry)>8*8||c.y()<goal.y()||c.y()>goal.y()+5
                    ||accessStandRetry.containsKey(c)||!canStand(stand))continue;
            int cost=timberDistance(here,stand);
            queue.add(new AccessPlan(List.of(c),List.of(),cost));best.merge(c,cost,Math::min);
        }
        int scanned=0;
        while(!queue.isEmpty()&&scanned++<650){
            AccessPlan plan=queue.remove();Cell from=plan.path().getLast();
            if(from.equals(goal)&&plan.path().size()>1)return plan;
            if(plan.path().size()>=9)continue;
            for(int[] d:DIRECTIONS)for(int dy:new int[]{-1,0,1}){
                Cell q=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
                if(Math.abs(q.x()-goal.x())+Math.abs(q.z()-goal.z())>7||q.y()<goal.y()||q.y()>goal.y()+5
                        ||plan.path().stream().anyMatch(c->c.x()==q.x()&&c.z()==q.z()))continue;
                List<AccessEdit> edits=accessEdgeEdits(world,from,q,entry,plan.edits());
                if(edits==null)continue;
                int cost=plan.cost()+1+8*(edits.size()-plan.edits().size());
                if(cost>=best.getOrDefault(q,Integer.MAX_VALUE))continue;
                best.put(q,cost);
                List<Cell> path=new ArrayList<>(plan.path());path.add(q);
                queue.add(new AccessPlan(path,edits,cost));
            }
        }
        return null;
    }
    private void resetMineAccessPlan(String reason){
        mineAccessPlan=null;accessPlanIndex=0;accessEngineeringState=reason;
    }
    private boolean workMineAccess(Mannequin body,Location entry){
        Location here=body.getLocation();World world=here.getWorld();long now=System.currentTimeMillis();
        if(mineAccessPlan==null||!world.equals(mineAccessWorld)||!Cell.of(entry).equals(mineAccessTarget)||now>=mineAccessPlanUntil){
            if(mineAccessPlan!=null){accessStandRetry.put(mineAccessPlan.path().getFirst(),now+20000);resetMineAccessPlan("work window ended; selecting alternate staircase");}
            if(now<nextAccessEngineering)return false;
            nextAccessEngineering=now+2000;
            mineAccessPlan=planMineAccess(here,entry);
            if(mineAccessPlan==null){accessEngineeringState="no bounded staircase plan to existing entrance";return false;}
            mineAccessWorld=world;mineAccessTarget=Cell.of(entry);accessPlanIndex=0;mineAccessPlanUntil=now+120000;accessPlans++;
        }
        List<Cell> path=mineAccessPlan.path();
        Cell from=path.get(accessPlanIndex);
        if(!Cell.of(here).equals(from)){
            if(approachMineAccess(body,from.at(world))){accessEngineeringState="walking to committed staircase work cell";return true;}
            accessStandRetry.put(path.getFirst(),now+20000);resetMineAccessPlan("staircase work cell unreachable");return false;
        }
        if(moveCooldown>0)return true;
        if(!centered(here,from))return center(body,from);
        if(accessPlanIndex==path.size()-1){
            if(mine!=null)mine.rememberSurfaceApproach(entry,path.stream().map(c->c.at(world)).toList());
            accessVerified++;resetMineAccessPlan("reached original mine entrance by verified reversible staircase");
            setWorkState(accessEngineeringState);return true;
        }
        Cell to=path.get(accessPlanIndex+1);
        if(mineEdge(here,to.at(world))){
            if(mineReturnStep(body,to.at(world))){
                if(Cell.of(body.getLocation()).equals(to)){
                    accessPlanIndex++;
                    if(mine!=null)mine.rememberSurfaceApproach(entry,path.subList(0,accessPlanIndex+1).stream().map(c->c.at(world)).toList());
                }
                accessEngineeringState="traversing verified engineered mine approach";return true;
            }
            return false;
        }
        List<AccessEdit> edits=accessEdgeEdits(world,from,to,entry,List.of());
        if(edits==null||edits.isEmpty()){
            accessStandRetry.put(path.getFirst(),now+20000);resetMineAccessPlan("staircase geometry changed; replanning");return false;
        }
        if(!mineBudgetAvailable()){accessEngineeringState="waiting for safe edit budget";return true;}
        // Execute a visible required cut before placing a new floor block.
        List<AccessEdit> ordered=new ArrayList<>(edits);
        ordered.sort(java.util.Comparator.comparing(AccessEdit::fill).thenComparingInt(e->-e.block().y()));
        for(AccessEdit e:ordered){
            Cell c=e.block();Block block=world.getBlockAt(c.x(),c.y(),c.z());
            if(!accessEditable(block,entry,e.fill())||!landscapeVisible(body.getEyeLocation(),block,e.fill()))continue;
            BoundingBox area=new BoundingBox(c.x(),c.y(),c.z(),c.x()+1,c.y()+1,c.z()+1);
            if(body.getBoundingBox().overlaps(area)||world.getNearbyEntities(area).stream().anyMatch(entity->entity instanceof LivingEntity))continue;
            if(e.fill()){
                Material material=trailBag.count(Material.COBBLESTONE)>0?Material.COBBLESTONE:
                        trailBag.count(Material.COBBLED_DEEPSLATE)>0?Material.COBBLED_DEEPSLATE:null;
                if(material==null||!trailBag.consumePlain(material,1))continue;
                block.setType(material,false);accessFills++;stepsBuilt++;
            }else{
                Material material=block.getType();
                Material tool=SupplyPolicy.approachStone(material.name())?pickFor(material):CraftingBrain.bestTool(trailBag,"SHOVEL");
                if(tool==null)continue;
                if(!trailBag.useToolAll(tool,new ArrayList<>(block.getDrops(trailBag.tool(tool)))))continue;
                block.setType(Material.AIR,true);accessCuts++;toolPathCuts++;
            }
            body.swingMainHand();countMineEdit();groundsEdited(block);
            accessEngineeringState=(e.fill()?"building supported mine step ":"clearing staircase headroom ")+c.x()+","+c.y()+","+c.z();
            setWorkState(accessEngineeringState);return true;
        }
        accessStandRetry.put(path.getFirst(),now+20000);resetMineAccessPlan("planned edit not safely visible or tool unavailable");return false;
    }
    boolean repairSupplyCommute(Mannequin body,Location site,Location entry){
        Location here=body.getLocation();World world=here.getWorld();
        if(site==null||entry==null||!world.equals(site.getWorld())||!world.equals(entry.getWorld())
                ||here.distanceSquared(site)>24*24||entry.distanceSquared(site)>24*24
                ||world.isThundering()||duskWindow(world.getTime())||!canStand(here))return false;
        // The active construction plan owns its cooldown; do not restart
        // generic landscaping between two staircase edits.
        if(mineAccessPlan!=null&&mineAccessTarget.equals(Cell.of(entry))&&workMineAccess(body,entry))return true;
        if(clock<nextSupplyAccessProbe)return false;
        nextSupplyAccessProbe=clock+20;
        if(!world.isChunkLoaded(entry.getBlockX()>>4,entry.getBlockZ()>>4))return false;
        if(mineCommuteDistance(here,entry)!=Integer.MAX_VALUE&&approachMineAccess(body,entry)){
            nextSupplyAccessProbe=clock+1;minePreparationState="following verified reversible entrance approach";return true;
        }
        if(mine!=null&&mine.isMainEntrance(site,entry)&&canStand(entry)&&workMineAccess(body,entry))return true;
        Location toward=localDirection(here,entry);
        if(mineBudgetAvailable()&&startTerrainLink(body,entry,false)){
            terrainLinkMineAccess=!terrainLink.isEmpty();minePreparationState="building reversible supply approach";return true;
        }
        if(mineBudgetAvailable()&&(beginTrail(body,toward,false,false,true)||buildSupport(body,toward,false))){
            minePreparationState="opening bounded access toward supply entrance";return true;
        }
        // Move to a reachable, closer work position rather than retrying the
        // same failed route from the house. Re-evaluate the actual terrain there.
        Location best=null;double score=Double.POSITIVE_INFINITY;
        for(Location stand:projectStands(here)){
            if(stand.distanceSquared(site)>24*24||targetDeferred(stand,false)
                    ||!SupplyPolicy.accessImproves(here.distance(entry),stand.distance(entry)))continue;
            double value=stand.distance(entry)+timberDistance(here,stand)*.12;
            if(value<score){score=value;best=stand;}
        }
        if(best!=null&&approachMineAccess(body,best)){
            nextSupplyAccessProbe=clock+1;minePreparationState="walking to closer supply access work position";return true;
        }
        minePreparationState="no safe directed supply access edit or stand";return false;
    }
    private boolean prepareMineCommute(Mannequin body,Location site,Backpack bag){
        if(clock<nextCommuteProbe)return false;
        nextCommuteProbe=clock+12;
        Location entry=mine.entrance(site),here=body.getLocation();
        if(entry==null||entry.distanceSquared(site)>24*24)return false;
        buildTimberGraph(site);Node end=timberGraph.get(Cell.of(entry));
        if(end==null)end=mineCommuteNode(site,entry);
        if(end==null){
            minePreparationState="no verified reversible mine commute; checking local access construction";
            return repairSupplyCommute(body,site,entry);
        }
        // Do not spend the expedition's light reserve on optional road work.
        if(!mine.canSpareTorch(bag)){minePreparationState="verified commute; preserving expedition torches";return false;}
        List<Cell> path=unwind(end);
        for(Cell cell:path){
            Location target=cell.at(here.getWorld());Block block=target.getBlock();
            if(block.getLightFromBlocks()>=8)continue;
            // A door or occupied walking cell may need an adjacent light.
            if(!torchPosition(block)||isHomeDoorCell(target)||!canStand(target)){
                Block alternate=null;
                for(int[] d:DIRECTIONS){Location p=target.clone().add(d[0],0,d[1]);
                    if(!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)||!canStand(p)||isHomeDoorCell(p)||protectedGround(p))continue;
                    if(torchPosition(p.getBlock())){alternate=p.getBlock();break;}}
                if(alternate==null){minePreparationState="dark commute cell has no suitable light position";continue;}
                block=alternate;target=block.getLocation().add(.5,0,.5);
            }
            if(placeWorkTorch(body,bag,block)){
                mineRouteLights++;minePreparationState="lighting daytime mine commute";setWorkState(minePreparationState);return true;
            }
            Location best=null;int length=Integer.MAX_VALUE;
            for(int[] d:DIRECTIONS)for(int dy=-1;dy<=1;dy++){
                Location stand=target.clone().add(d[0],dy,d[1]);
                if(!canStand(stand)||!repairStandSafe(stand,block)||!torchVisible(stand.clone().add(0,1.62,0),block))continue;
                int n=timberDistance(here,stand);if(n<length&&here.distanceSquared(stand)>.12){best=stand;length=n;}
            }
            if(best!=null&&approachSupply(body,best)){nextCommuteProbe=clock+1;minePreparationState="walking to light mine commute";return true;}
            minePreparationState="dark commute cell not accessible";return false;
        }
        // Upgrade only the actual reversible dry commute; never pave crops,
        // foundations, the shaft floor, or a speculative straight line.
        Material paving=bag.count(Material.COBBLED_DEEPSLATE)>16?Material.COBBLED_DEEPSLATE:
                bag.count(Material.COBBLESTONE)>16?Material.COBBLESTONE:null;
        if(paving!=null&&bag.foodReserve()>=40){
            for(Cell cell:path){
                Location p=cell.at(here.getWorld());
                if(!canStand(p)||protectedGround(p)||farmArea(p,site)||mine.protectRoute(p))continue;
                Block floor=p.getBlock().getRelative(0,-1,0);Material m=floor.getType();
                if(m!=Material.GRASS_BLOCK&&m!=Material.DIRT&&m!=Material.COARSE_DIRT&&!(m==Material.SAND&&stableSandSupport(floor)))continue;
                if(linkProtected(floor)||!p.getBlock().getType().isAir())continue;
                if(here.distanceSquared(p)>.12){
                    if(approachProject(body,p)){minePreparationState="walking to pave verified mine commute";setWorkState(minePreparationState);return true;}
                    continue;
                }
                BoundingBox area=new BoundingBox(floor.getX(),floor.getY(),floor.getZ(),floor.getX()+1,floor.getY()+2,floor.getZ()+1);
                boolean occupied=false;
                for(var e:body.getNearbyEntities(3,3,3))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(area))occupied=true;
                if(occupied||!bag.craft(Map.of(paving,1),new ItemStack(m==Material.GRASS_BLOCK?Material.DIRT:m,1)))continue;
                floor.setType(paving,false);groundsEdited(floor);penTerrainChanged();mineRoutePaved++;pavedCells++;
                body.swingMainHand();minePreparationState="paved verified mine commute";setWorkState(minePreparationState);return true;
            }
        }
        minePreparationState=path.stream().allMatch(c->c.at(here.getWorld()).getBlock().getLightFromBlocks()>=8)?"mine commute illuminated":"mine commute still has dark cells";return false;
    }
    // Never initiate a night commute across unlit land or water.
    private boolean followLitMineRoute(Mannequin body,Location entrance){
        Location here=body.getLocation();World world=here.getWorld();Cell from=Cell.of(here),target=Cell.of(entrance);
        if(!canStand(from.at(world))||here.distanceSquared(entrance)>24*24)return false;
        if(!centered(here,from))return center(body,from);
        if(litMineRoute.isEmpty()){
            ArrayDeque<Node> pending=new ArrayDeque<>();java.util.HashSet<Cell> seen=new java.util.HashSet<>();
            pending.add(new Node(from,null,0,0));seen.add(from);int scanned=0;
            while(!pending.isEmpty()&&scanned++<1600){
                Node n=pending.removeFirst();
                if(n.cell().equals(target)){litMineRoute.addAll(unwind(n));break;}
                if(n.cost()>=48)continue;
                for(Cell q:neighbors(world,n.cell())){
                    Location pos=q.at(world);
                    if(!canStand(pos)||pos.getBlock().getLightFromBlocks()<8||!legal(world,q,n.cell())||!legal(world,n.cell(),q)||!progressEdge(world,n.cell(),q)||!seen.add(q))continue;
                    pending.addLast(new Node(q,n,n.cost()+1,0));
                }
            }
        }
        Cell next=litMineRoute.peekFirst();
        if(next==null||!canStand(next.at(world))||next.at(world).getBlock().getLightFromBlocks()<8
                ||!legal(world,from,next)||!legal(world,next,from)||!move(body,from,next,"walking to lit mine")){
            litMineRoute.clear();return false;
        }
        litMineRoute.removeFirst();return true;
    }
    private boolean restAtHome(Mannequin entity,Location shelter){
        if(shelter==null||!entity.getWorld().equals(shelter.getWorld()))return false;
        if(entity.getLocation().distanceSquared(shelter)<.12 && canStand(shelter)){
            clearRoute();state="resting at home";return true;
        }
        if(approach(entity,shelter)){state="returning home for the night";return true;}
        return false;
    }

    private void evade(Mannequin entity, Location threat,Location avoidHome) {
        state = "running from danger";
        // React promptly even if a normal walking step was still cooling down.
        if(!swimming&&!climbing&&moveCooldown>2)moveCooldown=2;
        if (moveCooldown > 0 || clock<blockedEscapeUntil) return;
        Location here = entity.getLocation();
        Cell from = Cell.of(here);
        if (!centered(here, from)) { center(entity, from); return; }
        // Bounded three-step lookahead: a lateral step can escape a wall or dead end.
        // Never take a first step substantially closer to a threat.
        Cell best=null,fallback=null;
        double startDistance=here.distanceSquared(threat),bestScore=-Double.MAX_VALUE,fallbackScore=-Double.MAX_VALUE;
        for(Cell first:neighbors(here.getWorld(),from)){
            double d=first.at(here.getWorld()).distanceSquared(threat);
            double far=d;
            for(Cell second:neighbors(here.getWorld(),first)){
                if(second.equals(from))continue;
                far=Math.max(far,second.at(here.getWorld()).distanceSquared(threat));
                for(Cell third:neighbors(here.getWorld(),second)){
                    if(third.equals(first)||third.equals(from))continue;
                    far=Math.max(far,third.at(here.getWorld()).distanceSquared(threat));
                }
            }
            double score=far+0.5*d-0.8*Math.min(20,visits.getOrDefault(first,0));
            // Escape the creeper first, but prefer steps away from our doorway.
            if(avoidHome!=null&&avoidHome.getWorld().equals(here.getWorld())&&here.distanceSquared(avoidHome)<196){
                double away=first.at(here.getWorld()).distanceSquared(avoidHome)-here.distanceSquared(avoidHome);
                score+=Math.max(-18,Math.min(18,away))*2;
            }
            if(d+1>=startDistance&&score>bestScore){bestScore=score;best=first;}
            if(far>startDistance+1&&d+4>=startDistance&&score>fallbackScore){fallbackScore=score;fallback=first;}
        }
        if(best==null)best=fallback;
        if(best==null||!move(entity,from,best,"running from danger")){
            state="danger: no safe step";blockedEscapeUntil=clock+5;
        }else escapeSteps++;
    }

    void setWorkState(String state) { this.state = state; }

    boolean inWorkArea(Location location) {
        return contains(location) && (!homeEmergency||shelterSite==null||location.distanceSquared(shelterSite)<=32*32) && location.getBlockY() >= location.getWorld().getMinHeight()
                && location.getBlockY() < location.getWorld().getMaxHeight();
    }

    // Visiting another island must never invoke terrain editing or wet fallback paths.
    void rememberCoastalPoint(Location location,boolean structure){if(resourceMemory!=null)resourceMemory.rememberCoast(location,structure);}

    boolean publicRailCell(Location p){
        if(!canStand(p)||protectedGround(p)||farmArea(p,shelterSite)||estateReserved(p)
                ||pirateLedger!=null&&pirateLedger.secrets.railExcluded(p))return false;
        Material m=p.getBlock().getType();
        return m.isAir()||m==Material.RAIL;
    }
    boolean dryVisitReachable(Location from,Location target){
        if(from==null||target==null||!from.getWorld().equals(target.getWorld())||!canStand(from)||!canStand(target))return false;
        World world=from.getWorld();Cell cursor=Cell.of(from),goal=Cell.of(target);
        java.util.Set<Cell> seen=new java.util.HashSet<>();seen.add(cursor);
        // The general planner can return a partial approach. Only accept an actual
        // complete, reversible dry connection, including across bounded segments.
        for(int segment=0;segment<3&&!cursor.equals(goal);segment++){
            List<Cell> path=plan(world,cursor,target,false);
            if(path.isEmpty())return false;
            for(Cell next:path){
                if(!canStand(next.at(world))||!legal(world,cursor,next)||!legal(world,next,cursor)||!seen.add(next))return false;
                cursor=next;
            }
        }
        return cursor.equals(goal);
    }
    boolean visitWalk(Mannequin body,Location target){
        Location here=body.getLocation();
        if(!here.getWorld().equals(target.getWorld())||!canStand(target)||!canStand(here))return false;
        if(moveCooldown>0||motion!=null)return true;
        Cell from=Cell.of(here);
        if(!centered(here,from))return center(body,from);
        if(from.equals(Cell.of(target)))return false;
        Cell key=Cell.of(target);
        if(!key.equals(marineWalkTarget)||marineWalkRoute.isEmpty()||!legal(here.getWorld(),from,marineWalkRoute.peekFirst())){
            marineWalkRoute.clear();marineWalkTarget=key;
            List<Cell> path=plan(here.getWorld(),from,target,false);
            if(path.isEmpty()||path.stream().anyMatch(c->!canStand(c.at(here.getWorld()))))return false;
            marineWalkRoute.addAll(path);
        }
        Cell next=marineWalkRoute.removeFirst();
        if(!canStand(next.at(here.getWorld()))||!move(body,from,next,"walking on a coastal visit")){marineWalkRoute.clear();return false;}
        return true;
    }

    boolean approach(Mannequin entity, Location target) { return approach(entity, target, false); }
    boolean approachWood(Mannequin entity, Location target) { return approach(entity, target, true); }

    private boolean approach(Mannequin entity, Location target, boolean wood) {
        Location here = entity.getLocation();
        if (!here.getWorld().equals(target.getWorld())) return false;
        state = wood ? "approaching wood" : "walking to build site";
        Cell from = Cell.of(here);
        if (centered(here,from) && goal(here.getWorld(),from,target,wood)){clearRoute();return false;}
        Cell key=Cell.of(target);
        blockedGoals.entrySet().removeIf(e->e.getValue()<=clock);
        if(blockedGoals.containsKey(key)||targetDeferred(target,wood))return false;
        if(moveCooldown>0)return true;
        if (!centered(here, from)) return center(entity, from);
        if(!key.equals(trackedGoal)||trackedWood!=wood){trackedGoal=key;trackedWood=wood;routeHistory.clear();bestTargetDistance=heuristic(from,target);stepsWithoutProgress=0;}
        double remaining=heuristic(from,target);
        if(remaining+.25<bestTargetDistance){bestTargetDistance=remaining;stepsWithoutProgress=0;}
        if(stepsWithoutProgress>=24){rejectTarget(target,wood);state="route made no progress";return false;}
        long repeats=routeHistory.stream().filter(from::equals).count();
        if(repeats>=3){
            List<Cell> known=rememberedRoute(here,target);
            if(!known.isEmpty()){
                clearRoute();route.addAll(known);routeTarget=target.clone();routeWood=wood;routeHistory.clear();
                Cell next=route.removeFirst();if(move(entity,from,next,"following remembered path"))return true;
                clearRoute();
            }
            if(!treeApproach&&(beginTrail(entity,target,wood)||buildSupport(entity,target,wood))){routeHistory.clear();return true;}
            blockedCount++;rejectTarget(target,wood);state="route loop rejected";return false;
        }
        if (routeTarget == null || !routeTarget.equals(target) || routeWood != wood) clearRoute();
        if (route.isEmpty() || !legal(here.getWorld(), from, route.peekFirst())||!progressEdge(here.getWorld(),from,route.peekFirst())) {
            clearRoute();
            route.addAll(plan(here.getWorld(), from, target, wood));
            routeTarget = target.clone();
            routeWood = wood;
        }
        if(route.isEmpty())route.addAll(rememberedRoute(here,target));
        if (route.isEmpty()) {
            if(!treeApproach&&(beginTrail(entity,target,wood)||buildSupport(entity,target,wood)))return true;
            rejectTarget(target,wood);return false;
        }
        Cell next = route.removeFirst();
        if (forestTrip&&treeApproach&&(!canStand(next.at(here.getWorld()))||!legal(here.getWorld(),next,from))){clearRoute();return false;}
        if (move(entity, from, next, state)) {
            if(routeHistory.size()>=24)routeHistory.removeFirst();
            routeHistory.addLast(from);stepsWithoutProgress++;return true;
        }
        clearRoute();
        return false;
    }

    private List<Cell> plan(World world, Cell start, Location target, boolean wood) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(n -> n.cost()+n.estimate()));
        Map<Cell,Integer> costs = new HashMap<>();
        Node root = new Node(start, null, 0, heuristic(start,target));
        Node best = root;
        costs.put(start,0);
        open.add(root);
        for (int visited=0; visited<SEARCH_BUDGET && !open.isEmpty();) {
            Node n = open.poll();
            if (n.cost() != costs.getOrDefault(n.cell(),Integer.MAX_VALUE)) continue;
            visited++;
            if (goal(world,n.cell(),target,wood)) return unwind(n);
            if (canStand(n.cell().at(world)) && n.estimate() < best.estimate()) best=n;
            for (Cell next : neighbors(world,n.cell())) {
                if(!progressEdge(world,n.cell(),next))continue;
                if(forestTrip&&treeApproach&&(!canStand(next.at(world))||!legal(world,next,n.cell())))continue;
                if (Math.abs(next.x()-start.x())>LOOKAHEAD || Math.abs(next.z()-start.z())>LOOKAHEAD) continue;
                int cost=n.cost()+(canSwim(next.at(world))?3:1);
                if (cost>=costs.getOrDefault(next,Integer.MAX_VALUE)) continue;
                costs.put(next,cost);
                open.add(new Node(next,n,cost,heuristic(next,target)));
            }
        }
        // A distant destination is approached in local segments, with replanning.
        return dryEnded(world,unwind(best));
    }

    private static List<Cell> unwind(Node n) {
        List<Cell> result = new ArrayList<>();
        while (n.parent()!=null) { result.add(n.cell()); n=n.parent(); }
        Collections.reverse(result);
        return result;
    }

    private static double heuristic(Cell c, Location target) {
        return Math.abs(c.x()+.5-target.getX()) + Math.abs(c.z()+.5-target.getZ())
                + Math.abs(c.y()-target.getBlockY())*.5;
    }

    private boolean goal(World world, Cell c, Location target, boolean wood) {
        if (!wood) return c.equals(Cell.of(target))&&canStand(c.at(world));
        // Wood and other block work must occur from land.
        if(!canStand(c.at(world)))return false;
        Location eye = c.at(world).add(0,1.62,0);
        Vector delta = target.toVector().subtract(eye.toVector());
        double distance = delta.length();
        if (distance<.01 || distance>2.65 || target.getBlockY()<c.y()-1) return false;
        if(target.getBlockX()==c.x()&&target.getBlockZ()==c.z()&&target.getBlockY()==c.y()-1)return false;
        int minX=Math.min(c.x(),target.getBlockX())>>4, maxX=Math.max(c.x(),target.getBlockX())>>4;
        int minZ=Math.min(c.z(),target.getBlockZ())>>4, maxZ=Math.max(c.z(),target.getBlockZ())>>4;
        for (int x=minX;x<=maxX;x++) for (int z=minZ;z<=maxZ;z++)
            if (!world.isChunkLoaded(x,z)) return false;
        var hit=world.rayTraceBlocks(eye,delta.normalize(),distance,FluidCollisionMode.NEVER,true);
        return hit!=null && hit.getHitBlock()!=null && hit.getHitBlock().getLocation().equals(target.getBlock().getLocation());
    }

    private List<Cell> neighbors(World w, Cell from) {
        List<Cell> result=new ArrayList<>(22);
        if(canClimb(from.at(w))||canSwim(from.at(w)))for(int dy:new int[]{1,-1}){
            Cell to=new Cell(from.x(),from.y()+dy,from.z());
            if(legal(w,from,to))result.add(to);
        }
        for (int[] d:DIRECTIONS) {
            for (int dy:HEIGHTS) {
                Cell to=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
                if (legal(w,from,to)) result.add(to);
            }
        }
        return result;
    }

    // Do not discard another legal shore height merely because the first
    // candidate in that horizontal direction happens to be water.
    private List<Cell> shoreNeighbors(World w,Cell from){
        List<Cell> out=new ArrayList<>(20);
        for(int[] d:DIRECTIONS)for(int dy:HEIGHTS){
            Cell to=new Cell(from.x()+d[0],from.y()+dy,from.z()+d[1]);
            if(legal(w,from,to))out.add(to);
        }
        return out;
    }

    private boolean leaveWater(Mannequin body){
        Location here=body.getLocation();World w=here.getWorld();
        Cell from=Cell.of(here);
        if(!centered(here,from)||!canSwim(here))return false;
        Cell best=null;double score=Double.POSITIVE_INFINITY;
        for(Cell to:shoreNeighbors(w,from)){
            if(!canStand(to.at(w)))continue;
            double s=Math.abs(to.y()-from.y())+Math.min(5,visits.getOrDefault(to,0))*.1;
            if(shelterSite!=null&&w.equals(shelterSite.getWorld())&&(homeEmergency||w.getTime()>=12000&&w.getTime()<23000))s+=homeMetric(to)*.4;
            if(s<score){score=s;best=to;}
        }
        if(best==null||!move(body,from,best,"escaping water or cliff"))return false;
        waterState="reached nearby shore";state="reached shore";nextCrossing=clock+900;
        return true;
    }

    private boolean legal(World w, Cell from, Cell to) {
        int horizontal=Math.abs(from.x()-to.x())+Math.abs(from.z()-to.z());
        int dy=to.y()-from.y();
        if(horizontal==0){
            if(Math.abs(dy)!=1)return false;
            Location a=from.at(w),b=to.at(w);
            // Only adjacent vertical moves on verified attached vines/ladder,
            // or gripping a vine immediately above the water surface.
            return (canClimb(a)&&canClimb(b))
                    ||(dy==1&&canSwim(a)&&canClimb(b))
                    ||(dy==-1&&canClimb(a)&&canSwim(b));
        }
        if(horizontal!=1||dy>1||dy< -3||!canTravel(to.at(w)))return false;
        if(dy< -1)return safeDrop(w,from,to);
        // Wet-to-grip and grip-to-wet are legal when the existing headroom
        // checks below pass. Both endpoints still require validated cells.
        boolean wetFrom=canSwim(from.at(w)),wetTo=canSwim(to.at(w));
        if(wetFrom||wetTo){
            if(wetFrom&&wetTo)return from.y()==to.y();
            // A shore step may differ by one block, but its head path must be clear.
            if(to.y()>from.y())return clearColumn(w,from.x(),from.y()+1,from.z());
            if(to.y()<from.y())return clearColumn(w,to.x(),from.y(),to.z());
            return true;
        }
        // A one-block rise needs overhead clearance at takeoff. A drop needs
        // clearance above the landing; the destination must have a solid floor.
        if (to.y()>from.y()) return clearColumn(w,from.x(),from.y()+1,from.z());
        if (to.y()<from.y()) return clearColumn(w,to.x(),from.y(),to.z());
        return true;
    }

    // A short controlled descent, never a jump off an unchecked cliff.
    // Move sideways through clear space, then down a clear landing column.
    private boolean deadEndDrop(World w,Cell from,Cell to){
        return from.y()-to.y()>=2&&canStand(to.at(w))&&neighbors(w,to).isEmpty();
    }

    private boolean safeDrop(World w,Cell from,Cell to){
        int drop=from.y()-to.y();
        boolean wet=canSwim(to.at(w));
        if(drop<2||drop>3||!landOrClimb(from.at(w))||(!canStand(to.at(w))&&!wet))return false;
        if(!w.isChunkLoaded(to.x()>>4,to.z()>>4))return false;
        for(int y=to.y()+(wet?1:0);y<=from.y()+1;y++){
            if(y>=w.getMaxHeight()||y<w.getMinHeight())return false;
            Block block=w.getBlockAt(to.x(),y,to.z());
            // Do not descend through a closed door/gate or a liquid column.
            if(!block.isPassable()||hazardous(block))return false;
        }
        return true;
    }

    private String localGeometry(Location p){
        World w=p.getWorld();Cell c=Cell.of(p);Location grid=c.at(w);
        if(c.y()<=w.getMinHeight()||c.y()+1>=w.getMaxHeight()||!w.isChunkLoaded(c.x()>>4,c.z()>>4))return "geometry unavailable";
        int dry=0,grip=0,wet=0;
        for(Cell next:neighbors(w,c)){
            Location q=next.at(w);
            if(canStand(q))dry++;
            else if(canClimb(q))grip++;
            else if(canSwim(q))wet++;
        }
        return "Feet: "+w.getBlockAt(c.x(),c.y(),c.z()).getType()
                +" | Below: "+w.getBlockAt(c.x(),c.y()-1,c.z()).getType()
                +" | Head: "+w.getBlockAt(c.x(),c.y()+1,c.z()).getType()
                +" | Grid: "+(canStand(grid)?"land":canClimb(grid)?"grip":canSwim(grid)?"water":"invalid")
                +" | Exits dry/grip/water: "+dry+"/"+grip+"/"+wet;
    }

    private boolean clearColumn(World w,int x,int y,int z) {
        if (y<w.getMinHeight() || y+1>=w.getMaxHeight() || !w.isChunkLoaded(x>>4,z>>4)) return false;
        return passable(w.getBlockAt(x,y,z)) && passable(w.getBlockAt(x,y+1,z));
    }

    private boolean centered(Location p,Cell c) {
        return Math.abs(p.getX()-c.x()-.5)<.01 && Math.abs(p.getZ()-c.z()-.5)<.01
                && Math.abs(p.getY()-c.y())<.01;
    }

    private boolean center(Mannequin entity,Cell cell) {
        Location here=entity.getLocation();
        Location next=cell.at(here.getWorld());
        next.setYaw(here.getYaw());
        if (!canTravel(next) || (!canTravel(here)&&!touchesWater(here))) return false;
        if(isHomeDoorCell(next)&&!openHomeDoor())return false;
        if(!openGardenGate(next))return false;
        if(!entity.teleport(next))return false;
        if(mineAccessMove)entity.setVelocity(new Vector(0,0,0));
        swimming=canSwim(next);climbing=canClimb(next)&&!canStand(next);entity.setGravity(!swimming&&!climbing);
        moveCooldown=4;
        return true;
    }

    private boolean move(Mannequin entity,Cell from,Cell to,String action) {
        World w=entity.getWorld();
        if (!legal(w,from,to)){noteHomeReject(w,from,to,"illegal geometry");return false;}
        if(burialOrigin!=null&&!BurialRecovery.allowsStep(from.y(),to.y(),burialVerifiedMove||action.equals("walking verified cave return"),
                action.equals("running from danger")||touchesWater(entity.getLocation()))){
            burialDescentBlocks++;return false;
        }
        if(terrain!=null&&canStand(from.at(w))&&canSwim(to.at(w))&&terrain.waterTrap(to.at(w))&&!action.equals("escaping water or cliff")&&!action.equals("running from danger"))return false;
        if(!action.equals("walking verified cave return")&&!action.equals("escaping dry trap")&&!action.equals("escaping water or cliff")&&!action.equals("running from danger")){
            if(deadEndDrop(w,from,to)){avoidedDeadEnds++;noteHomeReject(w,from,to,"dead end drop");return false;}
            if(pocketEntryBlocked(from,to)){pocketReturnsPrevented++;noteHomeReject(w,from,to,"pocket entry");return false;}
        }
        Location next=to.at(w);
        next.setYaw(from.x()==to.x()&&from.z()==to.z()?entity.getLocation().getYaw():(float)Math.toDegrees(Math.atan2(from.x()-to.x(),to.z()-from.z())));
        if (isHomeDoorCell(to.at(w)) && !openHomeDoor()){noteHomeReject(w,from,to,"home door");return false;}
        if (isHomeDoorCell(from.at(w)) && !openHomeDoor()){noteHomeReject(w,from,to,"home door");return false;}
        if(!openGardenGate(from.at(w))||!openGardenGate(next)){noteHomeReject(w,from,to,"garden gate");return false;}
        boolean wet=canSwim(next),wasWet=canSwim(from.at(w));
        boolean grip=canClimb(next)&&!canStand(next),wasGrip=canClimb(from.at(w))&&!canStand(from.at(w));
        boolean vertical=from.x()==to.x()&&from.z()==to.z();
        Location here=entity.getLocation();
        boolean smooth=!mineAccessMove&&!wet&&!wasWet&&!grip&&!wasGrip&&!vertical&&from.y()==to.y()
                &&centered(here,from)&&canStand(here)&&canStand(next)
                &&!isHomeDoorCell(here)&&!isHomeDoorCell(next)
                &&!managedGardenGate(here.getBlock())&&!managedGardenGate(next.getBlock())
                &&!action.equals("building path")&&!action.equals("crossing water")&&!action.equals("climbing route")&&!action.equals("escaping water or cliff");
        if(smooth){
            int ticks=action.equals("running from danger")?4:6;
            motion=new Motion(from,to,here.clone(),next.clone(),action,ticks,0);
            state=action;moveCooldown=0;return true;
        }
        if(wet||grip)entity.setGravity(false);
        if (!entity.teleport(next)){entity.setGravity(!wasWet&&!wasGrip);return false;}
        if(mineAccessMove||wet||wasWet)entity.setVelocity(new Vector(0,0,0));
        finishMove(entity,from,to,action,false);return true;
    }

    // Only the animation advances each server tick. The AI stays on the
    // integer navigation grid and cannot start another step mid-animation.
    void advanceMotion(Mannequin body){
        if(marine.atSea())return;
        if(checkPhysics(body))return;
        Motion m=motion;if(m==null)return;
        double previous=(double)m.elapsed()/m.ticks(),fraction=(double)(m.elapsed()+1)/m.ticks();
        Location here=body.getLocation();
        Location expected=interpolated(m,previous),next=interpolated(m,fraction);
        if(!here.getWorld().equals(expected.getWorld())||here.distanceSquared(expected)>.04){
            abortMotion(body,m,false);return;
        }
        if(!canStand(next)||("external navigation step".equals(m.action())
                ?!coreNavigationEdge(here.getWorld(),m.from(),m.to())
                :!legal(here.getWorld(),m.from(),m.to()))||!body.teleport(next)){
            noteHomeReject(here.getWorld(),m.from(),m.to(),"interrupted geometry or movement");
            abortMotion(body,m,true);return;
        }
        if(m.elapsed()+1>=m.ticks()){
            motion=null;
            if("external navigation step".equals(m.action())){
                // Only physical accounting; Core owns route memory and outcomes.
                travelEffort+=.0035;
                idleSince=0;
                swimming=false;climbing=false;body.setGravity(true);
                state="external navigation arrived";moveCooldown=0;
            }else finishMove(body,m.from(),m.to(),m.action(),true);
        }else motion=new Motion(m.from(),m.to(),m.start(),m.end(),m.action(),m.ticks(),m.elapsed()+1);
    }

    private Location interpolated(Motion m,double fraction){
        Location p=m.start().clone();
        p.setX(p.getX()+(m.end().getX()-p.getX())*fraction);
        p.setZ(p.getZ()+(m.end().getZ()-p.getZ())*fraction);
        p.setYaw(m.end().getYaw());p.setPitch(m.end().getPitch());
        return p;
    }

    private void abortMotion(Mannequin body,Motion m,boolean correct){
        if(DIRECTOR_SURVEY_ACTION.equals(m.action()))clearDirectorSurvey(true);
        motion=null;clearRoute();cancelSurvey("movement interrupted");explorationRoute.clear();climbRoute.clear();crossing.clear();rescueRoute.clear();dropFocus();
        if(correct&&body.getWorld().equals(m.start().getWorld())&&canStand(m.start()))body.teleport(m.start());
        state="movement interrupted";moveCooldown=1;
    }

    private void finishMove(Mannequin entity,Cell from,Cell to,String action,boolean smooth){
        World w=entity.getWorld();Location next=to.at(w);
        boolean wet=canSwim(next),wasWet=canSwim(from.at(w));
        boolean grip=canClimb(next)&&!canStand(next),wasGrip=canClimb(from.at(w))&&!canStand(from.at(w));
        boolean vertical=from.x()==to.x()&&from.z()==to.z();
        idleSince=0;
        travelEffort+=action.equals("running from danger")?.007:wet||grip||vertical?.006:.0035;
        swimming=wet;climbing=grip;entity.setGravity(!wet&&!grip);
        if(!wasWet&&!wasGrip&&(wet||grip)&&canStand(from.at(w))){
            currentEntry=new Entry(from,to);
            if(wet&&engineering!=null&&shelterSite!=null&&from.at(w).distanceSquared(shelterSite)<=18*18)engineering.record(from.at(w));
        }
        else if(!wet&&!grip&&canStand(next)){
            if(currentEntry!=null&&to.equals(currentEntry.land())&&wasWet)deferFailedEntry();
            currentEntry=null;
        }
        if((wasWet&&grip)||(wasGrip&&wet))mixedTransitions++;
        if(from.y()-to.y()>=2&&safeDrop(w,from,to))safeDrops++;
        if(grip||vertical)climbSteps++;
        if(wasGrip&&!grip&&canStand(next))climbExits++;
        if(wet){waterSteps++;waterState="swimming";rememberWaterStep(to);}
        else if(wasWet){shoreExits++;waterState="reached shore";}
        if(!wet&&!grip&&canStand(next)&&!waterGuideVisits.isEmpty()){
            waterGuideVisits.clear();waterGuideTarget=null;nextWaterGuide=0;waterGuideState="reached dry land";
        }
        closeHomeDoor(entity);
        closeGardenGate(entity);
        if(directorRequest!=null&&!DIRECTOR_SURVEY_ACTION.equals(action))clearDirectorSurvey(true);
        if(DIRECTOR_SURVEY_ACTION.equals(action)&&directorPlanner!=null)
            surveyReturn.addFirst(from);
        if(SURVEY_RETURN.equals(action)&&to.equals(surveyReturn.peekFirst())){
            surveyReturn.removeFirst();
            if(surveyReturn.isEmpty())verifiedReturns++;
        }
        boolean discovered=unexplored(to,w)&&!wet;
        if(discovered)newCells++;
        if(DIRECTOR_SURVEY_ACTION.equals(action)&&directorRequest!=null&&to.equals(directorTarget)){
            if(directorPlanner!=null)directorPlanner.explorationResult(directorRequest,discovered);
            clearDirectorSurvey(false);
        }
        if(terrain!=null&&!wet&&!wasWet&&landOrClimb(from.at(w))&&landOrClimb(to.at(w)))terrain.record(from.at(w),to.at(w));
        recordForestFootstep(w,from,to);
        if(mine!=null&&!from.equals(to))mine.noteMineMove(shelterSite,from.at(w),to.at(w),action);
        if(homeTravelArea(w,from)&&homeTravelArea(w,to))homeTravel.move(from,to,action);
        else homeTravel.leave();
        if(!from.equals(to)){if(workSteps.size()>=64)workSteps.removeFirst();workSteps.addLast(to);}
        visits.merge(from,1,Integer::sum);
        visits.merge(to,1,Integer::sum);
        while(visits.size()>128)visits.remove(visits.keySet().iterator().next());
        moveCooldown=smooth?0:wet?6:(grip||vertical?7:action.equals("running from danger")?2:3);
        state=wet?"swimming":(grip||vertical)?"climbing":action.equals("walking") ? (to.y()>from.y()?"stepping up":to.y()<from.y()?"stepping down":"walking") : action;
    }

    private void clearRoute() { route.clear(); routeTarget=null; }
    private void rest() {
        stepsRemaining=0;
        restTicks=ThreadLocalRandom.current().nextInt(8,26);
        state="resting";
    }

    boolean canTravel(Location location){return landOrClimb(location)||canSwim(location);}
    private boolean landOrClimb(Location p){return canStand(p)||canClimb(p);}
    boolean suspended(Location p){return canSwim(p)||(canClimb(p)&&!canStand(p));}

    // Only vines and ladders with verified attachment. Ordinary work still
    // requires a solid standing position; these cells are for transit only.
    boolean canClimb(Location p){
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(Math.abs(p.getY()-y)>.01||y<=w.getMinHeight()||y+1>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4)
                ||!w.getWorldBorder().isInside(p))return false;
        if(Math.abs(p.getX()-x-.5)>.2||Math.abs(p.getZ()-z-.5)>.2)return false;
        Block b=w.getBlockAt(x,y,z),head=w.getBlockAt(x,y+1,z);
        if(b.getType()!=Material.VINE&&b.getType()!=Material.LADDER)return false;
        if(!passable(b)||!passable(head))return false;
        if(b.getBlockData() instanceof Directional ladder&&b.getType()==Material.LADDER)
            return solidAttachment(w,b,ladder.getFacing().getOppositeFace());
        // Hanging vines can inherit support from a directly attached vine above.
        for(int h=0;h<=12&&y+h<w.getMaxHeight();h++){
            Block vine=w.getBlockAt(x,y+h,z);
            if(vine.getType()!=Material.VINE||!(vine.getBlockData() instanceof MultipleFacing faces))break;
            for(BlockFace face:faces.getFaces())if(solidAttachment(w,vine,face))return true;
        }
        return false;
    }
    private boolean solidAttachment(World w,Block b,BlockFace face){
        int x=b.getX()+face.getModX(),y=b.getY()+face.getModY(),z=b.getZ()+face.getModZ();
        if(y<w.getMinHeight()||y>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))return false;
        Block support=w.getBlockAt(x,y,z);
        return solidFooting(support);
    }

    // Water plants and flowing water are valid liquid cells if the block has
    // no obstructing collision. Never treat lava, bubble columns or solid
    // waterlogged blocks as navigable water.
    private boolean waterCell(Block block){
        Material m=block.getType();
        if(m==Material.WATER||m==Material.KELP||m==Material.KELP_PLANT
                ||m==Material.SEAGRASS||m==Material.TALL_SEAGRASS)return true;
        return block.isPassable() && block.getBlockData() instanceof org.bukkit.block.data.Waterlogged data
                && data.isWaterlogged();
    }

    private boolean touchesWater(Location p){
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(y<=w.getMinHeight()||y+1>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))return false;
        if(waterCell(w.getBlockAt(x,y,z)))return true;
        return p.getY()-y<.35 && passable(w.getBlockAt(x,y,z)) && waterCell(w.getBlockAt(x,y-1,z));
    }

    // Recover fractional coordinates or a shallow submersion in the same column.
    // The entire vertical path must be open or water; no crossing solid blocks.
    private boolean recoverSurface(Mannequin body){
        Location p=body.getLocation();World w=p.getWorld();
        int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        for(int h=-1;h<=3;h++){
            if(h==-1&&waterCell(w.getBlockAt(x,y,z)))continue;
            Location q=new Location(w,x+.5,y+h,z+.5,p.getYaw(),p.getPitch());
            if(!canSwim(q))continue;
            boolean clear=true;
            for(int a=Math.min(y,y+h);a<=Math.max(y,y+h)+1;a++){
                Block block=w.getBlockAt(x,a,z);
                if(!waterCell(block)&&!passable(block)){clear=false;break;}
            }
            if(!clear)continue;
            // Keep the correction in the same column, with no new chunk loads.
            body.setGravity(false);
            if(p.distanceSquared(q)<.0001)return false;
            if(!body.teleport(q)){body.setGravity(true);return false;}
            body.setVelocity(new Vector(0,0,0));
            swimming=true;waterRecoveries++;waterState="surface recovered";
            state="recovering water position";moveCooldown=0;nextCrossing=clock;
            return true;
        }
        return false;
    }

    // Feet occupy a surface water cell; head stays clear. Ordinary land
    // work still requires canStand and cannot take place on aquatic plants.
    boolean canSwim(Location location){
        World w=location.getWorld();int y=location.getBlockY();
        if(Math.abs(location.getY()-y)>.01||y<w.getMinHeight()||y+2>=w.getMaxHeight()
                ||!w.getWorldBorder().isInside(location))return false;
        int minX=(int)Math.floor(location.getX()-HALF_WIDTH),maxX=(int)Math.floor(location.getX()+HALF_WIDTH);
        int minZ=(int)Math.floor(location.getZ()-HALF_WIDTH),maxZ=(int)Math.floor(location.getZ()+HALF_WIDTH);
        for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++){
            if(!w.isChunkLoaded(x>>4,z>>4))return false;
            Block water=w.getBlockAt(x,y,z),head=w.getBlockAt(x,y+1,z);
            if(!waterCell(water)||waterCell(head)||!passable(head)||!passable(w.getBlockAt(x,y+2,z)))return false;
        }
        return true;
    }

    // Diagnostic explanation for a rejected centered candidate. This is
    // read-only and called only for a few sampled cells in an actual scan.
    String stockStandDetail(Location location){
        World w=location.getWorld();int y=location.getBlockY(),x=location.getBlockX(),z=location.getBlockZ();
        if(y<=w.getMinHeight()||y+1>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))return "unloaded or height limit";
        if(!w.getWorldBorder().isInside(location))return "world border";
        Block floor=w.getBlockAt(x,y-1,z),feet=w.getBlockAt(x,y,z),head=w.getBlockAt(x,y+1,z);
        return "floor="+floor.getType()+" solid="+solidFooting(floor)+" feet="+feet.getType()+" passable="+passable(feet)
                +" head="+head.getType()+" passable="+passable(head);
    }
    boolean canStand(Location location) {
        World world=location.getWorld();
        int y=location.getBlockY();
        if (Math.abs(location.getY()-y)>.01 || y<=world.getMinHeight()
                || y+1>=world.getMaxHeight() || !world.getWorldBorder().isInside(location)) return false;
        int minX=(int)Math.floor(location.getX()-HALF_WIDTH),maxX=(int)Math.floor(location.getX()+HALF_WIDTH);
        int minZ=(int)Math.floor(location.getZ()-HALF_WIDTH),maxZ=(int)Math.floor(location.getZ()+HALF_WIDTH);
        for(int x=minX;x<=maxX;x++) for(int z=minZ;z<=maxZ;z++) {
            if(!world.isChunkLoaded(x>>4,z>>4)) return false;
            Block floor=world.getBlockAt(x,y-1,z);
            if(!solidFooting(floor) || !clearColumn(world,x,y,z)) return false;
        }
        return true;
    }

    // Leaves are full-sized collision blocks even though their material
    // is not occluding. Keep the exception narrow: no fences, slabs or snow.
    private boolean solidFooting(Block b){
        return !hazardous(b)&&(b.getType().isOccluding()||org.bukkit.Tag.LEAVES.isTagged(b.getType()));
    }

    private boolean passable(Block block) {
        return (block.isPassable() || managedDoorPart(block) || managedGardenGate(block)) && !hazardous(block);
    }

    private boolean isHomeDoorCell(Location l){
        return homeDoor!=null && homeDoor.getWorld().equals(l.getWorld())
                && l.getBlockX()==homeDoor.getBlockX() && l.getBlockY()==homeDoor.getBlockY()
                && l.getBlockZ()==homeDoor.getBlockZ() && doorPair();
    }

    private boolean doorPair(){
        if(homeDoor==null)return false;
        World w=homeDoor.getWorld();int x=homeDoor.getBlockX(),y=homeDoor.getBlockY(),z=homeDoor.getBlockZ();
        if(y<w.getMinHeight()||y+1>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4))return false;
        Block bottom=w.getBlockAt(x,y,z),top=w.getBlockAt(x,y+1,z);
        return IslandBuilder.woodenDoor(bottom.getType()) && top.getType()==bottom.getType()
                && bottom.getBlockData() instanceof Door a && top.getBlockData() instanceof Door b
                && a.getHalf()==Bisected.Half.BOTTOM && b.getHalf()==Bisected.Half.TOP
                && a.getFacing()==b.getFacing() && a.getHinge()==b.getHinge();
    }

    private boolean managedDoorPart(Block block){
        if(homeDoor==null || !homeDoor.getWorld().equals(block.getWorld())
                || block.getX()!=homeDoor.getBlockX() || block.getZ()!=homeDoor.getBlockZ()
                || (block.getY()!=homeDoor.getBlockY() && block.getY()!=homeDoor.getBlockY()+1))return false;
        return doorPair();
    }

    private boolean openHomeDoor(){
        if(!doorPair())return false;
        Block lower=homeDoor.getBlock(),upper=lower.getRelative(0,1,0);
        Door a=(Door)lower.getBlockData(),b=(Door)upper.getBlockData();
        if(a.isOpen()&&b.isOpen())return true;
        a.setOpen(true);b.setOpen(true);
        lower.setBlockData(a,false);upper.setBlockData(b,false);
        openedHomeDoor=true;return true;
    }

    private boolean yieldToGuest(Mannequin body,IslandBuilder island){
        if(island==null||shelterSite==null||!island.secureShelter()||!doorPair())return false;
        Location here=body.getLocation();World world=here.getWorld();
        if(here.distanceSquared(homeDoor)>16||!canStand(here))return false;
        org.bukkit.entity.Player guest=null;double nearest=4;
        for(var e:body.getNearbyEntities(3,2,3)){
            if(!(e instanceof org.bukkit.entity.Player player)||player.getGameMode()==org.bukkit.GameMode.SPECTATOR)continue;
            double d=player.getLocation().distanceSquared(here);
            if(d<nearest&&(island.inside(player.getLocation())||player.getLocation().distanceSquared(homeDoor)<=4)){nearest=d;guest=player;}
        }
        if(guest==null)return false;
        if(clock<guestYieldUntil){state="giving guest room";return true;}
        if(clock<nextGuestYield)return false;
        nextGuestYield=clock+30;
        Cell from=Cell.of(here);if(!centered(here,from))return false;
        Cell best=null;double score=0;Location player=guest.getLocation();
        for(Cell to:neighbors(world,from)){
            Location q=to.at(world);
            if(!canStand(q)||!progressEdge(world,from,to))continue;
            if(isHomeDoorCell(q)&&(!island.inside(here)||!((Door)homeDoor.getBlock().getBlockData()).isOpen()))continue;
            if(q.distanceSquared(shelterSite)>16||q.distanceSquared(player)<1.44)continue;
            double improvement=q.distanceSquared(player)-nearest;
            if(improvement<.5)continue;
            BoundingBox box=new BoundingBox(q.getX()-.31,q.getY(),q.getZ()-.31,q.getX()+.31,q.getY()+1.8,q.getZ()+.31);
            boolean occupied=false;
            for(var entity:world.getNearbyEntities(q.clone().add(0,.9,0),1,1.2,1))
                if(entity instanceof LivingEntity&&entity!=body&&entity.getBoundingBox().overlaps(box)){occupied=true;break;}
            if(occupied)continue;
            double value=improvement+(island.inside(q)?1:0);
            if(value>score){score=value;best=to;}
        }
        if(best==null)return false;
        clearRoute();homeward.clear();explorationRoute.clear();cancelSurvey("yielding to guest");dropFocus();
        if(!move(body,from,best,"giving guest room"))return false;
        guestYieldUntil=clock+12;guestYields++;decision="giving guest room";return true;
    }

    private void closeHomeDoor(Mannequin body){
        if(!openedHomeDoor){
            if(workshopIsland==null||!workshopIsland.inside(body.getLocation())||!doorPair()
                    ||!((Door)homeDoor.getBlock().getBlockData()).isOpen())return;
        }
        if(!doorPair()){openedHomeDoor=false;return;}
        int x=homeDoor.getBlockX(),y=homeDoor.getBlockY(),z=homeDoor.getBlockZ();
        BoundingBox box=new BoundingBox(x,y,z,x+1,y+2,z+1);
        if(body.getBoundingBox().overlaps(box))return;
        World w=homeDoor.getWorld();
        for(var e:w.getNearbyEntities(homeDoor.clone().add(0,.5,0),2,2,2)){
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return;
            if(clock-lastDangerAt>=80&&e instanceof org.bukkit.entity.Player player
                    &&player.getGameMode()!=org.bukkit.GameMode.SPECTATOR&&player.getLocation().distanceSquared(homeDoor)<=4){guestDoorHolds++;return;}
        }
        Block lower=homeDoor.getBlock(),upper=lower.getRelative(0,1,0);
        Door a=(Door)lower.getBlockData(),b=(Door)upper.getBlockData();
        if(a.isPowered()||b.isPowered()){openedHomeDoor=false;return;}
        a.setOpen(false);b.setOpen(false);
        lower.setBlockData(a,false);upper.setBlockData(b,false);
        openedHomeDoor=false;
    }

    private boolean hazardous(Block block) {
        return block.isLiquid() || waterCell(block) || switch (block.getType().name()) {
            case "FIRE","SOUL_FIRE","CACTUS","MAGMA_BLOCK","CAMPFIRE","SOUL_CAMPFIRE",
                 "SWEET_BERRY_BUSH","POWDER_SNOW","WITHER_ROSE","POINTED_DRIPSTONE",
                 "BUBBLE_COLUMN","COBWEB","NETHER_PORTAL","END_PORTAL","END_GATEWAY" -> true;
            default -> false;
        };
    }
}

