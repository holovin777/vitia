package com.holovin.vitia.runtime;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EmergencyReturnTest {
    @Test void unloadedHomeAllowsCommittedDetourButNeverDeparture(){
        var graph=Map.of(41,List.of(42),42,List.of(41,40),40,List.of(42,39),39,List.of(40));
        var old=ExpeditionSafety.search(41,graph::get,n->false,n->n);
        assertTrue(old.steps().isEmpty());
        var route=ExpeditionSafety.retreat(41,graph::get,n->false,n->n);
        assertFalse(route.reachesShelter());
        assertEquals(List.of(42,40,39),route.steps());
        var cursor=new EmergencyReturn<Integer>();cursor.commit(41,route.steps());
        assertEquals(Optional.of(42),cursor.next(41,(a,b)->true));
        assertEquals(Optional.of(42),cursor.next(41,(a,b)->true)); // no receipt
        assertEquals(Optional.of(40),cursor.next(42,(a,b)->true));
        assertEquals(Optional.of(39),cursor.next(40,(a,b)->true));
        assertEquals(Optional.empty(),cursor.next(39,(a,b)->true));
    }
    @Test void geometryChangeOrUnexpectedPositionInvalidatesCommitment(){
        var cursor=new EmergencyReturn<Integer>();cursor.commit(41,List.of(42,40));
        assertTrue(cursor.next(41,(a,b)->false).isEmpty());
        assertEquals(0,cursor.remaining());
        cursor.commit(41,List.of(42,40));
        assertTrue(cursor.next(99,(a,b)->true).isEmpty());
        assertEquals(0,cursor.remaining());
    }
    @Test void emergencyPermitIsSpecificFreshAndFailsClosed(){
        var p=new EmergencyReturn.LightPermit<>(41,42,42,100);
        assertTrue(p.valid(41,42,101,true,true,true,true));
        assertFalse(p.valid(40,42,101,true,true,true,true));
        assertFalse(p.valid(41,43,101,true,true,true,true));
        assertFalse(p.valid(41,42,3100,true,true,true,true));
        assertFalse(p.valid(41,42,101,false,true,true,true));
        assertFalse(p.valid(41,42,101,true,false,true,true));
        assertFalse(p.valid(41,42,101,true,true,false,true));
        assertFalse(p.valid(41,42,101,true,true,true,false));
    }
    @Test void lightThenMoveRequiresActualReceiptAndReobservation(){
        var cursor=new EmergencyReturn<Integer>();cursor.commit(41,List.of(42,40));
        var lit=new HashSet<Integer>();
        var next=cursor.next(41,(a,b)->true).orElseThrow();
        var permit=new EmergencyReturn.LightPermit<>(41,next,next,100);
        assertTrue(permit.valid(41,next,101,true,true,true,true));
        assertFalse(lit.contains(next)); // permission is not a torch
        lit.addAll(List.of(41,42)); // independently verified physical receipt
        assertFalse(permit.valid(41,next,102,true,true,false,true));
        assertTrue(lit.containsAll(List.of(41,cursor.next(41,(a,b)->true).orElseThrow())));
        assertEquals(Optional.of(40),cursor.next(42,(a,b)->true));
        assertFalse(lit.contains(40));
    }
    @Test void temporaryHoldDoesNotBounceBackToSameBlockedFrontier(){
        assertFalse(EmergencyReturn.resumeFromHold(new ExpeditionSafety.Route<>(List.of(43,41),false),41,n->n));
        assertTrue(EmergencyReturn.resumeFromHold(new ExpeditionSafety.Route<>(List.of(43,41,40),false),41,n->n));
        assertTrue(EmergencyReturn.resumeFromHold(new ExpeditionSafety.Route<>(List.of(43,41,40),true),41,n->n));
    }
    @Test void temporaryHoldUsesOnlyBoundedLitReversibleEdges(){
        var graph=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1,3),3,List.of(2,4),4,List.of(3,5),5,List.of(4));
        assertEquals(List.of(1,2),EmergencyReturn.temporaryHold(0,graph::get,n->n==2));
        assertTrue(EmergencyReturn.temporaryHold(0,graph::get,n->n==5).isEmpty());
        assertTrue(EmergencyReturn.temporaryHold(0,n->List.of(),n->n==2).isEmpty());
    }
}
