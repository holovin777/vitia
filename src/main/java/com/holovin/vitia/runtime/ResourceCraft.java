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
    public static BreadExecution.Result execute(int cost,Port port){
        if(cost<1||!port.safe())return BreadExecution.Result.REFUSED;
        int input=port.input(),output=port.output();
        if(input<cost)return BreadExecution.Result.REFUSED;
        try {
            boolean reported=port.craft();
            int afterInput=port.input(),afterOutput=port.output();
            if(reported&&afterInput==input-cost&&afterOutput==output+4)return BreadExecution.Result.VERIFIED;
            if(!reported&&afterInput==input&&afterOutput==output)return BreadExecution.Result.REFUSED;
            return BreadExecution.Result.UNCERTAIN;
        }catch(RuntimeException failure){return BreadExecution.Result.UNCERTAIN;}
    }
}
