package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ResourcePlanningTest {
    private WorldModel world(String... facts){
        var observations=new HashMap<String,WorldModel.Observation>();
        for(String fact:facts) observations.put(fact,new WorldModel.Observation(WorldModel.Truth.PRESENT,100,100));
        return WorldModel.empty("vitia").update(1,observations);
    }
    @Test void miningExplainsMissingMaterials(){
        var gaps=PrerequisiteDiagnostics.explain(world(),101,Set.of("work.mining.gained"),InventorySkills.catalog());
        assertTrue(gaps.stream().anyMatch(g->g.skill().equals(InventorySkills.CRAFT_PICK)&&g.missing().contains("inventory.stick2")));
        assertTrue(gaps.stream().anyMatch(g->g.skill().equals(InventorySkills.PLANKS)&&g.missing().contains("inventory.oak_log")));
    }
    @Test void timberCanSupplySticksInSymbolicPlan(){
        var w=world("inventory.oak_log","inventory.oak_planks_room","inventory.sticks_room");
        var plan=ProblemSolver.solve(w,new SkillLibrary("vitia",InventorySkills.catalog()),101,Set.of("inventory.stick2"),Set.of(InventorySkills.PLANKS,InventorySkills.STICKS),Set.of(),128);
        assertEquals(ProblemSolver.Status.READY,plan.status());
        assertEquals(List.of(InventorySkills.PLANKS,InventorySkills.STICKS),plan.steps().stream().map(ActionPlanner.Action::id).toList());
    }
    @Test void symbolicRecipesDoNotGrantExecution(){
        var w=world("inventory.oak_log","inventory.oak_planks_room","inventory.sticks_room");
        var candidates=AutonomousSubgoals.find(w,101,Set.of("work.mining.gained"),InventorySkills.catalog(),Set.of());
        assertTrue(candidates.isEmpty());
    }
    @Test void maintenanceCanHarvestReachableWheat(){
        var w=world("farm.wheat.reachable");
        var plan=ProblemSolver.solve(w,new SkillLibrary("vitia",InventorySkills.catalog()),101,
            IntentPlanner.goal(IntelligenceIntent.Goal.MAINTAIN),Set.of(InventorySkills.HARVEST),Set.of(),128);
        assertEquals(ProblemSolver.Status.READY,plan.status());
        assertEquals(List.of(InventorySkills.HARVEST),plan.steps().stream().map(ActionPlanner.Action::id).toList());
    }
    @Test void maintenanceCanPlantReachableFarmland(){
        var w=world("farm.plant.reachable");
        var plan=ProblemSolver.solve(w,new SkillLibrary("vitia",InventorySkills.catalog()),101,
            IntentPlanner.goal(IntelligenceIntent.Goal.MAINTAIN),Set.of(InventorySkills.PLANT),Set.of(),128);
        assertEquals(ProblemSolver.Status.READY,plan.status());
        assertEquals(List.of(InventorySkills.PLANT),plan.steps().stream().map(ActionPlanner.Action::id).toList());
    }
    @Test void buildCanPlaceRecordedBlock(){
        var w=world("build.placement.reachable");
        var plan=ProblemSolver.solve(w,new SkillLibrary("vitia",InventorySkills.catalog()),101,
            IntentPlanner.goal(IntelligenceIntent.Goal.BUILD),Set.of(InventorySkills.PLACE),Set.of(),128);
        assertEquals(ProblemSolver.Status.READY,plan.status());
        assertEquals(List.of(InventorySkills.PLACE),plan.steps().stream().map(ActionPlanner.Action::id).toList());
    }
    @Test void buildCanRegisterRefugeSite(){
        var w=world("refuge.site.reachable");
        var plan=ProblemSolver.solve(w,new SkillLibrary("vitia",InventorySkills.catalog()),101,
            IntentPlanner.goal(IntelligenceIntent.Goal.BUILD),Set.of(InventorySkills.REFUGE_SITE),Set.of(),128);
        assertEquals(ProblemSolver.Status.READY,plan.status());
        assertEquals(List.of(InventorySkills.REFUGE_SITE),plan.steps().stream().map(ActionPlanner.Action::id).toList());
    }
    @Test void buildPrefersReachableRefugeCut(){
        var w=world("refuge.cut.reachable","refuge.site.reachable");
        var plan=ProblemSolver.solve(w,new SkillLibrary("vitia",InventorySkills.catalog()),101,
            IntentPlanner.goal(IntelligenceIntent.Goal.BUILD),Set.of(InventorySkills.REFUGE_CUT,InventorySkills.REFUGE_SITE),Set.of(),128);
        assertEquals(ProblemSolver.Status.READY,plan.status());
        assertEquals(List.of(InventorySkills.REFUGE_CUT),plan.steps().stream().map(ActionPlanner.Action::id).toList());
    }
    @Test void buildCanSealRefuge(){
        var w=world("refuge.seal.reachable");
        var plan=ProblemSolver.solve(w,new SkillLibrary("vitia",InventorySkills.catalog()),101,
            IntentPlanner.goal(IntelligenceIntent.Goal.BUILD),Set.of(InventorySkills.REFUGE_SEAL),Set.of(),128);
        assertEquals(ProblemSolver.Status.READY,plan.status());
        assertEquals(List.of(InventorySkills.REFUGE_SEAL),plan.steps().stream().map(ActionPlanner.Action::id).toList());
    }
}
