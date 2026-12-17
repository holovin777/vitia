package com.holovin.vitia;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static com.holovin.vitia.VeinRoute.*;
import static com.holovin.vitia.VeinRoute.Tile.*;
import static org.junit.jupiter.api.Assertions.*;

class VeinRouteTest {
    // These fixtures describe one level only. All other heights are closed.
    private static List<Step> flat(int x,int y,int z,int remaining,Budget budget,Function<Point,Tile> terrain,
                                   java.util.function.BiPredicate<Point,Point> edge,java.util.function.Predicate<Point> visible){
        return find(x,y,z,remaining,budget,p->p.y()==0?terrain.apply(p):PROTECTED,
                (a,b,from,to)->edge.test(a,b),visible);
    }

    private static Point end(List<Step> path){
        Point at=new Point(0,0);
        Set<Point> seen=new HashSet<>();
        seen.add(at);
        for(Step step:path){
            assertEquals(0,step.dy());
            assertEquals(1,Math.abs(step.dx())+Math.abs(step.dz()));
            at=new Point(at.x()+step.dx(),at.z()+step.dz());
            assertTrue(seen.add(at),"approach loops into its own exit");
        }
        return at;
    }

    private static List<Step> route(int x,int y,int z,int remaining,Function<Point,Tile> terrain){
        return flat(x,y,z,remaining,new Budget(MineProspecting.RESERVE,true),terrain,(a,b)->true,p->true);
    }

    @Test void turnAroundProtectedStraightFaceAndKeepAllThreeRockColumns(){
        // The only usable strip leads around a protected first column.
        var rock=Set.of(new Point(1,1),new Point(2,1),new Point(3,1));
        var air=Set.of(new Point(0,1),new Point(3,0));
        Function<Point,Tile> terrain=p->rock.contains(p)?ROCK:air.contains(p)?OPEN:PROTECTED;
        var path=flat(4,0,0,5,new Budget(MineProspecting.RESERVE,true),terrain,(a,b)->true,p->p.equals(new Point(3,0)));
        assertEquals(5,path.size());
        assertEquals(new Point(3,0),end(path));
        assertEquals(3,path.stream().filter(Step::dig).count());
        assertEquals(List.of(new Step(0,1,false),new Step(1,0,true),new Step(1,0,true),
                new Step(1,0,true),new Step(0,-1,false)),path);
        assertTrue(route(4,0,0,4,terrain).isEmpty());
    }

    @Test void diagonalVeinHasAReachableSideEvenWhenNeitherAxisIsALane(){
        assertNull(MineProspecting.vein(2,1,2,3));
        var path=route(2,1,2,3,p->p.x()==0?PROTECTED:ROCK);
        var stand=end(path);
        assertEquals(3,path.size());
        assertEquals(1,Math.abs(stand.x()-2)+Math.abs(stand.z()-2));
        assertTrue(path.stream().allMatch(Step::dig));
    }

    @Test void walkToExposedFaceBeforeAHoleWithoutDiggingOrCrossingIt(){
        var stand=new Point(1,0);
        var path=flat(4,1,0,5,new Budget(MineProspecting.RESERVE,true),p->p.equals(stand)?OPEN:FLOOR,(a,b)->true,stand::equals);
        assertEquals(List.of(new Step(1,0,false)),path);
        assertTrue(flat(4,1,0,5,new Budget(MineProspecting.RESERVE,true),p->p.equals(stand)?OPEN:FLOOR,(a,b)->true,p->false).isEmpty());
    }

    @Test void aCompletelyOpenRouteNeedsSightAndAllReversibleEdges(){
        Function<Point,Tile> corridor=p->p.z()==0&&p.x()>0?OPEN:HAZARD;
        var stand=new Point(3,0);
        var path=flat(4,0,0,5,new Budget(MineProspecting.RESERVE,true),corridor,(a,b)->true,stand::equals);
        assertEquals(stand,end(path));
        assertTrue(path.stream().noneMatch(Step::dig));
        assertTrue(flat(4,0,0,5,new Budget(MineProspecting.RESERVE,true),corridor,(a,b)->b.x()!=2,stand::equals).isEmpty());
        assertTrue(flat(4,0,0,5,new Budget(MineProspecting.RESERVE,true),corridor,(a,b)->true,p->false).isEmpty());
    }

    @Test void mixedRouteDoesNotAssumeVisibilityFromAnOpenFinalStand(){
        Function<Point,Tile> corridor=p->p.z()!=0||p.x()<1?HAZARD:p.x()==1?ROCK:OPEN;
        assertTrue(flat(4,0,0,3,new Budget(MineProspecting.RESERVE,true),corridor,(a,b)->true,p->false).isEmpty());
        assertEquals(3,route(4,0,0,3,corridor).size());
    }

