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
        var queue=new PriorityQueue<Ranked<T>>(Comparator.<Ranked<T>>comparingLong(n->n.distance()+2L*n.hint()).thenComparingLong(Ranked::order));
        var distance=new HashMap<T,Integer>();
        long order=0;
        distance.put(origin,0);
        queue.add(new Ranked<>(origin,origin,0,Math.max(0,distanceHint.applyAsInt(origin)),order++));
        int expanded=0;
        while(!queue.isEmpty()&&expanded<512){
            var n=queue.remove();
            if(n.distance()!=distance.getOrDefault(n.cell(),Integer.MAX_VALUE))continue;
            expanded++;
            if(n.distance()>0&&ready.test(n.cell()))return Optional.of(n.first());
            if(n.distance()>=48)continue;
            for(T next:neighbors.apply(n.cell())){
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
