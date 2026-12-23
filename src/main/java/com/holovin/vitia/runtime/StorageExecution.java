package com.holovin.vitia.runtime;

import java.util.*;

/** Verified single-stack transfer boundary; adapter must run on the server thread. */
public final class StorageExecution {
    private StorageExecution() {}
    public enum Result { VERIFIED, REFUSED, UNCERTAIN }
    public record Stock(Map<String,Integer> carried, Map<String,Integer> stored) {
        public Stock { carried=Map.copyOf(carried); stored=Map.copyOf(stored);
            if(carried.values().stream().anyMatch(n->n<0)||stored.values().stream().anyMatch(n->n<0)) throw new IllegalArgumentException("negative stock"); }
    }
    public interface Port {
        boolean safe();
        Stock stock();
        int capacity(String item);
        boolean transfer(String item,int count);
    }
    /** Reserve map is supplied by the active goal and survival policy. Unlisted items are protected. */
    public static Result execute(Port port, Map<String,Integer> reserve) {
        Objects.requireNonNull(port); reserve=Map.copyOf(reserve);
        if(reserve.values().stream().anyMatch(n->n<0)) throw new IllegalArgumentException("negative reserve");
        if(!port.safe()) return Result.REFUSED;
        Stock before=port.stock();
        for(String item:new TreeSet<>(reserve.keySet())) {
            int excess=before.carried().getOrDefault(item,0)-reserve.get(item);
            if(excess<=0) continue;
            int count=Math.min(64,Math.min(excess,port.capacity(item)));
            if(count<=0) continue;
            try {
                boolean reported=port.transfer(item,count);
                Stock after=port.stock();
                Map<String,Integer> carried=new HashMap<>(before.carried()), stored=new HashMap<>(before.stored());
                carried.compute(item,(k,v)->v-count==0?null:v-count);
                stored.merge(item,count,Math::addExact);
                if(reported && normalized(after.carried()).equals(normalized(carried)) && normalized(after.stored()).equals(normalized(stored))) return Result.VERIFIED;
                if(!reported && before.equals(after)) return Result.REFUSED;
                return Result.UNCERTAIN;
            } catch(RuntimeException e) { return Result.UNCERTAIN; }
        }
        return Result.REFUSED;
    }
    private static Map<String,Integer> normalized(Map<String,Integer> input) {
        Map<String,Integer> result=new HashMap<>(input); result.values().removeIf(n->n==0); return result;
    }
}
