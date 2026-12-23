package com.holovin.vitia.runtime;

import java.util.Map;
import java.util.UUID;

/** One instance per live bridge session; invoke only on the authoritative tick thread. */
public final class CraftTickExecutor {
    private final Map<UUID,Long> seen = new java.util.HashMap<>();
    public record Outcome(BridgeContract.Admission admission, BreadExecution.Result execution) {}
    public Outcome execute(BridgeContract.Request request, BridgeContract.Snapshot live,
                           long now, long maxAge, Map<String,ActionPlanner.Action> skills,
                           boolean busy, BreadExecution.Port port) {
        seen.values().removeIf(deadline -> deadline <= now);
        var admission = BridgeContract.admit(request, live, now, maxAge, skills, seen.keySet(), busy);
        if (admission != BridgeContract.Admission.ACCEPT) return new Outcome(admission, null);
        var command = request.command();
        if (command.deadline() - now > 3000 || seen.size() >= 4096)
            return new Outcome(BridgeContract.Admission.BUSY, null);
        seen.put(command.id(), command.deadline());
        return new Outcome(admission, BreadExecution.execute(command.skill(), port));
    }
}
