package com.holovin.vitia.runtime;
import java.util.*;

/** Trusted Paper observation, not an instruction to traverse an edge. */
public final class RouteRevalidation {
    private RouteRevalidation(){}
    public record Evidence(String character,String world,RoutePlanner.Edge edge,long observedAt,boolean forward,boolean reverse){
        public Evidence{
            Objects.requireNonNull(character);Objects.requireNonNull(world);Objects.requireNonNull(edge);
            if(character.isBlank()||!id(world)||!id(edge.from())||!id(edge.to())||edge.from().equals(edge.to())||observedAt<0)
                throw new IllegalArgumentException("invalid route observation");
        }
        public boolean fresh(long now){return forward&&reverse&&now>=observedAt&&now-observedAt<3000;}
    }
    public static List<Evidence> read(BridgeContract.Snapshot snapshot,long now){
        if(snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()||now-snapshot.sampledAt()>=3000
                ||snapshot.world().truth("body.alive",now)!=WorldModel.Truth.PRESENT)return List.of();
        var result=new ArrayList<Evidence>();
        for(String fact:snapshot.world().facts(now)){
            if(!fact.startsWith("private.route.clear."))continue;
            var p=fact.split("\\.");
            if(p.length!=7)continue;
            try{
                var e=new Evidence(snapshot.world().character(),p[3],new RoutePlanner.Edge(p[4],p[5]),Long.parseLong(p[6]),true,true);
                if(e.fresh(now)&&Math.abs(e.observedAt()-snapshot.sampledAt())<1000)result.add(e);
            }catch(IllegalArgumentException ignored){}
        }
        return result.size()<=4?List.copyOf(result):List.of();
    }
    private static boolean id(String s){return s.matches("[0-9a-f]{64}");}
}
