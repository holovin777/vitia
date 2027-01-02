package com.holovin.vitia.runtime;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MineTransitTest {
    @Test void overlapWithPrivacyBufferDoesNotImplyPermissionToEnterSecretStructure(){
        assertTrue(MineTransit.bufferTransit(true,true,false));
        assertFalse(MineTransit.bufferTransit(false,true,false));
        assertFalse(MineTransit.bufferTransit(true,false,false));
        assertFalse(MineTransit.bufferTransit(true,true,true));
        assertTrue(MineTransit.protectedColumn(2,4,2));
        assertTrue(MineTransit.protectedColumn(0,-2,0));
        assertFalse(MineTransit.protectedColumn(3,0,0));
        assertFalse(MineTransit.protectedColumn(0,-3,0));
    }
    @Test void alternateSurfaceConnectorAndExactVerifiedShaftHaveSeparateBounds(){
        assertTrue(MineTransit.connector(9,1,7));
        assertFalse(MineTransit.connector(12,0,1));
        assertFalse(MineTransit.connector(0,-2,0));
        assertFalse(MineTransit.connector(0,5,0));
        assertTrue(MineTransit.shaftStand(16,30,34*34));
        assertFalse(MineTransit.shaftStand(31,30,34*34));
        assertTrue(MineTransit.shaftStand(16,30,41*41));
        assertTrue(MineTransit.shaftStand(16,30,65*65));
        assertTrue(MineTransit.shaftStand(71,71,110*110));
        assertFalse(MineTransit.shaftStand(71,70,110*110));
        assertFalse(MineTransit.shaftStand(71,71,129*129));
        assertFalse(MineTransit.sideStand(16,30,65*65,1,0));
        assertTrue(MineTransit.sideStand(16,30,41*41,1,0));
        assertFalse(MineTransit.sideStand(16,30,41*41,2,0));
        assertFalse(MineTransit.sideStand(16,30,41*41,1,1));
        assertFalse(MineTransit.sideStand(31,30,41*41,1,0));
        assertFalse(MineTransit.shaftStand(-1,30,0));
    }
    @Test void restrictedEdgeCannotBecomeAnOrdinaryGoalEvenWithReturnEvidence(){
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000);
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("body.alive","body.health.ready","body.food.ready","inventory.pick.ready",
            "inventory.food.reserve55","inventory.torch6","inventory.free6",ExpeditionSafety.POLICY,
            ExpeditionSafety.mineOnlyFact(w,a,b),ExpeditionSafety.fact(w,a,b),
            "private.route.mine."+w+"."+a+"."+b,"private.route.clear."+w+"."+a+"."+b+".100"))facts.put(key,present);
        var live=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,facts),Set.of(NavigationCommand.SKILL),100);
        var plan=new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,List.of(b),false);
        for(var goal:List.of(IntelligenceIntent.Goal.EXPLORE,IntelligenceIntent.Goal.EAT,IntelligenceIntent.Goal.CRAFT)){
            var intent=new IntelligenceIntent(1,100,goal);
            assertEquals(NavigationCommand.Admission.FORBIDDEN,NavigationCommand.propose(live,intent,plan,101).orElseThrow().admit(live,intent,102,Set.of(),false));
        }
        var mine=new IntelligenceIntent(1,100,IntelligenceIntent.Goal.MINE);
        assertEquals(NavigationCommand.Admission.ACCEPT,NavigationCommand.propose(live,mine,plan,101).orElseThrow().admit(live,mine,102,Set.of(),false));
        assertFalse(ExpeditionSafety.ordinaryEdgeAllowed(live.world(),w,a,b,4100));
    }
}
