package com.holovin.vitia.runtime;

import java.io.*;
import java.util.*;

/** Offline/stream shadow runtime. Never emits physical commands. */
public final class ShadowRuntime {
    private static final long MAX_AGE=3000;
    private static final Set<String> OBSERVABLE=Set.of("body.alive","body.health.ready","body.food.ready",
        "inventory.food.reserve30","inventory.free6","inventory.iron","inventory.stick","inventory.crafting_table");
    private ShadowRuntime(){}
    public record Assessment(String status,Set<String> goal,List<String> hypotheticalSteps,Set<String> observe){
        public Assessment {goal=Set.copyOf(goal);hypotheticalSteps=List.copyOf(hypotheticalSteps);observe=Set.copyOf(observe);}
    }
    public static Assessment assess(BridgeContract.Snapshot snapshot,long now){
        if(snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()||now-snapshot.sampledAt()>=MAX_AGE)
            return new Assessment("STALE_OR_INCOMPATIBLE",Set.of(),List.of(),Set.of());
        var world=snapshot.world();
        if(world.truth("body.alive",now)!=WorldModel.Truth.PRESENT)
            return new Assessment("BODY_UNAVAILABLE",Set.of(),List.of(),Set.of("body.alive"));
        // Experimental goal selection, not a replacement for Intelligence.
        String target=world.truth("body.health.ready",now)!=WorldModel.Truth.PRESENT?"body.health.ready":
            world.truth("body.food.ready",now)!=WorldModel.Truth.PRESENT?"body.food.ready":
            world.truth("inventory.food.reserve30",now)!=WorldModel.Truth.PRESENT?"inventory.food.reserve30":"inventory.free6";
        var goal=Set.of(target);
        // No physical skill catalog is assumed until the adapter exposes verified capabilities.
        var skills=new SkillLibrary(world.character(),List.of());
        var decision=ProblemSolver.solve(world,skills,now,goal,Set.of(),OBSERVABLE,128);
        return new Assessment(decision.status().name(),goal,decision.steps().stream().map(ActionPlanner.Action::id).toList(),decision.observe());
    }
    public static void main(String[] args) throws IOException {
        if(args.length!=0)throw new IllegalArgumentException("reads framed snapshots from stdin");
        var in=new BufferedInputStream(System.in);
        while(true){
            in.mark(1);if(in.read()==-1)return;in.reset();
            var snapshot=BridgeCodec.snapshot(BridgeTransport.read(in));
            var a=assess(snapshot,System.currentTimeMillis());
            System.out.println("shadow status="+a.status()+" goal="+a.goal()+" observe="+a.observe()+" steps="+a.hypotheticalSteps());
        }
    }
}
