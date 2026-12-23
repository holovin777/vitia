package com.holovin.vitia.runtime;
import java.util.*;

/** Historical diagnostic only. Never interpreted as a current mission binding. */
public record BlockedEdgeEvent(long cursor,long issued,String direction,long observedAt){
    public BlockedEdgeEvent{
        if(cursor<1||issued<1||observedAt<issued||!Set.of("north","east","south","west").contains(direction))
            throw new IllegalArgumentException("invalid blockage event");
    }
    public boolean fresh(long now){return now>=observedAt&&now-observedAt<5000;}
    public String fact(){return "history.edge.EXPLORE."+cursor+"."+issued+"."+direction+"."+observedAt;}
    public static List<String> describe(WorldModel world,long now){
        var result=new TreeSet<String>();
        for(String fact:world.facts(now)){
            if(!fact.startsWith("history.edge.EXPLORE."))continue;
            var parts=fact.split("\\.");
            if(parts.length!=7)continue;
            try{
                var event=new BlockedEdgeEvent(Long.parseLong(parts[3]),Long.parseLong(parts[4]),parts[5],Long.parseLong(parts[6]));
                if(event.fresh(now))result.add(event.fact());
            }catch(IllegalArgumentException ignored){}
        }
        return List.copyOf(result);
    }
}
