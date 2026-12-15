package com.holovin.vitia;
/** Pure priority for accessible stacks. Route reachability is checked before scoring. */
final class StockLogistics {
    static int score(int distance,boolean carried,int quantity){
        return (carried?24:0)+Math.min(32,quantity)*2-distance*3;
    }
    static int fit(int requested,int existing,int maxStack,boolean spareSlot){
        if(requested<=0)return 0;
        if(spareSlot)return Math.min(requested,maxStack);
        if(existing<=0||existing%maxStack==0)return 0;
        return Math.min(requested,maxStack-existing%maxStack);
    }
}
