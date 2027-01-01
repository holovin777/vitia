package com.holovin.vitia.runtime;

import java.util.*;
import java.util.function.*;

/** Read-only routing along a loaded, reversible, radius-bounded physical graph. */
public final class MineApproach {
    private MineApproach(){}
    public enum Status { APPROACH_WORK, APPROACH_ENTRANCE, DESCEND_VERIFIED_PREFIX, NO_VERIFIED_PATH, NO_WORK_ON_PREFIX }
    public record Plan<T>(Status status,Optional<T> hop){}
    // Called only after exact registered-cell, material, ownership, floor,
    // fluid and visibility checks. Never permit a support or unrelated roof.
    public static boolean repairClearance(int height,boolean lower,boolean blockedStand,String edge){
        return height>=0&&height<=1&&blockedStand&&"TARGET_STAND".equals(edge)
            ||height==2&&lower&&!blockedStand&&("FORWARD_GEOMETRY".equals(edge)||"RETURN_GEOMETRY".equals(edge));
    }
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
        // Keep indices from the original remembered prefix. Removing blocked
        // cells would silently turn two non-adjacent stairs into neighbors.
        if(current>=0&&current+1<prefix.size()&&neighbors.apply(origin).contains(prefix.get(current+1)))
            return new Plan<>(Status.DESCEND_VERIFIED_PREFIX,Optional.of(prefix.get(current+1)));
        // A blocked mouth is not proof that the rest of the shaft is isolated.
        // Look for a reachable alternate entry with a real reversible continuation.
        // When already on the shaft, only consider farther entries, not a loop
        // back to the mouth. The graph itself must prove the entire detour.
        var entries=new LinkedHashSet<T>();
        for(int n=Math.max(0,current+1);n+1<prefix.size();n++)
            if(neighbors.apply(prefix.get(n)).contains(prefix.get(n+1)))entries.add(prefix.get(n));
        if(!entries.isEmpty()){
            var route=ExpeditionSafety.search(origin,neighbors,entries::contains,
                cell->entries.stream().mapToInt(t->distance.applyAsInt(cell,t)).min().orElse(0));
            if(route.reachesShelter()&&!route.steps().isEmpty())
                return new Plan<>(Status.APPROACH_ENTRANCE,Optional.of(route.steps().getFirst()));
        }
        return new Plan<>(current==prefix.size()-1&&current>=0?Status.NO_WORK_ON_PREFIX:Status.NO_VERIFIED_PATH,Optional.empty());
    }
}
