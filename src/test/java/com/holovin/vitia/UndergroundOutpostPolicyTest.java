package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UndergroundOutpostPolicyTest {
    @Test void rejectsDarkDangerAndNoExit(){
        assertFalse(UndergroundOutpostPolicy.canBuild(7,2,2,false));
        assertFalse(UndergroundOutpostPolicy.canBuild(12,2,2,true));
        assertFalse(UndergroundOutpostPolicy.canBuild(12,0,2,false));
        assertFalse(UndergroundOutpostPolicy.canBuild(12,2,0,false));
        assertTrue(UndergroundOutpostPolicy.canBuild(8,1,1,false));
    }
    @Test void requiresContainedNaturalWall(){
        assertTrue(UndergroundOutpostPolicy.canExcavate(true,true,true,true,false,false));
        assertFalse(UndergroundOutpostPolicy.canExcavate(true,true,false,true,false,false));
        assertFalse(UndergroundOutpostPolicy.canExcavate(true,false,true,true,false,false));
        assertFalse(UndergroundOutpostPolicy.canExcavate(true,true,true,false,false,false));
        assertFalse(UndergroundOutpostPolicy.canExcavate(true,true,true,true,true,false));
        assertFalse(UndergroundOutpostPolicy.canExcavate(true,true,true,true,false,true));
    }
    @Test void retainsSixteenStone(){
        assertFalse(UndergroundOutpostPolicy.canSpendStone(23,8));
        assertTrue(UndergroundOutpostPolicy.canSpendStone(24,8));
    }
    @Test void cacheDoesNotDrainTravelFood(){
        assertFalse(UndergroundOutpostPolicy.canCacheFood(69,5));
        assertTrue(UndergroundOutpostPolicy.canCacheFood(70,5));
        assertTrue(UndergroundOutpostPolicy.canTakeFood(54,5));
        assertFalse(UndergroundOutpostPolicy.canTakeFood(55,5));
    }
}
