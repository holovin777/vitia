package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MineProgressTest {
    @Test void longMappedReturnAndShallowerPortalAreProgress() {
        var watch = new MineProgress();
        long now = 1;
        watch.stalledFor(now, 71, 0, false);
        for (int i = 1; i <= 160; i++)
            assertEquals(0, watch.stalledFor(now += 300, 71+i, 0, false));
        for (int i = 160; i > 0; i--)
            assertEquals(0, watch.stalledFor(now += 300, 71+i, 0,
                    MineProgress.backtracking(false,false,true,0,0)));
        for (int i = 71; i > 12; i--)
            assertEquals(0, watch.stalledFor(now += 300, i, 0,
                    MineProgress.backtracking(false,false,false,i,12)));
        assertFalse(MineProgress.backtracking(false,false,false,12,12));
        assertTrue(MineProgress.backtracking(true,false,false,0,0));
        assertTrue(MineProgress.backtracking(false,true,false,0,0));
    }

    @Test void oscillationCannotFeedWatchdogInEitherDirection() {
        for (boolean back : new boolean[]{true,false}) {
            var watch = new MineProgress();
            watch.stalledFor(100,50,0,back);
            for (int i = 1; i <= 25; i++)
                assertEquals(i*1000,watch.stalledFor(100+i*1000,50+(back?1:-1)*(i%2),0,back));
            assertEquals(0,watch.stalledFor(25200,50,1,back));
        }
    }

    @Test void combatAndLeavingTheMineResetStallTime() {
        var watch = new MineProgress();
        watch.stalledFor(100,5,0,false);
        watch.pause(25000);
        assertEquals(1000,watch.stalledFor(26000,5,0,false));
        watch.reset();
        assertEquals(0,watch.stalledFor(80000,5,0,false));
    }
}
