package com.holovin.vitia;

/** A run of empty ordinary surveys must yield to settlement work.
 * A completed safe exit starts the full rest period, not the underground walk. */
final class SurveyRest {
    static final long REST_MS=300000;
    private int empty, breaks;
    private boolean pending;
    private long until, nextScout;

    // Unknown terrain may need a closer look. Missing evidence alone must not
    // authorize a fresh trip through every portal sharing the unloaded cells.
    boolean canDepart(boolean verified,boolean incomplete,long now){
        if(cooling(now))return false;
        if(verified)return true;
        if(!incomplete||now<nextScout)return false;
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
