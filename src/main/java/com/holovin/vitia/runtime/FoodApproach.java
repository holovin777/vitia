package com.holovin.vitia.runtime;

import java.util.*;
import java.util.function.*;

/** Bounded, read-only search for a real food prerequisite. No movement authority. */
public final class FoodApproach {
    private FoodApproach() {}
    private record Node<T>(T cell,T first,int distance) {}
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