    @Test void previouslyClearTransitNeverBecomesACutAndChangedHazardsStopBothKinds(){
        var walk=new Step(1,0,false);
        var cut=new Step(1,0,true);
        assertFalse(walk.accepts(ROCK));
        assertTrue(walk.accepts(OPEN));
        assertTrue(cut.accepts(ROCK));
        assertTrue(cut.accepts(OPEN));
        for(Tile blocked:Tile.values()){
            if(blocked==OPEN||blocked==ROCK)continue;
            assertFalse(walk.accepts(blocked));
            assertFalse(cut.accepts(blocked));
            assertTrue(route(4,0,0,5,p->p.x()==2?blocked:ROCK).isEmpty());
        }
        assertThrows(IllegalArgumentException.class,()->new Step(1,1,true));
    }

    @Test void neverIncreaseExcavationOrSpendTheLastReturnStep(){
        assertEquals(3,route(4,1,0,3,p->ROCK).size());
        assertTrue(route(4,1,0,2,p->ROCK).isEmpty());
        assertTrue(route(5,1,0,20,p->ROCK).isEmpty());
        assertTrue(route(6,1,0,20,p->ROCK).isEmpty());
        assertTrue(route(7,1,0,20,p->fail("outside search")).isEmpty());
        assertTrue(route(2,1,0,0,p->fail("no exit space")).isEmpty());
    }

    @Test void floorAndCeilingApproachesCanTurnButNeverChangeHeight(){
        for(int y:new int[]{-1,2}){
            var path=route(-1,y,2,3,p->ROCK);
            assertEquals(new Point(-1,2),end(path));
            assertEquals(3,path.size());
        }
        for(int y:new int[]{-2,3})assertTrue(route(1,y,2,9,p->ROCK).isEmpty());
        assertFalse(candidate(Integer.MIN_VALUE,1,0,10));
        assertFalse(candidate(0,0,0,10));
        assertFalse(candidate(0,1,1,10));
    }

    @Test void backtrackingToAnotherSideUsesTheSameTerrainRead(){
        var checked=new HashSet<Point>();
        var path=route(4,0,0,5,p->{
            assertTrue(checked.add(p),"column was probed twice");
            return p.equals(new Point(1,0))?UNLOADED:OPEN;
        });
        assertFalse(path.isEmpty());
        assertTrue(checked.contains(new Point(1,0)));
        end(path);
    }

    @Test void surveyBudgetIsSharedAndExhaustionCannotAuthorizeATunnel(){
        var count=new AtomicInteger();
        Budget budget=new Budget(MineProspecting.RESERVE,true);
        for(int i=0;i<100;i++)
            assertTrue(find(4,0,0,5,budget,p->{count.incrementAndGet();return HAZARD;},(a,b,from,to)->true,p->true).isEmpty());
        assertTrue(budget.exhausted());
        assertEquals(MAX_PROBES,count.get());
        assertTrue(flat(4,0,0,5,budget,p->fail("spent budget"),(a,b)->true,p->true).isEmpty());
    }

    @Test void deterministicPathsHaveNoLoopsAndStopOutsideEveryWallTarget(){
        for(int x=-5;x<=5;x++)for(int z=-5;z<=5;z++){
            if(!candidate(x,0,z,MAX_STEPS))continue;
            var checked=new ArrayList<Point>();
            var path=route(x,0,z,MAX_STEPS,p->{checked.add(p);return OPEN;});
            assertFalse(path.isEmpty());
            assertEquals(path,route(x,0,z,MAX_STEPS,p->OPEN));
            var stand=end(path);
            assertTrue(OreSurvey.inRange(x-stand.x(),-1.12,z-stand.z(),3));
            assertFalse(checked.contains(new Point(x,z)));
            assertTrue(path.size()<=MAX_STEPS);
        }
    }

    @Test void failedPhysicalStandDoesNotConsumeAnotherPortalAttempt(){
        var retry=new Retry<String,String>();
        long now=1000;
        assertTrue(retry.ready("iron","stand-A",now));
        retry.failed("iron","stand-A",now);
        assertFalse(retry.ready("iron","stand-A",now+1));
        assertTrue(retry.ready("iron","stand-B",now+1));
        assertTrue(retry.ready("gold","stand-A",now+1));
        assertTrue(retry.ready("iron","stand-A",now+Retry.PAIR_MS));
    }

    @Test void repeatedFailedStandsTemporarilyYieldToOtherOreButDoNotForgetIt(){
        var retry=new Retry<String,String>();
        long now=1000;
        for(int i=0;i<Retry.TARGET_LIMIT;i++){
            assertTrue(retry.ready("iron","stand-"+i,now+i));
            retry.failed("iron","stand-"+i,now+i);
        }
        assertFalse(retry.ready("iron","untried",now+10));
        assertTrue(retry.ready("gold","untried",now+10));
        assertTrue(retry.ready("iron","untried",now+Retry.TARGET_MS));
        assertFalse(retry.ready("iron","stand-0",now+Retry.TARGET_MS));
        assertTrue(retry.ready("iron","stand-0",now+Retry.PAIR_MS));
    }
}
