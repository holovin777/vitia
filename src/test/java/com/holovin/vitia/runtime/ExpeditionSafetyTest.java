package com.holovin.vitia.runtime;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExpeditionSafetyTest {
    @Test void completeRouteMayDetourButUnloadedShelterOnlyAllowsHomewardProgress(){
        var graph=Map.of(4,List.of(5,3),5,List.of(4,2),3,List.of(4),2,List.of(5,1),1,List.of(2,0),0,List.of(1));
        var complete=ExpeditionSafety.search(4,graph::get,n->n==0,n->n);
        assertTrue(complete.reachesShelter());
        assertEquals(List.of(5,2,1,0),complete.steps());
        var incomplete=ExpeditionSafety.search(4,graph::get,n->false,n->n);
        assertFalse(incomplete.reachesShelter());
        assertEquals(List.of(3),incomplete.steps());
    }
    @Test void noCloserLoadedEdgeIsNotAProof(){
        var result=ExpeditionSafety.search(4,n->n==4?List.of(5):List.of(4),n->false,n->n);
        assertFalse(result.reachesShelter());assertTrue(result.steps().isEmpty());
    }
    @Test void routeLengthAndDaylightBothMatter(){
        assertTrue(ExpeditionSafety.daylightBudget(7000,24));
        assertFalse(ExpeditionSafety.daylightBudget(10000,24));
        assertFalse(ExpeditionSafety.daylightBudget(13000,1));
        assertTrue(ExpeditionSafety.daylightBudget(23500,24));
        assertFalse(ExpeditionSafety.daylightBudget(0,49));
    }
    @Test void policyIsBackwardCompatibleButRequiresFreshEdgeSpecificProof(){
        String w="world",a="a",b="b";
        var old=new WorldModel("vitia",1,Map.of());
        assertTrue(ExpeditionSafety.allowed(old,w,a,b,100));
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000);
        var world=new WorldModel("vitia",2,Map.of(ExpeditionSafety.POLICY,present,ExpeditionSafety.fact(w,a,b),present));
        assertTrue(ExpeditionSafety.allowed(world,w,a,b,101));
        assertFalse(ExpeditionSafety.allowed(world,w,b,a,101));
        assertFalse(ExpeditionSafety.allowed(world,w,a,b,3100));
    }
    @Test void miningRequiresActualEquipmentNutritionLightsAndSpace(){
        assertTrue(ExpeditionSafety.mineKitReady(72,55,6,6));
        assertFalse(ExpeditionSafety.mineKitReady(71,55,6,6));
        assertFalse(ExpeditionSafety.mineKitReady(72,54,6,6));
        assertFalse(ExpeditionSafety.mineKitReady(72,55,5,6));
        assertFalse(ExpeditionSafety.mineKitReady(72,55,6,5));
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000);
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of(ExpeditionSafety.POLICY,"inventory.pick.ready","inventory.food.reserve55","inventory.free6"))facts.put(key,present);
        assertFalse(ExpeditionSafety.mineReady(new WorldModel("vitia",1,facts),101));
        facts.put("inventory.torch6",present);
        assertTrue(ExpeditionSafety.mineReady(new WorldModel("vitia",2,facts),101));
    }
    @Test void workApproachAndReverseFitActualReturnBudget(){
        assertEquals(0,ExpeditionSafety.outboundAllowance(0,48));
        assertEquals(1,ExpeditionSafety.outboundAllowance(0,47));
        assertEquals(2,ExpeditionSafety.outboundAllowance(9300,10));
        assertEquals(0,ExpeditionSafety.outboundAllowance(13000,1));
        assertEquals(0,ExpeditionSafety.outboundAllowance(0,-1));
        var shortRoute=ExpeditionSafety.search(0,n->n==0?List.of(1):n==1?List.of(0,2):List.of(1),n->n==2,n->2-n,1);
        assertFalse(shortRoute.reachesShelter());
    }
    @Test void registeredReturnChainRequiresBothDirectionsAndCompleteSurfaceReturn(){
        var graph=Map.of(4,List.of(3),3,List.of(4,2),2,List.of(3,1),1,List.of(2,0),0,List.of(1));
        var proof=ExpeditionSafety.viaVerifiedChain(4,n->n>2?Optional.of(n-1):Optional.empty(),graph::get,n->n==0,n->n);
        assertTrue(proof.reachesShelter());assertEquals(List.of(3,2,1,0),proof.steps());
        assertFalse(ExpeditionSafety.viaVerifiedChain(4,n->n>2?Optional.of(n-1):Optional.empty(),
            n->n==3?List.of(2):graph.get(n),n->n==0,n->n).reachesShelter());
        assertFalse(ExpeditionSafety.viaVerifiedChain(4,n->n>2?Optional.of(n-1):Optional.empty(),
            graph::get,n->false,n->n).reachesShelter());
    }
    @Test void fullReturnBudgetCannotOfferAnotherOutboundEdge(){
        assertTrue(ExpeditionSafety.daylightBudget(0,48));
        assertFalse(ExpeditionSafety.outboundEdgeAllowed(0,48));
        assertTrue(ExpeditionSafety.outboundEdgeAllowed(0,47));
        assertFalse(ExpeditionSafety.outboundEdgeAllowed(10900,0));
    }
    @Test void deepRegisteredChainExtendsOnlyTheVerifiedShaftAndPreservesDaylight(){
        java.util.function.Function<Integer,List<Integer>> graph=n->n==0?List.of(1):List.of(n-1,n+1);
        java.util.function.Function<Integer,Optional<Integer>> previous=n->n>19?Optional.of(n-1):Optional.empty();
        var ordinary=ExpeditionSafety.viaVerifiedChain(90,previous,graph,n->n==0,n->n);
        assertFalse(ordinary.reachesShelter());
        var deep=ExpeditionSafety.viaVerifiedMineChain(90,previous,(a,b)->graph.apply(a).contains(b),graph,n->n==0,n->n);
        assertTrue(deep.reachesShelter());
        assertEquals(90,deep.steps().size());
        assertEquals(89,deep.steps().getFirst());
        assertEquals(0,deep.steps().getLast());
        assertTrue(ExpeditionSafety.daylightBudget(0,90,true));
        assertFalse(ExpeditionSafety.daylightBudget(2000,90,true));
        assertFalse(ExpeditionSafety.daylightBudget(0,90));
        assertTrue(ExpeditionSafety.outboundAllowance(0,48,true)>0);
        assertEquals(0,ExpeditionSafety.outboundAllowance(0,48));
        assertEquals(0,ExpeditionSafety.outboundAllowance(0,96,true));
        assertEquals(0,ExpeditionSafety.outboundAllowance(13000,48,true));
        // A missing, dark or blocked reciprocal edge invalidates the entire proof.
        assertFalse(ExpeditionSafety.viaVerifiedMineChain(90,previous,
            (a,b)->graph.apply(a).contains(b)&&!(a==60&&b==61),graph,n->n==0,n->n).reachesShelter());
        assertFalse(ExpeditionSafety.viaVerifiedMineChain(97,previous,
            (a,b)->graph.apply(a).contains(b),graph,n->n==0,n->n).reachesShelter());
        assertFalse(ExpeditionSafety.viaVerifiedMineChain(90,n->n>49?Optional.of(n-1):Optional.empty(),
            (a,b)->graph.apply(a).contains(b),graph,n->n==0,n->n).reachesShelter());
    }
}
