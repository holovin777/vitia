package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class BlockedEdgeEventTest {
    @Test void renewedSnapshotDoesNotRenewHistoricalEvent(){
        var e=new BlockedEdgeEvent(7,100,"north",200);
        var w=new WorldModel("vitia",1,Map.of(e.fact(),new WorldModel.Observation(WorldModel.Truth.PRESENT,5000,3000)));
        assertEquals(List.of(e.fact()),BlockedEdgeEvent.describe(w,5100));
        assertTrue(BlockedEdgeEvent.describe(w,5200).isEmpty());
    }
    @Test void historicalFactIsNotLiveBinding(){
        var e=new BlockedEdgeEvent(7,100,"north",200);
        var w=new WorldModel("vitia",1,Map.of(e.fact(),new WorldModel.Observation(WorldModel.Truth.PRESENT,200,3000)));
        var s=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),w,Set.of(),200);
        assertTrue(MissionObstacle.readBinding(s,new IntelligenceIntent(7,100,IntelligenceIntent.Goal.EXPLORE),201).isEmpty());
    }
}
