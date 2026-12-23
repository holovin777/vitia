package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class BreadExecutionTest {
    static class Port implements BreadExecution.Port {
        BreadExecution.Stock stock=new BreadExecution.Stock(12,0,1);
        boolean safe=true, mutate=true;
        int calls;
        public BreadExecution.Stock stock(){return stock;}
        public boolean safe(String skill){return safe;}
        public boolean craftOne(String skill){
            calls++;
            if(mutate)stock=new BreadExecution.Stock(stock.wheat()-3,stock.bread()+1,stock.tables());
            return true;
        }
    }
    @Test void verifiesActualDeltaEvenWithRemainingWheat(){
        var p=new Port();
        assertEquals(BreadExecution.Result.VERIFIED,BreadExecution.execute(InventorySkills.PORTABLE_BREAD,p));
        assertEquals(9,p.stock.wheat());
    }
    @Test void refusesUnsafeActionWithoutMutation(){
        var p=new Port();p.safe=false;
        assertEquals(BreadExecution.Result.REFUSED,BreadExecution.execute(InventorySkills.CRAFT_BREAD,p));
        assertEquals(0,p.calls);
    }
    @Test void reportedSuccessWithoutEffectsIsUncertain(){
        var p=new Port();p.mutate=false;
        assertEquals(BreadExecution.Result.UNCERTAIN,BreadExecution.execute(InventorySkills.CRAFT_BREAD,p));
    }
}
