package com.holovin.vitia.runtime;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MineApproachTest {
    @Test void approachDescentWorkAndReturnAreReversible(){
        var graph=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1,3),3,List.of(2,4),4,List.of(3));
        var prefix=List.of(2,3,4);
        for(int origin=0;origin<4;origin++){
            var plan=MineApproach.plan(origin,2,prefix,Set.of(4),graph::get,(a,b)->Math.abs(a-b));
            assertEquals(MineApproach.Status.APPROACH_WORK,plan.status());
            assertEquals(origin+1,plan.hop().orElseThrow());
        }
        var back=ExpeditionSafety.search(4,graph::get,n->n==0,n->n);
        assertTrue(back.reachesShelter());
        assertEquals(List.of(3,2,1,0),back.steps());
    }
    @Test void knownPrefixDoesNotPermitJumpOrReturnToMouthFromEnd(){
        var graph=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1,3),3,List.of(2),4,List.<Integer>of());
        var prefix=List.of(2,3,4);
        assertEquals(2,MineApproach.plan(1,2,prefix,Set.of(4),graph::get,(a,b)->Math.abs(a-b)).hop().orElseThrow());
        assertEquals(3,MineApproach.plan(2,2,prefix,Set.of(),graph::get,(a,b)->Math.abs(a-b)).hop().orElseThrow());
        assertTrue(MineApproach.plan(3,2,prefix,Set.of(4),graph::get,(a,b)->Math.abs(a-b)).hop().isEmpty());
        assertTrue(MineApproach.plan(4,2,prefix,Set.of(),graph::get,(a,b)->Math.abs(a-b)).hop().isEmpty());
    }
    @Test void blockedFirstStairDoesNotAdvertiseAMouthAsWork(){
        var graph=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1),3,List.<Integer>of());
        var plan=MineApproach.plan(0,2,List.of(2,3),Set.of(),graph::get,(a,b)->Math.abs(a-b));
        assertEquals(MineApproach.Status.NO_VERIFIED_PATH,plan.status());
        assertTrue(plan.hop().isEmpty());
    }
    @Test void blockedMouthDoesNotDiscardReachableAlternateStairEntry(){
        // Mouth 2 is inaccessible. A separate verified surface opening leads
        // through 5 to step 3 and then the deeper registered step 4.
        var graph=Map.of(0,List.of(5),5,List.of(0,3),2,List.<Integer>of(),3,List.of(5,4),4,List.of(3));
        var prefix=List.of(2,3,4);
        var plan=MineApproach.plan(0,2,prefix,Set.of(),graph::get,(a,b)->Math.abs(a-b));
        assertEquals(MineApproach.Status.APPROACH_ENTRANCE,plan.status());
        assertEquals(5,plan.hop().orElseThrow());
        assertEquals(4,MineApproach.plan(3,2,prefix,Set.of(),graph::get,(a,b)->Math.abs(a-b)).hop().orElseThrow());
        assertTrue(MineApproach.plan(0,2,prefix,Set.of(4),graph::get,(a,b)->Math.abs(a-b)).hop().isPresent());
    }
    @Test void registeredObstructionRepairCannotBecomeFloorOrArbitraryRoofCut(){
        assertTrue(MineApproach.repairClearance(0,true,true,"TARGET_STAND"));
        assertTrue(MineApproach.repairClearance(1,false,true,"TARGET_STAND"));
        assertTrue(MineApproach.repairClearance(2,true,false,"RETURN_GEOMETRY"));
        assertFalse(MineApproach.repairClearance(-1,true,true,"TARGET_STAND"));
        assertFalse(MineApproach.repairClearance(2,false,false,"RETURN_GEOMETRY"));
        assertFalse(MineApproach.repairClearance(2,true,false,"CLEAR"));
        assertFalse(MineApproach.repairClearance(1,true,true,"CELL_UNAVAILABLE"));
        assertFalse(MineApproach.repairClearance(1,true,true,"WATER"));
    }
    @Test void visibleOreOutranksAdjacentWallAndActualReturnRemainsProven(){
        var graph=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1,3),3,List.of(2,4),4,List.of(3,5),5,List.of(4));
        var prefix=List.of(2,3,4);
        for(int origin=0;origin<5;origin++){
            var plan=MineApproach.productivePlan(origin,2,prefix,Set.of(5),Set.of(),Set.of(origin),
                graph::get,(a,b)->Math.abs(a-b),5-origin);
            assertEquals(MineApproach.Status.APPROACH_ORE,plan.status());
            assertEquals(origin+1,plan.hop().orElseThrow());
        }
        var work=MineApproach.productivePlan(5,2,prefix,Set.of(5),Set.of(),Set.of(),graph::get,(a,b)->Math.abs(a-b),0);
        assertEquals(MineApproach.Status.AT_ORE,work.status());assertTrue(work.hop().isEmpty());
        var back=ExpeditionSafety.search(5,graph::get,n->n==0,n->n);
        assertTrue(back.reachesShelter());assertEquals(List.of(4,3,2,1,0),back.steps());
    }
    @Test void inaccessibleOreDoesNotTurnPartialRouteIntoAuthorizedWork(){
        var graph=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1,3),3,List.of(2));
        var plan=MineApproach.productivePlan(0,0,List.of(0,1,2,3),Set.of(3),Set.of(),Set.of(0),
            graph::get,(a,b)->Math.abs(a-b),2);
        assertEquals(MineApproach.Status.AT_WALL,plan.status());assertTrue(plan.hop().isEmpty());
        assertEquals(MineApproach.Status.RETURN_BUDGET,MineApproach.productivePlan(0,0,List.of(0,1,2,3),
            Set.of(3),Set.of(),Set.of(),graph::get,(a,b)->Math.abs(a-b),0).status());
    }
}
