package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class RouteMemoryTest {
    private final RoutePlanner.Edge edge=new RoutePlanner.Edge("a","b");
    @Test void expiryDoesNotAuthorizePassage(){
        var m=new RouteMemory(10);m.failed(edge,100);
        assertTrue(m.deferred(5099).contains(edge));
        assertTrue(m.needsRevalidation(5100).contains(edge));
        var graph=Set.of(edge,edge.reverse());
        assertEquals(RoutePlanner.Status.UNREACHABLE,m.plan("a","b",graph,10).status());
        m.verified(edge.reverse());
        assertEquals(RoutePlanner.Status.FOUND,m.plan("a","b",graph,10).status());
    }
    @Test void repeatedFailureIncreasesDelay(){
        var m=new RouteMemory(10);m.failed(edge,100);m.failed(edge.reverse(),5100);
        assertTrue(m.deferred(15099).contains(edge));
        assertTrue(m.needsRevalidation(15100).contains(edge));
    }
}
