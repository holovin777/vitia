package com.holovin.vitia;

import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreDoorTraversalTest {
    @Test void onlyCollisionFreeSweptBodyFits(){
        var swept=new BoundingBox(.2,64,-.8,.8,66,.8);
        var openLower=new BoundingBox(0,64,0,.1875,65,1);
        var openUpper=new BoundingBox(0,65,0,.1875,66,1);
        assertTrue(CoreDoorTraversal.clear(swept,openLower,openUpper));
        var acrossLower=new BoundingBox(0,64,0,1,65,.1875);
        var acrossUpper=new BoundingBox(0,65,0,1,66,.1875);
        assertFalse(CoreDoorTraversal.clear(swept,acrossLower,openUpper));
        assertFalse(CoreDoorTraversal.clear(swept,openLower,acrossUpper));
    }
}
