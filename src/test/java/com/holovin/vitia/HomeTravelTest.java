package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HomeTravelTest {
    @Test void countsOnlyActualMovementAndSeparatesRejectedEdges(){
        var h=new HomeTravel<String>();
        h.move("A","A","centering");
        h.move("A","B","walking");
        h.reject("B","C","blocked");
        h.reject("B","C","blocked");
        h.move("B","A","return");
        String report=h.describe(x->x);
        assertTrue(report.contains("moves/unique/revisited/reversals: 2/2/1/1"));
        assertTrue(report.contains("Home movement rejections: 2"));
        assertTrue(report.contains("B>C blocked x2"));
        h.leave();h.move("A","B","walking");
        assertTrue(h.describe(x->x).contains("moves/unique/revisited/reversals: 3/2/2/1"));
    }
    @Test void memoryAndTraceAreBounded(){
        var h=new HomeTravel<Integer>();
        for(int i=0;i<5000;i++){h.move(i,i+1,"walk");h.reject(i,i+2,"blocked");}
        String report=h.describe(Object::toString);
        assertTrue(report.contains("5000/4096/"));
        assertTrue(report.contains("Home travel memory capped: true"));
        assertFalse(report.contains("0>1 walk"));
        assertTrue(report.contains("4999>5000 walk"));
    }
}
