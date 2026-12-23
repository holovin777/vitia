package com.holovin.vitia.runtime;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class RouteTopologyStoreTest {
    @TempDir Path root;
    @Test void restoresTopologyWithoutRefreshingOldEvidence()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var graph=new VerifiedRouteGraph("vitia",w,10);
        var edge=new RoutePlanner.Edge(a,b);
        graph.observe(new RouteRevalidation.Evidence("vitia",w,edge,100,true,true),100);
        Path db=root.resolve("routes.db");
        try(var store=new RouteStore(db)){store.saveTopology("vitia",w,graph);}
        try(var store=new RouteStore(db)){
            var restored=store.loadTopology("vitia",w,10);
            assertEquals(1,restored.knownEdges());
            assertEquals(RoutePlanner.Status.FOUND,restored.hypothesis(a,b,5000,new RouteMemory(10),10).status());
            assertEquals(RoutePlanner.Status.UNREACHABLE,restored.verifiedPlan(a,b,5000,new RouteMemory(10),10).status());
            assertEquals(0,store.loadTopology("other",w,10).knownEdges());
        }
    }
}
