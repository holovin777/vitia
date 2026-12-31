package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NavigationCommandTest {
    @Test void onlyFreshPermittedAdjacentStepCanBeAdmitted(){
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64);
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000);
        var model=new WorldModel("vitia",1,Map.of("body.alive",present,"body.health.ready",present,"body.food.ready",present,"private.route.clear."+w+"."+a+"."+b+".100",present));
        var session=UUID.randomUUID();
        var live=new BridgeContract.Snapshot(BridgeContract.VERSION,session,model,Set.of(NavigationCommand.SKILL),100);
        var intent=new IntelligenceIntent(1,100,IntelligenceIntent.Goal.CRAFT);
        var plan=new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,List.of(b,c),true);
        var command=NavigationCommand.propose(live,intent,plan,101).orElseThrow();
        assertEquals(b,command.to());
        assertEquals(NavigationCommand.Admission.ACCEPT,command.admit(live,intent,102,Set.of(),false));
        assertEquals(NavigationCommand.Admission.DUPLICATE,command.admit(live,intent,102,Set.of(command.id()),false));
        assertEquals(NavigationCommand.Admission.FORBIDDEN,command.admit(new BridgeContract.Snapshot(BridgeContract.VERSION,session,model,Set.of(),100),intent,102,Set.of(),false));
        assertEquals(NavigationCommand.Admission.STALE,command.admit(live,intent,2101,Set.of(),false));
        assertTrue(NavigationCommand.propose(live,intent,new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,List.of(c),true),101).isEmpty());
    }
    @Test void newAdapterRequiresFreshReturnEvidenceForOptionalMovement(){
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000);
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("body.alive","body.health.ready","body.food.ready",ExpeditionSafety.POLICY,
            "private.route.clear."+w+"."+a+"."+b+".100"))facts.put(key,present);
        var session=UUID.randomUUID();
        var intent=new IntelligenceIntent(1,100,IntelligenceIntent.Goal.EXPLORE);
        var plan=new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,List.of(b),false);
        var live=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,facts),Set.of(NavigationCommand.SKILL),100);
        var cmd=NavigationCommand.propose(live,intent,plan,101).orElseThrow();
        assertEquals(NavigationCommand.Admission.FORBIDDEN,cmd.admit(live,intent,102,Set.of(),false));
        facts.put(ExpeditionSafety.fact(w,b,a),present);
        live=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,facts),Set.of(NavigationCommand.SKILL),100);
        assertEquals(NavigationCommand.Admission.FORBIDDEN,cmd.admit(live,intent,102,Set.of(),false));
        facts.put(ExpeditionSafety.fact(w,a,b),present);
        live=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,facts),Set.of(NavigationCommand.SKILL),100);
        assertEquals(NavigationCommand.Admission.ACCEPT,cmd.admit(live,intent,102,Set.of(),false));
    }
}
