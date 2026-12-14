package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MineTravelTest {
    @Test void realTransitionsNotPlannerAttemptsAndKnownMapIsSeparate(){
        var t=new MineTravel<String>();
        t.seed("A");t.seed("B");t.begin("A",1000,0);
        t.move("A","A",MineTravel.Phase.SURVEY,1100);
        t.move("A","B",MineTravel.Phase.SURVEY,1200);
        t.move("B","C",MineTravel.Phase.SURVEY,1300);
        t.move("C","B",MineTravel.Phase.SURVEY,1400);
        assertEquals(1,t.novel());
        assertTrue(t.describe(1400,x->x).contains("total/shaft/survey/return: 3/0/3/0"));
        assertTrue(t.describe(1400,x->x).contains("unique/revisited/new-to-map: 3/1/1"));
    }
    @Test void ordinaryDepthFirstBacktrackingDoesNotTripLoopGuard(){
        var t=new MineTravel<Integer>();t.begin(0,1000,0);
        for(int i=0;i<100;i++)t.move(i,i+1,MineTravel.Phase.SURVEY,1000+i*100);
        for(int i=100;i>0;i--)t.move(i,i-1,MineTravel.Phase.SURVEY,20000+(100-i)*1000);
        assertFalse(t.looping(130000));
    }
    @Test void repeatedEdgesNeedTimeAndNoNewWork(){
        var t=new MineTravel<String>();t.begin("A",1000,0);
        t.move("A","B",MineTravel.Phase.SURVEY,2000);
        for(int i=0;i<40;i++)t.move(i%2==0?"B":"A",i%2==0?"A":"B",MineTravel.Phase.SURVEY,3000+i*1000);
        assertFalse(t.looping(45000));assertTrue(t.looping(48000));
        t.work(48000,1);assertFalse(t.looping(50000));
        for(int i=0;i<40;i++)t.move(i%2==0?"B":"A",i%2==0?"A":"B",MineTravel.Phase.RETURN,50000+i*2000);
        assertFalse(t.looping(140000));
    }
    @Test void newBranchResetsGuardButNotSessionKnowledge(){
        var t=new MineTravel<String>();t.begin("A",1000,0);
        t.move("A","B",MineTravel.Phase.SURVEY,2000);
        t.finish(3000,2,3);t.begin("A",4000,3);
        t.move("A","B",MineTravel.Phase.SURVEY,5000);
        assertEquals(1,t.novel());assertFalse(t.looping(100000));
        assertTrue(t.describe(100000,x->x).contains("Last completed branch: moves=1, new-to-map=1, repeat=0, ore cuts=2"));
    }
    @Test void lowYieldUsesMapGainAndRealWorkNotJustSessionVisits(){
        var t=new MineTravel<Integer>();
        for(int i=0;i<=300;i++)t.seed(i);
        t.begin(0,1000,0);
        for(int i=0;i<240;i++)t.move(i,i+1,MineTravel.Phase.SURVEY,2000+i*400);
        assertFalse(t.lowYield(90000));
        assertTrue(t.lowYield(100000));
        t.work(100000,1);assertFalse(t.lowYield(200000));
        for(int i=240;i<300;i++)t.move(i,i+1,MineTravel.Phase.RETURN,200000+i*400);
        assertFalse(t.lowYield(400000));
        assertTrue(t.known(300));assertFalse(t.known(301));
    }
}
