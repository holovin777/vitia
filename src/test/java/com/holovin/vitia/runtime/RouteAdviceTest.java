package com.holovin.vitia.runtime;
import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class RouteAdviceTest {
    @TempDir Path root;
    @Test void excludesRememberedFailure()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64);
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,200,3000);
        var model=new WorldModel("vitia",1,Map.of("body.alive",present,"private.route.clear."+w+"."+a+"."+b+".200",present,"private.route.clear."+w+"."+a+"."+c+".200",present));
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),model,Set.of(),200);
        var memory=new RouteMemory(10);memory.failed(new RoutePlanner.Edge(b,a),100);
        try(var store=new RouteStore(root.resolve("routes.db"))){
            store.save("vitia",w,memory);
            assertEquals(new RouteAdvice.Assessment(1,1,0),RouteAdvice.assess(snapshot,201,store));
            assertEquals(new RouteAdvice.Assessment(0,0,0),RouteAdvice.assess(snapshot,3200,store));
        }
    }
}
