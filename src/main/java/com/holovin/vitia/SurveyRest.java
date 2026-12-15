package com.holovin.vitia;

/** A run of empty ordinary surveys must yield to settlement work.
 * A completed safe exit starts the full rest period, not the underground walk. */
final class SurveyRest {
    static final long REST_MS=300000;
    private int empty, breaks;
    private boolean pending;
    private long until;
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
