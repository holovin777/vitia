package com.holovin.vitia.runtime;
import java.util.*;

public final class PrivateRouteEvidence {
    private PrivateRouteEvidence(){}
    public static List<RouteFailureIngestion.Evidence> read(BridgeContract.Snapshot snapshot,long now){
        if(snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()||now-snapshot.sampledAt()>=3000)return List.of();
        var facts=snapshot.world().facts(now);
        var result=new ArrayList<RouteFailureIngestion.Evidence>();
        for(String fact:facts){
            if(!fact.startsWith("private.history.edge.EXPLORE."))continue;
            var p=fact.split("\\.");
            if(p.length!=11||!id(p[8])||!id(p[9])||!id(p[10])||p[9].equals(p[10]))continue;
            try{
                var event=new BlockedEdgeEvent(Long.parseLong(p[4]),Long.parseLong(p[5]),p[6],Long.parseLong(p[7]));
                if(!event.fresh(now)||!facts.contains(event.fact()))continue;
                result.add(new RouteFailureIngestion.Evidence(snapshot.session(),snapshot.world().character(),p[8],new RoutePlanner.Edge(p[9],p[10]),event));
            }catch(IllegalArgumentException ignored){}
        }
        // Paper publishes at most one latched event. Reject ambiguity.
        return result.size()==1?List.copyOf(result):List.of();
    }
    private static boolean id(String s){return s.matches("[0-9a-f]{64}");}
}
