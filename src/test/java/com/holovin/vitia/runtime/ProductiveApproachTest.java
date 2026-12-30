package com.holovin.vitia.runtime;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProductiveApproachTest {
    @TempDir Path temp;
    private static final long NOW=5000;
    private static final String W="a".repeat(64), A="b".repeat(64), B="c".repeat(64), C="d".repeat(64);
    private static final WorldModel.Observation YES=new WorldModel.Observation(WorldModel.Truth.PRESENT,NOW,3000);
    private BridgeContract.Snapshot snapshot(String domain,boolean hint,Set<String> skills,boolean healthy){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String fact:List.of("body.alive","body.food.ready","inventory.food.reserve30","inventory.iron_pickaxe","inventory.free6",
                "private.route.clear."+W+"."+A+"."+B+"."+NOW,
                "private.route.clear."+W+"."+A+"."+C+"."+NOW))facts.put(fact,YES);
        if(healthy)facts.put("body.health.ready",YES);
        if(hint)facts.put("private.route."+domain+"."+W+"."+A+"."+B,YES);
        return new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,facts),skills,NOW);
    }
    @Test void scopedWorkOfferAndRouteAreNotGenericExploration()throws Exception{
        var goals=Map.of("maintenance",IntelligenceIntent.Goal.MAINTAIN,"build",IntelligenceIntent.Goal.BUILD,"store",IntelligenceIntent.Goal.STORE,
            "timber",IntelligenceIntent.Goal.GATHER,"mine",IntelligenceIntent.Goal.MINE);
        try(var store=new RouteStore(temp.resolve("work.db"))){
            for(var entry:goals.entrySet()){
                var intent=new IntelligenceIntent(10,NOW,entry.getValue());
                var noHint=snapshot(entry.getKey(),false,Set.of(NavigationCommand.SKILL),true);
                assertFalse(CoreAffordances.evaluate(noHint,NOW).contains(entry.getValue()));
                var yes=snapshot(entry.getKey(),true,Set.of(NavigationCommand.SKILL),true);
                assertTrue(CoreAffordances.evaluate(yes,NOW).contains(entry.getValue()));
                var route=SpatialMissionPlanner.plan(yes,intent,NOW,store);
                assertEquals(List.of(B),route.steps(),entry.getKey());
                assertEquals(entry.getValue(),NavigationCommand.propose(yes,intent,route,NOW).orElseThrow().goal());
                assertFalse(CoreAffordances.evaluate(yes,NOW+3000).contains(entry.getValue()));
                assertFalse(CoreAffordances.evaluate(snapshot(entry.getKey(),true,Set.of(),true),NOW).contains(entry.getValue()));
                assertFalse(CoreAffordances.evaluate(snapshot(entry.getKey(),true,Set.of(NavigationCommand.SKILL),false),NOW).contains(entry.getValue()));
            }
        }
    }
    @Test void deferredWorkEdgeDoesNotBecomeUnrelatedWalking()throws Exception{
        var s=snapshot("maintenance",true,Set.of(NavigationCommand.SKILL),true);
        var intent=new IntelligenceIntent(11,NOW,IntelligenceIntent.Goal.MAINTAIN);
        try(var store=new RouteStore(temp.resolve("blocked.db"))){
            var memory=new RouteMemory(10);memory.failed(new RoutePlanner.Edge(A,B),NOW);store.save("vitia",W,memory);
            assertTrue(SpatialMissionPlanner.plan(s,intent,NOW,store).steps().isEmpty());
        }
    }
    @Test void mailboxCompletionDistinctFromAbsenceAndExpiration()throws Exception{
        var file=temp.resolve("goal.tsv");
        assertEquals(IntelligenceIntent.MailboxState.NONE,IntelligenceIntent.inspect(file,NOW).state());
        Files.writeString(file,"VITIA-GOAL\t1\t1\t5000\tEXPLORE\n");
        assertEquals(IntelligenceIntent.MailboxState.ACTIVE,IntelligenceIntent.inspect(file,NOW).state());
        assertEquals(IntelligenceIntent.MailboxState.EXPIRED,IntelligenceIntent.inspect(file,NOW+15000).state());
        Files.writeString(temp.resolve("goal-result.tsv"),"VITIA-GOAL-RESULT\t1\t1\t5000\tEXPLORE\tHANDLED\t0\t0\n");
        assertEquals(IntelligenceIntent.MailboxState.COMPLETED,IntelligenceIntent.inspect(file,NOW).state());
        assertTrue(IntelligenceIntent.read(file,NOW).isEmpty());
    }
    @Test void workSearchRequiresActualDestinationAndFindsAlternative(){
        Map<Integer,List<Integer>> graph=Map.of(0,List.of(1,2),1,List.of(3),2,List.of(3),3,List.of());
        assertEquals(List.of(1,2),FoodApproach.workHops(0,n->graph.getOrDefault(n,List.of()),n->n==3,n->0));
        assertTrue(FoodApproach.workHops(0,n->graph.getOrDefault(n,List.of()),n->false,n->0).isEmpty());
    }
}
