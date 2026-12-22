package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class IntentPlannerTest {
    @Test void miningCanRequireIntermediateCrafting(){
        var world=WorldModel.empty("vitia").update(1,Map.of("iron",new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000)));
        var craft=new ActionPlanner.Action("craft",Set.of("iron"),Set.of("pick"),Set.of(),1);
        var mine=new ActionPlanner.Action("mine",Set.of("pick"),Set.of("work.mining.gained"),Set.of(),1);
        var skills=new SkillLibrary("vitia",List.of(craft,mine));
        var intent=new IntelligenceIntent(1,100,IntelligenceIntent.Goal.MINE);
        var d=IntentPlanner.plan(intent,world,skills,101,Set.of("craft","mine"),Set.of(),128);
        assertEquals(ProblemSolver.Status.READY,d.status());
        assertEquals(List.of("craft","mine"),d.steps().stream().map(ActionPlanner.Action::id).toList());
        assertEquals(ProblemSolver.Status.BLOCKED,IntentPlanner.plan(intent,world,skills,101,Set.of("mine"),Set.of(),128).status());
        assertEquals(ProblemSolver.Status.BLOCKED,IntentPlanner.plan(intent,world,skills,180100,Set.of("craft","mine"),Set.of(),128).status());
    }
}
