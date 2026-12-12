package com.holovin.vitia;

import java.util.HashSet;
import java.util.Set;

/** Session-local budget for an emergency; counts completed actions, not attempts. */
final class BurialRecovery<C> {
    static final long RETRY_MS=15_000;
    static final int MAX_FAILED_SURVEYS=3, MAX_ACTIONS=32;
    private final Set<C> visited=new HashSet<>(), supports=new HashSet<>();
    private int failures,actions;

    static boolean replaceableFeet(boolean air,boolean floorTorch){return air||floorTorch;}
    void start(C origin){reset();visited.add(origin);}
    void reset(){visited.clear();supports.clear();failures=0;actions=0;}
    boolean unvisited(C cell){return !visited.contains(cell);}
    void arrived(C cell){visited.add(cell);progress();}
    void support(C cell){supports.add(cell);}
    boolean isSupport(C cell){return supports.contains(cell);}
    void progress(){failures=0;actions++;}
    boolean failedSurvey(){return ++failures>=MAX_FAILED_SURVEYS;}
    boolean exhausted(){return actions>=MAX_ACTIONS;}
}
