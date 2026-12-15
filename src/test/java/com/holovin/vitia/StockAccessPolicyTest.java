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
    @Test void plugUsesSolidOrdinaryBuildingMaterial(){
        assertTrue(StockAccessPolicy.plugMaterial("DIRT",false));
        assertTrue(StockAccessPolicy.plugMaterial("OAK_PLANKS",false));
        assertTrue(StockAccessPolicy.plugMaterial("COBBLESTONE",true));
        for(String name:new String[]{"SAND","GRAVEL","BUCKET","CHEST","DIAMOND_BLOCK","WATER"})
            assertFalse(StockAccessPolicy.plugMaterial(name,false));
    }
    @Test void stableSideAnchorDoesNotRequireSupportBelow(){
        assertTrue(StockAccessPolicy.stableAnchor(true,false,false));
        assertFalse(StockAccessPolicy.stableAnchor(false,false,false));
        assertFalse(StockAccessPolicy.stableAnchor(true,true,false));
        assertFalse(StockAccessPolicy.stableAnchor(true,false,true));
    }
    @Test void entranceLaneIncludesIntermediateExteriorSquares(){
        assertTrue(StockAccessPolicy.entranceLane(0,-1));
        assertTrue(StockAccessPolicy.entranceLane(1,-2));
        assertFalse(StockAccessPolicy.entranceLane(2,-1));
        assertFalse(StockAccessPolicy.entranceLane(0,1));
        assertFalse(StockAccessPolicy.entranceLane(0,-3));
    }
    @Test void serviceHatchCanFaceEitherSideOfEachChest(){
        assertTrue(StockAccessPolicy.servicePanel(2,0,1,0));
        assertTrue(StockAccessPolicy.servicePanel(1,-1,1,0));
        assertTrue(StockAccessPolicy.servicePanel(-1,1,0,1));
        assertTrue(StockAccessPolicy.servicePanel(0,2,0,1));
        assertTrue(StockAccessPolicy.servicePanel(2,1,1,1));
        assertTrue(StockAccessPolicy.servicePanel(1,2,1,1));
        assertFalse(StockAccessPolicy.servicePanel(2,2,1,1));
        assertFalse(StockAccessPolicy.servicePanel(0,-1,0,0));
        assertFalse(StockAccessPolicy.servicePanel(-1,0,1,0));
        assertFalse(StockAccessPolicy.servicePanel(1,1,1,0));
    }
    @Test void stockExceptionOnlyForFloorBelowChest(){
        assertTrue(StockAccessPolicy.stockFloorLevel(63,64));
        assertFalse(StockAccessPolicy.stockFloorLevel(64,64));
        assertFalse(StockAccessPolicy.stockFloorLevel(62,64));
        assertFalse(StockAccessPolicy.stockFloorLevel(65,64));
    }
    @Test void inspectionMustActuallyApproach(){
        assertTrue(StockAccessPolicy.closer(100,81));
        assertFalse(StockAccessPolicy.closer(81,100));
        assertFalse(StockAccessPolicy.closer(81,81));
    }
}
