package com.holovin.vitia;

import java.util.Set;

/** Small, testable policy for independent settlement access work. */
final class StockAccessPolicy {
    private static final Set<String> SURPLUS=Set.of("GOLD_INGOT","COPPER_INGOT","RAW_GOLD","RAW_COPPER",
            "REDSTONE","LAPIS_LAZULI","SAND","GRAVEL","CLAY_BALL","POPPY","FEATHER","LEAD","OAK_FENCE","OAK_FENCE_GATE");
    static boolean roomMaterial(String name){return SURPLUS.contains(name);}
    static boolean plugMaterial(String name,boolean compatibleStone){return compatibleStone||name.equals("DIRT")||name.endsWith("_PLANKS");}
    static boolean stableAnchor(boolean solid,boolean falling,boolean hazardous){return solid&&!falling&&!hazardous;}
    // Warehouse doorway at (0,0), exterior is negative z. Permit
    // adjacent approach cells without requiring a direct ray to a chest.
    static boolean entranceLane(int dx,int dz){return Math.abs(dx)<=1&&dz<=0&&dz>=-2;}
    // A non-corner exterior wall immediately beside a registered interior chest.
    // The existing doorway, structural corners and roof are never candidates.
    static boolean servicePanel(int x,int z,int cx,int cz){
        boolean side=(x==-1||x==2)&&(z==0||z==1)
                ||(z==-1||z==2)&&(x==0||x==1);
        return side&&!(x==0&&z==-1)&&Math.abs(x-cx)+Math.abs(z-cz)==1;
    }
    static boolean stockFloorLevel(int waterY,int chestY){return waterY==chestY-1;}
    static boolean workTime(long time){return time<12000||time>=23000;}
    static boolean closer(double bestSquared,double candidateSquared){return candidateSquared<bestSquared-1.0;}
}
