package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class MovementOwnershipTest {
    @Test void safetyPreemptsAndLegacyResumesWithoutReplay(){
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var p=new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000);
        var live=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),
                new WorldModel("vitia",1,Map.of("body.alive",p,"body.health.ready",p,"body.food.ready",p,"private.route.clear."+w+"."+a+"."+b+".100",p)),Set.of(NavigationCommand.SKILL),100);
        var intent=new IntelligenceIntent(1,100,IntelligenceIntent.Goal.CRAFT);
        var plan=new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,List.of(b),true);
        var c=NavigationCommand.propose(live,intent,plan,101).orElseThrow();
        var arbiter=new MovementOwnership();
        assertEquals(MovementOwnership.Owner.LEGACY,arbiter.owner());
        assertEquals(NavigationCommand.Admission.BUSY,arbiter.acquire(c,live,intent,102,true));
        assertEquals(NavigationCommand.Admission.ACCEPT,arbiter.acquire(c,live,intent,102,false));
        assertEquals(MovementOwnership.Owner.EXTERNAL,arbiter.owner());
        assertEquals(c,arbiter.safety(true).orElseThrow());
        assertEquals(MovementOwnership.Owner.SAFETY,arbiter.owner());
        arbiter.safety(false);
        assertEquals(MovementOwnership.Owner.LEGACY,arbiter.owner());
        assertEquals(NavigationCommand.Admission.DUPLICATE,arbiter.acquire(c,live,intent,103,false));
        var next=NavigationCommand.propose(live,intent,plan,104).orElseThrow();
        assertEquals(NavigationCommand.Admission.ACCEPT,arbiter.acquire(next,live,intent,105,false));
        assertFalse(arbiter.finish(c.id()));
        assertEquals(next,arbiter.expire(next.deadline()).orElseThrow());
        assertEquals(MovementOwnership.Owner.LEGACY,arbiter.owner());
    }
}
