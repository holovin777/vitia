package com.holovin.vitia.runtime;
import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class LandmarkMemoryTest {
    @TempDir Path root;
    @Test void learnsAndRestoresLastObservedLandmark()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var place=SpatialGoalBinding.Place.WORKSHOP;
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,200,3000);
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,Map.of("body.alive",present,"private.place.WORKSHOP."+w+"."+a,present)),Set.of(),200);
        Path db=root.resolve("routes.db");
        try(var store=new RouteStore(db)){
            assertEquals(1,LandmarkMemory.consume(snapshot,201,store));
            assertEquals(0,LandmarkMemory.consume(snapshot,201,store));
            assertFalse(store.rememberLandmark(new LandmarkMemory.Entry("vitia",w,place,b,100)));
        }
        try(var store=new RouteStore(db)){
            assertEquals(a,store.landmark("vitia",w,place).orElseThrow().cell());
            assertEquals(200,store.landmark("vitia",w,place).orElseThrow().observedAt());
            assertTrue(store.landmark("other",w,place).isEmpty());
        }
    }
}
