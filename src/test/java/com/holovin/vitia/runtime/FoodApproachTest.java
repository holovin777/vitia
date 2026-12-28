package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FoodApproachTest {
    @Test void goesAroundDeadEndToReachActualFood(){
        var graph=Map.of("start",List.of("dead","path"),"dead",List.of("start"),
            "path",List.of("start","wheat"),"wheat",List.of("path"));
        assertEquals(Optional.of("path"),FoodApproach.firstHop("start",c->graph.getOrDefault(c,List.of()),"wheat"::equals));
        assertTrue(FoodApproach.firstHop("start",c->graph.getOrDefault(c,List.of()),"unreachable"::equals).isEmpty());
    }
    @Test void searchIsBoundedAndNeverClaimsOriginAsStep(){
        assertTrue(FoodApproach.firstHop(0,n->List.of(n+1),n->n==13).isEmpty());
        assertTrue(FoodApproach.firstHop(0,n->List.of(n+1),n->n==0).isEmpty());
        assertEquals(Optional.of(1),FoodApproach.firstHop(0,n->List.of(n+1),n->n==12));
        var visited=new HashSet<Integer>();
        FoodApproach.firstHop(1,n->List.of(n*2,n*2+1),n->{visited.add(n);return false;});
        assertTrue(visited.size()<=127);
    }
    @Test void directedSearchReachesGardenBeyondOldRadiusAndAtDifferentHeight(){
        record Cell(int x,int y){}
        var start=new Cell(0,65);var target=new Cell(24,64);
        java.util.function.Function<Cell,List<Cell>> neighbors=c->{
            var next=new ArrayList<Cell>();
            if(c.x()>0)next.add(new Cell(c.x()-1,c.x()==1?65:64));
            if(c.x()<24)next.add(new Cell(c.x()+1,64));
            return next;
        };
        assertTrue(FoodApproach.firstHop(start,neighbors,target::equals).isEmpty());
        assertEquals(Optional.of(new Cell(1,64)),FoodApproach.directedHop(start,neighbors,target::equals,c->24-c.x()));
        assertTrue(FoodApproach.directedHop(start,neighbors,c->false,c->24-c.x()).isEmpty());
    }
    @Test void heuristicCannotAuthorizeAnUnreachableTarget(){
        assertTrue(FoodApproach.directedHop(0,n->List.of(n+1),n->n==60,n->60-n).isEmpty());
        var count=new java.util.concurrent.atomic.AtomicInteger();
        FoodApproach.directedHop(1,n->List.of(n*2,n*2+1),n->{count.incrementAndGet();return false;},n->0);
        assertTrue(count.get()<=511);
    }
    @Test void exposesIndependentVerifiedAlternativeWithoutReenteringOrigin(){
        var graph=Map.of("start",List.of("a","b","dead"),"a",List.of("start","food"),"b",List.of("start","food"),"dead",List.of("start"),"food",List.<String>of());
        assertEquals(List.of("a","b"),FoodApproach.directedHops("start",c->graph.getOrDefault(c,List.of()),"food"::equals,c->0));
        assertTrue(FoodApproach.directedHops("start",c->graph.getOrDefault(c,List.of()),"missing"::equals,c->0).isEmpty());
    }
}
