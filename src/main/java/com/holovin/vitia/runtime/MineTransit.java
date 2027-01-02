package com.holovin.vitia.runtime;

/** Bounded access to an existing owned mine, never a secret-site visit permit. */
public final class MineTransit {
    private MineTransit(){}
    public static final int SHAFT_RADIUS=128;
    public static final int SIDE_RADIUS=64;
    public static boolean shaftStand(int step,int verified,long homeDistanceSquared){
        return step>=0&&step<=verified&&homeDistanceSquared<=SHAFT_RADIUS*SHAFT_RADIUS;
    }
    /** Only an already open, same-level one-block side recess of an exact
     * registered stair may be considered; the adapter proves geometry/light. */
    public static boolean sideStand(int step,int verified,long homeDistanceSquared,int lateral,int heightDelta){
        return shaftStand(step,verified,homeDistanceSquared)&&homeDistanceSquared<=SIDE_RADIUS*SIDE_RADIUS&&Math.abs((long)lateral)==1&&heightDelta==0;
    }
    public static boolean connector(int dx,int dy,int dz){
        return dy>=-1&&dy<=4&&(long)dx*dx+(long)dz*dz<=12*12;
    }
    // A conservative margin around each private entrance, stair and room
    // floor: includes walls, foundation, roof, cap and swept body clearance.
    public static boolean protectedColumn(int dx,int dy,int dz){
        return Math.abs((long)dx)<=2&&Math.abs((long)dz)<=2&&dy>=-2&&dy<=4;
    }
    public static boolean bufferTransit(boolean ledgerReadable,boolean registeredAccess,boolean protectedGeometry){
        return ledgerReadable&&registeredAccess&&!protectedGeometry;
    }
}
