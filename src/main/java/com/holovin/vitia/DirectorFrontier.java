package com.holovin.vitia;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** Bounded deterministic search; neighbors must already be safe reversible steps. */
final class DirectorFrontier {
    static final int MAX_STEPS=12, MAX_CELLS=160;
    private record Node<T>(T cell,Node<T> parent,int depth){}
    // Incremental wider search for director mode. No world objects survive in the queue.
    static final class Survey<T>{
        static final int DEPTH=24, CELLS=1600, SLICE=40;
        private final ArrayDeque<Node<T>> queue=new ArrayDeque<>();
        private final Set<T> seen=new HashSet<>();
        Survey(T origin){queue.add(new Node<>(origin,null,0));seen.add(origin);}
        boolean finished(){return queue.isEmpty();}
        List<T> advance(Function<T,? extends Iterable<T>> neighbors,Predicate<T> unvisited){
            for(int i=0;i<SLICE&&!queue.isEmpty();i++){
                var n=queue.removeFirst();
                if(n.depth()>0&&unvisited.test(n.cell())){
                    var path=new ArrayDeque<T>();
                    for(var at=n;at.parent()!=null;at=at.parent())path.addFirst(at.cell());
                    queue.clear();
                    return List.copyOf(path);
                }
                if(n.depth()>=DEPTH||seen.size()>=CELLS)continue;
                for(var next:neighbors.apply(n.cell())){
                    if(seen.size()>=CELLS)break;
                    if(seen.add(next))queue.addLast(new Node<>(next,n,n.depth()+1));
                }
            }
            return List.of();
        }
    }
    static <T> boolean revalidate(T origin,Collection<T> path,java.util.function.BiPredicate<T,T> reversible){
        if(path.isEmpty()||path.size()>Survey.DEPTH)return false;
        T from=origin;
        for(T step:path){
            if(!reversible.test(from,step))return false;
            from=step;
        }
        return true;
    }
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
