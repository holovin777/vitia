package com.holovin.vitia;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class SpatialTargetsTest {
    @Test void physicalTargetCooldownIsSharedAcrossRoutes(){
        var targets=new SpatialTargets<String>();
        assertTrue(targets.ready("world:4,-20,9",1000));
        targets.defer("world:4,-20,9",1000);
        assertFalse(targets.ready("world:4,-20,9",1001));
        assertTrue(targets.ready("other-world:4,-20,9",1001));
        assertTrue(targets.ready("world:4,-20,9",1000+SpatialTargets.RETRY_MS));
    }
    @Test void snapshotRestoresBoundedCooldown(){
        var targets=new SpatialTargets<String>();targets.defer("ore",1000);
        var restored=new SpatialTargets<String>();
        targets.snapshot(2000).forEach((key,until)->restored.restore(key,until,2000));
        assertFalse(restored.ready("ore",2001));
        restored.restore("bad",Long.MAX_VALUE,2000);
        assertTrue(restored.ready("bad",2000+SpatialTargets.RETRY_MS));
        for(int i=0;i<SpatialTargets.LIMIT+10;i++)restored.defer("target"+i,2000);
        assertEquals(SpatialTargets.LIMIT,restored.size(2000));
    }
    @Test void lightingFailureOnlyBlocksOneDirectionUntilExpiry(){
        var memory=new SpatialTargets<SpatialTargets.Approach<String>>();
        var failed=new SpatialTargets.Approach<>("a","b");
        memory.defer(failed,100);
        assertFalse(memory.ready(new SpatialTargets.Approach<>("a","b"),101));
        assertTrue(memory.ready(new SpatialTargets.Approach<>("c","b"),101));
        assertTrue(memory.ready(new SpatialTargets.Approach<>("b","a"),101));
        assertTrue(memory.ready(failed,100+SpatialTargets.RETRY_MS));
    }
    @Test void cacheTripRequiresChestAndBothReserves(){
        assertTrue(UndergroundSurveyPolicy.cacheSupplies(1,45,12));
        assertFalse(UndergroundSurveyPolicy.cacheSupplies(0,45,12));
        assertFalse(UndergroundSurveyPolicy.cacheSupplies(1,44,12));
        assertFalse(UndergroundSurveyPolicy.cacheSupplies(1,45,11));
    }
    @Test void preferUsefulNearbyTargets(){
        assertTrue(SpatialTargets.score(2,5,true,45)>SpatialTargets.score(1,5,true,0));
        assertTrue(SpatialTargets.score(1,5,true,0)>SpatialTargets.score(1,40,true,0));
        assertTrue(SpatialTargets.score(1,5,true,0)>SpatialTargets.score(0,5,false,0));
    }
}
