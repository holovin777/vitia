package com.holovin.vitia.runtime;
import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class RouteLearningTest {
    @TempDir Path root;
    @Test void learnsOnceFromRepeatedSnapshots()throws Exception{
        var e=new BlockedEdgeEvent(1,100,"east",200);
        String world="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,200,3000);
        var model=new WorldModel("vitia",1,Map.of(e.fact(),present,"private."+e.fact()+"."+world+"."+a+"."+b,present));
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),model,Set.of(),200);
        try(var store=new RouteStore(root.resolve("routes.db"))){
            assertEquals(RouteLearning.Status.RECORDED,RouteLearning.consume(snapshot,201,store));
            assertEquals(RouteLearning.Status.ALREADY_SEEN,RouteLearning.consume(snapshot,202,store));
            assertEquals(RouteLearning.Status.WAITING,RouteLearning.consume(snapshot,5200,store));
            assertEquals(1,store.load("vitia",world,10).snapshot().getFirst().count());
        }
    }
}
