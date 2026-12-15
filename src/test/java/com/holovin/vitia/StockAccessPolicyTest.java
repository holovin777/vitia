package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StockAccessPolicyTest {
    @Test void pausesForNightNotEarlyAfternoon(){
        assertTrue(StockAccessPolicy.workTime(0));
        assertTrue(StockAccessPolicy.workTime(11000));
        assertFalse(StockAccessPolicy.workTime(12000));
        assertFalse(StockAccessPolicy.workTime(20000));
        assertTrue(StockAccessPolicy.workTime(23000));
    }
    @Test void neverUnloadEssentialKitForRoom(){
        assertTrue(StockAccessPolicy.roomMaterial("GOLD_INGOT"));
        assertTrue(StockAccessPolicy.roomMaterial("OAK_FENCE"));
        for(String name:new String[]{"BUCKET","WATER_BUCKET","TORCH","BREAD","DIAMOND_PICKAXE","ANDESITE","OAK_PLANKS","STICK","WHEAT_SEEDS"})
            assertFalse(StockAccessPolicy.roomMaterial(name));
    }
    @Test void inspectionMustActuallyApproach(){
        assertTrue(StockAccessPolicy.closer(100,81));
        assertFalse(StockAccessPolicy.closer(81,100));
        assertFalse(StockAccessPolicy.closer(81,81));
    }
}
