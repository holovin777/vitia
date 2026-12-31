package com.holovin.vitia.runtime;

import java.util.*;
import java.util.function.*;

/** Bounded, read-only search for a real food prerequisite. No movement authority. */
public final class FoodApproach {
    private FoodApproach() {}
    private record Node<T>(T cell,T first,int distance) {}
    private record Ranked<T>(T cell,T first,int distance,int hint,long order) {}
    /** Search towards an observed target using a bounded best-first frontier.
     * A heuristic alone never creates a route: ready must verify a real stand. */
    public static <T> Optional<T> directedHop(T origin,Function<T,List<T>> neighbors,Predicate<T> ready,ToIntFunction<T> distanceHint){
        return directedHop(origin,neighbors,ready,distanceHint,512,Set.of());
    }
    /** A single shortest verified route. Unlike the independent alternative,
     * its first edge cannot intentionally take a longer detour back to the last cell.
     * The hint only breaks equal-depth ties; it cannot turn movement into progress. */
    public static <T> Optional<T> progressHop(T origin,Function<T,List<T>> neighbors,Predicate<T> ready,ToIntFunction<T> distanceHint){
        var queue=new PriorityQueue<Ranked<T>>(Comparator.<Ranked<T>>comparingInt(Ranked::distance)
            .thenComparingInt(Ranked::hint).thenComparingLong(Ranked::order));
        var seen=new HashSet<T>();seen.add(origin);
        long order=0;
        queue.add(new Ranked<>(origin,origin,0,Math.max(0,distanceHint.applyAsInt(origin)),order++));
        for(int expanded=0;!queue.isEmpty()&&expanded<768;expanded++){
            var n=queue.remove();
            if(n.distance()>0&&ready.test(n.cell()))return Optional.of(n.first());
            if(n.distance()>=48)continue;
            for(var next:neighbors.apply(n.cell())){
                if(seen.size()>=1024||!seen.add(next))continue;
                queue.add(new Ranked<>(next,n.distance()==0?next:n.first(),n.distance()+1,
                    Math.max(0,distanceHint.applyAsInt(next)),order++));
            }
        }
        return Optional.empty();
    }
    /** One primary route and one independently verified alternative; total search budget <= 768 expansions. */
    public static <T> List<T> directedHops(T origin,Function<T,List<T>> neighbors,Predicate<T> ready,ToIntFunction<T> distanceHint){
        var primary=directedHop(origin,neighbors,ready,distanceHint);
        if(primary.isEmpty())return List.of();
        var alternative=directedHop(origin,neighbors,ready,distanceHint,256,Set.of(primary.get()));
        return alternative.map(a->List.of(primary.get(),a)).orElseGet(()->List.of(primary.get()));
    }
    /** Smaller budget for optional productive work discovery on the Paper tick thread. */
    public static <T> List<T> workHops(T origin,Function<T,List<T>> neighbors,Predicate<T> ready,ToIntFunction<T> distanceHint){
        var primary=directedHop(origin,neighbors,ready,distanceHint,128,Set.of());
        if(primary.isEmpty())return List.of();
        var alternative=directedHop(origin,neighbors,ready,distanceHint,64,Set.of(primary.get()));
        return alternative.map(a->List.of(primary.get(),a)).orElseGet(()->List.of(primary.get()));
    }
    private static <T> Optional<T> directedHop(T origin,Function<T,List<T>> neighbors,Predicate<T> ready,ToIntFunction<T> distanceHint,int budget,Set<T> excludedFirst){
        var queue=new PriorityQueue<Ranked<T>>(Comparator.<Ranked<T>>comparingLong(n->n.distance()+2L*n.hint()).thenComparingLong(Ranked::order));
        var distance=new HashMap<T,Integer>();
        long order=0;
        distance.put(origin,0);
        queue.add(new Ranked<>(origin,origin,0,Math.max(0,distanceHint.applyAsInt(origin)),order++));
        int expanded=0;
        while(!queue.isEmpty()&&expanded<budget){
            var n=queue.remove();
            if(n.distance()!=distance.getOrDefault(n.cell(),Integer.MAX_VALUE))continue;
            expanded++;
            if(n.distance()>0&&ready.test(n.cell()))return Optional.of(n.first());
            if(n.distance()>=48)continue;
            for(T next:neighbors.apply(n.cell())){
                if(n.distance()==0&&excludedFirst.contains(next))continue;
                int d=n.distance()+1;
                if(d>=distance.getOrDefault(next,Integer.MAX_VALUE)||distance.size()>=1024&&!distance.containsKey(next))continue;
                distance.put(next,d);
                queue.add(new Ranked<>(next,n.distance()==0?next:n.first(),d,Math.max(0,distanceHint.applyAsInt(next)),order++));
            }
        }
        return Optional.empty();
    }
    public static <T> Optional<T> firstHop(T origin, Function<T,List<T>> neighbors, Predicate<T> ready) {
        var seen=new HashSet<T>();
        var queue=new ArrayDeque<Node<T>>();
        seen.add(origin);
        queue.add(new Node<>(origin,origin,0));
        while(!queue.isEmpty()){
            var node=queue.removeFirst();
            if(node.distance()>0&&ready.test(node.cell()))return Optional.of(node.first());
            if(node.distance()>=12)continue;
            for(T next:neighbors.apply(node.cell())){
                if(seen.size()>=128)break;
                if(seen.add(next))queue.addLast(new Node<>(next,node.distance()==0?next:node.first(),node.distance()+1));
            }
        }
        return Optional.empty();
    }
}

