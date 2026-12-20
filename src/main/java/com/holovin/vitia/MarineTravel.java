package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A bounded, reversible coastal visit using a real crafted boat. */
final class MarineTravel {
    private static final String[] WOOD={"OAK","SPRUCE","BIRCH","JUNGLE","ACACIA","DARK_OAK","MANGROVE","CHERRY","PALE_OAK"};
    private static final int[][] DIR={{1,0},{-1,0},{0,1},{0,-1}};
    private static final int[][] SURVEY_DIR={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
    private static final int LAUNCH_RADIUS=12, SHORE_LIMIT=6;
    private record Shore(Location land,Location water){}
    private record Trip(Shore home,Shore guest,Location meeting,UUID player){}
    private Trip trip;
    private PirateLedger pirates;
    private PirateLedger.Permit raid;
    private PirateLedger.Cell raidAnchor;
    private PirateLedger.CampPlan campPlan;
    private boolean campAttempted,securedIsland,returnCacheAttempted,returnCacheActive;
    private int lastSiteProbe=-1;
    private ShoreSurvey survey;
    private final java.util.LinkedHashMap<PirateLedger.Cell,Long> surveyedShores=new java.util.LinkedHashMap<>();
    private int inlandStops,inlandFailures,shoreBerries,shoreStructures,shorePlayers;
    private static final int DRY_CHECK_BUDGET=4;
    private record ShorePair(PirateLedger.Cell start,PirateLedger.Cell end){}
    private final java.util.LinkedHashMap<ShorePair,Long> dryConnections=new java.util.LinkedHashMap<>();
    private int dryChecks,dryCrossingDeferrals,coastalSurveys,launchOptions;
    private boolean allowsCrossing(Location from,Location to,WanderController nav){
        ShorePair pair=new ShorePair(PirateLedger.Cell.of(from),PirateLedger.Cell.of(to));
        if(dryConnections.containsKey(pair)||dryChecks>=DRY_CHECK_BUDGET)return false;
        dryChecks++;
        if(!nav.dryVisitReachable(from,to))return true;
        if(dryConnections.size()>=128)dryConnections.pollFirstEntry();
        dryConnections.put(pair,System.currentTimeMillis()+120000);
        dryCrossingDeferrals++;
        return false;
    }
    private double farthestInland;
    void attachPirates(PirateLedger ledger){pirates=ledger;}
    private Boat boat;
    private Material boatItem;
    private boolean returning,landed;
    private long nextProbe,deadline,lastProgress,nextRouteCheck;
    private double bestDistance;
    private int crafted,departures,landings,visits,explorations,returns,aborts,boatsRecovered;
    private String state="waiting for food and a safe coastal route";

    static boolean isBoat(Material material){
        for(String wood:WOOD)if(material.name().equals(wood+"_BOAT"))return true;
        return false;
    }
    static Material boatFor(Material planks){
        for(String wood:WOOD)if(planks.name().equals(wood+"_PLANKS"))return Material.valueOf(wood+"_BOAT");
        return null;
    }
    static boolean ready(double food,double health,int reserve,long time,boolean storm){
        return food>=16&&health>=16&&reserve>=40&&time<9500&&!storm;
    }
    static boolean safeSpan(double blocks){return blocks>=6&&blocks<=48;}
    static Material carriedBoat(Backpack bag){
        for(String wood:WOOD){Material m=Material.valueOf(wood+"_BOAT");if(bag.has(m))return m;}
        return null;
    }
    boolean active(){return trip!=null;}
    boolean atSea(){return boat!=null;}
    void requestReturn(){if(trip!=null)returning=true;}
    String describe(Backpack bag){
        return "Marine: "+state+" | Boats crafted: "+crafted+" | Sail departures: "+departures+" | Sail landings: "+landings
                +" | Social visits: "+visits+" | Opposite shore explorations: "+explorations+" | Sail returns: "+returns+" | Sail aborts: "+aborts
                +" | Remembered sea routes: "+(pirates==null?0:pirates.seaRoutes().size())+" | Dry-connected crossing deferrals: "+dryCrossingDeferrals+" | Boats recovered: "+boatsRecovered+" | Boat carried: "+(carriedBoat(bag)!=null)
                +" | Fishing rod carried: "+bag.has(Material.FISHING_ROD)
                +" | Coastal surveys: "+coastalSurveys+" | Launch shore options: "+launchOptions
                +" | Inland stops: "+(inlandStops+(survey==null?0:survey.stops()))+" | Inland route failures: "+(inlandFailures+(survey==null?0:survey.failed()))
                +" | Inland farthest: "+Math.round(Math.max(farthestInland,survey==null?0:survey.farthest()))+" | Shore berries: "+(shoreBerries+(survey==null?0:survey.berries()))
                +" | Shore structure hints: "+(shoreStructures+(survey==null?0:survey.structures()))+" | Shore players seen: "+(shorePlayers+(survey==null?0:survey.players()));
    }
    private boolean eligible(Player player,GearBrain gear){
        return player.isOnline()&&!player.isDead()&&!gear.remembersEnemy(player)
                &&(player.getGameMode()==GameMode.SURVIVAL||player.getGameMode()==GameMode.ADVENTURE);
    }
    private boolean prepareBoat(Mannequin body,WanderController nav,Backpack bag){
        for(String wood:WOOD){
            Material item=Material.valueOf(wood+"_BOAT");
            if(nav.storedSupply(item)>0&&nav.fetchSupply(body,bag,item,1)){state="retrieving owned boat";return true;}
        }
        for(String wood:WOOD){
            Material p=Material.valueOf(wood+"_PLANKS");
            if(bag.count(p)>=5){
                int access=nav.workshopAccess(body,bag);
                if(access!=2){state="accessing workbench for boat";return access==1;}
                if(bag.craft(Map.of(p,5),new ItemStack(boatFor(p)))){
                    crafted++;state="crafted boat from five matching planks";body.swingMainHand();nav.setWorkState(state);return true;
                }
            }
        }
        for(String wood:WOOD){
            Material p=Material.valueOf(wood+"_PLANKS"),log=Material.valueOf(wood+"_LOG");
            if(bag.count(p)+nav.storedSupply(p)>=5&&nav.fetchSupply(body,bag,p,5)){state="collecting boat planks";return true;}
            // Keep a small log reserve for fuel and essential work.
            if(bag.count(log)>=3&&bag.craft(Map.of(log,1),new ItemStack(p,4))){
                state="preparing matching boat planks";nav.setWorkState(state);return true;
            }
        }
        state="boat awaits five matching planks";return false;
    }

    boolean prepareOrDepart(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,GearBrain gear,boolean craft){
        if(trip!=null||System.currentTimeMillis()<nextProbe)return false;
        World world=body.getWorld();
        if(!ready(needs.food(),needs.health(),bag.foodReserve(),world.getTime(),world.isThundering()))return false;
        if(carriedBoat(bag)==null){
            if(craft&&prepareBoat(body,nav,bag))return true;
            nextProbe=System.currentTimeMillis()+15000;return false;
        }
        nextProbe=System.currentTimeMillis()+15000;
        Location here=body.getLocation();
        PirateLedger.Permit candidate=pirates==null?null:pirates.target(here,gear);
        if(pirates!=null&&!pirates.secrets.kit(bag)&&(pirates.secrets.prepare(body,nav,bag,craft)||PirateLedger.bedItem(bag)==null&&pirates.prepareCampKit(body,nav,bag,craft))){
            nextProbe=0;state="preparing private base kit";return true;
        }
        dryChecks=0;
        dryConnections.values().removeIf(until->until<=System.currentTimeMillis());
        coastalSurveys++;
        List<Shore> starts=reachableShores(here,nav);
        launchOptions=starts.size();
        if(starts.isEmpty()){state="no reachable nearby launch shore";return false;}
        // A confirmed enemy and one exact console permit are both required.
        if(candidate!=null){
            Location target=candidate.target().at(world);
            List<Shore> ends=shores(target,nav,10);
            for(Shore a:starts)for(Shore b:ends){
                if(!safeSpan(a.water().distance(b.water()))||!line(a.water(),b.water())||!allowsCrossing(a.land(),b.land(),nav))continue;
                raid=candidate;raidAnchor=pirates.automaticAnchor(candidate);trip=new Trip(a,b,target,null);returning=false;landed=false;
                deadline=System.currentTimeMillis()+60000;state="preparing approved pirate expedition";return true;
            }
        }
        var friends=world.getPlayers().stream().filter(p->eligible(p,gear)&&p.getLocation().distanceSquared(here)>=64
                &&p.getLocation().distanceSquared(here)<=56*56).sorted(Comparator.comparingDouble(p->p.getLocation().distanceSquared(here))).limit(2).toList();
        for(Player player:friends){
            Location location=player.getLocation();
            List<Shore> ends=shores(location,nav,10);
            for(Shore a:starts)for(Shore b:ends){
                if(!safeSpan(a.water().distance(b.water()))||!line(a.water(),b.water())||!allowsCrossing(a.land(),b.land(),nav))continue;
                Location meeting=center(location);
                // Only enter already open, verified dry areas. Never open or break someone else's door.
                if(!nav.canStand(meeting)||Math.abs(meeting.getY()-b.land().getY())>6)meeting=b.land();
                trip=new Trip(a,b,meeting,player.getUniqueId());returning=false;landed=false;
                deadline=System.currentTimeMillis()+60000;state="walking to verified launch shore";
                return true;
            }
        }
        // Prefer another shore while a recently surveyed landing is on cooldown.
        surveyedShores.values().removeIf(until->until<=System.currentTimeMillis());
        // Revisit confirmed crossings only after checking current terrain and water.
        if(pirates!=null)for(var remembered:pirates.seaRoutes()){
            Location hl=remembered.homeLand().at(world),hw=remembered.homeWater().at(world);
            Location gl=remembered.guestLand().at(world),gw=remembered.guestWater().at(world);
            if(hl==null||hw==null||gl==null||gw==null||hl.distanceSquared(here)>LAUNCH_RADIUS*LAUNCH_RADIUS
                    ||surveyedShores.keySet().stream().anyMatch(c->c.at(world)!=null&&c.at(world).distanceSquared(gl)<64))continue;
            if(!nav.canStand(hl)||!nav.canStand(gl)||!clearAccess(hw,hl)||!clearAccess(gw,gl)
                    ||!line(hw,gw)||!nav.dryVisitReachable(here,hl)||!allowsCrossing(hl,gl,nav))continue;
            trip=new Trip(new Shore(hl,hw),new Shore(gl,gw),gl,null);returning=false;landed=false;
            deadline=System.currentTimeMillis()+60000;state="revisiting verified island connection";return true;
        }
        for(Shore a:starts)for(int[] direction:SURVEY_DIR){
            // Measure actual span, not diagonal grid steps. The final corridor
            // and both shore transitions still require their existing checks.
            double stride=Math.hypot(direction[0],direction[1]);
            for(int distance=(int)Math.ceil(8/stride);distance*stride<=48;distance++){
                Location target=a.water().clone().add(distance*direction[0],0,distance*direction[1]);
                if(!world.isChunkLoaded(target.getBlockX()>>4,target.getBlockZ()>>4))break;
                if(waterClear(target))continue;
                for(int ahead=0;ahead<=2;ahead++)for(int rise=0;rise<=1;rise++){
                    Location land=target.clone().add(ahead*direction[0],rise,ahead*direction[1]);
                    Location water=land.clone().add(-2*direction[0],-rise,-2*direction[1]);
                    if(!nav.canStand(land)||!safeSpan(a.water().distance(water))||!clearAccess(water,land)||!line(a.water(),water))continue;
                    if(surveyedShores.keySet().stream().anyMatch(c->c.at(world)!=null&&c.at(world).distanceSquared(land)<64))continue;
                    if(!allowsCrossing(a.land(),land,nav))continue;
                    trip=new Trip(a,new Shore(land,water),land,null);returning=false;landed=false;
                    deadline=System.currentTimeMillis()+60000;state="preparing opposite shore exploration";return true;
                }
                break;
            }
        }
        state="no verified nearby coastal route";return false;
    }
    boolean continueOnLand(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,GearBrain gear,boolean urgent){
        if(trip==null||boat!=null)return false;
        long now=System.currentTimeMillis();
        Player guest=trip.player()==null?null:org.bukkit.Bukkit.getPlayer(trip.player());
        if(guest!=null&&!guest.getWorld().equals(body.getWorld()))guest=null;
        boolean unsafe=urgent||needs.food()<12||needs.health()<12||now>deadline;
        if(unsafe||trip.player()!=null&&(guest==null||!eligible(guest,gear))||raid!=null&&!pirates.permitted(raid,gear))returning=true;
        if(landed&&pirates!=null&&pirates.secrets.active()){
            boolean refugeUrgent=needs.food()<6||needs.health()<8||(!SecretBases.refugeNight(body.getWorld().getTime())&&unsafe);
            if(pirates.secrets.step(body,nav,bag,pirates.secrets.refugeActive()&&!pirates.secrets.refugeCacheWork()?refugeUrgent:unsafe||returning&&!returnCacheActive)){state="private inland work";return true;}
            if(returnCacheActive)returnCacheActive=false;
        }
        if(!landed&&returning){abort("departure deferred for safety");return false;}
        if(landed&&now>deadline+45000){abort("return launch timed out; ordinary shore recovery");return false;}
        if(landed&&!returning){
            if(survey==null)survey=new ShoreSurvey(trip.guest().land());
            // A real concealed chest and light are required before optional island jobs.
            if(pirates!=null&&!securedIsland){
                securedIsland=pirates.secrets.readyNear(trip.guest().land(),nav,false);
                if(!securedIsland){
                    int stage=survey.stops();
                    if(stage!=lastSiteProbe){
                        lastSiteProbe=stage;
                        if(pirates.secrets.start(body,nav,bag,trip.guest().land())){state="first priority: concealed island cache";return true;}
                    }
                    if(survey.step(body,nav,bag,false)){state="surveying only for a concealed base site";return true;}
                    pirates.secrets.deferRemote();returning=true;state="island cache unavailable; deferring optional work";
                }
            }
            if(!returning){
            if(raid!=null){
                PirateLedger.Step step=pirates.raidStep(raid,body,nav,bag,gear);
                if(step==PirateLedger.Step.WORKING){state="approaching enemy dwelling";return true;}
                if(raidAnchor!=null){
                    if(step==PirateLedger.Step.UNAVAILABLE)pirates.deferAutomatic(raid);
                    PirateLedger.Permit next=pirates.nextAutomatic(raid,raidAnchor,body.getLocation(),gear);
                    if(next!=null){raid=next;if(step==PirateLedger.Step.COMPLETE)deadline=now+75000;state="continuing autonomous enemy raid";return true;}
                }
                returning=true;state=step==PirateLedger.Step.COMPLETE?"raid completed; returning to ship":"raid unavailable; returning";
            }else{
            Location goal=trip.meeting();
            if(trip.player()==null){
                if(survey.step(body,nav,bag)){state="surveying inland beyond the landing";return true;}
                returning=true;state="inland survey finished; returning";
            }
            else if(body.getLocation().distanceSquared(goal)<=4&&guest!=null&&body.getLocation().distanceSquared(guest.getLocation())<=16&&body.hasLineOfSight(guest)){
                visits++;body.swingMainHand();state="visited friendly player; returning";returning=true;
            }else if(body.getLocation().distanceSquared(goal)>.12&&nav.visitWalk(body,goal)){
                state="visiting nearby player along dry path";return true;
            }else{returning=true;state="guest route unavailable; returning";}
            }
        }
        }
        if(landed&&returning&&!unsafe&&securedIsland&&!returnCacheAttempted&&pirates!=null){
            returnCacheAttempted=true;
            if(pirates.secrets.start(body,nav,bag,trip.guest().land())){returnCacheActive=true;state="caching island gains before departure";return true;}
        }
        Shore launch=landed?trip.guest():trip.home(),destination=landed?trip.home():trip.guest();
        if(body.getLocation().distanceSquared(launch.land())>.12){
            if(nav.visitWalk(body,launch.land())){state=returning?"walking back to boat launch":"walking to boat launch";return true;}
            abort("dry launch path unavailable");return false;
        }
        if(!nav.canStand(destination.land())||!line(launch.water(),destination.water())){
            abort("water corridor changed");return false;
        }
        Material item=carriedBoat(bag);
        if(item==null){abort("boat no longer carried");return false;}
        ItemStack paid=bag.take(item,1);
        if(paid==null){abort("boat transaction unavailable");return false;}
        Entity created=null;
        try{
            created=body.getWorld().spawnEntity(launch.water(),EntityType.valueOf(item.name()));
            if(!(created instanceof Boat vessel)||!vessel.isValid()||!vessel.addPassenger(body)){
                if(created!=null&&created.isValid())created.remove();
                refund(body,bag,paid);abort("boat launch was rejected");return false;
            }
            boat=vessel;boatItem=item;departures++;bestDistance=Double.POSITIVE_INFINITY;lastProgress=now;
            deadline=now+45000;nextRouteCheck=0;state=returning?"sailing home":"sailing to neighbor island";return true;
        }catch(RuntimeException ex){
            if(created!=null&&created.isValid())created.remove();
            refund(body,bag,paid);abort("boat launch failed");return false;
        }
    }

    void sail(Mannequin body,WanderController nav,Backpack bag,SurvivalNeeds needs,GearBrain gear,boolean paused){
        if(boat==null)return;
        long now=System.currentTimeMillis();
        if(!boat.isValid()||boat.isDead()||!boat.getPassengers().contains(body)){
            // A destroyed, lost or borrowed boat is not refunded.
            stop(body);abort("boat lost or passenger removed");return;
        }
        if(paused){boat.setVelocity(new Vector());state="paused aboard boat";return;}
        if(!landed&&(needs.food()<12||needs.health()<12||body.getWorld().getTime()>=10500
                ||body.getWorld().isThundering()||gear.creeperThreat(body,false)!=null||gear.threat(body,false)!=null
                ||raid!=null&&!pirates.permitted(raid,gear))){
            if(!returning){returning=true;bestDistance=Double.POSITIVE_INFINITY;lastProgress=now;deadline=now+45000;nextRouteCheck=0;}
        }
        Shore destination=landed||returning?trip.home():trip.guest();
        Location here=boat.getLocation(),target=destination.water();
        double dx=target.getX()-here.getX(),dz=target.getZ()-here.getZ(),d=Math.hypot(dx,dz);
        if(d<=.65&&nav.canStand(destination.land())&&clearAccess(here,destination.land())
                &&here.distanceSquared(destination.land())<=12.25){
            boat.setVelocity(new Vector());
            if(!body.leaveVehicle()||!body.teleport(destination.land())){
                if(body.getVehicle()==null&&boat.isValid())boat.addPassenger(body);
                if(now>deadline){stop(body);abort("safe disembark failed");}
                return;
            }
            body.setGravity(true);
            Boat finished=boat;Material recovered=boatItem;boat=null;boatItem=null;
            // Do not steal a boat which a second passenger has occupied.
            if(finished.isValid()&&finished.getPassengers().isEmpty()){
                if(bag.add(new ItemStack(recovered))){finished.remove();boatsRecovered++;}
            }
            landings++;
            if(landed||returning){
                if(landed&&securedIsland&&raid==null&&trip.player()==null&&pirates!=null)
                    pirates.rememberSeaRoute(new PirateLedger.SeaRoute(PirateLedger.Cell.of(trip.home().land()),PirateLedger.Cell.of(trip.home().water()),PirateLedger.Cell.of(trip.guest().land()),PirateLedger.Cell.of(trip.guest().water())));
                returns++;clear();state="returned to home island";nextProbe=now+120000;}
            else{landed=true;if(pirates!=null)pirates.secrets.landed(bag);deadline=now+(raid!=null?100000:trip.player()==null?190000:90000);state="landed on neighbor island";}
            return;
        }
        if(d+.45<bestDistance){bestDistance=d;lastProgress=now;}
        Location surface=new Location(here.getWorld(),here.getX(),target.getY(),here.getZ());
        Location forward=surface.clone().add(d<.001?0:dx/d*Math.min(1.2,d),0,d<.001?0:dz/d*Math.min(1.2,d));
        boolean clear=line(surface,forward);
        if(clear&&now>=nextRouteCheck){nextRouteCheck=now+1000;clear=line(surface,target);}
        if(now>deadline||now-lastProgress>8000||!clear){
            if(!returning&&!landed){
                returning=true;bestDistance=Double.POSITIVE_INFINITY;lastProgress=now;deadline=now+45000;nextRouteCheck=0;state="route blocked; turning home";return;
            }
            stop(body);abort("sailing obstructed; ordinary water rescue");return;
        }
        if(d<.001){boat.setVelocity(new Vector());return;}
        double speed=Math.min(.23,d*.35);
        boat.setRotation((float)Math.toDegrees(Math.atan2(-dx,dz)),0);
        boat.setVelocity(new Vector(dx/d*speed,boat.getVelocity().getY(),dz/d*speed));
        nav.setWorkState(returning||landed?"sailing home":"sailing to neighbor island");
    }
    private static void refund(Mannequin body,Backpack bag,ItemStack paid){
        if(!bag.add(paid))body.getWorld().dropItem(body.getLocation(),paid);
    }
    void stop(Mannequin body){
        // Leave the actual boat in the world on death, shutdown or emergency.
        if(boat!=null&&boat.isValid()){
            boat.setVelocity(new Vector());
            if(boat.getPassengers().contains(body))body.leaveVehicle();
        }
        boat=null;boatItem=null;clear();
    }
    private void clear(){
        if(survey!=null){
            inlandStops+=survey.stops();inlandFailures+=survey.failed();shoreBerries+=survey.berries();shoreStructures+=survey.structures();shorePlayers+=survey.players();
            farthestInland=Math.max(farthestInland,survey.farthest());
            if(survey.stops()>0){explorations++;if(trip!=null){surveyedShores.put(PirateLedger.Cell.of(trip.guest().land()),System.currentTimeMillis()+300000);while(surveyedShores.size()>32)surveyedShores.remove(surveyedShores.keySet().iterator().next());}}
            survey=null;
        }
        if(pirates!=null)pirates.secrets.clear();
        trip=null;raid=null;raidAnchor=null;campPlan=null;campAttempted=false;securedIsland=false;returnCacheAttempted=false;returnCacheActive=false;lastSiteProbe=-1;returning=false;landed=false;}
    private void abort(String reason){aborts++;clear();state=reason;nextProbe=System.currentTimeMillis()+60000;}

    private static Location center(Location p){
        return new Location(p.getWorld(),p.getBlockX()+.5,p.getBlockY(),p.getBlockZ()+.5);
    }
    private static List<Shore> reachableShores(Location origin,WanderController nav){
        List<Shore> out=new ArrayList<>();
        // One bounded reversible dry survey, rather than a path search per beach.
        for(Location land:nav.gardenReachable(origin)){
            if(land.distanceSquared(origin)>LAUNCH_RADIUS*LAUNCH_RADIUS
                    ||land.getBlockY()<origin.getBlockY()-3||land.getBlockY()>origin.getBlockY()+2)continue;
            collectShore(out,land);
        }
        return selectShores(out,origin);
    }
    private static void collectShore(List<Shore> out,Location land){
        for(int[] dir:DIR)for(int drop=0;drop<=1;drop++){
            Location water=land.clone().add(2*dir[0],-drop,2*dir[1]);
            if(waterClear(water)&&clearAccess(water,land))out.add(new Shore(land,water));
        }
    }
    /** Keep the nearest option in each direction before filling spare slots. */
    static <T> List<T> balancedShores(List<T> ordered,java.util.function.ToIntFunction<T> direction,int limit){
        if(limit<=0)return List.of();
        List<T> selected=new ArrayList<>(),rest=new ArrayList<>();
        java.util.Set<Integer> seen=new java.util.HashSet<>();
        for(T option:ordered){
            if(seen.add(direction.applyAsInt(option))){selected.add(option);if(selected.size()==limit)return selected;}
            else rest.add(option);
        }
        for(T option:rest){if(selected.size()==limit)break;selected.add(option);}
        return selected;
    }
    private static List<Shore> selectShores(List<Shore> out,Location origin){
        out.sort(Comparator.comparingDouble((Shore s)->s.land().distanceSquared(origin))
                .thenComparingInt(s->s.land().getBlockX()).thenComparingInt(s->s.land().getBlockY())
                .thenComparingInt(s->s.land().getBlockZ()).thenComparingInt(s->s.water().getBlockX())
                .thenComparingInt(s->s.water().getBlockY()).thenComparingInt(s->s.water().getBlockZ()));
        java.util.Set<Location> waterCells=new java.util.HashSet<>();
        List<Shore> distinct=out.stream().filter(s->waterCells.add(s.water())).toList();
        return balancedShores(distinct,s->{int dx=s.water().getBlockX()-s.land().getBlockX();
            return dx>0?0:dx<0?1:s.water().getBlockZ()>s.land().getBlockZ()?2:3;},SHORE_LIMIT);
    }
    private static List<Shore> shores(Location origin,WanderController nav,int radius){
        List<Shore> out=new ArrayList<>();
        World w=origin.getWorld();
        int y0=origin.getBlockY();
        for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
            if(dx*dx+dz*dz>radius*radius)continue;
            int x=origin.getBlockX()+dx,z=origin.getBlockZ()+dz;
            if(!w.isChunkLoaded(x>>4,z>>4))continue;
            for(int y=y0-3;y<=y0+2;y++){
                Location land=new Location(w,x+.5,y,z+.5);
                if(!nav.canStand(land))continue;
                collectShore(out,land);
            }
        }
        return selectShores(out,origin);
    }
    private static boolean clearAccess(Location water,Location land){
        Location start=water.clone().add(0,1.05,0),end=land.clone().add(0,1.05,0);
        if(!loadedBetween(start,end))return false;
        Vector delta=end.toVector().subtract(start.toVector());double length=delta.length();
        return length>0&&length<=3.5&&start.getWorld().rayTraceBlocks(start,delta.normalize(),length,FluidCollisionMode.NEVER,true)==null;
    }
    private static boolean loadedBetween(Location a,Location b){
        if(!a.getWorld().equals(b.getWorld()))return false;
        for(int x=Math.min(a.getBlockX(),b.getBlockX())>>4;x<=Math.max(a.getBlockX(),b.getBlockX())>>4;x++)
            for(int z=Math.min(a.getBlockZ(),b.getBlockZ())>>4;z<=Math.max(a.getBlockZ(),b.getBlockZ())>>4;z++)
                if(!a.getWorld().isChunkLoaded(x,z))return false;
        return true;
    }
    private static boolean line(Location a,Location b){
        if(!a.getWorld().equals(b.getWorld())||a.getBlockY()!=b.getBlockY())return false;
        double d=a.distance(b);if(d>50)return false;
        int n=Math.max(1,(int)Math.ceil(d*2));
        for(int i=0;i<=n;i++){
            double t=(double)i/n;
            Location p=new Location(a.getWorld(),a.getX()+(b.getX()-a.getX())*t,a.getY(),a.getZ()+(b.getZ()-a.getZ())*t);
            if(!waterClear(p))return false;
        }
        return true;
    }
    private static boolean waterClear(Location p){
        World w=p.getWorld();int y=p.getBlockY();
        if(y<=w.getMinHeight()||y+2>=w.getMaxHeight()||!w.getWorldBorder().isInside(p))return false;
        for(int x=(int)Math.floor(p.getX()-.7);x<=(int)Math.floor(p.getX()+.7);x++)
            for(int z=(int)Math.floor(p.getZ()-.7);z<=(int)Math.floor(p.getZ()+.7);z++){
                if(!w.isChunkLoaded(x>>4,z>>4)||w.getBlockAt(x,y-1,z).getType()!=Material.WATER
                        ||!w.getBlockAt(x,y,z).getType().isAir()||!w.getBlockAt(x,y+1,z).getType().isAir())return false;
            }
        return true;
    }
}
