package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkRotationTest {
    @Test void fixedProjectOrderPreservesEveryDefaultRotation(){
        for(int last=-1;last<6;last++){
            var visited=new java.util.HashSet<Integer>();
            for(int offset=0;offset<6;offset++){
                int next=WorkRotation.after(last,offset,6);
                assertEquals((last+1+offset)%6,next);
                assertTrue(visited.add(next));
            }
            assertEquals(6,visited.size());
        }
        assertEquals(0,WorkRotation.after(99,0,6));
    }

    @Test void approachAndWorkTicksKeepTheSameJobUntilAResult(){
        var rotation=new WorkRotation(6);
        assertEquals(0,rotation.begin(100));
        rotation.handled(0,100,30_000,false);
        for(long now=200;now<20_000;now+=200){
            assertEquals(0,rotation.begin(now));
            rotation.handled(0,now,30_000,false);
        }
        assertEquals(0,rotation.results());
        rotation.handled(0,20_000,30_000,true);
        assertEquals(1,rotation.begin(20_001));
        assertEquals(1,rotation.results());
        assertEquals(0,rotation.stalls());
    }

    @Test void movementCannotRenewLeaseAndStalledJobRests(){
        var rotation=new WorkRotation(5);
        rotation.handled(0,100,30_000,false);
        rotation.handled(0,30_099,30_000,false);
        assertEquals(1,rotation.begin(30_100));
        assertFalse(rotation.available(0,30_100));
        assertFalse(rotation.available(0,90_099));
        assertTrue(rotation.available(0,90_100));
        assertEquals(1,rotation.stalls());
        assertEquals(0,rotation.results());
        assertEquals(1,rotation.begin(30_101));
        assertEquals(1,rotation.stalls());
    }

    @Test void unavailableControllerYieldsAndAlternateCanCommit(){
        var rotation=new WorkRotation(6);
        rotation.handled(0,100,30_000,false);
        rotation.unavailable(0);
        rotation.handled(2,200,30_000,false);
        assertEquals(2,rotation.begin(201));
        rotation.handled(2,300,30_000,true);
        assertEquals(3,rotation.begin(301));
        assertTrue(rotation.available(0,301));
    }

    @Test void emptyScansAndLastJobWrapAround(){
        var rotation=new WorkRotation(5);
        for(int i=0;i<5;i++){
            assertEquals(i,rotation.begin(100+i));
            rotation.empty(i);
        }
        assertEquals(0,rotation.begin(106));
        rotation.handled(4,200,30_000,true);
        assertEquals(0,rotation.begin(201));
    }
}
