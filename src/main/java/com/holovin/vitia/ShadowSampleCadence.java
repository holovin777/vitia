package com.holovin.vitia;

/** Tick-thread cadence. A published navigation terminal may expedite one fresh observation. */
final class ShadowSampleCadence {
    static final long NORMAL_MS=1000, MIN_MS=250;
    private long last=-1,next;
    boolean acquire(long now){
        if(now<next)return false;
        last=now;next=now+NORMAL_MS;return true;
    }
    void navigationReleased(long now){
        if(last>=0&&now>=last)next=Math.min(next,Math.max(now,last+MIN_MS));
    }
}
