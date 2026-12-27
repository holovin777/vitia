package com.holovin.vitia.runtime;

import java.util.*;

/** Tick-thread-owned lifecycle for bounded, explicitly ordered physical work. */
public final class CoreTaskExecutor {
    public enum State { RUNNING, VERIFIED, REFUSED, INTERRUPTED, UNCERTAIN }
    public interface Port {
        boolean safe();
        State step();
        void interrupt();
    }
    public record Progress(UUID id, State state, int ticks) {}
    private final Map<UUID,Long> seen = new HashMap<>();
    private BridgeContract.Request active;
    private Port port;
    private int ticks;
    public boolean busy() { return active != null; }
    public BridgeContract.Admission start(BridgeContract.Request request, BridgeContract.Snapshot live,
            long now, long maxAge, Map<String,ActionPlanner.Action> skills, boolean otherBusy, Port task) {
        Objects.requireNonNull(task);
        seen.values().removeIf(deadline -> deadline <= now);
        var admission = BridgeContract.admit(request, live, now, maxAge, skills, seen.keySet(), busy() || otherBusy);
        if (admission != BridgeContract.Admission.ACCEPT) return admission;
        if (request.command().deadline() - now > 300000 || seen.size() >= 4096)
            return BridgeContract.Admission.BUSY;
        seen.put(request.command().id(), request.command().deadline());
        active = request;
        port = task;
        ticks = 0;
        return admission;
    }
    /** A scoped request which never started may receive exactly one refusal.
     * Never acknowledge a replay, foreign session, or expired command. */
    public boolean refuse(BridgeContract.Request request,BridgeContract.Snapshot live,long now){
        var c=request.command();
        seen.values().removeIf(deadline->deadline<=now);
        if(request.protocol()!=BridgeContract.VERSION||live.protocol()!=BridgeContract.VERSION
                ||!request.session().equals(live.session())||!c.character().equals(live.world().character())
                ||!InventorySkills.executableTaskSkills().contains(c.skill())||c.deadline()<=now
                ||c.deadline()-now>InventorySkills.executionWindow(c.skill())
                ||seen.containsKey(c.id())||seen.size()>=4096)return false;
        seen.put(c.id(),c.deadline());
        return true;
    }
    public Optional<Progress> tick(UUID session, long now, boolean permitted) {
        if (!busy()) return Optional.empty();
        try {
            if (!active.session().equals(session) || now >= active.command().deadline() || !permitted || !port.safe())
                return Optional.of(finish(State.INTERRUPTED));
            ticks++;
            State state = Objects.requireNonNull(port.step());
            return Optional.of(state == State.RUNNING ? new Progress(active.command().id(), state, ticks) : finish(state));
        } catch (RuntimeException failure) {
            return Optional.of(finish(State.UNCERTAIN));
        }
    }
    public Optional<Progress> cancel() {
        return busy() ? Optional.of(finish(State.INTERRUPTED)) : Optional.empty();
    }
    private Progress finish(State state) {
        UUID id = active.command().id();
        try { port.interrupt(); }
        catch (RuntimeException failure) { state = State.UNCERTAIN; }
        finally { active = null; port = null; }
        return new Progress(id, state, ticks);
    }
}
