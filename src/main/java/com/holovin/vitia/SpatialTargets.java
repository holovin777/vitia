package com.holovin.vitia;

import java.util.LinkedHashMap;
import java.util.Map;

/** Bounded, per-agent retry memory for physical targets shared by intersecting routes. */
final class SpatialTargets<K> {
    record Approach<T>(T from,T to){}
    static final long RETRY_MS=30*60_000L;
    static final int LIMIT=2048;
    private final LinkedHashMap<K,Long> retry=new LinkedHashMap<>();
    boolean ready(K key,long now){return retry.getOrDefault(key,0L)<=now;}
    void defer(K key,long now){restore(key,now+RETRY_MS,now);}
    void restore(K key,long until,long now){
        if(until<=now)return;
        retry.remove(key);
        if(retry.size()>=LIMIT)retry.remove(retry.keySet().iterator().next());
        retry.put(key,Math.min(until,now+RETRY_MS));
    }
    int size(long now){retry.values().removeIf(until->until<=now);return retry.size();}
    Map<K,Long> snapshot(long now){size(now);return new LinkedHashMap<>(retry);}
    static int score(int kind,int steps,boolean lit,int oreValue){
        return (kind==2?1500+Math.max(0,oreValue)*4:kind==1?1000:650)-steps*8+(kind==1&&!lit?120:0);
    }
}
