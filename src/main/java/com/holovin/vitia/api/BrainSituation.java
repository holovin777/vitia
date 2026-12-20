package com.holovin.vitia.api;

import java.util.ArrayList;
import java.util.List;

/** Finite, privacy-preserving world situation used for offline policy compilation. */
public record BrainSituation(Band health, Band hunger, Band reserve,
                             boolean inventoryPressure, boolean night, boolean lowLight, boolean lowTimber) {
    public enum Band { LOW, MEDIUM, HIGH }
    public static final BrainSituation DEFAULT = new BrainSituation(Band.HIGH, Band.HIGH, Band.HIGH, false, false, false, false);

    public static BrainSituation from(double health, double hunger, int reserve, int slots, long time, int torches, int timber) {
        return new BrainSituation(band(health,14,18), band(hunger,12,16), band(reserve,30,60),
                slots>=22, time>=12000&&time<23000, torches<8, timber<4);
    }

    private static Band band(double value, double middle, double high) {
        return value<middle?Band.LOW:value<high?Band.MEDIUM:Band.HIGH;
    }

    /** Exactly 432 contexts, enumerated only while staging a trusted module. */
    public static List<BrainSituation> all() {
        var result = new ArrayList<BrainSituation>(432);
        for(Band health:Band.values())for(Band hunger:Band.values())for(Band reserve:Band.values())
            for(int flags=0;flags<16;flags++)
                result.add(new BrainSituation(health,hunger,reserve,(flags&1)!=0,(flags&2)!=0,(flags&4)!=0,(flags&8)!=0));
        return List.copyOf(result);
    }
}
