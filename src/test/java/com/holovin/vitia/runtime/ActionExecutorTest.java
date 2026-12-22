package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ActionExecutorTest {
    private final ActionPlanner.Action craft=new ActionPlanner.Action("craft",Set.of("iron"),Set.of("pick"),Set.of("iron"),1);
    private ActionExecutor executor() {
        return new ActionExecutor("vitia",Set.of("pick"),new ProblemSolver.Decision(ProblemSolver.Status.READY,List.of(craft),Set.of()));
    }
    private WorldModel.Observation obs(WorldModel.Truth truth) { return new WorldModel.Observation(truth,0,100); }
    private WorldModel world() { return WorldModel.empty("vitia").update(1,Map.of("iron",obs(WorldModel.Truth.PRESENT))); }
    @Test void verifiesEffectsAndRejectsDuplicateReceipt() {
        var e=executor();var w=world();
        var c=e.next(w,1,Set.of("craft"),20).orElseThrow();
        assertTrue(e.next(w,2,Set.of("craft"),20).isEmpty());
        var r=new ActionExecutor.Receipt(c.id(),"vitia",SkillLibrary.Outcome.VERIFIED_SUCCESS);
        assertTrue(e.accept(r,w,2).isEmpty());
        var partial=w.update(2,Map.of("pick",obs(WorldModel.Truth.PRESENT)));
        assertTrue(e.accept(r,partial,3).isEmpty());
        var done=partial.update(3,Map.of("iron",obs(WorldModel.Truth.ABSENT)));
        assertEquals(SkillLibrary.Outcome.VERIFIED_SUCCESS,e.accept(r,done,4).orElseThrow());
        assertEquals(ActionExecutor.Status.COMPLETE,e.status(done,4));
        assertTrue(e.accept(r,done,4).isEmpty());
    }
    @Test void refusesMissingPermissionOrExpiredFacts() {
        var e=executor();var w=world();
        assertTrue(e.next(w,1,Set.of(),20).isEmpty());
        assertEquals(ActionExecutor.Status.REPLAN,e.status(w,1));
        assertTrue(executor().next(w,101,Set.of("craft"),20).isEmpty());
    }
    @Test void failureRequiresReplan() {
        var e=executor();var w=world();var c=e.next(w,1,Set.of("craft"),20).orElseThrow();
        assertTrue(e.accept(new ActionExecutor.Receipt(UUID.randomUUID(),"vitia",SkillLibrary.Outcome.VERIFIED_FAILURE),w,2).isEmpty());
        assertEquals(SkillLibrary.Outcome.VERIFIED_FAILURE,e.accept(new ActionExecutor.Receipt(c.id(),"vitia",SkillLibrary.Outcome.VERIFIED_FAILURE),w,2).orElseThrow());
        assertEquals(ActionExecutor.Status.REPLAN,e.status(w,2));
    }
    @Test void timeoutNeverAutomaticallyRepeatsAction() {
        var e=executor();var w=world();var c=e.next(w,1,Set.of("craft"),10).orElseThrow();
        assertEquals(ActionExecutor.Status.REPLAN,e.status(w,11));
        assertTrue(e.next(w,12,Set.of("craft"),10).isEmpty());
        assertTrue(e.accept(new ActionExecutor.Receipt(c.id(),"vitia",SkillLibrary.Outcome.VERIFIED_SUCCESS),w,12).isEmpty());
    }
}
