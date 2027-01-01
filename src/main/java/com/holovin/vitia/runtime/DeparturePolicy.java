package com.holovin.vitia.runtime;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** A stationary body must not continuously reopen its door without progress.
 * Closing for shelter and safety is never throttled. */
public final class DeparturePolicy {
    private DeparturePolicy(){}
    public static boolean retry(Object prior,Object current,long last,long now){
        return prior==null||!prior.equals(current)||now>=last&&now-last>=30_000;
    }
    public static <T> Optional<T> next(T origin,boolean open,Function<T,List<T>> neighbors,
            Predicate<T> interiorStand,Predicate<T> exteriorStand,ToIntFunction<T> hint){
        return FoodApproach.progressHop(origin,neighbors,open?exteriorStand:interiorStand,hint);
    }
}
