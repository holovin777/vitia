package com.holovin.vitia;

import org.bukkit.util.BoundingBox;

/** Geometry only; the caller must verify ownership and both open halves. */
final class CoreDoorTraversal {
    private CoreDoorTraversal(){}
    static boolean clear(BoundingBox sweep,BoundingBox bottom,BoundingBox top){
        return !sweep.overlaps(bottom)&&!sweep.overlaps(top);
    }
}
