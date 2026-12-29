package com.holovin.vitia.runtime;

import java.sql.SQLException;
import java.util.*;

/** Core survival return. A distinct non-mailbox cursor and permission cannot authorize exploration. */
public final class HomeReturn {
    private HomeReturn(){}
    public static final long CURSOR=Long.MAX_VALUE-1;
    public static final String SKILL="navigation.return";
    public static String fact(String world,String from,String to){return "private.route.home."+world+"."+from+"."+to;}
    private static boolean window(BridgeContract.Snapshot snapshot,long now){
        return CoreAffordances.fresh(snapshot,now)
            &&snapshot.world().truth("body.alive",now)==WorldModel.Truth.PRESENT
            &&snapshot.world().truth("home.return.window",now)==WorldModel.Truth.PRESENT;
    }
    public static Optional<IntelligenceIntent> request(BridgeContract.Snapshot snapshot,long now){
        if(!window(snapshot,now)||!snapshot.permitted().contains(SKILL)
                ||snapshot.world().truth("body.sheltered",now)!=WorldModel.Truth.ABSENT)return Optional.empty();
        return Optional.of(new IntelligenceIntent(CURSOR,now,IntelligenceIntent.Goal.EXPLORE));
    }
    public static Optional<IntelligenceIntent> validate(NavigationCommand command,BridgeContract.Snapshot snapshot,long now){
        if(command.cursor()!=CURSOR||command.goal()!=IntelligenceIntent.Goal.EXPLORE||!window(snapshot,now))return Optional.empty();
        var intent=new IntelligenceIntent(CURSOR,command.issued(),command.goal());
        return intent.fresh(now)?Optional.of(intent):Optional.empty();
    }
    public static boolean edgeAllowed(BridgeContract.Snapshot snapshot,NavigationCommand command,long now){
        return validate(command,snapshot,now).isPresent()&&snapshot.permitted().contains(SKILL)
            &&snapshot.world().truth("body.sheltered",now)==WorldModel.Truth.ABSENT
            &&snapshot.world().truth(fact(command.world(),command.from(),command.to()),now)==WorldModel.Truth.PRESENT;
    }
    public static SpatialMissionPlanner.Decision plan(BridgeContract.Snapshot snapshot,long now,RouteStore store)throws SQLException{
        var clear=RouteRevalidation.read(snapshot,now);
        if(request(snapshot,now).isEmpty()||clear.isEmpty())return new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.UNREACHABLE,List.of(),false);
        var first=clear.getFirst();
        var memory=store.load(snapshot.world().character(),first.world(),20000);
        var blocked=new HashSet<RoutePlanner.Edge>(memory.deferred(now));
        blocked.addAll(memory.needsRevalidation(now));
        return clear.stream().filter(e->first.world().equals(e.world())&&first.edge().from().equals(e.edge().from()))
            .filter(e->!blocked.contains(e.edge())&&!blocked.contains(e.edge().reverse()))
            .filter(e->snapshot.world().truth(fact(e.world(),e.edge().from(),e.edge().to()),now)==WorldModel.Truth.PRESENT)
            .findFirst().map(e->new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,List.of(e.edge().to()),false))
            .orElseGet(()->new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.UNREACHABLE,List.of(),false));
    }
}
