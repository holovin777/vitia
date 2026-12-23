package com.holovin.vitia.runtime;
import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class TopologyLearningTest {
    @TempDir Path root;
    @Test void learnsConnectedEdgesWithoutDuplicateRows()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64);
        var session=UUID.randomUUID();Path db=root.resolve("routes.db");
        try(var store=new RouteStore(db)){
            for(int i=0;i<2;i++){
                long time=100+i*100;
                var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,time,3000);
                String fact="private.route.clear."+w+"."+(i==0?a+"."+b:b+"."+c)+"."+time;
                var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,session,new WorldModel("vitia",i+1,Map.of("body.alive",present,fact,present)),Set.of(),time);
                assertEquals(RouteLearning.Status.TOPOLOGY_UPDATED,RouteLearning.consume(snapshot,time,store));
                assertEquals(RouteLearning.Status.WAITING,RouteLearning.consume(snapshot,time,store));
            }
        }
        try(var store=new RouteStore(db)){
            var graph=store.loadTopology("vitia",w,10000);
            assertEquals(2,graph.knownEdges());
            assertEquals(RoutePlanner.Status.FOUND,graph.hypothesis(a,c,5000,new RouteMemory(10),10).status());
            assertEquals(RoutePlanner.Status.UNREACHABLE,graph.verifiedPlan(a,c,5000,new RouteMemory(10),10).status());
        }
    }
}
