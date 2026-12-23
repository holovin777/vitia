package com.holovin.vitia.runtime;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class RouteStoreTest {
    @TempDir Path dir;
    @Test void survivesRestartAndRequiresRevalidation()throws Exception{
        var path=dir.resolve("routes.db");var edge=new RoutePlanner.Edge("a","b");
        var memory=new RouteMemory(10);memory.failed(edge,100);
        try(var store=new RouteStore(path)){store.save("vitia","world",memory);}
        try(var store=new RouteStore(path)){
            var loaded=store.load("vitia","world",10);
            assertTrue(loaded.needsRevalidation(6000).contains(edge));
            assertEquals(RoutePlanner.Status.UNREACHABLE,loaded.plan("a","b",Set.of(edge,edge.reverse()),10).status());
            assertTrue(store.load("mira","world",10).snapshot().isEmpty());
            assertTrue(store.load("vitia","other",10).snapshot().isEmpty());
            loaded.verified(edge);store.save("vitia","world",loaded);
            assertTrue(store.load("vitia","world",10).snapshot().isEmpty());
        }
    }
}
