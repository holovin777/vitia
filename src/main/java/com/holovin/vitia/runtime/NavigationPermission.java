package com.holovin.vitia.runtime;
import java.util.Set;

/** Permission is a short-lived capability, not a movement order. */
public final class NavigationPermission {
    private NavigationPermission(){}
    public static Set<String> evaluate(boolean enabled,boolean safetyClear,boolean idle,
                                       BridgeContract.Snapshot snapshot,long now){
        return evaluate(enabled,safetyClear,idle,snapshot,now,false);
    }
    public static Set<String> evaluate(boolean enabled,boolean safetyClear,boolean idle,
                                       BridgeContract.Snapshot snapshot,long now,boolean foodRecovery){
        if(!enabled||!safetyClear||!idle||snapshot==null||now<snapshot.sampledAt()
                ||now-snapshot.sampledAt()>=3000)return Set.of();
        var world=snapshot.world();
        boolean urgent=foodRecovery&&world.truth("body.food.critical",now)==WorldModel.Truth.PRESENT;
        for(String fact: foodRecovery?(urgent?Set.of("body.alive"):Set.of("body.alive","world.daylight")):Set.of("body.alive","body.health.ready","body.food.ready","inventory.food.reserve30","world.daylight"))
            if(world.truth(fact,now)!=WorldModel.Truth.PRESENT)return Set.of();
        if((!urgent&&world.truth("world.storm",now)!=WorldModel.Truth.ABSENT)
                ||RouteRevalidation.read(snapshot,now).isEmpty())return Set.of();
        return Set.of(NavigationCommand.SKILL);
    }
}
