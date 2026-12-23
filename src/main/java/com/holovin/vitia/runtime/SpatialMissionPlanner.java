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
            case NOT_SPATIAL:return empty(Status.NOT_SPATIAL);
            case AMBIGUOUS:return empty(Status.AMBIGUOUS);
            default:break;
        }
        // Clear cardinal observations originate at the current centered body cell.
        var clear=RouteRevalidation.read(snapshot,now);
        if(clear.isEmpty())return empty(Status.ORIGIN_UNKNOWN);
        String world=clear.getFirst().world(),origin=clear.getFirst().edge().from();
        if(clear.stream().anyMatch(e->!world.equals(e.world())||!origin.equals(e.edge().from())))return empty(Status.ORIGIN_UNKNOWN);
        String target;boolean remembered=binding.target().isEmpty();
        if(remembered){
            var entry=store.landmark(snapshot.world().character(),world,SpatialGoalBinding.place(intent.goal()).orElseThrow());
            if(entry.isEmpty()||entry.get().observedAt()>now)return empty(Status.TARGET_UNKNOWN);
            target=entry.get().cell();
        }else{
            var t=binding.target().orElseThrow();
            if(!world.equals(t.world()))return empty(Status.TARGET_UNKNOWN);
            target=t.cell();
        }
        if(origin.equals(target))return new Decision(Status.AT_TARGET,List.of(),remembered);
        var graph=store.loadTopology(snapshot.world().character(),world,10000);
        for(var e:clear)graph.observe(e,now);
        var memory=store.load(snapshot.world().character(),world,20000);
        var route=graph.hypothesis(origin,target,now,memory,10000);
        var status=switch(route.status()){
            case FOUND->Status.ROUTE_HYPOTHESIS;
            case UNREACHABLE->Status.UNREACHABLE;
            case BUDGET_EXHAUSTED->Status.BUDGET_EXHAUSTED;
        };
        return new Decision(status,route.steps(),remembered);
    }
}
