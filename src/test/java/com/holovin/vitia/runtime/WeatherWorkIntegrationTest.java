package com.holovin.vitia.runtime;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class WeatherWorkIntegrationTest {
    private static final long NOW=1000;
    private static void fact(Map<String,WorldModel.Observation> facts,String key,boolean present){
        facts.put(key,new WorldModel.Observation(present?WorldModel.Truth.PRESENT:WorldModel.Truth.ABSENT,NOW,3000));
    }
    private BridgeContract.Snapshot snapshot(boolean thunder,boolean sheltered,boolean daylight,Set<String> skills){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("body.alive","body.health.ready","body.food.ready","inventory.bread","inventory.wheat3","inventory.bread_room","workbench.access","world.storm"))
            fact(facts,key,true);
        fact(facts,"world.thunder",thunder);
        fact(facts,"world.daylight",daylight);
        fact(facts,"body.sheltered",sheltered);
        fact(facts,"inventory.food.reserve30",false);
        fact(facts,"private.route.clear."+"a".repeat(64)+"."+"b".repeat(64)+"."+"c".repeat(64)+".1000",true);
        return new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,facts),skills,NOW);
    }
    @Test void rainAllowsProactiveFoodWithVerifiedPhysicalPermission(){
        var rain=snapshot(false,false,true,Set.of(InventorySkills.CRAFT_BREAD));
        assertEquals(IntelligenceIntent.Goal.EAT,IntelligenceIntent.survival(rain,NOW).orElseThrow().goal());
        assertEquals("FOOD_PROVISION",ShadowRuntime.assess(rain,NOW).status());
        assertTrue(CoreAffordances.evaluate(rain,NOW).contains(IntelligenceIntent.Goal.EAT));
        assertTrue(NavigationPermission.evaluate(true,true,true,rain,NOW,true).contains(NavigationCommand.SKILL));
    }
    @Test void closedShelterCanProvisionButCannotAuthorizeStormOrNightMovement(){
        var sheltered=snapshot(true,true,false,Set.of(InventorySkills.CRAFT_BREAD));
        assertEquals(List.of(InventorySkills.CRAFT_BREAD),ShadowRuntime.assess(sheltered,NOW).hypotheticalSteps());
        assertTrue(CoreAffordances.evaluate(sheltered,NOW).contains(IntelligenceIntent.Goal.EAT));
        assertTrue(NavigationPermission.evaluate(true,true,true,sheltered,NOW,true).isEmpty());
        assertFalse(CoreAffordances.evaluate(snapshot(true,true,false,Set.of()),NOW).contains(IntelligenceIntent.Goal.EAT));
        assertTrue(IntelligenceIntent.survival(snapshot(true,false,true,Set.of()),NOW).isEmpty());
        assertTrue(CoreAffordances.evaluate(sheltered,NOW+3000).isEmpty());
    }
}
