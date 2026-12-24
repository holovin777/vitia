package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AutonomousSubgoalsTest {
    private final List<ActionPlanner.Action> catalog=List.of(
        new ActionPlanner.Action("craft",Set.of("iron","wood"),Set.of("pick"),Set.of(),1),
        new ActionPlanner.Action("take",Set.of("chest"),Set.of("iron"),Set.of(),1));
    private final WorldModel world=WorldModel.empty("vitia").update(1,Map.of("chest",new WorldModel.Observation(WorldModel.Truth.PRESENT,0,10)));
    @Test void findsAchievablePartialGoal(){
        assertEquals(List.of(new AutonomousSubgoals.Candidate("iron",List.of("take"))),AutonomousSubgoals.find(world,1,Set.of("pick"),catalog,Set.of("take")));
        assertEquals(Set.of("chest"),world.facts(1));
    }
    @Test void respectsPermissions(){
        assertTrue(AutonomousSubgoals.find(world,1,Set.of("pick"),catalog,Set.of()).isEmpty());
    }
    @Test void rejectsStalePrerequisite(){
        assertTrue(AutonomousSubgoals.find(world,10,Set.of("pick"),catalog,Set.of("take")).isEmpty());
    }
    @Test void selectsSupportedAlternative(){
        var candidates=List.of(new AutonomousSubgoals.Candidate("iron",List.of("take")),
            new AutonomousSubgoals.Candidate("room",List.of(InventorySkills.STOW)));
        var selected=AutonomousSubgoals.executable(candidates,Set.of("take",InventorySkills.STOW)).orElseThrow();
        assertEquals(Set.of("room"),selected.goal());
        assertEquals(List.of(InventorySkills.STOW),selected.hypotheticalSteps());
    }
    @Test void refusesUnpermittedOrEmptySteps(){
        assertTrue(AutonomousSubgoals.executable(List.of(new AutonomousSubgoals.Candidate("room",List.of(InventorySkills.STOW)),new AutonomousSubgoals.Candidate("empty",List.of())),Set.of()).isEmpty());
    }
    @Test void findsPhysicalAlternativeToCheapestSymbolicPlan(){
        var actions=List.of(new ActionPlanner.Action("parent",Set.of("room","wood"),Set.of("pick"),Set.of(),1),
            new ActionPlanner.Action("symbolic",Set.of("chest"),Set.of("room"),Set.of(),1),
            new ActionPlanner.Action(InventorySkills.STOW,Set.of("chest"),Set.of("room"),Set.of(),5));
        var permitted=Set.of("symbolic",InventorySkills.STOW);
        var candidates=AutonomousSubgoals.find(world,1,Set.of("pick"),actions,permitted);
        assertEquals(List.of(InventorySkills.STOW),AutonomousSubgoals.executable(candidates,permitted).orElseThrow().hypotheticalSteps());
    }
    @Test void alternativeRequiresFreshObservedPreconditions(){
        var actions=List.of(new ActionPlanner.Action(InventorySkills.STOW,Set.of("chest"),Set.of("room"),Set.of(),1));
        assertTrue(AutonomousSubgoals.alternatives(world,10,"room",actions).isEmpty());
    }
}
