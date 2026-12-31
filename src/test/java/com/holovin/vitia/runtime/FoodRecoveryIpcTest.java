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
            var doorSnapshot=snapshot(session,0,now,Set.of(InventorySkills.HOME_DOOR),
                Set.of("body.alive","home.door.reachable",FoodAccess.DOOR,FoodAccess.CONSTRAINED),
                Set.of("body.food.ready","inventory.bread","inventory.wheat3"));
            assertEquals("SENT_UNCONFIRMED",craft.dispatch(doorSnapshot,ShadowRuntime.assess(doorSnapshot,now),now));
            BridgeContract.Request door=null;
            for(int i=0;i<100&&door==null;i++){door=server.pollTask();if(door==null)Thread.sleep(10);}
            assertNotNull(door);assertEquals(InventorySkills.HOME_DOOR,door.command().skill());
            var trustedDoor=new HashMap<String,ActionPlanner.Action>();
            InventorySkills.catalog().forEach(action->trustedDoor.put(action.id(),action));
            var task=new CoreTaskExecutor();
            boolean[] opened={false};
            assertEquals(BridgeContract.Admission.ACCEPT,task.start(door,doorSnapshot,System.currentTimeMillis(),3000,trustedDoor,false,new CoreTaskExecutor.Port(){
                public boolean safe(){return !opened[0];}
                public CoreTaskExecutor.State step(){opened[0]=true;return CoreTaskExecutor.State.VERIFIED;}
                public void interrupt(){}
            }));
            assertEquals(CoreTaskExecutor.State.VERIFIED,task.tick(session,System.currentTimeMillis(),true).orElseThrow().state());
            assertTrue(opened[0]);
            assertTrue(craftMailbox.publishConfirmed(new CraftFeedback(1,session,door.command().id(),"vitia",door.command().revision(),System.currentTimeMillis(),BreadExecution.Result.VERIFIED)));
            assertEquals("VERIFIED",craft.reconcile(doorSnapshot,System.currentTimeMillis()));
            now=System.currentTimeMillis();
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

    @Test void ownedStockRouteWithdrawCraftAndEatWithDurableMeasuredReceipts()throws Exception{
        var dir=Files.createDirectory(root.resolve("stock-ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var socket=dir.resolve("stock.sock");
        var navMailbox=new NavigationFeedbackMailbox(dir);
        var craftMailbox=new CraftFeedbackMailbox(dir);
        var session=UUID.randomUUID();
        var stock=new WheatWithdrawalTest.Chest();
        var trusted=new HashMap<String,ActionPlanner.Action>();
        InventorySkills.catalog().forEach(action->trusted.put(action.id(),action));
        var executor=new CraftTickExecutor();
        int[] bread={0},food={2};
        BreadExecution.Port body=new BreadExecution.Port(){
            public BreadExecution.Stock stock(){return new BreadExecution.Stock(stock.carried,bread[0],1);}
            public boolean safe(String skill){return true;}
            public boolean craftOne(String skill){if(stock.carried<3)return false;stock.carried-=3;bread[0]++;return true;}
            public BreadExecution.Result resource(String skill){
                if(!InventorySkills.EAT_BREAD.equals(skill)||bread[0]==0)return BreadExecution.Result.REFUSED;
                bread[0]--;food[0]+=5;return BreadExecution.Result.VERIFIED;
            }
        };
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
            var skills=List.of(InventorySkills.TAKE_WHEAT,InventorySkills.PORTABLE_BREAD,InventorySkills.EAT_BREAD);
            for(int i=0;i<skills.size();i++){
                String skill=skills.get(i); now=System.currentTimeMillis();
                var present=new HashSet<String>(Set.of("body.alive","inventory.bread_room"));
                var absent=new HashSet<String>(Set.of("body.health.ready","body.food.ready"));
                switch(i){
                    case 0 -> {present.addAll(Set.of("storage.wheat_recipe.near","inventory.wheat_recipe_room","farm.wheat.reachable"));absent.addAll(Set.of("inventory.wheat3","inventory.bread"));}
                    case 1 -> {assertEquals(3,stock.carried);present.addAll(Set.of("inventory.wheat3","workbench.portable_site"));absent.add("inventory.bread");}
                    default -> {assertEquals(1,bread[0]);present.add("inventory.bread");}
                }
                s=snapshot(session,i+2,now,i==0?Set.of(skill,InventorySkills.HARVEST):Set.of(skill),present,absent);
                var assessment=ShadowRuntime.assess(s,now);
                assertEquals(List.of(skill),assessment.hypotheticalSteps());
                assertEquals("SENT_UNCONFIRMED",craft.dispatch(s,assessment,now));
                BridgeContract.Request request=null;
                for(int j=0;j<100&&request==null;j++){request=server.pollCraft();if(request==null)Thread.sleep(10);}
                assertNotNull(request);assertEquals(skill,request.command().skill());
                var outcome=executor.execute(request,s,System.currentTimeMillis(),3000,trusted,false,body,()->WheatWithdrawal.execute(stock));
                assertEquals(BridgeContract.Admission.ACCEPT,outcome.admission());
                assertEquals(BreadExecution.Result.VERIFIED,outcome.execution());
                assertEquals(BridgeContract.Admission.DUPLICATE,executor.execute(request,s,System.currentTimeMillis(),3000,trusted,false,body,()->WheatWithdrawal.execute(stock)).admission());
                var c=request.command();
                assertTrue(craftMailbox.publishConfirmed(new CraftFeedback(1,session,c.id(),"vitia",c.revision(),System.currentTimeMillis(),outcome.execution())));
                assertEquals("VERIFIED",craft.reconcile(s,System.currentTimeMillis()));
                assertTrue(craftJournal.pending("vitia").isEmpty());
            }
            assertEquals(115,stock.stored);assertEquals(0,stock.carried);assertEquals(0,bread[0]);assertEquals(7,food[0]);
            assertEquals(1,stock.calls);
        }finally{Files.deleteIfExists(socket);}
        try(var reopened=new CraftJournal(dir.resolve("craft.db"))){
            for(String skill:List.of(InventorySkills.TAKE_WHEAT,InventorySkills.PORTABLE_BREAD,InventorySkills.EAT_BREAD))
                assertEquals(1,reopened.learnedSkills("vitia").evidence(skill).successes());
        }
    }

    @Test void stockFactsDoNotAuthorizeWithdrawal(){
        long now=System.currentTimeMillis();
        var facts=Set.of("body.alive","storage.wheat_recipe.near","inventory.wheat_recipe_room","inventory.bread_room");
        var absent=Set.of("body.food.ready","inventory.bread","inventory.wheat3");
        var s=snapshot(UUID.randomUUID(),1,now,Set.of(),facts,absent);
        assertFalse(ShadowRuntime.assess(s,now).hypotheticalSteps().contains(InventorySkills.TAKE_WHEAT));
        var request=new BridgeContract.Request(1,s.session(),new ActionExecutor.Command(UUID.randomUUID(),"vitia",1,InventorySkills.TAKE_WHEAT,now+3000));
        var trusted=new HashMap<String,ActionPlanner.Action>();
        InventorySkills.catalog().forEach(action->trusted.put(action.id(),action));
        assertEquals(BridgeContract.Admission.FORBIDDEN,BridgeContract.admit(request,s,now,3000,trusted,Set.of(),false));
        var permitted=snapshot(s.session(),1,now,Set.of(InventorySkills.TAKE_WHEAT),Set.of("body.alive","inventory.wheat_recipe_room","inventory.bread_room"),absent);
        assertEquals(BridgeContract.Admission.MISSING_FACT,BridgeContract.admit(request,permitted,now,3000,trusted,Set.of(),false));
        assertEquals(BridgeContract.Admission.STALE_SNAPSHOT,BridgeContract.admit(request,s,now+3000,3000,trusted,Set.of(),false));
    }

    @Test void daytimeProvisioningWithoutIntelligenceEatIntentGetsAuthorizedNavigation()throws Exception{
        var dir=Files.createDirectory(root.resolve("day-ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var socket=dir.resolve("day.sock");
        var session=UUID.randomUUID();
        try(var server=new NavigationIpcServer(socket);var journal=new NavigationJournal(dir.resolve("nav.db"));var routes=new RouteStore(dir.resolve("routes.db"))){
            var nav=new NavigationDispatch(journal,new NavigationFeedbackMailbox(dir),socket);
            String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
            long now=System.currentTimeMillis();
            var present=Set.of("body.alive","body.health.ready","body.food.ready","world.daylight","private.route.clear."+w+"."+a+"."+b+"."+now,"private.route.food."+w+"."+a+"."+b);
            var absent=Set.of("world.storm","inventory.food.reserve30","inventory.bread","inventory.wheat3");
            var observed=snapshot(session,1,now,Set.of(),present,absent);
            var permissions=NavigationPermission.evaluate(true,true,true,observed,now,true);
            assertEquals(Set.of(NavigationCommand.SKILL),permissions);
            var s=snapshot(session,1,now,permissions,present,absent);
            assertTrue(ShadowRuntime.assess(s,now).status().startsWith("FOOD_"));
            var intent=IntelligenceIntent.survival(s,now).orElseThrow();
            var plan=SpatialMissionPlanner.plan(s,intent,now,routes);
            assertEquals(List.of(b),plan.steps());
            assertEquals(NavigationDispatch.Status.SENT_UNCONFIRMED,nav.dispatch(s,intent,plan,now));
            NavigationCommand step=null;
            for(int i=0;i<100&&step==null;i++){step=server.poll();if(step==null)Thread.sleep(10);}
            assertNotNull(step);
            assertEquals(IntelligenceIntent.SURVIVAL_CURSOR,step.cursor());
            var scope=IntelligenceIntent.validateSurvival(step,s,System.currentTimeMillis()).orElseThrow();
            assertEquals(NavigationCommand.Admission.ACCEPT,step.admit(s,scope,System.currentTimeMillis(),Set.of(),false));
            var changed=new HashSet<>(present);changed.remove("world.daylight");
            var night=snapshot(session,2,now,Set.of(),changed,Set.of("world.daylight","world.storm","inventory.bread","inventory.food.reserve30"));
            assertTrue(IntelligenceIntent.validateSurvival(step,night,now).isEmpty());
            assertTrue(NavigationPermission.evaluate(true,true,true,night,now,true).isEmpty());
        }finally{Files.deleteIfExists(socket);}
    }

    @Test void carriedBreadDoesNotEndDaytimeProvisioningAndRecipesRemainJournaled()throws Exception{
        var dir=Files.createDirectory(root.resolve("reserve-ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var socket=dir.resolve("reserve.sock");var session=UUID.randomUUID();
        var mailbox=new CraftFeedbackMailbox(dir);
        var trusted=new HashMap<String,ActionPlanner.Action>();
        InventorySkills.catalog().forEach(action->trusted.put(action.id(),action));
        var executor=new CraftTickExecutor();
        int[] wheat={6},bread={4};
        BreadExecution.Port body=new BreadExecution.Port(){
            public BreadExecution.Stock stock(){return new BreadExecution.Stock(wheat[0],bread[0],1);}
            public boolean safe(String skill){return true;}
            public boolean craftOne(String skill){if(wheat[0]<3)return false;wheat[0]-=3;bread[0]++;return true;}
        };
        try(var server=new NavigationIpcServer(socket);var journal=new CraftJournal(dir.resolve("craft.db"))){
            var dispatch=new CraftDispatch(journal,mailbox,socket);
            for(int i=1;i<=2;i++){
                long now=System.currentTimeMillis();
                var present=Set.of("body.alive","body.health.ready","body.food.ready","world.daylight","inventory.bread","inventory.wheat3","inventory.bread_room","workbench.portable_site");
                var absent=Set.of("world.storm","inventory.food.reserve30");
                var s=snapshot(session,i,now,Set.of(InventorySkills.PORTABLE_BREAD),present,absent);
                var a=ShadowRuntime.assess(s,now);
                assertEquals(List.of(InventorySkills.PORTABLE_BREAD),a.hypotheticalSteps());
                assertEquals("SENT_UNCONFIRMED",dispatch.dispatch(s,a,now));
                BridgeContract.Request request=null;
                for(int j=0;j<100&&request==null;j++){request=server.pollCraft();if(request==null)Thread.sleep(10);}
                assertNotNull(request);
                var outcome=executor.execute(request,s,System.currentTimeMillis(),3000,trusted,false,body,()->BreadExecution.Result.REFUSED);
                assertEquals(BreadExecution.Result.VERIFIED,outcome.execution());
                var command=request.command();
                assertTrue(mailbox.publishConfirmed(new CraftFeedback(1,session,command.id(),"vitia",command.revision(),System.currentTimeMillis(),outcome.execution())));
                assertEquals("VERIFIED",dispatch.reconcile(s,System.currentTimeMillis()));
            }
            assertEquals(6,bread[0]);assertEquals(30,bread[0]*5);assertEquals(0,wheat[0]);
            long now=System.currentTimeMillis();
            var present=Set.of("body.alive","body.health.ready","body.food.ready","inventory.bread","inventory.food.reserve30","world.daylight");
            var s=snapshot(session,3,now,Set.of(),present,Set.of("world.storm"));
            assertTrue(IntelligenceIntent.survival(s,now).isEmpty());
            assertFalse(ShadowRuntime.assess(s,now).status().startsWith("FOOD_"));
        }finally{Files.deleteIfExists(socket);}
        try(var journal=new CraftJournal(dir.resolve("craft.db"))){
            assertEquals(2,journal.learnedSkills("vitia").evidence(InventorySkills.PORTABLE_BREAD).successes());
        }
    }
}

