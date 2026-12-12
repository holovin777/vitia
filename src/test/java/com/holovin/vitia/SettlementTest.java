package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SettlementTest {
    @Test void upperWorkExcludesBodyCellsAndDistantStands() {
        assertFalse(IslandBuilder.upperWithinReach(0,0,0));
        assertFalse(IslandBuilder.upperWithinReach(0,-1,0));
        assertTrue(IslandBuilder.upperWithinReach(0,-3,0));
        assertTrue(IslandBuilder.upperWithinReach(-2,-4,1));
        assertFalse(IslandBuilder.upperWithinReach(-3,-4,3));
        assertFalse(IslandBuilder.upperWithinReach(0,-6,0));
    }

    @Test void penLoaderAcceptsLegacySitesAndNewAlternativesOnlyWithinHeightLimits() {
        for(int y=-3;y<=3;y++){
            assertTrue(PenBrain.validOffset(13,y,-5));
            assertTrue(PenBrain.validOffset(-6,y,17));
            assertTrue(PenBrain.validOffset(-12,y,12));
            assertTrue(PenBrain.validOffset(9,y,-15));
        }
        assertFalse(PenBrain.validOffset(12,-4,12));
        assertFalse(PenBrain.validOffset(13,4,0));
        assertFalse(PenBrain.validOffset(0,0,0));
        assertFalse(PenBrain.validOffset(25,0,25));
    }
}
