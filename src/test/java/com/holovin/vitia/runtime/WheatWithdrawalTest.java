package com.holovin.vitia.runtime;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WheatWithdrawalTest {
    static final class Chest implements WheatWithdrawal.Port {
        int carried=2,stored=116,room=64,calls=0;
        boolean safe=true,refuse=false,partial=false;
        public boolean safe(){return safe;}
        public WheatWithdrawal.Stock stock(){return new WheatWithdrawal.Stock(carried,stored);}
        public int capacity(){return room;}
        public boolean transfer(int count){
            calls++;
            if(refuse)return false;
            carried+=count;
            if(!partial)stored-=count;
            return true;
        }
    }
    @Test void takesOnlyMissingPlainWheatAndDoesNotRepeat(){
        var chest=new Chest();
        assertEquals(BreadExecution.Result.VERIFIED,WheatWithdrawal.execute(chest));
        assertEquals(new WheatWithdrawal.Stock(3,115),chest.stock());
        assertEquals(BreadExecution.Result.REFUSED,WheatWithdrawal.execute(chest));
        assertEquals(1,chest.calls);
    }
    @Test void deniesUnsafeEmptyOrFullPortBeforeMutation(){
        var chest=new Chest();
        chest.safe=false;
        assertEquals(BreadExecution.Result.REFUSED,WheatWithdrawal.execute(chest));
        chest.safe=true;chest.room=0;
        assertEquals(BreadExecution.Result.REFUSED,WheatWithdrawal.execute(chest));
        chest.room=64;chest.stored=0;
        assertEquals(BreadExecution.Result.REFUSED,WheatWithdrawal.execute(chest));
        assertEquals(0,chest.calls);
    }
    @Test void uncertainDeltaIsNotVerifiedAndCleanRefusalIsNotSuccess(){
        var chest=new Chest();chest.refuse=true;
        assertEquals(BreadExecution.Result.REFUSED,WheatWithdrawal.execute(chest));
        chest.refuse=false;chest.partial=true;
        assertEquals(BreadExecution.Result.UNCERTAIN,WheatWithdrawal.execute(chest));
    }
}
