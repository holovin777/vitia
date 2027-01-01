package com.holovin.vitia.runtime;

/** Process-local diagnostics, with no positions or permissions. */
public final class MineProbeHistory {
    private int deepestStep=-1;
    private String latest="NOT_SAMPLED",underground="NOT_SAMPLED",deepest="NOT_SAMPLED";
    public void observe(int step,String result){
        latest=result;
        if(step<0)return;
        underground=result;
        if(step>=deepestStep){deepestStep=step;deepest=result;}
    }
    public String latest(){return latest;}
    public String underground(){return underground;}
    public String deepest(){return deepest;}
}
