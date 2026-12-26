package com.holovin.vitia.runtime;
import java.nio.file.Path;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.sql.DriverManager;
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
    @Test void visitExtensionPreservesV4AndIsScopedAndMonotonic()throws Exception{
        var path=dir.resolve("v4.db");
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var edge=new RoutePlanner.Edge(a,b);
        var memory=new RouteMemory(10);memory.failed(edge,100);
        try(var store=new RouteStore(path)){store.save("vitia",w,memory);}
        // Simulate an existing 1.3.4 database, which has no visit table.
        try(var db=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath());var stmt=db.createStatement()){
            stmt.execute("DROP TABLE route_visit");
            try(var rows=stmt.executeQuery("PRAGMA user_version")){assertTrue(rows.next());assertEquals(4,rows.getInt(1));}
        }
        // The installed upgrader runs this same read-only compatibility check.
        RuntimeSchemaCheck.verifyRoutes(path);
        try(var store=new RouteStore(path)){
            assertEquals(Map.of(),store.explorationVisits("vitia",w,a,5000,List.of(b)));
            assertEquals(Map.of(a,5000L),store.explorationVisits("vitia",w,b,5100,List.of(a)));
            assertEquals(Map.of(a,5000L),store.explorationVisits("vitia",w,b,5050,List.of(a)));
            assertTrue(store.load("vitia",w,10).snapshot().stream().anyMatch(e->e.edge().equals(edge)));
        }
        try(var store=new RouteStore(path)){
            assertEquals(Map.of(b,5100L),store.explorationVisits("vitia",w,a,5200,List.of(b)));
            assertEquals(Map.of(),store.explorationVisits("mira",w,a,5300,List.of(b)));
            assertEquals(Map.of(),store.explorationVisits("vitia","other",a,5300,List.of(b)));
        }
        RuntimeSchemaCheck.verifyRoutes(path);
        // Old Core accepts identity 1447646292 and schema versions 1 through 4.
        try(var db=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath());var stmt=db.createStatement()){
            try(var rows=stmt.executeQuery("PRAGMA user_version")){assertTrue(rows.next());assertEquals(4,rows.getInt(1));}
            try(var rows=stmt.executeQuery("PRAGMA application_id")){assertTrue(rows.next());assertEquals(1447646292,rows.getInt(1));}
        }
    }
}
