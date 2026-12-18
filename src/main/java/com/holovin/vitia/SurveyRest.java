package com.holovin.vitia;

/** A run of empty ordinary surveys must yield to settlement work.
 * A completed safe exit starts the full rest period, not the underground walk. */
final class SurveyRest {
    static final long REST_MS=300000;
    private int empty, breaks;
    private boolean pending;
    private long until, nextScout, nextBlindLookout;

    // Leave occasional room to discover changes, even during a long dry spell.
    boolean allowBlindLookout(boolean adaptive,long now){
        return !adaptive||now>=nextBlindLookout;
    }
    void lookoutArrived(long now){nextBlindLookout=now+SpatialTargets.RETRY_MS;}

    // Loaded lookouts and incomplete maps share a single scouting budget.
    // Previewing routes never consumes it. Ordinary work bypasses that timer.
    boolean scoutReady(long now){return !cooling(now)&&now>=nextScout;}
    boolean canDepart(boolean verified,boolean scoutCandidate,long now){
        if(cooling(now))return false;
        if(verified)return true;
        if(!scoutCandidate||!scoutReady(now))return false;
        nextScout=now+REST_MS;
        return true;
    }
    boolean finished(boolean productive, boolean ordinary){
        if(productive){empty=0;return false;}
        if(!ordinary||pending)return false;
        if(++empty<3)return false;
        empty=0;pending=true;breaks++;return true;
    }
    void arrived(long now){if(pending){pending=false;until=now+REST_MS;}}
    boolean cooling(long now){return pending||now<until;}
    long remaining(long now){return Math.max(0,until-now);}
    int breaks(){return breaks;}
}
