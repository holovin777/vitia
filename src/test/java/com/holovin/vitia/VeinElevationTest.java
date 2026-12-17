package com.holovin.vitia;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static com.holovin.vitia.VeinRoute.*;
import static com.holovin.vitia.VeinRoute.Action.*;
import static com.holovin.vitia.VeinRoute.Tile.*;
import static org.junit.jupiter.api.Assertions.*;

class VeinElevationTest {
    private static final Point START=new Point(0,0,0);
    private static final int RESERVE=MineProspecting.RESERVE;

    private static List<Step> path(Point ore,Point stand,Map<Point,Tile> cells,Set<Point> low,
                                   int stock,int remaining,boolean ready){
        return find(ore.x(),ore.y(),ore.z(),remaining,new Budget(stock,ready),
                p->cells.getOrDefault(p,PROTECTED),
                (a,b,from,to)->CaveBridge.onward(b.y()-a.y(),!low.contains(a),!low.contains(b)),stand::equals);
    }

    private static List<Step> route(Point ore,Point stand,Map<Point,Tile> cells){
        return path(ore,stand,cells,Set.of(),48,MAX_STEPS,true);
    }

    @Test void climbTwoExistingStepsAndReachAHighVeinWithoutEditing(){
        Point stand=new Point(2,2,0),ore=new Point(3,3,0);
        var cells=Map.of(new Point(1,1,0),OPEN,stand,OPEN);
        assertEquals(List.of(new Step(1,1,0,WALK),new Step(1,1,0,WALK)),
                path(ore,stand,cells,Set.of(),RESERVE,2,false));
        assertTrue(path(ore,stand,cells,Set.of(START),48,5,true).isEmpty());
        assertTrue(path(ore,stand,cells,Set.of(),48,1,true).isEmpty());
    }

    @Test void descendTurnAndReturnThroughTheSameHeadroom(){
        Point turn=new Point(0,-1,1),stand=new Point(-1,-2,1),ore=new Point(-2,-2,1);
        var cells=Map.of(turn,OPEN,stand,OPEN);
        var plan=route(ore,stand,cells);
        assertEquals(List.of(new Step(0,-1,1,WALK),new Step(-1,-1,0,WALK)),plan);
        assertTrue(path(ore,stand,cells,Set.of(turn),48,5,true).isEmpty());
        assertTrue(path(ore,stand,cells,Set.of(stand),48,5,true).isEmpty());
        assertTrue(path(ore,stand,cells,Set.of(START),48,5,true).equals(plan));
    }

    @Test void preferNaturalDescentAndClimbToSpendingStone(){
        Point stand=new Point(2,0,0),ore=new Point(4,1,0);
        var options=Map.of(new Point(1,0,0),GAP,new Point(1,-1,0),OPEN,stand,OPEN);
        assertEquals(List.of(new Step(1,-1,0,WALK),new Step(1,1,0,WALK)),route(ore,stand,options));
    }

    @Test void buildAStairBelowAnOtherwiseUnreachableLedge(){
        Point step=new Point(1,1,0),stand=new Point(2,2,0),ore=new Point(4,3,0);
        var cells=Map.of(step,GAP,stand,OPEN);
        assertEquals(List.of(new Step(1,1,0,BUILD),new Step(1,1,0,WALK)),route(ore,stand,cells));
        assertTrue(path(ore,stand,cells,Set.of(step),48,5,true).isEmpty());
        assertTrue(path(ore,stand,cells,Set.of(),RESERVE,5,true).isEmpty());
        assertTrue(path(ore,stand,cells,Set.of(),48,5,false).isEmpty());
    }

    @Test void bridgeTwoDrySlotsThenDescendOnlyWithEnoughStoneAndAClearExit(){
        Point stand=new Point(3,-1,0),ore=new Point(5,-1,0);
        var cells=Map.of(new Point(1,0),GAP,new Point(2,0),GAP,stand,OPEN);
        assertTrue(path(ore,stand,cells,Set.of(),RESERVE+1,5,true).isEmpty());
        assertEquals(List.of(new Step(1,0,0,BUILD),new Step(1,0,0,BUILD),new Step(1,-1,0,WALK)),
                path(ore,stand,cells,Set.of(),RESERVE+2,5,true));
        assertTrue(path(ore,stand,cells,Set.of(stand),48,5,true).isEmpty());
    }

