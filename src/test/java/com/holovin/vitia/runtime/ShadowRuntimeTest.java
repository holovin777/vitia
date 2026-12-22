package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ShadowRuntimeTest {
    private BridgeContract.Snapshot snapshot(Map<String,WorldModel.Truth> facts){
        var observations=new HashMap<String,WorldModel.Observation>();
        facts.forEach((k,v)->observations.put(k,new WorldModel.Observation(v,100,3000)));
        return new BridgeContract.Snapshot(1,UUID.randomUUID(),new WorldModel("vitia",1,observations),Set.of("craft"),100);
    }
    @Test void rejectsStaleAndFutureSnapshots(){
        var s=snapshot(Map.of());
        assertEquals("STALE_OR_INCOMPATIBLE",ShadowRuntime.assess(s,3100).status());
        assertEquals("STALE_OR_INCOMPATIBLE",ShadowRuntime.assess(s,99).status());
    }
    @Test void unavailableBodyDoesNotPlan(){
        assertEquals("BODY_UNAVAILABLE",ShadowRuntime.assess(snapshot(Map.of()),101).status());
    }
    @Test void prioritizesHealthWithoutIssuingActions(){
        var a=ShadowRuntime.assess(snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT,"body.health.ready",WorldModel.Truth.ABSENT)),101);
        assertEquals(Set.of("body.health.ready"),a.goal());assertEquals("BLOCKED",a.status());assertTrue(a.hypotheticalSteps().isEmpty());
    }
    @Test void asksForMissingHealthObservation(){
        var a=ShadowRuntime.assess(snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT)),101);
        assertEquals("NEED_OBSERVATION",a.status());assertEquals(Set.of("body.health.ready"),a.observe());
    }
}
