package com.holovin.vitia;

import java.util.LinkedHashSet;
import java.util.Set;

/** Bounded, session-local memory retained across retries of the same emergency. */
final class BurialRecovery<C> {
    static final long RETRY_MS=15_000;
    static final int MAX_FAILED_SURVEYS=3, MAX_ACTIONS=32;
    static final int HAND_STONE_WORK=150;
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
