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
    @Test void bambooBatchVerifiesExactTwoStickYield(){
        Stock s=new Stock(){@Override public boolean craft(){in-=4;out+=2;return true;}};
        s.in=4;
        assertEquals(BreadExecution.Result.VERIFIED,ResourceCraft.execute(4,2,s));
        assertEquals(0,s.in);assertEquals(2,s.out);
        Stock wrong=new Stock();wrong.in=4;wrong.cost=4;
        assertEquals(BreadExecution.Result.UNCERTAIN,ResourceCraft.execute(4,2,wrong));
    }
    @Test void refusesUnsafe(){Stock s=new Stock();s.allowed=false;assertEquals(BreadExecution.Result.REFUSED,ResourceCraft.execute(1,s));assertEquals(3,s.in);}
    @Test void partialMutationIsUncertain(){Stock s=new Stock();s.partial=true;assertEquals(BreadExecution.Result.UNCERTAIN,ResourceCraft.execute(1,s));}
    static class Pick implements ResourceCraft.PickPort {
        ResourceCraft.PickStock stock=new ResourceCraft.PickStock(3,2,0);
        boolean allowed=true,partial=false;
        public boolean safe(){return allowed;}
        public ResourceCraft.PickStock stock(){return stock;}
        public boolean craft(){stock=new ResourceCraft.PickStock(0,partial?2:0,1);return true;}
    }
    @Test void verifiesPickRecipe(){Pick p=new Pick();assertEquals(BreadExecution.Result.VERIFIED,ResourceCraft.pick(p));assertEquals(new ResourceCraft.PickStock(0,0,1),p.stock);}
    @Test void refusesUnsafePick(){Pick p=new Pick();p.allowed=false;assertEquals(BreadExecution.Result.REFUSED,ResourceCraft.pick(p));assertEquals(new ResourceCraft.PickStock(3,2,0),p.stock);}
    @Test void detectsPartialPickRecipe(){Pick p=new Pick();p.partial=true;assertEquals(BreadExecution.Result.UNCERTAIN,ResourceCraft.pick(p));}
}
