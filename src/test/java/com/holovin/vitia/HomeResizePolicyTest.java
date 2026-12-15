package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HomeResizePolicyTest {
    @Test void moreFurnitureAndEquipmentIncreaseDesiredSpace(){
        assertEquals(6,HomeResizePolicy.desiredCells(0,10));
        assertEquals(10,HomeResizePolicy.desiredCells(2,10));
        assertEquals(14,HomeResizePolicy.desiredCells(2,18));
    }
    @Test void keepRoomSurveyBounded(){
        assertEquals(24,HomeResizePolicy.desiredCells(100,27));
    }
}
