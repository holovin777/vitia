package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShadowSampleCadenceTest {
    @Test void expeditedReceiptSampleRespectsMinimumAndDoesNotAccelerateIdlePolling(){
        var c=new ShadowSampleCadence();
        assertTrue(c.acquire(1000));assertFalse(c.acquire(1100));
        c.navigationReleased(1100);assertFalse(c.acquire(1249));assertTrue(c.acquire(1250));
        assertFalse(c.acquire(2249));assertTrue(c.acquire(2250));
        c.navigationReleased(2600);assertTrue(c.acquire(2600));assertFalse(c.acquire(2601));
    }
}
