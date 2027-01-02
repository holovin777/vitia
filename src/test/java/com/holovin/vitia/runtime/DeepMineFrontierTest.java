package com.holovin.vitia.runtime;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DeepMineFrontierTest {
    @Test void onlyBoundedHorizontalRaysCanExtendTheTerminal(){
        assertEquals(0,DeepMineFrontier.distance(0,0,0));
        assertEquals(6,DeepMineFrontier.distance(-6,0,0));
        assertEquals(-1,DeepMineFrontier.distance(7,0,0));
        assertEquals(-1,DeepMineFrontier.distance(1,0,1));
        assertEquals(-1,DeepMineFrontier.distance(0,-1,1));
        assertTrue(DeepMineFrontier.adjacent(0,0,0,0,0,1));
        assertTrue(DeepMineFrontier.adjacent(0,0,5,0,0,6));
        assertFalse(DeepMineFrontier.adjacent(0,0,1,1,0,0));
        assertFalse(DeepMineFrontier.adjacent(0,0,6,0,0,7));
        assertFalse(DeepMineFrontier.canAdvance(6,5));
        assertFalse(DeepMineFrontier.canAdvance(2,0));
        assertTrue(DeepMineFrontier.canAdvance(2,1));
    }
    @Test void faceNeedsStableNaturalFloorRoofAndDryReplaceableColumn(){
        assertTrue(DeepMineFrontier.cutFace(true,true,true,true,true));
        assertFalse(DeepMineFrontier.cutFace(false,true,true,true,true));
        assertFalse(DeepMineFrontier.cutFace(true,false,true,true,true));
        assertFalse(DeepMineFrontier.cutFace(true,true,false,true,true));
        assertFalse(DeepMineFrontier.cutFace(true,true,true,false,true));
        assertFalse(DeepMineFrontier.cutFace(true,true,true,true,false));
    }
    @Test void aRealBranchStillFitsTheOriginalExtendedReturnBudget(){
        // 19 surface steps, 71 registered shaft steps and 6 new branch steps.
        java.util.function.Function<Integer,List<Integer>> neighbors=n->n==0?List.of(1):List.of(n-1,n+1);
        java.util.function.Function<Integer,Optional<Integer>> previous=n->n>19?Optional.of(n-1):Optional.empty();
        var route=ExpeditionSafety.viaVerifiedMineChain(96,previous,(a,b)->neighbors.apply(a).contains(b),neighbors,n->n==0,n->n);
        assertTrue(route.reachesShelter());
        assertEquals(96,route.steps().size());
        assertEquals(0,ExpeditionSafety.outboundAllowance(0,96,true));
        assertFalse(ExpeditionSafety.viaVerifiedMineChain(96,previous,
            (a,b)->neighbors.apply(a).contains(b)&&!(a==95&&b==94),neighbors,n->n==0,n->n).reachesShelter());
        assertFalse(ExpeditionSafety.daylightBudget(2000,96,true));
    }
}
