package com.holovin.vitia.runtime;
import java.util.*;

/** Historical topology is a hypothesis; only fresh observations enter verified routing. */
public final class VerifiedRouteGraph {
    public record Entry(RoutePlanner.Edge edge,long observedAt){
        public Entry{Objects.requireNonNull(edge);if(observedAt<0||edge.from().equals(edge.to()))throw new IllegalArgumentException("entry");}
    }
    public synchronized List<Entry> snapshot(){
        return observed.entrySet().stream().map(e->new Entry(e.getKey(),e.getValue())).toList();
    }
    public static VerifiedRouteGraph restore(String character,String world,int capacity,Collection<Entry> entries){
        var graph=new VerifiedRouteGraph(character,world,capacity);
        if(entries.size()>capacity)throw new IllegalArgumentException("capacity");
        for(var e:entries)if(graph.observed.putIfAbsent(key(e.edge()),e.observedAt())!=null)throw new IllegalArgumentException("duplicate edge");
        return graph;
    }
    private final String character,world;
    private final int capacity;
    private final Map<RoutePlanner.Edge,Long> observed=new HashMap<>();
    public VerifiedRouteGraph(String character,String world,int capacity){
        this.character=Objects.requireNonNull(character);this.world=Objects.requireNonNull(world);
        if(character.isBlank()||world.isBlank()||capacity<1||capacity>10000)throw new IllegalArgumentException("graph scope or capacity");
        this.capacity=capacity;
    }
    private static RoutePlanner.Edge key(RoutePlanner.Edge e){return e.from().compareTo(e.to())<=0?e:e.reverse();}
    public synchronized boolean observe(RouteRevalidation.Evidence evidence,long now){
        if(!character.equals(evidence.character())||!world.equals(evidence.world())||!evidence.fresh(now))return false;
        var edge=key(evidence.edge());
        if(!observed.containsKey(edge)&&observed.size()>=capacity){
            var oldest=observed.entrySet().stream().min(Comparator.<Map.Entry<RoutePlanner.Edge,Long>>comparingLong(Map.Entry::getValue).thenComparing(e->e.getKey().from()).thenComparing(e->e.getKey().to())).orElseThrow();
            if(now-oldest.getValue()<3000)return false;
            observed.remove(oldest.getKey());
        }
        observed.merge(edge,evidence.observedAt(),Math::max);return true;
    }
    public synchronized void invalidate(RoutePlanner.Edge edge){observed.remove(key(edge));}
    public synchronized int knownEdges(){return observed.size();}
    private Set<RoutePlanner.Edge> edges(long now,boolean freshOnly){
        var result=new HashSet<RoutePlanner.Edge>();
        observed.forEach((e,t)->{if(now>=t&&(!freshOnly||now-t<3000)){result.add(e);result.add(e.reverse());}});
        return Set.copyOf(result);
    }
    public synchronized RoutePlanner.Result verifiedPlan(String start,String target,long now,RouteMemory memory,int budget){
        return memory.plan(start,target,edges(now,true),budget);
    }
    /** Candidate topology only: every step must be re-observed before physical execution. */
    public synchronized RoutePlanner.Result hypothesis(String start,String target,long now,RouteMemory memory,int budget){
        return memory.plan(start,target,edges(now,false),budget);
    }
}
