package com.holovin.vitia;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** Bounded deterministic search; neighbors must already be safe reversible steps. */
final class DirectorFrontier {
    static final int MAX_STEPS=12, MAX_CELLS=160;
    private record Node<T>(T cell,Node<T> parent,int depth){}
    static <T> List<T> route(T start,Function<T,? extends Iterable<T>> neighbors,Predicate<T> unvisited){
        var queue=new ArrayDeque<Node<T>>();
        var seen=new HashSet<T>();
        queue.add(new Node<>(start,null,0));seen.add(start);
        int scanned=0;
        while(!queue.isEmpty()&&scanned++<MAX_CELLS){
            var n=queue.removeFirst();
            if(n.depth()>0&&unvisited.test(n.cell())){
                var path=new ArrayDeque<T>();
                for(var at=n;at.parent()!=null;at=at.parent())path.addFirst(at.cell());
                return List.copyOf(path);
            }
            if(n.depth()>=MAX_STEPS)continue;
            for(var next:neighbors.apply(n.cell())){
                if(seen.size()>=MAX_CELLS)break;
                if(seen.add(next))queue.addLast(new Node<>(next,n,n.depth()+1));
            }
        }
        return List.of();
    }
}
