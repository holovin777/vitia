package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class MissionObstacleTest {
    private final UUID session=UUID.randomUUID();
    private final IntelligenceIntent intent=new IntelligenceIntent(7,100,IntelligenceIntent.Goal.MINE);
    private final EngineeringRanker.Policy policy=new EngineeringRanker.Policy(2,5,1,3);
    private BridgeContract.Snapshot snapshot(){
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000);
        return new BridgeContract.Snapshot(BridgeContract.VERSION,session,new WorldModel("vitia",4,Map.of("body.alive",present,"obstacle.north.WATER",present,"obstacle.south.CLEAR",present)),Set.of(),100);
    }
    private MissionObstacle.Binding binding(long cursor,ObstacleDiagnostics.Direction direction){
        return new MissionObstacle.Binding(session,"vitia",4,cursor,100,IntelligenceIntent.Goal.MINE,direction);
    }
    @Test void unrelatedObstacleDoesNotTriggerWork(){
        assertEquals(MissionObstacle.Status.UNBOUND,MissionObstacle.assess(snapshot(),intent,Optional.empty(),101,policy).status());
        assertEquals(MissionObstacle.Status.CLEAR,MissionObstacle.assess(snapshot(),intent,Optional.of(binding(7,ObstacleDiagnostics.Direction.SOUTH)),101,policy).status());
    }
    @Test void boundObstacleProducesHypotheses(){
        var a=MissionObstacle.assess(snapshot(),intent,Optional.of(binding(7,ObstacleDiagnostics.Direction.NORTH)),101,policy);
        assertEquals(MissionObstacle.Status.BLOCKED,a.status());
        assertFalse(a.hypotheses().isEmpty());
    }
    @Test void oldMissionCannotReuseBinding(){
        assertEquals(MissionObstacle.Status.STALE,MissionObstacle.assess(snapshot(),intent,Optional.of(binding(6,ObstacleDiagnostics.Direction.NORTH)),101,policy).status());
    }
}
