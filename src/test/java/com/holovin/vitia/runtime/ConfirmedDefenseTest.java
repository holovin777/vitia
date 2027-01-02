package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ConfirmedDefenseTest {
    @Test void confirmedPlayerCounterRequiresEverySafetyGate(){
        assertTrue(ConfirmedDefense.playerCounter(true,true,true,true,true,16,16,true,false,true));
        assertFalse(ConfirmedDefense.playerCounter(true,false,true,true,true,16,16,true,false,true));
        assertFalse(ConfirmedDefense.playerCounter(false,true,true,true,true,16,16,true,false,true));
        assertFalse(ConfirmedDefense.playerCounter(true,true,false,true,true,16,16,true,false,true));
        assertFalse(ConfirmedDefense.playerCounter(true,true,true,false,true,16,16,true,false,true));
        assertFalse(ConfirmedDefense.playerCounter(true,true,true,true,false,16,16,true,false,true));
        assertFalse(ConfirmedDefense.playerCounter(true,true,true,true,true,8,16,true,false,true));
        assertFalse(ConfirmedDefense.playerCounter(true,true,true,true,true,16,5,true,false,true));
        assertFalse(ConfirmedDefense.playerCounter(true,true,true,true,true,16,16,false,false,true));
        assertFalse(ConfirmedDefense.playerCounter(true,true,true,true,true,16,16,true,true,true));
        assertFalse(ConfirmedDefense.playerCounter(true,true,true,true,true,16,16,true,false,false));
    }
    @Test void calibratedBudgetOnlyAcceptsVerifiedLitMineEdges(){
        assertEquals(0,ExpeditionSafety.outboundAllowance(5500,55,true));
        assertTrue(ExpeditionSafety.outboundAllowance(5500,55,true,36)>0);
        assertFalse(ExpeditionSafety.daylightBudget(5500,55,false,36));
        assertFalse(ExpeditionSafety.daylightBudget(0,55,true,56));
        assertFalse(ExpeditionSafety.daylightBudget(12000,55,true,36));
        assertEquals(0,ExpeditionSafety.outboundAllowance(0,96,true,77));
        assertFalse(ExpeditionSafety.daylightBudget(0,97,true,77));
    }
}
