package com.holovin.vitia;

/**
 * Session-local round-robin cursor with a bounded movement/work commitment.
 * A handled tick without a measurable result cannot renew its own lease.
 */
final class WorkRotation {
    private static final long STALL_RETRY_MILLIS=60_000L;
    private final long[] retry;
    private int cursor,active=-1,results,stalls;
    private long deadline;

    WorkRotation(int jobs){retry=new long[jobs];}

    int begin(long now){
        if(active>=0&&now>=deadline){
            retry[active]=now+STALL_RETRY_MILLIS;
            cursor=next(active);
            active=-1;
            stalls++;
        }
        return active>=0?active:cursor;
    }

    boolean available(int job,long now){return now>=retry[job];}

    void handled(int job,long now,long leaseMillis,boolean progress){
        if(progress){
            results++;
            cursor=next(job);
            active=-1;
        }else if(active!=job){
            active=job;
            deadline=now+leaseMillis;
        }
    }

    void unavailable(int job){
        if(active==job){
            cursor=next(job);
            active=-1;
        }
    }

    void empty(int start){cursor=next(start);}

    /** Fixed round-robin order; an unknown previous job starts at zero. */
    static int after(int last,int offset,int jobs){
        int position=last>=0&&last<jobs?last:-1;
        return Math.floorMod(position+1+offset,jobs);
    }

    private int next(int job){return after(job,0,retry.length);}
    int results(){return results;}
    int stalls(){return stalls;}
}
