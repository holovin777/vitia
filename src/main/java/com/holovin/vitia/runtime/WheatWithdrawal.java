package com.holovin.vitia.runtime;

/** A single owned chest supplies only the missing plain wheat for one bread recipe.
 * The physical port must recheck ownership, reach, safety and capacity on the tick thread. */
public final class WheatWithdrawal {
    private WheatWithdrawal(){}
    public record Stock(int carried,int stored){
        public Stock { if(carried<0||stored<0)throw new IllegalArgumentException("negative stock"); }
    }
    public interface Port {
        boolean safe();
        Stock stock();
        int capacity();
        boolean transfer(int count);
    }
    public static int missing(int carried){return Math.max(0,3-carried);}
    public static BreadExecution.Result execute(Port port){
        if(!port.safe())return BreadExecution.Result.REFUSED;
        var before=port.stock();
        int count=missing(before.carried());
        if(count==0||before.stored()<count||port.capacity()<count)return BreadExecution.Result.REFUSED;
        try{
            boolean reported=port.transfer(count);
            var after=port.stock();
            if(reported&&after.carried()==before.carried()+count&&after.stored()==before.stored()-count)
                return BreadExecution.Result.VERIFIED;
            if(!reported&&before.equals(after))return BreadExecution.Result.REFUSED;
            return BreadExecution.Result.UNCERTAIN;
        }catch(RuntimeException e){return BreadExecution.Result.UNCERTAIN;}
    }
}
