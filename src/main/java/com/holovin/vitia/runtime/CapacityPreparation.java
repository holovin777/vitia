package com.holovin.vitia.runtime;

/** Whole-stack surplus policy. All physical storage checks remain in Paper. */
public final class CapacityPreparation {
    private CapacityPreparation(){}
    public static boolean sparePick(int candidateLife,int remainingBestLife){
        return candidateLife>0&&remainingBestLife>=72&&remainingBestLife>=candidateLife;
    }
    public static boolean seedSurplus(int carried,int stack){
        return stack>0&&carried-stack>=24;
    }
}
