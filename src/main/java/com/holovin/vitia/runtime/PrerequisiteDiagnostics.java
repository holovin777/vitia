package com.holovin.vitia.runtime;

import java.util.*;

/** Explains missing prerequisites without granting permissions or inventing observations. */
public final class PrerequisiteDiagnostics {
    private PrerequisiteDiagnostics() {}
    public record Gap(String skill, Set<String> missing) {
        public Gap { missing=Collections.unmodifiableSet(new TreeSet<>(missing)); }
    }
    public static List<Gap> explain(WorldModel world, long now, Set<String> goal,
                                    List<ActionPlanner.Action> actions) {
        var pending=new TreeSet<String>(goal);
        var visited=new HashSet<String>();
        var gaps=new TreeMap<String,Gap>();
        while(!pending.isEmpty()) {
            String fact=pending.pollFirst();
            if(!visited.add(fact)||world.truth(fact,now)==WorldModel.Truth.PRESENT)continue;
            for(var action:actions) {
                if(!action.adds().contains(fact))continue;
                var missing=new TreeSet<String>();
                for(String required:action.requires())
                    if(world.truth(required,now)!=WorldModel.Truth.PRESENT)missing.add(required);
                if(!missing.isEmpty()) {
                    gaps.put(action.id(),new Gap(action.id(),missing));
                    pending.addAll(missing);
                }
            }
        }
        return List.copyOf(gaps.values());
    }
}
