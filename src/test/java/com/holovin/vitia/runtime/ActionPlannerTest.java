package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.runtime.ActionPlanner.*;
class ActionPlannerTest {
    private Action action(String id, String need, String effect, int cost) {
        return new Action(id, Set.of(need), Set.of(effect), Set.of(), cost);
    }
    @Test void findsPrerequisites() {
        var actions = List.of(action("mine","pick","ore",1), action("craft","iron","pick",1),
            action("withdraw","chest","iron",1), action("approach","home","chest",1));
        var result = plan(Set.of("home"),Set.of("ore"),actions,100);
        assertEquals(Status.FOUND,result.status());
        assertEquals(List.of("approach","withdraw","craft","mine"),result.steps().stream().map(Action::id).toList());
    }
    @Test void refusesMissingPrerequisites() {
        assertEquals(Status.UNREACHABLE,plan(Set.of(),Set.of("ore"),List.of(action("mine","pick","ore",1)),100).status());
    }
    @Test void provesImpossibleGoalBeforeExploringUnrelatedActions() {
        var actions = new ArrayList<Action>();
        for (int i = 0; i < 20; i++) actions.add(action("side"+i,"home","side"+i,1));
        actions.add(action("bread","table","bread",1));
        assertEquals(Status.UNREACHABLE,plan(Set.of("home"),Set.of("bread"),actions,8).status());
    }
    @Test void ignoresUnrelatedActionsForReachableGoal() {
        var actions = new ArrayList<Action>();
        for (int i = 0; i < 30; i++) actions.add(action("side"+i,"home","side"+i,1));
        actions.add(action("store","access","stored",2));
        var result = plan(Set.of("home","access"),Set.of("stored"),actions,8);
        assertEquals(Status.FOUND,result.status());
        assertEquals(List.of("store"),result.steps().stream().map(Action::id).toList());
    }
    @Test void retainsAlternativeProducersAndRestorationOfConsumedGoal() {
        var actions = List.of(action("unavailable","missing","tool",1),
            new Action("craft",Set.of("iron"),Set.of("tool"),Set.of("iron"),2),
            action("restore","tool","iron",1));
        var result = plan(Set.of("iron"),Set.of("tool","iron"),actions,8);
        assertEquals(Status.FOUND,result.status());
        assertEquals(List.of("craft","restore"),result.steps().stream().map(Action::id).toList());
    }
    @Test void choosesCheaperRoute() {
        var actions=List.of(action("expensive","home","goal",9),action("first","home","middle",1),action("second","middle","goal",1));
        assertEquals(2,plan(Set.of("home"),Set.of("goal"),actions,100).steps().size());
    }
    @Test void respectsBudgetAndAlreadySatisfied() {
        assertEquals(Status.BUDGET_EXHAUSTED,plan(Set.of("home"),Set.of("goal"),List.of(action("go","home","goal",1)),1).status());
        assertEquals(Status.SATISFIED,plan(Set.of("goal"),Set.of("goal"),List.of(),1).status());
    }
    @Test void respectsConsumedFacts() {
        var spend=new Action("spend",Set.of("iron"),Set.of("pick"),Set.of("iron"),1);
        assertEquals(Status.UNREACHABLE,plan(Set.of("iron"),Set.of("iron","pick"),List.of(spend),100).status());
    }
}
