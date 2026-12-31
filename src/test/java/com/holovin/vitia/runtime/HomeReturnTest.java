package com.holovin.vitia.runtime;

import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class HomeReturnTest {
    @TempDir Path root;
    private static final long NOW=5000;
    private static final String W="a".repeat(64), A="b".repeat(64), B="c".repeat(64), C="d".repeat(64);
    private final UUID session=UUID.randomUUID();
    private BridgeContract.Snapshot snapshot(Set<String> permissions,boolean homeHint,boolean sheltered,boolean dusk){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("body.alive","body.health.ready","body.food.ready",
                "private.route.clear."+W+"."+A+"."+B+"."+NOW,"private.route.clear."+W+"."+A+"."+C+"."+NOW))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.PRESENT,NOW,3000));
        // The adapter explicitly authorized a safe retreat despite an empty expedition reserve.
        facts.put("inventory.food.reserve30",obs(false));
        facts.put("body.sheltered",obs(sheltered));
        facts.put("home.return.window",obs(dusk));
        if(homeHint)facts.put(HomeReturn.fact(W,A,B),obs(true));
        return new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,facts),permissions,NOW);
    }
    private static WorldModel.Observation obs(boolean present){return new WorldModel.Observation(present?WorldModel.Truth.PRESENT:WorldModel.Truth.ABSENT,NOW,3000);}
    @Test void returnPermissionOnlyAuthorizesDirectedFreshHomeEdge()throws Exception{
        var s=snapshot(Set.of(HomeReturn.SKILL),true,false,true);
        assertEquals(WorldModel.Truth.ABSENT,s.world().truth("inventory.food.reserve30",NOW));
        var intent=HomeReturn.request(s,NOW).orElseThrow();
        try(var store=new RouteStore(root.resolve("routes.db"))){
            var route=HomeReturn.plan(s,NOW,store);
            assertEquals(List.of(B),route.steps());
            var command=NavigationCommand.propose(s,intent,route,NOW).orElseThrow();
            assertEquals(NavigationCommand.Admission.ACCEPT,command.admit(s,intent,NOW,Set.of(),false));
            var hungry=new HashMap<>(s.world().observations());
            hungry.put("body.food.ready",obs(false));
            var unsafe=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,hungry),s.permitted(),NOW);
            assertEquals(NavigationCommand.Admission.FORBIDDEN,command.admit(unsafe,intent,NOW,Set.of(),false));
            assertEquals(NavigationCommand.Admission.FORBIDDEN,command.admit(snapshot(Set.of(HomeReturn.SKILL),false,false,true),intent,NOW,Set.of(),false));
            assertEquals(NavigationCommand.Admission.FORBIDDEN,command.admit(snapshot(Set.of(HomeReturn.SKILL),true,true,true),intent,NOW,Set.of(),false));
            assertEquals(NavigationCommand.Admission.FORBIDDEN,command.admit(snapshot(Set.of(NavigationCommand.SKILL),true,false,true),intent,NOW,Set.of(),false));
            var ordinary=new IntelligenceIntent(42,NOW,IntelligenceIntent.Goal.EXPLORE);
            var explore=NavigationCommand.propose(s,ordinary,route,NOW).orElseThrow();
            assertEquals(NavigationCommand.Admission.FORBIDDEN,explore.admit(s,ordinary,NOW,Set.of(),false));
            assertTrue(HomeReturn.request(s,NOW+3000).isEmpty());
            assertTrue(HomeReturn.request(snapshot(Set.of(HomeReturn.SKILL),true,false,false),NOW).isEmpty());
            assertFalse(CoreAffordances.evaluate(s,NOW).contains(IntelligenceIntent.Goal.EXPLORE));
        }
    }
    @Test void missingHomeHintDoesNotAuthorizeGenericExploration()throws Exception{
        try(var store=new RouteStore(root.resolve("missing.db"))){
            assertTrue(HomeReturn.plan(snapshot(Set.of(HomeReturn.SKILL),false,false,true),NOW,store).steps().isEmpty());
        }
    }
}
