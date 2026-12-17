package com.holovin.vitia;

/** Rules for optional survey crossings. Emergency floor repairs never use this cooldown. */
final class CaveBridge {
    static final int CHECK_LIMIT=24;
    static final long RETRY_MS=5*60_000L;
    private static final double REACH_SQUARED=9.0;
    private int consecutiveFailures,pauses;
    private long retryAt;

    @FunctionalInterface
    interface Ray {
        boolean clear(double x,double y,double z);
    }

    // x and z are offsets from the eye to the middle of the empty column.
    // y is the offset to the bottom of the block that would support the feet.
    // A one-step descent can expose the top of the slot while its centre is
    // out of reach. A real, unobstructed ray is required for either point.
    static boolean visible(double x,double y,double z,Ray ray){
        return hit(x,y+.4,z,ray)||hit(x,y+.9,z,ray);
    }
    private static boolean hit(double x,double y,double z,Ray ray){
        double length=x*x+y*y+z*z;
        return length>=.001&&length<=REACH_SQUARED&&ray.clear(x,y,z);
    }

    // A bridge should unlock space beyond the gap. A step up needs clearance
    // above takeoff, a step down needs clearance above the landing.
    static boolean onward(int dy,boolean overheadHere,boolean overheadThere){
        return switch(dy){
            case -1 -> overheadThere;
            case 0 -> true;
            case 1 -> overheadHere;
            default -> false;
        };
    }

    boolean available(long now){return now>=retryAt;}
    void failed(long now){
        if(!available(now)||++consecutiveFailures<2)return;
        retryAt=now+RETRY_MS;consecutiveFailures=0;pauses++;
    }
    void crossed(){consecutiveFailures=0;retryAt=0;}
    int pauses(){return pauses;}
    long remaining(long now){return Math.max(0,retryAt-now);}

    // A confirmed mine job takes precedence over optional construction.
    static <T> T choose(T work,T bridge){return work!=null?work:bridge;}
}
