package com.holovin.vitia;

/** Space demand is driven by actual furnishing and carried equipment. */
final class HomeResizePolicy {
    static int desiredCells(int furnishings,int slots){
        return Math.min(24,6+Math.max(0,furnishings)*2+(slots>=18?4:0));
    }
}
