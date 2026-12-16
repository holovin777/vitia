package com.holovin.vitia;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import org.bukkit.util.BoundingBox;

/** Bounded, session-local memory retained across retries of the same emergency. */
final class BurialRecovery<C> {
    static final long RETRY_MS=15_000;
    static final int MAX_FAILED_SURVEYS=3, MAX_ACTIONS=32;
    static final int HAND_STONE_WORK=150;
    static final int MAX_PILLAR_RISE=3, EMERGENCY_BLOCK_RESERVE=4;
    static final long PILLAR_LANDING_TIMEOUT_MS=2000;
    // Keep the full footprint on the landing even before normal centering.
    static double edgeCoordinate(double origin,int block,double halfWidth){
        return Math.clamp(origin,block+halfWidth+.02,block+1-halfWidth-.02);
    }
    static boolean edgeLanding(double dx,double dz,double drop){
        return Double.isFinite(drop)&&drop>=0&&drop<=1.01&&dx*dx+dz*dz<=2.0001;
    }
    static boolean edgeStep(double dx,double dz,double rise){
        return edgeLanding(dx,dz,Math.abs(rise));
    }
    static List<BoundingBox> edgeSweep(double x,double y,double z,double tx,double ty,double tz,double half,double height){
        double high=Math.max(y,ty);
        double vx=y<ty?x:tx,vz=y<ty?z:tz;
        // A single rectangle includes both unused corners of a diagonal.
        // Overlapping swept boxes cover the entire path, including between samples.
        int parts=x!=tx&&z!=tz?4:1;
        var path=new java.util.ArrayList<BoundingBox>(parts+1);
        if(y<ty)path.add(new BoundingBox(vx-half,y,vz-half,vx+half,high+height,vz+half));
        double ax=x,az=z;
        for(int i=1;i<=parts;i++){
            double bx=i==parts?tx:x+(tx-x)*i/parts;
            double bz=i==parts?tz:z+(tz-z)*i/parts;
            path.add(new BoundingBox(Math.min(ax,bx)-half,high,Math.min(az,bz)-half,
                    Math.max(ax,bx)+half,high+height,Math.max(az,bz)+half));
            ax=bx;az=bz;
        }
        if(y>ty)path.add(new BoundingBox(vx-half,ty,vz-half,vx+half,high+height,vz+half));
        return path;
    }
    static boolean adjacentPillarLanding(double rise,boolean sameColumn,boolean supported,boolean clear,boolean occupied){
        return Double.isFinite(rise)&&rise>=0&&rise<=1.01&&sameColumn&&supported&&clear&&!occupied;
    }
    static boolean pillarLandingTimedOut(long elapsed){return elapsed>=PILLAR_LANDING_TIMEOUT_MS;}
    static boolean allowPillar(int rise,int blocks,boolean verifiedLanding){
        return rise>=0&&rise<MAX_PILLAR_RISE&&blocks>EMERGENCY_BLOCK_RESERVE&&verifiedLanding;
    }
    static boolean legacyPillar(boolean isolated,int matchingSupports,int aboveHome,boolean hasExit){
        return isolated&&matchingSupports>=3&&aboveHome>=4&&!hasExit;
    }
    static boolean safePillarDescent(boolean identified,boolean isolated,boolean protectedBlock,
                                     boolean stableLower,boolean clearHeadroom,boolean occupied){
        return identified&&isolated&&!protectedBlock&&stableLower&&clearHeadroom&&!occupied;
    }
    private static final int MEMORY_LIMIT=256;
    private final Set<C> visited=new LinkedHashSet<>(), supports=new LinkedHashSet<>();
    private int failures,actions;
    private boolean cooling;

    static boolean replaceableFeet(boolean air,boolean floorTorch){return air||floorTorch;}
    static boolean allowsStep(int fromY,int toY,boolean verified,boolean urgentHazard){
        return toY>=fromY||verified||urgentHazard;
    }
    static boolean reached(int y,int targetY,int lateralDistance,boolean requiresHeight){
        return y>=targetY||!requiresHeight&&lateralDistance>=8;
    }
    static boolean handBreakableStone(String material){
        return switch(material){
            case "STONE","ANDESITE","DIORITE","GRANITE","DEEPSLATE","TUFF","SANDSTONE",
                 "RED_SANDSTONE","COBBLESTONE","COBBLED_DEEPSLATE" -> true;
            default -> false;
        };
    }
    void start(C origin){reset();note(origin);}
    void reset(){visited.clear();supports.clear();failures=0;actions=0;cooling=false;}
    void retry(){failures=0;actions=0;cooling=true;}
    void resume(){cooling=false;}
    boolean cooling(){return cooling;}
    private void remember(Set<C> cells,C cell){
        if(cells.contains(cell))return;
        if(cells.size()>=MEMORY_LIMIT)cells.remove(cells.iterator().next());
        cells.add(cell);
    }
    void note(C cell){remember(visited,cell);}
    int visitedCount(){return visited.size();}
    boolean unvisited(C cell){return !visited.contains(cell);}
    void arrived(C cell){note(cell);progress();}
    void support(C cell){remember(supports,cell);}
    boolean isSupport(C cell){return supports.contains(cell);}
    void progress(){failures=0;actions++;}
    boolean failedSurvey(){return ++failures>=MAX_FAILED_SURVEYS;}
    boolean exhausted(){return actions>=MAX_ACTIONS;}
}
