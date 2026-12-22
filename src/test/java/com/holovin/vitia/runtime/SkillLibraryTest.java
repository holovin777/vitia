package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.runtime.SkillLibrary.Outcome.*;
class SkillLibraryTest {
    private ActionPlanner.Action skill(String id) {
        return new ActionPlanner.Action(id,Set.of("home"),Set.of("goal"),Set.of(),10);
    }
    private WorldModel world(String name) {
        return WorldModel.empty(name).update(1,Map.of("home",new WorldModel.Observation(WorldModel.Truth.PRESENT,0,100)));
    }
    @Test void learnsFromVerifiedOutcomes() {
        var base=new SkillLibrary("vitia",List.of(skill("a"),skill("b")));
        var learned=base.record("a",VERIFIED_FAILURE).record("b",VERIFIED_SUCCESS);
        assertEquals(.5,base.evidence("a").reliability());
        assertTrue(learned.evidence("a").reliability()<.5);
        assertEquals("b",learned.plan(world("vitia"),1,Set.of("goal"),Set.of("a","b"),20).steps().getFirst().id());
    }
    @Test void unavailableIsNotFailure() {
        var lib=new SkillLibrary("vitia",List.of(skill("a"))).record("a",UNAVAILABLE);
        assertEquals(.5,lib.evidence("a").reliability());
        assertEquals(1,lib.evidence("a").unavailable());
    }
    @Test void permissionCannotBeLearned() {
        var lib=new SkillLibrary("vitia",List.of(skill("a"))).record("a",VERIFIED_SUCCESS);
        assertEquals(ActionPlanner.Status.UNREACHABLE,lib.plan(world("vitia"),1,Set.of("goal"),Set.of(),20).status());
    }
    @Test void isolatesCharactersAndRejectsUnknownSkills() {
        var lib=new SkillLibrary("vitia",List.of(skill("a")));
        assertThrows(IllegalArgumentException.class,()->lib.plan(world("mira"),1,Set.of("goal"),Set.of("a"),20));
        assertThrows(IllegalArgumentException.class,()->lib.record("missing",VERIFIED_SUCCESS));
        assertThrows(IllegalArgumentException.class,()->new SkillLibrary("vitia",List.of(skill("a"),skill("a"))));
    }
}
