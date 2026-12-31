package com.holovin.vitia.runtime;

/** Verify the exact input and output deltas of one inventory recipe. */
public final class ResourceCraft {
    private ResourceCraft(){}
    public interface Port {
        boolean safe();
        int input();
        int output();
        boolean craft();
    }
    public record PickStock(int iron,int sticks,int picks) {}
    public interface PickPort {
        boolean safe();
        PickStock stock();
        boolean craft();
    }
    public static BreadExecution.Result pick(PickPort port){
        if(!port.safe())return BreadExecution.Result.REFUSED;
        PickStock before=port.stock();
        if(before.iron()<3||before.sticks()<2)return BreadExecution.Result.REFUSED;
        try {
            boolean reported=port.craft();
            PickStock after=port.stock();
            if(reported&&after.equals(new PickStock(before.iron()-3,before.sticks()-2,before.picks()+1)))return BreadExecution.Result.VERIFIED;
            if(!reported&&before.equals(after))return BreadExecution.Result.REFUSED;
            return BreadExecution.Result.UNCERTAIN;
        }catch(RuntimeException failure){return BreadExecution.Result.UNCERTAIN;}
    }
    public static BreadExecution.Result execute(int cost,Port port){
        return execute(cost,4,port);
    }
    public static BreadExecution.Result execute(int cost,int produced,Port port){
        if(cost<1||produced<1||!port.safe())return BreadExecution.Result.REFUSED;
        int input=port.input(),output=port.output();
        if(input<cost)return BreadExecution.Result.REFUSED;
        try {
            boolean reported=port.craft();
            int afterInput=port.input(),afterOutput=port.output();
            if(reported&&afterInput==input-cost&&afterOutput==output+produced)return BreadExecution.Result.VERIFIED;
            if(!reported&&afterInput==input&&afterOutput==output)return BreadExecution.Result.REFUSED;
            return BreadExecution.Result.UNCERTAIN;
        }catch(RuntimeException failure){return BreadExecution.Result.UNCERTAIN;}
    }
}
