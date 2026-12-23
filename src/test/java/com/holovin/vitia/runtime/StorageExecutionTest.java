package com.holovin.vitia.runtime;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class StorageExecutionTest {
    static class Port implements StorageExecution.Port {
        int carried=40, stored=5, capacity=20, calls=0; boolean safe=true, partial=false;
        public boolean safe(){return safe;}
        public StorageExecution.Stock stock(){return new StorageExecution.Stock(Map.of("stone",carried,"bread",8),Map.of("stone",stored));}
        public int capacity(String item){return capacity;}
        public boolean transfer(String item,int count){calls++; carried-=count; stored+=partial?count-1:count; return true;}
    }
    @Test void preservesReserveAndCapacity(){Port p=new Port(); assertEquals(StorageExecution.Result.VERIFIED,StorageExecution.execute(p,Map.of("stone",30))); assertEquals(30,p.carried); assertEquals(15,p.stored);}
    @Test void protectsUnlistedItems(){Port p=new Port(); assertEquals(StorageExecution.Result.REFUSED,StorageExecution.execute(p,Map.of())); assertEquals(0,p.calls);}
    @Test void refusesUnsafeOrFullStorage(){Port p=new Port(); p.safe=false; assertEquals(StorageExecution.Result.REFUSED,StorageExecution.execute(p,Map.of("stone",0))); p.safe=true;p.capacity=0; assertEquals(StorageExecution.Result.REFUSED,StorageExecution.execute(p,Map.of("stone",0))); assertEquals(0,p.calls);}
    @Test void detectsMismatchWithoutRetry(){Port p=new Port();p.partial=true;assertEquals(StorageExecution.Result.UNCERTAIN,StorageExecution.execute(p,Map.of("stone",0)));assertEquals(1,p.calls);}
}
