package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SurvivalNeedsTest {
    @Test void injuryPrioritizesFoodAndRegenerationConsumesIt() {
        var needs = new SurvivalNeeds(17,15);
        assertTrue(needs.shouldEat());
        needs.eat(5);
        assertEquals(20,needs.food());
        for (int i=0;i<10;i++) needs.tick(0,false);
        assertEquals(16,needs.health());
        assertTrue(needs.food()<19.5);
    }

    @Test void starvationDamagesAndTravelCostsMoreThanWaiting() {
        var hungry = new SurvivalNeeds(0,20);
        for (int i=0;i<10;i++) hungry.tick(0,false);
        assertEquals(19,hungry.health());
        assertTrue(hungry.needsRest());
        var idle = new SurvivalNeeds(20,20);
        var walking = new SurvivalNeeds(20,20);
        idle.tick(0,false);
        walking.tick(0.06,false);
        assertTrue(walking.food()<idle.food());
    }
}
