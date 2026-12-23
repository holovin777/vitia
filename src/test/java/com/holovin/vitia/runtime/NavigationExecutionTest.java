package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NavigationExecutionTest {
    @Test void waitsForMotionAndStopsBeforeSafetyHandover(){
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var p=new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000);
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),
                new WorldModel("vitia",1,Map.of("body.alive",p,"body.health.ready",p,"body.food.ready",p,"private.route.clear."+w+"."+a+"."+b+".100",p)),Set.of(NavigationCommand.SKILL),100);
        var intent=new IntelligenceIntent(1,100,IntelligenceIntent.Goal.CRAFT);
        var plan=new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,List.of(b),true);
        var c=NavigationCommand.propose(snapshot,intent,plan,101).orElseThrow();
        class Port implements NavigationExecution.PhysicalPort{
            boolean moving,stopped;
            public NavigationExecution.Start start(MovementOwnership owner,NavigationCommand command){moving=true;return NavigationExecution.Start.STARTED;}
            public boolean moving(){return moving;}
            public void stop(){stopped=true;moving=false;}
            public NavigationExecution.Position position(){return new NavigationExecution.Position(w,b);}
        }
        var port=new Port();var execution=new NavigationExecution();
        assertTrue(execution.begin(c,snapshot,intent,102,false,port).isEmpty());
        assertTrue(execution.tick(103,false,true,port).isEmpty());
        assertEquals(MovementOwnership.Owner.EXTERNAL,execution.owner());
        assertEquals(NavigationFeedback.Outcome.INTERRUPTED,execution.tick(104,true,true,port).orElseThrow().outcome());
        assertTrue(port.stopped);assertEquals(MovementOwnership.Owner.SAFETY,execution.owner());
        execution.tick(105,false,true,port);
        var next=NavigationCommand.propose(snapshot,intent,plan,106).orElseThrow();
        execution.begin(next,snapshot,intent,107,false,port);port.moving=false;
        assertEquals(NavigationFeedback.Outcome.ARRIVED,execution.tick(108,false,true,port).orElseThrow().outcome());
        assertEquals(MovementOwnership.Owner.LEGACY,execution.owner());
    }
}
