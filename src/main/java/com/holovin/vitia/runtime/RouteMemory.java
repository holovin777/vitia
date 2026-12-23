package com.holovin.vitia.runtime;
import java.util.*;

/** Per-world route failure memory. Expiry permits re-observation, never proves safety. */
public final class RouteMemory {
    private record Failure(int count,long retryAt){}
    public record Entry(RoutePlanner.Edge edge,int count,long retryAt){
        public Entry {Objects.requireNonNull(edge);if(count<1||count>7||retryAt<0)throw new IllegalArgumentException("failure entry");}
    }
    public synchronized List<Entry> snapshot(){
        return failures.entrySet().stream().map(e->new Entry(e.getKey(),e.getValue().count(),e.getValue().retryAt())).toList();
    }
    public static RouteMemory restore(int capacity,Collection<Entry> entries){
        var memory=new RouteMemory(capacity);
        if(entries.size()>capacity)throw new IllegalArgumentException("capacity exceeded");
        for(var e:entries)if(memory.failures.putIfAbsent(key(e.edge()),new Failure(e.count(),e.retryAt()))!=null)
            throw new IllegalArgumentException("duplicate edge");
        return memory;
    }
    private final Map<RoutePlanner.Edge,Failure> failures=new HashMap<>();
    private final int capacity;
    public RouteMemory(int capacity){
        if(capacity<1||capacity>20000)throw new IllegalArgumentException("capacity");
        this.capacity=capacity;
    }
    private static RoutePlanner.Edge key(RoutePlanner.Edge e){
        return e.from().compareTo(e.to())<=0?e:e.reverse();
    }
    public synchronized void failed(RoutePlanner.Edge edge,long now){
        if(now<0)throw new IllegalArgumentException("time");
        var k=key(edge);var old=failures.get(k);
        if(old==null&&failures.size()>=capacity){
            var expired=failures.entrySet().stream().filter(e->e.getValue().retryAt()<=now)
                .min(Comparator.comparingLong(e->e.getValue().retryAt()));
            if(expired.isEmpty())throw new IllegalStateException("route memory saturated");
            failures.remove(expired.get().getKey());
        }
        int count=old==null?1:Math.min(7,old.count()+1);
        long delay=Math.min(300000L,5000L<<(count-1));
        failures.put(k,new Failure(count,Math.addExact(now,delay)));
    }
    public synchronized Set<RoutePlanner.Edge> deferred(long now){
        var result=new HashSet<RoutePlanner.Edge>();
        failures.forEach((e,f)->{if(now<f.retryAt())result.add(e);});
        return Set.copyOf(result);
    }
    public synchronized Set<RoutePlanner.Edge> needsRevalidation(long now){
        var result=new HashSet<RoutePlanner.Edge>();
        failures.forEach((e,f)->{if(now>=f.retryAt())result.add(e);});
        return Set.copyOf(result);
    }
    /** Call only after a fresh verified reversible observation. */
    public synchronized void verified(RoutePlanner.Edge edge){failures.remove(key(edge));}
    public synchronized RoutePlanner.Result plan(String start,String target,Set<RoutePlanner.Edge> verified,int budget){
        // Even expired failures remain excluded until explicitly revalidated.
        return RoutePlanner.plan(start,target,verified,Set.copyOf(failures.keySet()),budget);
    }
}
