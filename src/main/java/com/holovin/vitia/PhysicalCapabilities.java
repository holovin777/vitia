package com.holovin.vitia;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/** Coordinate-free evidence. Only explicit, verified work offers cross the action boundary. */
final class PhysicalCapabilities {
    enum Kind { EAT, GATHER, MAINTAIN, EXPLORE, MINING, BUILDING, FARMING, STORAGE, CRAFTING, TRANSPORT }
    enum Reason {
        READY, CONTROLLER_BUSY, MOTION, PAUSED, SAFETY, REFUGE_WORK, REFUGE_HOLD, NO_SETTLEMENT, NIGHT, RETURNING,
        OUTSIDE_LOCAL_AREA, LOW_HEALTH, FOOD_WINDOW, LOW_RESERVE, MAILBOX_OFF, INVENTORY_FULL,
        NO_REACHABLE_TREE, NO_VERIFIED_JOB, NO_REACHABLE_CROP, NO_TRANSFER, STOCK_IN_TRANSIT,
        STORM, TOO_LATE, INVALID_STAND, SEARCHING, NO_REVERSIBLE_FRONTIER, REQUEST_ACTIVE,
        NEEDS_CONTRACT, NO_VERIFIED_ROUTE, NO_MINE_WORK, NO_BUILD_WORK, NO_RECIPE, DISABLED,
        MINE_EXIT, RECOVERY, EMERGENCY_FOOD, RECENT_DANGER, NO_FOOD_SOURCE
    }
    record Evidence(double food,double health,int reserve,int slots,boolean timber,boolean crops,
                    boolean transfer,boolean grounds,Reason exploration,Reason foodAccess){
        Evidence(double food,double health,int reserve,int slots,boolean timber,boolean crops,
                 boolean transfer,boolean grounds,Reason exploration){
            this(food,health,reserve,slots,timber,crops,transfer,grounds,exploration,Reason.NO_FOOD_SOURCE);
        }
    }
    static boolean provisioning(double food,double health,int reserve){
        return provisioning(food,health,reserve,StorageBrain.CARRY_FOOD);
    }
    static boolean provisioning(double food,double health,int reserve,int target){
        return health>=14&&food>8&&reserve<target;
    }
    private boolean standalone,groundsOrCrops;
    private final EnumMap<Kind,Reason> reasons=new EnumMap<>(Kind.class);
    PhysicalCapabilities(Reason blocked){
        for(var kind:Kind.values())reasons.put(kind,blocked);
    }
    /** Current Core snapshot rather than the retired controller's default busy state. */
    static PhysicalCapabilities core(com.holovin.vitia.runtime.BridgeContract.Snapshot snapshot,long now,Reason blocked){
        var result=new PhysicalCapabilities(blocked);
        if(snapshot==null||snapshot.protocol()!=com.holovin.vitia.runtime.BridgeContract.VERSION||now<snapshot.sampledAt()
                ||now-snapshot.sampledAt()>=3000)return new PhysicalCapabilities(Reason.NEEDS_CONTRACT);
        var world=snapshot.world();
        if(world.truth("body.alive",now)!=com.holovin.vitia.runtime.WorldModel.Truth.PRESENT)return new PhysicalCapabilities(Reason.SAFETY);
        var allowed=snapshot.permitted();
        var r=result.reasons;
        boolean navigation=allowed.contains(com.holovin.vitia.runtime.NavigationCommand.SKILL);
        boolean harvest=allowed.contains(com.holovin.vitia.runtime.InventorySkills.HARVEST);
        boolean craft=allowed.contains(com.holovin.vitia.runtime.InventorySkills.CRAFT_BREAD)||allowed.contains(com.holovin.vitia.runtime.InventorySkills.PORTABLE_BREAD);
        boolean hungry=world.truth("body.food.ready",now)==com.holovin.vitia.runtime.WorldModel.Truth.ABSENT;
        boolean reserveLow=world.truth("inventory.food.reserve30",now)==com.holovin.vitia.runtime.WorldModel.Truth.ABSENT;
        // A generic movement edge is not a food opportunity.
        var food=com.holovin.vitia.runtime.ShadowRuntime.assess(snapshot,now);
        boolean foodStep=food.status().startsWith("FOOD_")&&!food.hypotheticalSteps().isEmpty();
        boolean foodRoute=navigation&&com.holovin.vitia.runtime.RouteRevalidation.read(snapshot,now).stream()
            .anyMatch(e->world.truth("private.route.food."+e.world()+"."+e.edge().from()+"."+e.edge().to(),now)
                ==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT);
        if(foodStep||((hungry||com.holovin.vitia.runtime.IntelligenceIntent.daytimeProvisionNeeded(world,now))
                &&foodRoute))r.put(Kind.EAT,Reason.READY);
        if(navigation&&world.truth("body.food.ready",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT
                &&world.truth("body.health.ready",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT&&!reserveLow
                &&world.truth("inventory.food.reserve30",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT)r.put(Kind.EXPLORE,Reason.READY);
        if(harvest||allowed.contains(com.holovin.vitia.runtime.InventorySkills.PLANT)){r.put(Kind.FARMING,Reason.READY);r.put(Kind.MAINTAIN,Reason.READY);}
        if(allowed.contains(com.holovin.vitia.runtime.InventorySkills.TIMBER))r.put(Kind.GATHER,Reason.READY);
        boolean miningRoute=navigation&&world.truth("body.health.ready",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT
            &&world.truth("body.food.ready",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT
            &&world.truth("inventory.food.reserve30",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT
            &&world.truth("inventory.iron_pickaxe",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT
            &&world.truth("inventory.free6",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT
            &&com.holovin.vitia.runtime.RouteRevalidation.read(snapshot,now).stream().anyMatch(e->
                world.truth("private.route.mine."+e.world()+"."+e.edge().from()+"."+e.edge().to(),now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT
                ||world.truth("private.place.MINE_ENTRANCE."+e.world()+"."+e.edge().from(),now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT);
        if(miningRoute||allowed.contains(com.holovin.vitia.runtime.InventorySkills.MINE)||allowed.contains(com.holovin.vitia.runtime.InventorySkills.EXCAVATE))r.put(Kind.MINING,Reason.READY);
        if(allowed.contains(com.holovin.vitia.runtime.InventorySkills.PLACE))r.put(Kind.BUILDING,Reason.READY);
        if(craft||allowed.contains(com.holovin.vitia.runtime.InventorySkills.CRAFT_PICK)||allowed.contains(com.holovin.vitia.runtime.InventorySkills.PLANKS)||allowed.contains(com.holovin.vitia.runtime.InventorySkills.STICKS))r.put(Kind.CRAFTING,Reason.READY);
        if(allowed.contains(com.holovin.vitia.runtime.InventorySkills.STOW)&&world.truth("storage.room_recipe_one_stack",now)==com.holovin.vitia.runtime.WorldModel.Truth.PRESENT){r.put(Kind.STORAGE,Reason.READY);result.standalone=true;}
        return result;
    }
    static PhysicalCapabilities evaluate(Evidence e){
        return evaluate(e,StorageBrain.CARRY_FOOD);
    }
    static PhysicalCapabilities evaluate(Evidence e,int foodTarget){
        var result=new PhysicalCapabilities(Reason.NEEDS_CONTRACT);
        Reason bodyGate=e.health()<14?Reason.LOW_HEALTH:e.food()<16?Reason.FOOD_WINDOW:Reason.READY;
        Reason gate=bodyGate!=Reason.READY?bodyGate:e.reserve()<30?Reason.LOW_RESERVE:Reason.READY;
        var r=result.reasons;
        r.put(Kind.EAT,e.health()<14?Reason.LOW_HEALTH:!provisioning(e.food(),e.health(),e.reserve(),foodTarget)?Reason.FOOD_WINDOW:e.foodAccess());
        r.put(Kind.GATHER,gate!=Reason.READY?gate:e.slots()>=26?Reason.INVENTORY_FULL:
            e.timber()?Reason.READY:Reason.NO_REACHABLE_TREE);
        r.put(Kind.FARMING,bodyGate!=Reason.READY?bodyGate:e.slots()>=25?Reason.INVENTORY_FULL:
            e.crops()?Reason.READY:Reason.NO_REACHABLE_CROP);
        r.put(Kind.STORAGE,bodyGate!=Reason.READY?bodyGate:e.transfer()?Reason.READY:Reason.NO_TRANSFER);
        result.groundsOrCrops=r.get(Kind.FARMING)==Reason.READY||e.grounds()&&gate==Reason.READY;
        r.put(Kind.MAINTAIN,bodyGate!=Reason.READY?bodyGate:e.transfer()||r.get(Kind.FARMING)==Reason.READY||e.grounds()&&gate==Reason.READY
            ?Reason.READY:Reason.NO_VERIFIED_JOB);
        r.put(Kind.EXPLORE,gate!=Reason.READY?gate:e.health()<16?Reason.LOW_HEALTH:
            e.reserve()<StorageBrain.CARRY_FOOD?Reason.LOW_RESERVE:e.exploration());
        r.put(Kind.TRANSPORT,r.get(Kind.EXPLORE)==Reason.READY?Reason.NEEDS_CONTRACT:Reason.NO_VERIFIED_ROUTE);
        return result;
    }
    PhysicalCapabilities future(boolean mineWork,boolean buildWork,boolean craftingEnabled,boolean recipe){
        reasons.put(Kind.MINING,mineWork?Reason.NEEDS_CONTRACT:Reason.NO_MINE_WORK);
        reasons.put(Kind.BUILDING,buildWork?Reason.NEEDS_CONTRACT:Reason.NO_BUILD_WORK);
        reasons.put(Kind.CRAFTING,!craftingEnabled?Reason.DISABLED:recipe?Reason.NEEDS_CONTRACT:Reason.NO_RECIPE);
        return this;
    }
    PhysicalCapabilities mining(Reason reason){reasons.put(Kind.MINING,reason);return this;}
    PhysicalCapabilities work(Reason build,Reason craft,boolean allowStorage){
        standalone=allowStorage;
        if(standalone&&reason(Kind.MAINTAIN)==Reason.READY&&!groundsOrCrops)reasons.put(Kind.MAINTAIN,Reason.NO_VERIFIED_JOB);
        reasons.put(Kind.BUILDING,build);reasons.put(Kind.CRAFTING,craft);return this;
    }
    Reason reason(Kind kind){return reasons.get(kind);}
    Set<GoalInbox.Intent> offers(){
        var available=EnumSet.noneOf(GoalInbox.Intent.class);
        for(var intent:Set.of(GoalInbox.Intent.EAT,GoalInbox.Intent.GATHER,GoalInbox.Intent.MAINTAIN,GoalInbox.Intent.EXPLORE))
            if(reason(Kind.valueOf(intent.name()))==Reason.READY)available.add(intent);
        if(reason(Kind.MINING)==Reason.READY)available.add(GoalInbox.Intent.MINE);
        if(reason(Kind.BUILDING)==Reason.READY)available.add(GoalInbox.Intent.BUILD);
        if(reason(Kind.CRAFTING)==Reason.READY)available.add(GoalInbox.Intent.CRAFT);
        if(standalone&&reason(Kind.STORAGE)==Reason.READY)available.add(GoalInbox.Intent.STORE);
        return Set.copyOf(available);
    }
    String summary(){
        return reasons.entrySet().stream().map(e->e.getKey()+"="+e.getValue()).collect(Collectors.joining(","));
    }
    static boolean completed(GoalInbox.Intent intent,int logs,boolean maintained,double food,int reserve){
        return switch(intent){
            case GATHER -> logs>0;
            case MAINTAIN -> maintained;
            case EAT -> reserve>0;
            default -> false;
        };
    }
    static boolean ordinaryDryStand(boolean returning,int heightAboveHome,int reversibleExits){
        return !returning&&heightAboveHome>=-1&&reversibleExits>=2;
    }
    static boolean releaseIdleReturn(boolean expired,boolean safe,boolean nearHome,boolean dryExit){
        return expired&&safe&&nearHome&&dryExit;
    }
}
