package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class VerifiedRouteGraphTest {
    @Test void accumulatesButNeverTreatsStaleTopologyAsVerified(){
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64);
        var graph=new VerifiedRouteGraph("vitia",w,10);var memory=new RouteMemory(10);
        var ab=new RoutePlanner.Edge(a,b);var bc=new RoutePlanner.Edge(b,c);
        assertTrue(graph.observe(new RouteRevalidation.Evidence("vitia",w,ab,100,true,true),100));
        assertTrue(graph.observe(new RouteRevalidation.Evidence("vitia",w,bc,200,true,true),200));
        assertEquals(RoutePlanner.Status.FOUND,graph.verifiedPlan(a,c,201,memory,10).status());
        assertEquals(RoutePlanner.Status.UNREACHABLE,graph.verifiedPlan(a,c,3200,memory,10).status());
        assertEquals(RoutePlanner.Status.FOUND,graph.hypothesis(a,c,3200,memory,10).status());
        memory.failed(bc,3200);
        assertEquals(RoutePlanner.Status.UNREACHABLE,graph.hypothesis(a,c,3201,memory,10).status());
    }
    @Test void rejectsOtherCharacterAndOneWayEvidence(){
        String w="a".repeat(64);var edge=new RoutePlanner.Edge("b".repeat(64),"c".repeat(64));
        var graph=new VerifiedRouteGraph("vitia",w,1);
        assertFalse(graph.observe(new RouteRevalidation.Evidence("other",w,edge,100,true,true),100));
        assertFalse(graph.observe(new RouteRevalidation.Evidence("vitia",w,edge,100,true,false),100));
        assertEquals(0,graph.knownEdges());
    }
}
