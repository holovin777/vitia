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
        return execute(request,live,now,maxAge,skills,busy,port,()->BreadExecution.Result.REFUSED);
    }
    public Outcome execute(BridgeContract.Request request, BridgeContract.Snapshot live, long now,long maxAge,Map<String,ActionPlanner.Action> skills,boolean busy,BreadExecution.Port port,java.util.function.Supplier<BreadExecution.Result> storage) {
        seen.values().removeIf(deadline -> deadline <= now);
        if (seen.containsKey(request.command().id())) return new Outcome(BridgeContract.Admission.DUPLICATE, null);
        var admission = BridgeContract.admit(request, live, now, maxAge, skills, seen.keySet(), busy);
        if (admission != BridgeContract.Admission.ACCEPT) {
            var c = request.command();
            if (request.protocol() == BridgeContract.VERSION && request.session().equals(live.session())
                    && c.character().equals(live.world().character()) && c.deadline() > now
                    && c.deadline() - now <= 3000 && seen.size() < 4096) {
                seen.put(c.id(), c.deadline());
                return new Outcome(admission, BreadExecution.Result.REFUSED);
            }
            return new Outcome(admission, null);
        }
        var command = request.command();
        if (command.deadline() - now > 3000 || seen.size() >= 4096)
            return new Outcome(BridgeContract.Admission.BUSY, null);
        seen.put(command.id(), command.deadline());
        try {
            return new Outcome(admission, java.util.Set.of(InventorySkills.STOW,InventorySkills.TAKE_IRON,InventorySkills.TAKE_STICKS,InventorySkills.TAKE_BAMBOO,InventorySkills.TAKE_WHEAT).contains(command.skill())?storage.get():BreadExecution.execute(command.skill(), port));
        } catch (RuntimeException failure) {
            return new Outcome(admission, BreadExecution.Result.UNCERTAIN);
        }
    }
}
