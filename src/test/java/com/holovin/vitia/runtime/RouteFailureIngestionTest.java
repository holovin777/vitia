package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class RouteFailureIngestionTest {
    @Test void repeatedSnapshotsCountOnce(){
        var memory=new RouteMemory(4);var ingest=new RouteFailureIngestion("vitia","world",memory);
        var edge=new RoutePlanner.Edge("a","b");var event=new BlockedEdgeEvent(1,100,"north",200);var session=UUID.randomUUID();
        assertEquals(RouteFailureIngestion.Status.RECORDED,ingest.ingest(new RouteFailureIngestion.Evidence(session,"vitia","world",edge,event),201));
        assertEquals(RouteFailureIngestion.Status.DUPLICATE,ingest.ingest(new RouteFailureIngestion.Evidence(session,"vitia","world",edge.reverse(),event),202));
        assertEquals(1,memory.snapshot().getFirst().count());
        assertEquals(RouteFailureIngestion.Status.WRONG_SCOPE,ingest.ingest(new RouteFailureIngestion.Evidence(session,"vitia","other",edge,event),203));
    }
    @Test void expiredFailureCannotBeEvictedWithoutVerification(){
        var memory=new RouteMemory(1);var edge=new RoutePlanner.Edge("a","b");
        memory.failed(edge,100);
        assertThrows(IllegalStateException.class,()->memory.failed(new RoutePlanner.Edge("c","d"),6000));
        assertEquals(RoutePlanner.Status.UNREACHABLE,memory.plan("a","b",Set.of(edge,edge.reverse()),10).status());
    }
}
