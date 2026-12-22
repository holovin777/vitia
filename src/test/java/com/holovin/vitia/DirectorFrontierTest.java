package com.holovin.vitia;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DirectorFrontierTest {
    @Test void findsNearestFreshCellThroughKnownGround(){
        assertEquals(List.of(1,2,3),DirectorFrontier.route(0,n->List.of(n-1,n+1),n->n==3||n==-4));
    }
    @Test void neverReturnsKnownOrExcessivelyDistantDestination(){
        assertTrue(DirectorFrontier.route(0,n->List.of(n-1,n+1),n->n==13).isEmpty());
        assertTrue(DirectorFrontier.route(0,n->List.of(n-1,n+1),n->false).isEmpty());
    }
    @Test void blockedBranchHasNoPathAndStartDoesNotCount(){
        assertTrue(DirectorFrontier.route(0,n->n==0?List.of(1):List.of(0),n->n==2||n==0).isEmpty());
    }
    @Test void searchIsBoundedEvenWithManyNeighbors(){
        var scans=new java.util.concurrent.atomic.AtomicInteger();
        assertTrue(DirectorFrontier.route(0,n->{scans.incrementAndGet();return java.util.stream.IntStream.range(1,1000).boxed().toList();},n->false).isEmpty());
        assertTrue(scans.get()<=DirectorFrontier.MAX_CELLS);
    }
}
