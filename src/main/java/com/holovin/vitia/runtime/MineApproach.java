package com.holovin.vitia.runtime;

import java.util.*;
import java.util.function.*;

/** Read-only routing along a loaded, reversible, radius-bounded physical graph. */
public final class MineApproach {
    private MineApproach(){}
    public enum Status { APPROACH_WORK, APPROACH_ENTRANCE, DESCEND_VERIFIED_PREFIX, NO_VERIFIED_PATH, NO_WORK_ON_PREFIX }
    public record Plan<T>(Status status,Optional<T> hop){}
    public static <T> Plan<T> plan(T origin,T entrance,List<T> prefix,Set<T> work,
            Function<T,List<T>> neighbors,ToIntBiFunction<T,T> distance){
        // Prefer actionable stands, not the legacy entrance state. Restrict
        // the search to the supplied physical graph; never use partial paths.
        if(!work.isEmpty()){
            var route=ExpeditionSafety.search(origin,neighbors,work::contains,
                cell->work.stream().mapToInt(t->distance.applyAsInt(cell,t)).min().orElse(0));
            if(route.reachesShelter()&&!route.steps().isEmpty())
                return new Plan<>(Status.APPROACH_WORK,Optional.of(route.steps().getFirst()));
        }
        int current=prefix.indexOf(origin);
        if(current<0&&!origin.equals(entrance)){
            int mouth=prefix.indexOf(entrance);
            // Do not lead a prepared miner to a known mouth with no live
            // continuation. A verified work stand above already won if present.
            if(mouth<0||mouth+1>=prefix.size()||!neighbors.apply(entrance).contains(prefix.get(mouth+1)))
                return new Plan<>(Status.NO_VERIFIED_PATH,Optional.empty());
            var route=ExpeditionSafety.search(origin,neighbors,entrance::equals,cell->distance.applyAsInt(cell,entrance));
            if(route.reachesShelter()&&!route.steps().isEmpty())
                return new Plan<>(Status.APPROACH_ENTRANCE,Optional.of(route.steps().getFirst()));
            return new Plan<>(Status.NO_VERIFIED_PATH,Optional.empty());
        }
        // Never bounce back to the entrance if already on the shaft. Advance
        // only to a deeper recorded stand via a live reversible adjacent edge.
        if(current>=0&&current+1<prefix.size()){
            T next=prefix.get(current+1);
            if(neighbors.apply(origin).contains(next))return new Plan<>(Status.DESCEND_VERIFIED_PREFIX,Optional.of(next));
            return new Plan<>(Status.NO_VERIFIED_PATH,Optional.empty());
        }
        return new Plan<>(Status.NO_WORK_ON_PREFIX,Optional.empty());
    }
}
