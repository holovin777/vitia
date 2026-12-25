package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class CoreSurvivalIntentTest {
    private BridgeContract.Snapshot snapshot(WorldModel.Truth food, boolean permitted){
        var facts=new HashMap<String,WorldModel.Observation>();
        facts.put("body.alive",new WorldModel.Observation(WorldModel.Truth.PRESENT,1000,3000));
        facts.put("body.food.ready",new WorldModel.Observation(food,1000,3000));
        facts.put("private.route.clear."+"a".repeat(64)+"."+"b".repeat(64)+"."+"c".repeat(64)+".1000",
            new WorldModel.Observation(WorldModel.Truth.PRESENT,1000,3000));
        return new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,facts),
            permitted?Set.of(NavigationCommand.SKILL):Set.of(),1000);
    }
    private NavigationCommand command(BridgeContract.Snapshot s,IntelligenceIntent i){
        return new NavigationCommand(s.protocol(),UUID.randomUUID(),s.session(),"vitia",1,i.cursor(),i.issued(),i.goal(),
            "a".repeat(64),"b".repeat(64),"c".repeat(64),3000);
    }
    @Test void onlyFreshConfirmedHungerCreatesSurvivalIntent(){
        var s=snapshot(WorldModel.Truth.ABSENT,true);
        var i=IntelligenceIntent.survival(s,1001).orElseThrow();
        assertEquals(IntelligenceIntent.Goal.EAT,i.goal());
        assertEquals(IntelligenceIntent.SURVIVAL_CURSOR,i.cursor());
        assertTrue(IntelligenceIntent.survival(s,4000).isEmpty());
        assertTrue(IntelligenceIntent.survival(snapshot(WorldModel.Truth.PRESENT,true),1001).isEmpty());
        assertTrue(IntelligenceIntent.survival(null,1001).isEmpty());
    }
    @Test void survivalStillRequiresVerifiedPhysicalPermission(){
        var s=snapshot(WorldModel.Truth.ABSENT,true);
        var i=IntelligenceIntent.survival(s,1001).orElseThrow();
        var c=command(s,i);
        assertEquals(i,IntelligenceIntent.validateSurvival(c,s,1002).orElseThrow());
        assertEquals(NavigationCommand.Admission.ACCEPT,c.admit(s,i,1002,Set.of(),false));
        var blocked=new BridgeContract.Snapshot(s.protocol(),s.session(),s.world(),Set.of(),1000);
        assertEquals(NavigationCommand.Admission.FORBIDDEN,c.admit(blocked,i,1002,Set.of(),false));
        assertTrue(IntelligenceIntent.validateSurvival(c,s,4000).isEmpty());
        assertTrue(IntelligenceIntent.validateSurvival(c,snapshot(WorldModel.Truth.PRESENT,true),1002).isEmpty());
        assertTrue(IntelligenceIntent.validateSurvival(command(s,new IntelligenceIntent(1,1001,IntelligenceIntent.Goal.EAT)),s,1002).isEmpty());
    }
}
