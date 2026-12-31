package com.holovin.vitia.runtime;

import java.util.*;
import java.util.function.*;

/** Read-only prerequisite planner. A geometric path is never a movement permission. */
public final class HomePreparation {
    private HomePreparation(){}
    public record Plan<T>(List<T> steps,Optional<T> light){
        public Plan {steps=List.copyOf(steps);}
    }
    public static <T> Plan<T> plan(T origin,Function<T,List<T>> geometry,Predicate<T> home,
            ToIntFunction<T> hint,BiPredicate<T,T> lit){
        var bright=FoodApproach.directedHops(origin,from->geometry.apply(from).stream().filter(to->lit.test(from,to)).toList(),home,hint);
        if(!bright.isEmpty())return new Plan<>(bright,Optional.empty());
        var possible=FoodApproach.workHops(origin,geometry,home,hint);
        // Do not repeatedly choose a bright detour just to avoid preparing the primary edge.
        // A completely lit alternative was already searched above.
        var first=possible.stream().findFirst();
        if(first.isPresent()&&lit.test(origin,first.get()))return new Plan<>(List.of(first.get()),Optional.empty());
        return new Plan<>(List.of(),first);
    }
}
