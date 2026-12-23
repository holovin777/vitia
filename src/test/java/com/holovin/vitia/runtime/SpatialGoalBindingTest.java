package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class SpatialGoalBindingTest {
    @Test void bindsOnlyUniqueFreshTarget(){
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000);
        String fact="private.place.WORKSHOP."+w+"."+a;
        var session=UUID.randomUUID();
        var intent=new IntelligenceIntent(1,100,IntelligenceIntent.Goal.CRAFT);
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,session,new WorldModel("vitia",1,Map.of("body.alive",present,fact,present)),Set.of(),100);
        var result=SpatialGoalBinding.bind(snapshot,intent,101);
        assertEquals(SpatialGoalBinding.Status.BOUND,result.status());
        assertEquals(a,result.target().orElseThrow().cell());
        assertEquals(session,result.target().orElseThrow().session());
        assertEquals(SpatialGoalBinding.Status.STALE,SpatialGoalBinding.bind(snapshot,intent,3100).status());
        var ambiguous=new BridgeContract.Snapshot(BridgeContract.VERSION,session,new WorldModel("vitia",2,Map.of("body.alive",present,fact,present,"private.place.WORKSHOP."+w+"."+b,present)),Set.of(),100);
        assertEquals(SpatialGoalBinding.Status.AMBIGUOUS,SpatialGoalBinding.bind(ambiguous,intent,101).status());
        assertEquals(SpatialGoalBinding.Status.UNKNOWN,SpatialGoalBinding.bind(snapshot,new IntelligenceIntent(2,100,IntelligenceIntent.Goal.STORE),101).status());
    }
}
