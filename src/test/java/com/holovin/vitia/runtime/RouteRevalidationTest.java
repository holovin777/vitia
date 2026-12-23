package com.holovin.vitia.runtime;
import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class RouteRevalidationTest {
    @TempDir Path root;
    @Test void onlyFreshPostBackoffBidirectionalEvidenceReleasesEdge()throws Exception{
        String world="a".repeat(64);var edge=new RoutePlanner.Edge("b".repeat(64),"c".repeat(64));
        var memory=new RouteMemory(10);memory.failed(edge,100);
        try(var store=new RouteStore(root.resolve("routes.db"))){
            store.save("vitia",world,memory);
            assertFalse(store.revalidate(new RouteRevalidation.Evidence("vitia",world,edge,5000,true,true),5001));
            assertFalse(store.revalidate(new RouteRevalidation.Evidence("vitia",world,edge,5100,true,false),5101));
            assertFalse(store.revalidate(new RouteRevalidation.Evidence("vitia",world,edge,5100,true,true),8100));
            assertFalse(store.revalidate(new RouteRevalidation.Evidence("other",world,edge,5100,true,true),5101));
            assertEquals(1,store.load("vitia",world,10).snapshot().size());
            assertTrue(store.revalidate(new RouteRevalidation.Evidence("vitia",world,edge.reverse(),5100,true,true),5101));
            assertTrue(store.load("vitia",world,10).snapshot().isEmpty());
        }
    }
}
