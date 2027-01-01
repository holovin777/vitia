package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MineProbeHistoryTest {
    @Test void homeAndRetreatCannotEraseDeepestProbe(){
        var history=new MineProbeHistory();
        history.observe(10,"step=10 next=TARGET_STAND");
        history.observe(4,"step=4 return");
        history.observe(-1,"at home RETURN_BUDGET");
        assertEquals("at home RETURN_BUDGET",history.latest());
        assertEquals("step=4 return",history.underground());
        assertEquals("step=10 next=TARGET_STAND",history.deepest());
    }
}
