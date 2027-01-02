package com.holovin.vitia.runtime;

/** A small horizontal branch rooted at the terminal registered shaft cell.
 * Geometry is a candidate only; Paper supplies live clearance and safety. */
public final class DeepMineFrontier {
    private DeepMineFrontier(){}
    public static final int LIMIT=6;
    public static int distance(int dx,int dy,int dz){
        if(dy!=0||dx!=0&&dz!=0)return -1;
        long d=Math.abs((long)dx)+Math.abs((long)dz);
        return d<=LIMIT?(int)d:-1;
    }
    public static boolean adjacent(int ax,int ay,int az,int bx,int by,int bz){
        int a=distance(ax,ay,az), b=distance(bx,by,bz);
        return a>=0&&b>=0&&Math.abs(a-b)==1
            &&Math.abs((long)ax-bx)+Math.abs((long)az-bz)==1;
    }
    public static boolean canAdvance(int depth,int allowance){
        return depth>=0&&depth<LIMIT&&allowance>0;
    }
    public static boolean cutFace(boolean floor,boolean roof,boolean dry,boolean foot,boolean head){
        return floor&&roof&&dry&&foot&&head;
    }
}
