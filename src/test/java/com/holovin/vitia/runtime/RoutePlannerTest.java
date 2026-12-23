package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class RoutePlannerTest {
    private RoutePlanner.Edge e(String a,String b){return new RoutePlanner.Edge(a,b);}
    @Test void avoidsFailedPassage(){
        var graph=Set.of(e("a","b"),e("b","a"),e("b","d"),e("d","b"),e("a","c"),e("c","a"),e("c","d"),e("d","c"));
        assertEquals(List.of("b","d"),RoutePlanner.plan("a","d",graph,Set.of(),20).steps());
        assertEquals(List.of("c","d"),RoutePlanner.plan("a","d",graph,Set.of(e("a","b")),20).steps());
    }
    @Test void refusesUnverifiedReturn(){
        assertEquals(RoutePlanner.Status.UNREACHABLE,RoutePlanner.plan("a","b",Set.of(e("a","b")),Set.of(),20).status());
    }
    @Test void distinguishesBudgetFromNoRoute(){
        assertEquals(RoutePlanner.Status.BUDGET_EXHAUSTED,RoutePlanner.plan("a","b",Set.of(e("a","b"),e("b","a")),Set.of(),1).status());
    }
}
