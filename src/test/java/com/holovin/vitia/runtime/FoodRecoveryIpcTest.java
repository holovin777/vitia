package com.holovin.vitia.runtime;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Simulated tick-thread endpoint, real IPC, receipt files and SQLite journals. */
class FoodRecoveryIpcTest {
    @TempDir Path root;
    private static BridgeContract.Snapshot snapshot(UUID session,long revision,long now,Set<String> permitted,Set<String> present,Set<String> absent){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String fact:present)facts.put(fact,new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000));
        for(String fact:absent)facts.put(fact,new WorldModel.Observation(WorldModel.Truth.ABSENT,now,3000));
        return new BridgeContract.Snapshot(1,session,new WorldModel("vitia",revision,facts),permitted,now);
    }
    @Test void verifiedApproachThenHarvestCraftAndConsumeCanEachAcquireTheJournal()throws Exception{
        var dir=Files.createDirectory(root.resolve("ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var socket=dir.resolve("nav.sock");
        var navMailbox=new NavigationFeedbackMailbox(dir);
        var craftMailbox=new CraftFeedbackMailbox(dir);
        var session=UUID.randomUUID();
        try(var server=new NavigationIpcServer(socket);var navJournal=new NavigationJournal(dir.resolve("nav.db"));
                var craftJournal=new CraftJournal(dir.resolve("craft.db"));var routes=new RouteStore(dir.resolve("routes.db"))){
            var nav=new NavigationDispatch(navJournal,navMailbox,socket);
            var craft=new CraftDispatch(craftJournal,craftMailbox,socket);
            String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
            long now=System.currentTimeMillis();
            var s=snapshot(session,1,now,Set.of(NavigationCommand.SKILL),
                Set.of("body.alive","private.route.clear."+w+"."+a+"."+b+"."+now,"private.route.food."+w+"."+a+"."+b),
                Set.of("body.food.ready","inventory.bread","inventory.wheat3"));
            var intent=IntelligenceIntent.survival(s,now).orElseThrow();
            var plan=SpatialMissionPlanner.plan(s,intent,now,routes);
            assertEquals(List.of(b),plan.steps());
            assertEquals(NavigationDispatch.Status.SENT_UNCONFIRMED,nav.dispatch(s,intent,plan,now));
            NavigationCommand step=null;
            for(int i=0;i<100&&step==null;i++){step=server.poll();if(step==null)Thread.sleep(10);}
            assertNotNull(step);
            assertEquals(NavigationCommand.Admission.ACCEPT,step.admit(s,intent,System.currentTimeMillis(),Set.of(),false));
            assertTrue(navMailbox.publishConfirmed(NavigationFeedback.terminal(step,System.currentTimeMillis(),NavigationFeedback.Outcome.ARRIVED)));
            assertEquals(NavigationDispatch.Status.RESOLVED,nav.poll("vitia",System.currentTimeMillis()));
            var skills=List.of(InventorySkills.HARVEST,InventorySkills.PORTABLE_BREAD,InventorySkills.EAT_BREAD);
            for(int i=0;i<skills.size();i++){
                String skill=skills.get(i);now=System.currentTimeMillis();
                var present=new HashSet<String>(Set.of("body.alive","inventory.bread_room"));
                var absent=new HashSet<String>(Set.of("body.health.ready","body.food.ready"));
                switch(i){
                    case 0 -> {present.add("farm.wheat.reachable");absent.addAll(Set.of("inventory.wheat3","inventory.bread"));}
                    case 1 -> {present.addAll(Set.of("inventory.wheat3","workbench.portable_site"));absent.addAll(Set.of("inventory.bread","workbench.access"));}
                    default -> present.add("inventory.bread");
                }
                s=snapshot(session,i+2,now,Set.of(skill),present,absent);
                var assessment=ShadowRuntime.assess(s,now);
                assertEquals(List.of(skill),assessment.hypotheticalSteps());
                assertEquals("SENT_UNCONFIRMED",craft.dispatch(s,assessment,now));
                BridgeContract.Request request=null;
                for(int j=0;j<100&&request==null;j++){request=i==0?server.pollTask():server.pollCraft();if(request==null)Thread.sleep(10);}
                assertNotNull(request);assertEquals(skill,request.command().skill());
                var trusted=new HashMap<String,ActionPlanner.Action>();
                InventorySkills.catalog().forEach(action->trusted.put(action.id(),action));
                assertEquals(BridgeContract.Admission.ACCEPT,BridgeContract.admit(request,s,System.currentTimeMillis(),3000,trusted,Set.of(),false));
                var c=request.command();
                // Simulate measurement at the physical endpoint; no live Paper world in this test.
                assertTrue(craftMailbox.publishConfirmed(new CraftFeedback(1,session,c.id(),"vitia",c.revision(),System.currentTimeMillis(),BreadExecution.Result.VERIFIED)));
                assertEquals("VERIFIED",craft.reconcile(s,System.currentTimeMillis()));
                assertTrue(craftJournal.pending("vitia").isEmpty());
            }
        }finally{Files.deleteIfExists(socket);}
    }
}
