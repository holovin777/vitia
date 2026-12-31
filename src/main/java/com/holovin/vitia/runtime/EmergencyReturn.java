package com.holovin.vitia.runtime;

import java.util.*;
import java.util.function.*;

/** A bounded, observation-driven retreat. A planned edge is never an execution receipt. */
public final class EmergencyReturn<T> {
    private List<T> remaining=List.of();
    private T observed;
    public void clear(){remaining=List.of();observed=null;}
    public void commit(T origin,List<T> path){
        observed=Objects.requireNonNull(origin);remaining=List.copyOf(path);
    }
    public Optional<T> next(T origin,BiPredicate<T,T> clearEdge){
        if(!Objects.equals(origin,observed)){
            if(remaining.isEmpty()||!Objects.equals(origin,remaining.getFirst())){clear();return Optional.empty();}
            observed=origin;
            remaining=List.copyOf(remaining.subList(1,remaining.size()));
        }
        if(remaining.isEmpty())return Optional.empty();
        T next=remaining.getFirst();
        if(!clearEdge.test(origin,next)){clear();return Optional.empty();}
        return Optional.of(next);
    }
    public int remaining(){return remaining.size();}
    /** A temporary hold must not bounce back to the same blocked frontier.
     * Resume at night only with a complete lit route or new closer lit progress. */
    public static <T> boolean resumeFromHold(ExpeditionSafety.Route<T> route,int blockedHint,ToIntFunction<T> hint){
        return route.reachesShelter()||!route.steps().isEmpty()&&hint.applyAsInt(route.steps().getLast())<blockedHint;
    }
    /** Nearby already-lit natural alcove, not a claim that a room is sealed.
     * Every traversed edge must be independently reversible and lit. */
    public static <T> List<T> temporaryHold(T origin,Function<T,List<T>> safeNeighbors,Predicate<T> hold){
        var queue=new ArrayDeque<T>();var paths=new HashMap<T,List<T>>();
        queue.add(origin);paths.put(origin,List.of());
        while(!queue.isEmpty()){
            T cell=queue.remove();var path=paths.get(cell);
            if(hold.test(cell))return path;
            if(path.size()>=4)continue;
            for(T next:safeNeighbors.apply(cell)){
                if(paths.containsKey(next)||paths.size()>=64)continue;
                var copy=new ArrayList<>(path);copy.add(next);
                paths.put(next,List.copyOf(copy));queue.add(next);
            }
        }
        return List.of();
    }
    /** All live physical and ownership checks are supplied by the adapter. */
    public record LightPermit<T>(T origin,T next,T target,long sampledAt){
        public boolean valid(T current,T requested,long now,boolean committed,boolean reversible,
                             boolean dark,boolean authorized){
            return committed&&reversible&&dark&&authorized&&Objects.equals(origin,current)
                &&Objects.equals(target,requested)&&now>=sampledAt&&now-sampledAt<3000;
        }
    }
}
