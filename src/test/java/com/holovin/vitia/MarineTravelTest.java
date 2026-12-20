package com.holovin.vitia;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MarineTravelTest {
    @Test void matchingPlanksProduceMatchingBoat(){
        assertEquals(Material.OAK_BOAT,MarineTravel.boatFor(Material.OAK_PLANKS));
        assertEquals(Material.BIRCH_BOAT,MarineTravel.boatFor(Material.BIRCH_PLANKS));
        assertEquals(Material.PALE_OAK_BOAT,MarineTravel.boatFor(Material.PALE_OAK_PLANKS));
        assertNull(MarineTravel.boatFor(Material.STICK));
        assertNull(MarineTravel.boatFor(Material.CRIMSON_PLANKS));
        assertTrue(MarineTravel.isBoat(Material.CHERRY_BOAT));
        assertFalse(MarineTravel.isBoat(Material.OAK_CHEST_BOAT));
    }
    @Test void departuresRequireHealthFoodDaylightAndReserve(){
        assertTrue(MarineTravel.ready(16,16,40,9499,false));
        assertFalse(MarineTravel.ready(15.9,20,60,1000,false));
        assertFalse(MarineTravel.ready(20,15.9,60,1000,false));
        assertFalse(MarineTravel.ready(20,20,39,1000,false));
        assertFalse(MarineTravel.ready(20,20,60,9500,false));
        assertFalse(MarineTravel.ready(20,20,60,1000,true));
    }
    @Test void shoreSelectionDoesNotLetOneOrientationHideAlternatives(){
        record Option(String name,int direction){}
        var east=new Option("nearest east",0);
        var east2=new Option("second east",0);
        var east3=new Option("third east",0);
        var west=new Option("west",1);
        var north=new Option("north",2);
        var list=java.util.List.of(east,east2,east3,west,north);
        assertEquals(java.util.List.of(east,west,north,east2),MarineTravel.balancedShores(list,Option::direction,4));
        assertEquals(java.util.List.of(east,west),MarineTravel.balancedShores(list,Option::direction,2));
        assertTrue(MarineTravel.balancedShores(list,Option::direction,0).isEmpty());
        assertTrue(MarineTravel.balancedShores(java.util.List.<Option>of(),Option::direction,6).isEmpty());
    }
    @Test void rejectsPuddlesAndLongUnverifiedCrossings(){
        assertFalse(MarineTravel.safeSpan(5.99));
        assertTrue(MarineTravel.safeSpan(6));
        assertTrue(MarineTravel.safeSpan(48));
        assertFalse(MarineTravel.safeSpan(48.01));
        assertFalse(MarineTravel.safeSpan(Double.NaN));
    }
}
