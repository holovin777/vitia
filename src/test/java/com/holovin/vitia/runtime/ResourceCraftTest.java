package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ResourceCraftTest {
    static class Stock implements ResourceCraft.Port {
        int in=3,out=0,cost=1; boolean allowed=true,partial=false;
        public boolean safe(){return allowed;}
        public int input(){return in;}
        public int output(){return out;}
        public boolean craft(){in-=cost;out+=partial?1:4;return true;}
    }
    @Test void verifiesBothRecipes(){
        Stock s=new Stock();assertEquals(BreadExecution.Result.VERIFIED,ResourceCraft.execute(1,s));
        s.cost=2;assertEquals(BreadExecution.Result.VERIFIED,ResourceCraft.execute(2,s));assertEquals(8,s.out);
    }
    @Test void refusesUnsafe(){Stock s=new Stock();s.allowed=false;assertEquals(BreadExecution.Result.REFUSED,ResourceCraft.execute(1,s));assertEquals(3,s.in);}
    @Test void partialMutationIsUncertain(){Stock s=new Stock();s.partial=true;assertEquals(BreadExecution.Result.UNCERTAIN,ResourceCraft.execute(1,s));}
}
