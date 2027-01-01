package com.holovin.vitia.runtime;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreMineEditBudgetTest {
    @Test void coreBudgetRenewsWithoutLegacyTicksAndNeverExceedsWindow(){
        var budget=new CoreMineEditBudget();
        for(int i=0;i<6;i++){assertTrue(budget.available(i));budget.record(i);}
        assertFalse(budget.available(29_999_999_999L));
        assertEquals(6,budget.used(29_999_999_999L));
        assertTrue(budget.available(30_000_000_000L));
        assertEquals(0,budget.used(30_000_000_000L));
        budget.record(30_000_000_000L);
        assertEquals(1,budget.used(30_000_000_001L));
    }
}
