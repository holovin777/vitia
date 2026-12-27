package com.holovin.vitia.runtime;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreTaskExecutorTest {
    private final UUID session = UUID.randomUUID();
    private final WorldModel world = WorldModel.empty("vitia");
    private final BridgeContract.Snapshot snapshot = new BridgeContract.Snapshot(1,session,world,Set.of("timber"),0);
    private final Map<String,ActionPlanner.Action> skills = Map.of("timber",new ActionPlanner.Action("timber",Set.of(),Set.of("wood"),Set.of(),1));
    private final BridgeContract.Request request = new BridgeContract.Request(1,session,new ActionExecutor.Command(UUID.randomUUID(),"vitia",world.revision(),"timber",100));
    private final CoreTaskExecutor executor = new CoreTaskExecutor();
    private static class Task implements CoreTaskExecutor.Port {
        int steps, stops;
        boolean safe = true;
        public boolean safe() { return safe; }
        public CoreTaskExecutor.State step() { return ++steps == 3 ? CoreTaskExecutor.State.VERIFIED : CoreTaskExecutor.State.RUNNING; }
        public void interrupt() { stops++; }
    }
    private BridgeContract.Admission start(Task task) { return executor.start(request,snapshot,1,100,skills,false,task); }
    @Test void runsAcrossTicksAndRejectsReplay() {
        var task = new Task();
        assertEquals(BridgeContract.Admission.ACCEPT,start(task));
        assertEquals(CoreTaskExecutor.State.RUNNING,executor.tick(session,2,true).orElseThrow().state());
        assertEquals(BridgeContract.Admission.DUPLICATE,start(task));
        executor.tick(session,3,true);
        assertEquals(CoreTaskExecutor.State.VERIFIED,executor.tick(session,4,true).orElseThrow().state());
        assertFalse(executor.busy()); assertEquals(1,task.stops);
        assertEquals(BridgeContract.Admission.DUPLICATE,start(task));
    }
    @Test void stopsBeforeUnsafeStep() {
        var task = new Task(); start(task); task.safe=false;
        assertEquals(CoreTaskExecutor.State.INTERRUPTED,executor.tick(session,2,true).orElseThrow().state());
        assertEquals(0,task.steps); assertEquals(1,task.stops);
    }
    @Test void expiresAndDoesNotRunInReplacementSession() {
        var task = new Task(); start(task);
        assertEquals(CoreTaskExecutor.State.INTERRUPTED,executor.tick(session,100,true).orElseThrow().state());
        var other = new CoreTaskExecutor(); other.start(request,snapshot,1,100,skills,false,task);
        assertEquals(CoreTaskExecutor.State.INTERRUPTED,other.tick(UUID.randomUUID(),2,true).orElseThrow().state());
        assertEquals(0,task.steps);
    }
    @Test void exceptionsAreUncertainAndNeverRetried() {
        var task = new Task() { public CoreTaskExecutor.State step() { throw new IllegalStateException(); } };
        start(task);
        assertEquals(CoreTaskExecutor.State.UNCERTAIN,executor.tick(session,2,true).orElseThrow().state());
        assertFalse(executor.busy()); assertEquals(1,task.stops);
        assertEquals(BridgeContract.Admission.DUPLICATE,start(task));
    }
    @Test void scopedRefusalIsTerminalAndCannotReplay(){
        var harvest=new BridgeContract.Request(1,session,new ActionExecutor.Command(UUID.randomUUID(),"vitia",world.revision(),InventorySkills.HARVEST,100));
        assertFalse(executor.refuse(new BridgeContract.Request(1,UUID.randomUUID(),harvest.command()),snapshot,1));
        assertTrue(executor.refuse(harvest,snapshot,1));
        assertFalse(executor.refuse(harvest,snapshot,2));
        assertEquals(BridgeContract.Admission.DUPLICATE,executor.start(harvest,snapshot,2,100,skills,false,new Task()));
        assertFalse(executor.refuse(harvest,snapshot,100));
        assertFalse(executor.busy());
    }
}
