package com.holovin.vitia.runtime;
import java.util.*;
import java.sql.SQLException;

/** Shadow advice only: a local alternative is not proof of a route to the mission target. */
public final class RouteAdvice {
    private RouteAdvice(){}
    public record Assessment(int available,int deferred,int awaitingRevalidation){}
    public static Assessment assess(BridgeContract.Snapshot snapshot,long now,RouteStore store)throws SQLException{
        var clear=RouteRevalidation.read(snapshot,now);
        if(clear.isEmpty())return new Assessment(0,0,0);
        String world=clear.getFirst().world();
        String origin=clear.getFirst().edge().from();
        if(clear.stream().anyMatch(e->!world.equals(e.world())||!origin.equals(e.edge().from())))return new Assessment(0,0,0);
        var memory=store.load(snapshot.world().character(),world,20000);
        var deferred=memory.deferred(now);var expired=memory.needsRevalidation(now);
        int available=0,waiting=0,recheck=0;
        var seen=new HashSet<RoutePlanner.Edge>();
        for(var e:clear){
            var edge=e.edge();
            if(!seen.add(edge))continue;
            if(deferred.contains(edge)||deferred.contains(edge.reverse()))waiting++;
            else if(expired.contains(edge)||expired.contains(edge.reverse()))recheck++;
            else available++;
        }
        return new Assessment(available,waiting,recheck);
    }
}
