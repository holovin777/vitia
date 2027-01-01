package com.holovin.vitia.runtime;

import java.util.EnumSet;
import java.util.Set;

/** Strategic offers derived exclusively from fresh, physically authorized bridge evidence. */
public final class CoreAffordances {
    public static final long MAX_AGE=3000;
    private CoreAffordances(){}
    public static boolean fresh(BridgeContract.Snapshot snapshot,long now){
        return snapshot!=null&&snapshot.protocol()==BridgeContract.VERSION&&snapshot.sampledAt()>0
            &&now>=snapshot.sampledAt()&&now-snapshot.sampledAt()<MAX_AGE;
    }
    public static Set<IntelligenceIntent.Goal> evaluate(BridgeContract.Snapshot snapshot,long now){
        if(!fresh(snapshot,now))return Set.of();
        var world=snapshot.world();
        var ordinary=RouteRevalidation.read(snapshot,now).stream().filter(e->ExpeditionSafety.ordinaryEdgeAllowed(world,e.world(),e.edge().from(),e.edge().to(),now)).toList();
        if(world.truth("body.alive",now)!=WorldModel.Truth.PRESENT)return Set.of();
        var allowed=snapshot.permitted();
        var r=EnumSet.noneOf(IntelligenceIntent.Goal.class);
        boolean navigation=allowed.contains(NavigationCommand.SKILL);
        boolean harvest=allowed.contains(InventorySkills.HARVEST);
        boolean craft=allowed.contains(InventorySkills.CRAFT_BREAD)||allowed.contains(InventorySkills.PORTABLE_BREAD);
        boolean hungry=world.truth("body.food.ready",now)==WorldModel.Truth.ABSENT;
        boolean reserveLow=world.truth("inventory.food.reserve30",now)==WorldModel.Truth.ABSENT;
        // A generic movement edge is not a food opportunity.
        var food=ShadowRuntime.assess(snapshot,now);
        boolean foodStep=food.status().startsWith("FOOD_")&&!food.hypotheticalSteps().isEmpty();
        boolean foodRoute=navigation&&ordinary.stream()
            .anyMatch(e->world.truth("private.route.food."+e.world()+"."+e.edge().from()+"."+e.edge().to(),now)
                ==WorldModel.Truth.PRESENT);
        if(foodStep||((hungry||IntelligenceIntent.daytimeProvisionNeeded(world,now))
                &&foodRoute))r.add(IntelligenceIntent.Goal.EAT);
        if(navigation&&world.truth("body.food.ready",now)==WorldModel.Truth.PRESENT
                &&world.truth("body.health.ready",now)==WorldModel.Truth.PRESENT&&!reserveLow
                &&world.truth("inventory.food.reserve30",now)==WorldModel.Truth.PRESENT
                &&(!world.observations().containsKey(ExpeditionSafety.POLICY)||ordinary.stream().anyMatch(e->ExpeditionSafety.allowed(world,e.world(),e.edge().from(),e.edge().to(),now))))r.add(IntelligenceIntent.Goal.EXPLORE);
        boolean productiveNavigation=navigation&&world.truth("body.health.ready",now)==WorldModel.Truth.PRESENT
            &&world.truth("body.food.ready",now)==WorldModel.Truth.PRESENT
            &&world.truth("inventory.food.reserve30",now)==WorldModel.Truth.PRESENT;
        if(harvest||allowed.contains(InventorySkills.PLANT)||productiveNavigation&&hasRoute(snapshot,now,"maintenance"))r.add(IntelligenceIntent.Goal.MAINTAIN);
        if(allowed.contains(InventorySkills.TIMBER)||navigation&&world.truth("body.health.ready",now)==WorldModel.Truth.PRESENT
                &&world.truth("body.food.ready",now)==WorldModel.Truth.PRESENT&&world.truth("inventory.food.reserve30",now)==WorldModel.Truth.PRESENT&&ordinary.stream().anyMatch(e->
                ExpeditionSafety.allowed(world,e.world(),e.edge().from(),e.edge().to(),now)&&world.truth("private.route.timber."+e.world()+"."+e.edge().from()+"."+e.edge().to(),now)==WorldModel.Truth.PRESENT))r.add(IntelligenceIntent.Goal.GATHER);
        boolean miningRoute=navigation&&ExpeditionSafety.mineReady(world,now)&&world.truth("body.health.ready",now)==WorldModel.Truth.PRESENT
            &&world.truth("body.food.ready",now)==WorldModel.Truth.PRESENT
            &&world.truth("inventory.food.reserve30",now)==WorldModel.Truth.PRESENT
            &&world.truth("inventory.iron_pickaxe",now)==WorldModel.Truth.PRESENT
            &&world.truth("inventory.free6",now)==WorldModel.Truth.PRESENT
            &&RouteRevalidation.read(snapshot,now).stream().anyMatch(e->
                ExpeditionSafety.allowed(world,e.world(),e.edge().from(),e.edge().to(),now)&&(world.truth("private.route.mine."+e.world()+"."+e.edge().from()+"."+e.edge().to(),now)==WorldModel.Truth.PRESENT
                    ||!world.observations().containsKey(ExpeditionSafety.POLICY)&&world.truth("private.place.MINE_ENTRANCE."+e.world()+"."+e.edge().from(),now)==WorldModel.Truth.PRESENT));
        if(miningRoute||allowed.contains(InventorySkills.MINE)||allowed.contains(InventorySkills.EXCAVATE)){
            r.add(IntelligenceIntent.Goal.MINE);
            r.remove(IntelligenceIntent.Goal.EXPLORE);
        }
        if(allowed.contains(InventorySkills.PLACE)||productiveNavigation&&hasRoute(snapshot,now,"build"))r.add(IntelligenceIntent.Goal.BUILD);
        boolean preparationNavigation=navigation&&ordinary.stream().anyMatch(e->
            PreparationAccess.edgeAllowed(world,e.world(),e.edge().from(),e.edge().to(),now));
        if(craft||CraftOpportunity.next(snapshot,now).isPresent()
                ||preparationNavigation||productiveNavigation&&hasRoute(snapshot,now,"craft"))r.add(IntelligenceIntent.Goal.CRAFT);
        if(allowed.contains(InventorySkills.STOW)&&world.truth("storage.room_recipe_one_stack",now)==WorldModel.Truth.PRESENT
                ||productiveNavigation&&hasRoute(snapshot,now,"store"))r.add(IntelligenceIntent.Goal.STORE);
        // A verified storage prerequisite is productive; undirected walks
        // cannot create capacity and must not compete with this recovery.
        if(r.contains(IntelligenceIntent.Goal.STORE)&&world.truth("inventory.free6",now)==WorldModel.Truth.ABSENT)
            r.remove(IntelligenceIntent.Goal.EXPLORE);
        return Set.copyOf(r);
    }
    private static boolean hasRoute(BridgeContract.Snapshot snapshot,long now,String domain){
        return RouteRevalidation.read(snapshot,now).stream().anyMatch(e->
            ExpeditionSafety.ordinaryEdgeAllowed(snapshot.world(),e.world(),e.edge().from(),e.edge().to(),now)&&ExpeditionSafety.allowed(snapshot.world(),e.world(),e.edge().from(),e.edge().to(),now)&&snapshot.world().truth("private.route."+domain+"."+e.world()+"."+e.edge().from()+"."+e.edge().to(),now)==WorldModel.Truth.PRESENT);
    }
}

