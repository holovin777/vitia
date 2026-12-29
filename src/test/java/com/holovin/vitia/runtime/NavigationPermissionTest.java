package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class NavigationPermissionTest {
    @Test void missingContextNeverGrantsPermission(){
        assertTrue(NavigationPermission.evaluate(true,true,true,null,1000).isEmpty());
    }
    @Test void missingEvidenceNeverGrantsPermission(){
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),
            new WorldModel("vitia",1,Map.of()),Set.of(),1000);
        assertTrue(NavigationPermission.evaluate(true,true,true,snapshot,1000).isEmpty());
    }
    private BridgeContract.Snapshot ready(boolean storm,boolean route){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String fact:List.of("body.alive","body.health.ready","body.food.ready","inventory.food.reserve30","world.daylight"))
            facts.put(fact,new WorldModel.Observation(WorldModel.Truth.PRESENT,1000,3000));
        facts.put("world.storm",new WorldModel.Observation(storm?WorldModel.Truth.PRESENT:WorldModel.Truth.ABSENT,1000,3000));
        if(route)facts.put("private.route.clear."+"a".repeat(64)+"."+"b".repeat(64)+"."+"c".repeat(64)+".1000",
            new WorldModel.Observation(WorldModel.Truth.PRESENT,1000,3000));
        return new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,facts),Set.of(),1000);
    }
    @Test void onlyFreshSafeIdleEnabledBridgeGrantsNavigation(){
        var s=ready(false,true);
        assertEquals(Set.of(NavigationCommand.SKILL),NavigationPermission.evaluate(true,true,true,s,1001));
        assertTrue(NavigationPermission.evaluate(false,true,true,s,1001).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,false,true,s,1001).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,false,s,1001).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,true,s,4000).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,true,ready(true,true),1001).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,true,ready(false,false),1001).isEmpty());
    }
    @Test void survivalNavigationDoesNotRequireFoodOrHealthReadiness(){
        var base=ready(false,true);
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String fact:base.world().facts(1001))
            facts.put(fact,new WorldModel.Observation(WorldModel.Truth.PRESENT,1000,3000));
        for(String fact:List.of("body.health.ready","body.food.ready","inventory.food.reserve30","world.storm"))
            facts.put(fact,new WorldModel.Observation(WorldModel.Truth.ABSENT,1000,3000));
        var hungry=new BridgeContract.Snapshot(base.protocol(),base.session(),new WorldModel("vitia",1,facts),Set.of(),1000);
        assertTrue(NavigationPermission.evaluate(true,true,true,hungry,1001).isEmpty());
        assertEquals(Set.of(NavigationCommand.SKILL),NavigationPermission.evaluate(true,true,true,hungry,1001,true));
        assertTrue(NavigationPermission.evaluate(true,false,true,hungry,1001,true).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,true,ready(true,true),1001,true).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,true,ready(false,false),1001,true).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,true,hungry,4000,true).isEmpty());
    }
    @Test void rainIsNotThunderButUnknownOrStaleThunderNeverGrantsNavigation(){
        var base=ready(true,true);
        var facts=new HashMap<>(base.world().observations());
        for(var truth:WorldModel.Truth.values()){
            facts.put("world.thunder",new WorldModel.Observation(truth,1000,3000));
            var sample=new BridgeContract.Snapshot(base.protocol(),base.session(),new WorldModel("vitia",1,facts),Set.of(),1000);
            assertEquals(truth==WorldModel.Truth.ABSENT,NavigationPermission.evaluate(true,true,true,sample,1001).contains(NavigationCommand.SKILL));
            assertTrue(NavigationPermission.evaluate(true,false,true,sample,1001).isEmpty());
        }
        facts.put("world.thunder",new WorldModel.Observation(WorldModel.Truth.ABSENT,1000,100));
        var stale=new BridgeContract.Snapshot(base.protocol(),base.session(),new WorldModel("vitia",1,facts),Set.of(),1000);
        assertTrue(NavigationPermission.evaluate(true,true,true,stale,1100).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,true,base,1001).isEmpty()); // old rainy adapter
    }
    @Test void criticalHungerOverridesWeatherOnlyWithFreshSafeRoute(){
        var base=ready(true,true);
        var facts=new HashMap<>(base.world().observations());
        facts.put("world.daylight",new WorldModel.Observation(WorldModel.Truth.ABSENT,1000,3000));
        facts.put("body.food.ready",new WorldModel.Observation(WorldModel.Truth.ABSENT,1000,3000));
        facts.put("body.food.critical",new WorldModel.Observation(WorldModel.Truth.PRESENT,1000,100));
        var urgent=new BridgeContract.Snapshot(base.protocol(),base.session(),new WorldModel("vitia",1,facts),Set.of(),1000);
        assertEquals(Set.of(NavigationCommand.SKILL),NavigationPermission.evaluate(true,true,true,urgent,1001,true));
        assertTrue(NavigationPermission.evaluate(true,true,true,urgent,1001,false).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,false,true,urgent,1001,true).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,false,urgent,1001,true).isEmpty());
        assertTrue(NavigationPermission.evaluate(true,true,true,urgent,1100,true).isEmpty());
        facts.keySet().removeIf(k->k.startsWith("private.route.clear."));
        var noRoute=new BridgeContract.Snapshot(base.protocol(),base.session(),new WorldModel("vitia",1,facts),Set.of(),1000);
        assertTrue(NavigationPermission.evaluate(true,true,true,noRoute,1001,true).isEmpty());
    }
}
