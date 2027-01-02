package com.holovin.vitia.runtime;

/** No persistent enemy label or cancelled attempt alone authorizes a player strike. */
public final class ConfirmedDefense {
    private ConfirmedDefense(){}
    public static boolean playerCounter(boolean remembered,boolean recentDamage,boolean pvp,boolean playable,
            boolean reachable,double health,double food,boolean armed,boolean otherThreat,boolean cooldownReady){
        return remembered&&recentDamage&&pvp&&playable&&reachable&&health>=12&&food>=6&&armed&&!otherThreat&&cooldownReady;
    }
}
