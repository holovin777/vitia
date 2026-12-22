package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ProblemSolverTest {
    private final ActionPlanner.Action craft=new ActionPlanner.Action("craft",Set.of("iron"),Set.of("pick"),Set.of("iron"),1);
    private final ActionPlanner.Action withdraw=new ActionPlanner.Action("withdraw",Set.of("chest"),Set.of("iron"),Set.of(),1);
    private final SkillLibrary skills=new SkillLibrary("vitia",List.of(craft,withdraw));
    private WorldModel world(String fact,WorldModel.Truth truth) {
        return WorldModel.empty("vitia").update(1,Map.of(fact,new WorldModel.Observation(truth,0,100)));
    }
    @Test void asksForObservationWithoutAuthorizingHypotheticalPlan() {
        var result=ProblemSolver.solve(WorldModel.empty("vitia"),skills,1,Set.of("pick"),Set.of("craft","withdraw"),Set.of("chest"),100);
        assertEquals(ProblemSolver.Status.NEED_OBSERVATION,result.status());
        assertEquals(Set.of("chest"),result.observe());
        assertTrue(result.steps().isEmpty());
    }
    @Test void findsAlternativePrerequisiteChain() {
        var result=ProblemSolver.solve(world("chest",WorldModel.Truth.PRESENT),skills,1,Set.of("pick"),Set.of("craft","withdraw"),Set.of(),100);
        assertEquals(ProblemSolver.Status.READY,result.status());
        assertEquals(List.of("withdraw","craft"),result.steps().stream().map(ActionPlanner.Action::id).toList());
    }
    @Test void doesNotAssumeKnownAbsentOrForbiddenFacts() {
        var result=ProblemSolver.solve(world("chest",WorldModel.Truth.ABSENT),skills,1,Set.of("pick"),Set.of("craft","withdraw"),Set.of("chest"),100);
        assertEquals(ProblemSolver.Status.BLOCKED,result.status());
        assertEquals(ProblemSolver.Status.BLOCKED,ProblemSolver.solve(WorldModel.empty("vitia"),skills,1,Set.of("pick"),Set.of(),Set.of("chest"),100).status());
    }
    @Test void requestsOnlyRelevantUnknowns() {
        var result=ProblemSolver.solve(WorldModel.empty("vitia"),skills,1,Set.of("pick"),Set.of("craft","withdraw"),Set.of("iron","chest","wood"),100);
        assertEquals(Set.of("iron"),result.observe());
    }
}
