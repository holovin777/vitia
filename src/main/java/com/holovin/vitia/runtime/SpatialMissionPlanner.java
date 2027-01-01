package com.holovin.vitia.runtime;
import java.util.*;
import java.sql.SQLException;

/** Shadow mission routing. Every proposed step still requires live Paper validation. */
public final class SpatialMissionPlanner {
    private SpatialMissionPlanner(){}
    public enum Status {STALE,NOT_SPATIAL,ORIGIN_UNKNOWN,TARGET_UNKNOWN,AMBIGUOUS,AT_TARGET,ROUTE_HYPOTHESIS,UNREACHABLE,BUDGET_EXHAUSTED}
    public record Decision(Status status,List<String> steps,boolean rememberedTarget){
        public Decision{steps=List.copyOf(steps);}
    }
    private static Decision empty(Status status){return new Decision(status,List.of(),false);}
    public static Decision plan(BridgeContract.Snapshot snapshot,IntelligenceIntent intent,long now,RouteStore store)throws SQLException{
        var binding=SpatialGoalBinding.bind(snapshot,intent,now);
        switch(binding.status()){
            case STALE:return empty(Status.STALE);
            case NOT_SPATIAL:break;
            case AMBIGUOUS:return empty(Status.AMBIGUOUS);
            default:break;
        }
        // Clear cardinal observations originate at the current centered body cell.
        var clear=RouteRevalidation.read(snapshot,now);
        if(clear.isEmpty())return empty(Status.ORIGIN_UNKNOWN);
        String world=clear.getFirst().world(),origin=clear.getFirst().edge().from();
        if(clear.stream().anyMatch(e->!world.equals(e.world())||!origin.equals(e.edge().from())))return empty(Status.ORIGIN_UNKNOWN);
        if(intent.goal()==IntelligenceIntent.Goal.MINE&&!ExpeditionSafety.mineReady(snapshot.world(),now))return empty(Status.UNREACHABLE);
        if(intent.goal()!=IntelligenceIntent.Goal.MINE){
            clear=clear.stream().filter(e->ExpeditionSafety.ordinaryEdgeAllowed(snapshot.world(),e.world(),e.edge().from(),e.edge().to(),now)).toList();
            if(clear.isEmpty())return empty(Status.UNREACHABLE);
        }
        if(intent.goal()!=IntelligenceIntent.Goal.EAT){
            clear=clear.stream().filter(e->ExpeditionSafety.allowed(snapshot.world(),e.world(),e.edge().from(),e.edge().to(),now)).toList();
            if(clear.isEmpty())return empty(Status.UNREACHABLE);
        }
        if(intent.goal()==IntelligenceIntent.Goal.EXPLORE)return explore(snapshot,now,store,clear,world);
        // Keep the parent goal across prerequisite movement. No generic exploration
        // fallback for farm/repair/storage: the destination must remain physically useful.
        String workDomain=switch(intent.goal()){
            case MAINTAIN->"maintenance";case BUILD->"build";case STORE->"store";case CRAFT->"craft";default->null;
        };
        if(workDomain!=null){
            boolean ready=switch(intent.goal()){
                case MAINTAIN->snapshot.permitted().contains(InventorySkills.HARVEST)||snapshot.permitted().contains(InventorySkills.PLANT);
                case BUILD->snapshot.permitted().contains(InventorySkills.PLACE);
                case CRAFT->CraftOpportunity.next(snapshot,now).isPresent();
                case STORE->snapshot.permitted().contains(InventorySkills.STOW)
                    &&snapshot.world().truth("storage.room_recipe_one_stack",now)==WorldModel.Truth.PRESENT;
                default->false;
            };
            if(ready)return empty(Status.AT_TARGET);
            var memory=store.load(snapshot.world().character(),world,20000);
            var blocked=new HashSet<RoutePlanner.Edge>(memory.deferred(now));
            blocked.addAll(memory.needsRevalidation(now));
            var visits=store.explorationVisits(snapshot.world().character(),world,origin,snapshot.sampledAt(),
                clear.stream().map(e->e.edge().to()).toList());
            return clear.stream().filter(e->!blocked.contains(e.edge())&&!blocked.contains(e.edge().reverse()))
                .filter(e->snapshot.world().truth("private.route."+workDomain+"."+world+"."+origin+"."+e.edge().to(),now)==WorldModel.Truth.PRESENT)
                .filter(e->intent.goal()!=IntelligenceIntent.Goal.CRAFT||snapshot.world().truth("inventory.food.reserve30",now)!=WorldModel.Truth.ABSENT
                    ||PreparationAccess.edgeAllowed(snapshot.world(),world,origin,e.edge().to(),now))
                .min(Comparator.<RouteRevalidation.Evidence>comparingLong(e->visits.getOrDefault(e.edge().to(),-1L)).thenComparing(e->e.edge().to()))
                .map(e->new Decision(Status.ROUTE_HYPOTHESIS,List.of(e.edge().to()),false)).orElseGet(()->empty(Status.TARGET_UNKNOWN));
        }
        if(intent.goal()==IntelligenceIntent.Goal.GATHER){
            if(snapshot.permitted().contains(InventorySkills.TIMBER))return empty(Status.AT_TARGET);
            var memory=store.load(snapshot.world().character(),world,20000);
            var blocked=new HashSet<RoutePlanner.Edge>(memory.deferred(now));
            blocked.addAll(memory.needsRevalidation(now));
            var visits=store.explorationVisits(snapshot.world().character(),world,origin,snapshot.sampledAt(),clear.stream().map(e->e.edge().to()).toList());
            return clear.stream().filter(e->!blocked.contains(e.edge())&&!blocked.contains(e.edge().reverse()))
                .filter(e->snapshot.world().truth("private.route.timber."+world+"."+origin+"."+e.edge().to(),now)==WorldModel.Truth.PRESENT)
                .min(Comparator.<RouteRevalidation.Evidence>comparingLong(e->visits.getOrDefault(e.edge().to(),-1L)).thenComparing(e->e.edge().to()))
                .map(e->new Decision(Status.ROUTE_HYPOTHESIS,List.of(e.edge().to()),false)).orElseGet(()->empty(Status.TARGET_UNKNOWN));
        }
        if(intent.goal()==IntelligenceIntent.Goal.EAT){
            if((snapshot.world().truth("inventory.bread",now)==WorldModel.Truth.PRESENT
                    &&!IntelligenceIntent.daytimeProvisionNeeded(snapshot.world(),now))
                    ||(snapshot.world().truth("inventory.wheat3",now)!=WorldModel.Truth.PRESENT
                        &&(snapshot.permitted().contains(InventorySkills.HARVEST)||snapshot.permitted().contains(InventorySkills.TAKE_WHEAT)))
                    ||snapshot.permitted().contains(InventorySkills.CRAFT_BREAD)
                    ||snapshot.permitted().contains(InventorySkills.PORTABLE_BREAD))return empty(Status.AT_TARGET);
            // A fresh physical hint may rank a clear edge, but cannot authorize a move.
            var memory=store.load(snapshot.world().character(),world,20000);
            var blocked=new HashSet<RoutePlanner.Edge>(memory.deferred(now));
            blocked.addAll(memory.needsRevalidation(now));
            var visits=store.explorationVisits(snapshot.world().character(),world,origin,snapshot.sampledAt(),
                clear.stream().map(e->e.edge().to()).toList());
            var hint=clear.stream().filter(e->!blocked.contains(e.edge())&&!blocked.contains(e.edge().reverse()))
                .filter(e->snapshot.world().truth("private.route.food."+world+"."+origin+"."+e.edge().to(),now)==WorldModel.Truth.PRESENT)
                .min(Comparator.<RouteRevalidation.Evidence>comparingLong(e->visits.getOrDefault(e.edge().to(),-1L)).thenComparing(e->e.edge().to()));
            if(hint.isPresent())return new Decision(Status.ROUTE_HYPOTHESIS,List.of(hint.get().edge().to()),false);
            if(IntelligenceIntent.daytimeProvisionNeeded(snapshot.world(),now)||!FoodAccess.allowUndirectedSearch(snapshot.world(),now))return empty(Status.TARGET_UNKNOWN);
            return explore(snapshot,now,store,clear,world);
        }
        boolean prospect=intent.goal()==IntelligenceIntent.Goal.MINE
                &&snapshot.world().truth("inventory.iron_pickaxe",now)==WorldModel.Truth.PRESENT
                &&snapshot.world().truth("mining.target.access",now)!=WorldModel.Truth.PRESENT;
        if(intent.goal()==IntelligenceIntent.Goal.MINE){
            if(snapshot.world().truth("mining.target.access",now)==WorldModel.Truth.PRESENT
                ||snapshot.permitted().contains(InventorySkills.EXCAVATE)&&snapshot.world().truth("mining.wall.access",now)==WorldModel.Truth.PRESENT)
                return empty(Status.AT_TARGET);
            var memory=store.load(snapshot.world().character(),world,20000);
            var blocked=new HashSet<RoutePlanner.Edge>(memory.deferred(now));
            blocked.addAll(memory.needsRevalidation(now));
            var visits=store.explorationVisits(snapshot.world().character(),world,origin,snapshot.sampledAt(),
                clear.stream().map(e->e.edge().to()).toList());
            var hint=clear.stream().filter(e->!blocked.contains(e.edge())&&!blocked.contains(e.edge().reverse()))
                .filter(e->snapshot.world().truth("private.route.mine."+world+"."+origin+"."+e.edge().to(),now)==WorldModel.Truth.PRESENT)
                .min(Comparator.<RouteRevalidation.Evidence>comparingLong(e->visits.getOrDefault(e.edge().to(),-1L)).thenComparing(e->e.edge().to()));
            if(hint.isPresent())return new Decision(Status.ROUTE_HYPOTHESIS,List.of(hint.get().edge().to()),false);
            if(snapshot.world().observations().containsKey(ExpeditionSafety.POLICY))return empty(Status.TARGET_UNKNOWN);
        }
        String target;boolean remembered=binding.target().isEmpty();
        if(remembered){
            var entry=store.landmark(snapshot.world().character(),world,SpatialGoalBinding.place(intent.goal()).orElseThrow());
            if(entry.isEmpty()||entry.get().observedAt()>now)return prospect?explore(snapshot,now,store,clear,world):empty(Status.TARGET_UNKNOWN);
            target=entry.get().cell();
        }else{
            var t=binding.target().orElseThrow();
            if(!world.equals(t.world()))return empty(Status.TARGET_UNKNOWN);
            target=t.cell();
        }
        if(origin.equals(target))return prospect?explore(snapshot,now,store,clear,world):new Decision(Status.AT_TARGET,List.of(),remembered);
        var graph=store.loadTopology(snapshot.world().character(),world,10000);
        for(var e:clear)graph.observe(e,now);
        var memory=store.load(snapshot.world().character(),world,20000);
        var route=graph.hypothesis(origin,target,now,memory,10000);
        var status=switch(route.status()){
            case FOUND->Status.ROUTE_HYPOTHESIS;
            case UNREACHABLE->Status.UNREACHABLE;
            case BUDGET_EXHAUSTED->Status.BUDGET_EXHAUSTED;
        };
        if(status==Status.UNREACHABLE&&prospect)return explore(snapshot,now,store,clear,world);
        return new Decision(status,route.steps(),remembered);
    }
    private static Decision explore(BridgeContract.Snapshot snapshot,long now,RouteStore store,List<RouteRevalidation.Evidence> clear,String world)throws SQLException{
        var graph=store.loadTopology(snapshot.world().character(),world,10000);
        var memory=store.load(snapshot.world().character(),world,20000);
        var blocked=new HashSet<RoutePlanner.Edge>(memory.deferred(now));
        blocked.addAll(memory.needsRevalidation(now));
        var known=graph.snapshot();
        var visits=store.explorationVisits(snapshot.world().character(),world,clear.getFirst().edge().from(),snapshot.sampledAt(),
                clear.stream().map(e->e.edge().to()).toList());
        // Prefer unvisited or least recently occupied cells before topology degree.
        return clear.stream().filter(e->!blocked.contains(e.edge())&&!blocked.contains(e.edge().reverse()))
            .min(Comparator.<RouteRevalidation.Evidence>comparingLong(e->visits.getOrDefault(e.edge().to(),-1L))
                .thenComparingInt(e->snapshot.world().truth(
                    "private.route.dark."+e.world()+"."+e.edge().from()+"."+e.edge().to(),now)==WorldModel.Truth.PRESENT?1:0)
                .thenComparingLong(e->known.stream().filter(k->k.edge().from().equals(e.edge().to())||k.edge().to().equals(e.edge().to())).count())
                .thenComparingLong(e->known.stream().filter(k->k.edge().from().equals(e.edge().to())||k.edge().to().equals(e.edge().to())).mapToLong(VerifiedRouteGraph.Entry::observedAt).max().orElse(0))
                .thenComparing(e->e.edge().to()))
            .map(e->new Decision(Status.ROUTE_HYPOTHESIS,List.of(e.edge().to()),false))
            .orElseGet(()->empty(Status.UNREACHABLE));
    }
}

