package com.holovin.vitia.runtime;

/** Independent monotonic Core physical edit window; legacy decision ticks are not a clock. */
public final class CoreMineEditBudget {
    private static final long WINDOW_NS=30_000_000_000L;
    private static final int LIMIT=6;
    private long started;
    private int used;
    private boolean initialized;
    public boolean available(long now){
        if(!initialized||now-started>=WINDOW_NS){started=now;used=0;initialized=true;}
        return used<LIMIT;
    }
    public void record(long now){
        if(!available(now))throw new IllegalStateException("mine edit budget exhausted");
        used++;
    }
    public int used(long now){return !initialized||now-started>=WINDOW_NS?0:used;}
}