    @Test void gapNeedsAPhysicalEdgeAndAnActualWorkRay(){
        Point gap=new Point(1,-1,0);
        for(boolean reach:new boolean[]{false,true})for(boolean sight:new boolean[]{false,true}){
            var route=find(3,-1,0,5,new Budget(48,true),p->p.equals(gap)?GAP:HAZARD,
                    (a,b,from,to)->reach,p->sight);
            assertEquals(reach&&sight,!route.isEmpty());
            if(!route.isEmpty())assertEquals(new Step(1,-1,0,BUILD),route.getFirst());
        }
    }

    @Test void noBridgeToAnOreOutsideActualWorkingReach(){
        Point gap=new Point(1,0,0);
        assertTrue(route(new Point(5,1,0),gap,Map.of(gap,GAP)).isEmpty());
        // The ore is too low for the ray from this position, even on the same axis.
        assertTrue(route(new Point(2,-3,0),gap,Map.of(gap,GAP)).isEmpty());
    }

    @Test void protectReserveEvenIfThePreviewAllowedMore(){
        assertEquals(0,allowance(RESERVE-1,true));
        assertEquals(0,allowance(RESERVE,true));
        assertEquals(1,allowance(RESERVE+1,true));
        assertEquals(3,allowance(48,true));
        assertEquals(0,allowance(48,false));
        Point stand=new Point(4,0,0);
        assertTrue(route(new Point(5,0,0),stand,Map.of(new Point(1,0),GAP,new Point(2,0),GAP,
                new Point(3,0),GAP,stand,GAP)).isEmpty());
    }

    @Test void aLostSupportCannotBeBuiltTwiceOrTurnIntoExcavation(){
        Step permit=new Step(1,-1,0,BUILD);
        assertTrue(permit.accepts(GAP));
        assertTrue(permit.accepts(OPEN));
        assertFalse(permit.accepts(ROCK));
        Step paid=permit.afterPlacement();
        assertTrue(paid.placed());
        assertTrue(paid.accepts(OPEN));
        assertFalse(paid.accepts(GAP));
        assertFalse(paid.accepts(ROCK));
        assertThrows(IllegalStateException.class,paid::afterPlacement);
        assertFalse(new Step(1,0,0,WALK).accepts(GAP));
        assertFalse(new Step(1,0,0,DIG).accepts(GAP));
    }

    @Test void noVerticalPillarsDiagonalsDoubleDropsOrMiningThroughTheExit(){
        assertThrows(IllegalArgumentException.class,()->new Step(0,1,0,BUILD));
        assertThrows(IllegalArgumentException.class,()->new Step(1,-2,0,WALK));
        assertThrows(IllegalArgumentException.class,()->new Step(1,2,0,WALK));
        assertThrows(IllegalArgumentException.class,()->new Step(1,1,1,BUILD));
        Point aboveOrigin=new Point(0,2,0);
        assertTrue(route(new Point(2,3,0),aboveOrigin,Map.of(new Point(1,1,0),OPEN,aboveOrigin,GAP)).isEmpty());
    }

    @Test void unreachableHeightsAndProtectedLandingsNeverProduceAPlan(){
        for(int y:new int[]{Integer.MIN_VALUE,-MAX_STEPS-2,MAX_STEPS+3,Integer.MAX_VALUE})
            assertFalse(candidate(1,y,0,MAX_STEPS));
        Point stair=new Point(1,1,0),ore=new Point(3,2,0);
        for(Tile blocked:List.of(PROTECTED,HAZARD,ROOF,UNLOADED,FLOOR,UNSAFE_CUT,DEFERRED,LIMIT))
            assertTrue(route(ore,stair,Map.of(stair,blocked)).isEmpty());
    }
}
