package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class IntelligenceIntentTest {
    @Test void parsesExistingMailbox(){
        var i=IntelligenceIntent.parse("VITIA-GOAL\t1\t42\t1000\tMINE\n");
        assertEquals(42,i.cursor());assertTrue(i.fresh(180999));assertFalse(i.fresh(181000));assertFalse(i.fresh(999));
    }
    @Test void respectsWorkAndOrdinaryExpiry(){
        assertFalse(IntelligenceIntent.parse("VITIA-GOAL\t1\t1\t1000\tEAT\n").fresh(16000));
        assertTrue(IntelligenceIntent.parse("VITIA-GOAL\t1\t1\t1000\tCRAFT\n").fresh(16000));
    }
    @Test void rejectsUnsupportedOrMalformed(){
        assertThrows(IllegalArgumentException.class,()->IntelligenceIntent.parse("VITIA-GOAL\t1\t1\t1000\tOBSERVE\n"));
        assertThrows(IllegalArgumentException.class,()->IntelligenceIntent.parse("VITIA-GOAL\t2\t1\t1000\tEAT\n"));
    }
}
