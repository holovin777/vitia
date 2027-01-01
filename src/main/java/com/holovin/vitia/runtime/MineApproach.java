package com.holovin.vitia.runtime;

import java.util.*;
import java.util.function.*;

/** Read-only routing along a loaded, reversible, radius-bounded physical graph. */
public final class MineApproach {
    private MineApproach(){}
    public enum Status { APPROACH_WORK, APPROACH_ENTRANCE, DESCEND_VERIFIED_PREFIX, NO_VERIFIED_PATH, NO_WORK_ON_PREFIX, APPROACH_ORE, APPROACH_REPAIR, APPROACH_WALL, AT_ORE, AT_REPAIR, AT_WALL, RETURN_BUDGET }
    public record Plan<T>(Status status,Optional<T> hop){}
    // Called only after exact registered-cell, material, ownership, floor,
    // fluid and visibility checks. Never permit a support or unrelated roof.
    public static boolean repairClearance(int height,boolean lower,boolean blockedStand,String edge){
        return height>=0&&height<=1&&blockedStand&&"TARGET_STAND".equals(edge)
            ||height==2&&lower&&!blockedStand&&("FORWARD_GEOMETRY".equals(edge)||"RETURN_GEOMETRY".equals(edge));
    }
    /** Ordered physical work, then bounded descent. At-target results retain
     * the real physical action; they never become a navigation loop. */
    public static <T> Plan<T> productivePlan(T origin,T entrance,List<T> prefix,
            Set<T> ore,Set<T> repair,Set<T> wall,Function<T,List<T>> neighbors,
            ToIntBiFunction<T,T> distance,int outbound){
        if(ore.contains(origin))return new Plan<>(Status.AT_ORE,Optional.empty());
        var route=workRoute(origin,ore,neighbors,distance,outbound);
        if(route.isPresent())return new Plan<>(Status.APPROACH_ORE,route);
        if(repair.contains(origin))return new Plan<>(Status.AT_REPAIR,Optional.empty());
        route=workRoute(origin,repair,neighbors,distance,outbound);
        if(route.isPresent())return new Plan<>(Status.APPROACH_REPAIR,route);
        // A shallow generic stone face must not monopolize a productive
        // shaft. Continue the verified descent while a round trip fits.
        if(outbound>0){
            var progress=plan(origin,entrance,prefix,Set.of(),neighbors,distance,outbound);
            if(progress.hop().isPresent())return progress;
        }
        if(wall.contains(origin))return new Plan<>(Status.AT_WALL,Optional.empty());
        route=workRoute(origin,wall,neighbors,distance,outbound);
        if(route.isPresent())return new Plan<>(Status.APPROACH_WALL,route);
        if(outbound<=0)return new Plan<>(Status.RETURN_BUDGET,Optional.empty());
        return plan(origin,entrance,prefix,Set.of(),neighbors,distance,outbound);
    }
    private static <T> Optional<T> workRoute(T origin,Set<T> targets,
            Function<T,List<T>> neighbors,ToIntBiFunction<T,T> distance,int outbound){
        if(targets.isEmpty()||outbound<=0)return Optional.empty();
        var route=ExpeditionSafety.search(origin,neighbors,targets::contains,
            cell->targets.stream().mapToInt(t->distance.applyAsInt(cell,t)).min().orElse(0),outbound);
        return route.reachesShelter()&&!route.steps().isEmpty()?Optional.of(route.steps().getFirst()):Optional.empty();
    }
    public static <T> Plan<T> plan(T origin,T entrance,List<T> prefix,Set<T> work,
            Function<T,List<T>> neighbors,ToIntBiFunction<T,T> distance){
        return plan(origin,entrance,prefix,work,neighbors,distance,48);
    }
    private static <T> Plan<T> plan(T origin,T entrance,List<T> prefix,Set<T> work,
            Function<T,List<T>> neighbors,ToIntBiFunction<T,T> distance,int outbound){
        // Prefer actionable stands, not the legacy entrance state. Restrict
        // the search to the supplied physical graph; never use partial paths.
        if(!work.isEmpty()){
            var route=ExpeditionSafety.search(origin,neighbors,work::contains,
                cell->work.stream().mapToInt(t->distance.applyAsInt(cell,t)).min().orElse(0),outbound);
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
                cell->entries.stream().mapToInt(t->distance.applyAsInt(cell,t)).min().orElse(0),outbound);
            if(route.reachesShelter()&&!route.steps().isEmpty())
                return new Plan<>(Status.APPROACH_ENTRANCE,Optional.of(route.steps().getFirst()));
        }
        return new Plan<>(current==prefix.size()-1&&current>=0?Status.NO_WORK_ON_PREFIX:Status.NO_VERIFIED_PATH,Optional.empty());
    }
}
