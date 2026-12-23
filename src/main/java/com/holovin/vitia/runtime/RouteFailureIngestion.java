package com.holovin.vitia.runtime;
import java.util.*;

/** One character/world scope. Caller supplies trusted stable edge identity, never a direction alone. */
public final class RouteFailureIngestion {
    public enum Status {RECORDED,DUPLICATE,STALE,WRONG_SCOPE,SATURATED}
    public record Evidence(UUID session,String character,String world,RoutePlanner.Edge edge,BlockedEdgeEvent event){
        public Evidence {Objects.requireNonNull(session);Objects.requireNonNull(character);Objects.requireNonNull(world);Objects.requireNonNull(edge);Objects.requireNonNull(event);}
    }
    private final String character,world;
    private final RouteMemory memory;
    private final Map<Evidence,Long> seen=new HashMap<>();
    public RouteFailureIngestion(String character,String world,RouteMemory memory){
        this.character=Objects.requireNonNull(character);this.world=Objects.requireNonNull(world);this.memory=Objects.requireNonNull(memory);
    }
    public synchronized Status ingest(Evidence evidence,long now){
        if(!character.equals(evidence.character())||!world.equals(evidence.world()))return Status.WRONG_SCOPE;
        if(!evidence.event().fresh(now))return Status.STALE;
        seen.entrySet().removeIf(e->!e.getKey().event().fresh(now));
        var edge=evidence.edge();
        if(edge.from().compareTo(edge.to())>0)edge=edge.reverse();
        var key=new Evidence(evidence.session(),character,world,edge,evidence.event());
        if(seen.containsKey(key))return Status.DUPLICATE;
        if(seen.size()>=4096)return Status.SATURATED;
        try{memory.failed(edge,evidence.event().observedAt());}
        catch(IllegalStateException e){return Status.SATURATED;}
        seen.put(key,now);
        return Status.RECORDED;
    }
}
