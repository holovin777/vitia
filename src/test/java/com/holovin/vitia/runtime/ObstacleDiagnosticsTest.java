package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ObstacleDiagnosticsTest {
    private WorldModel world(String... keys){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:keys)facts.put(key,new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000));
        return new WorldModel("vitia",1,facts);
    }
    @Test void readsOnlyRequestedDirection(){
        var w=world("obstacle.north.WATER","obstacle.south.CLEAR");
        assertEquals(Set.of(ObstacleModel.Cause.WATER),ObstacleDiagnostics.read(w,ObstacleDiagnostics.Direction.NORTH,101).causes());
        assertTrue(ObstacleDiagnostics.read(w,ObstacleDiagnostics.Direction.SOUTH,101).clear());
    }
    @Test void staleOrMissingIsUnknown(){
        var w=world("obstacle.north.CLEAR");
        assertEquals(Set.of(ObstacleModel.Cause.UNKNOWN),ObstacleDiagnostics.read(w,ObstacleDiagnostics.Direction.NORTH,3100).causes());
        assertEquals(Set.of(ObstacleModel.Cause.UNKNOWN),ObstacleDiagnostics.read(w,ObstacleDiagnostics.Direction.EAST,101).causes());
    }
    @Test void contradictoryClearIsUnknown(){
        assertEquals(Set.of(ObstacleModel.Cause.UNKNOWN),ObstacleDiagnostics.read(world("obstacle.north.CLEAR","obstacle.north.LAVA"),ObstacleDiagnostics.Direction.NORTH,101).causes());
    }
}
