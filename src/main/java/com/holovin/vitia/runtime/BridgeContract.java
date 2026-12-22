package com.holovin.vitia.runtime;

import java.util.*;

/** Transport-neutral contract. Admission is not execution; live checks belong on the server thread. */
public final class BridgeContract {
    public static final int VERSION=1;
    private BridgeContract() {}
    public record Snapshot(int protocol, UUID session, WorldModel world, Set<String> permitted, long sampledAt) {
        public Snapshot {
            Objects.requireNonNull(session); Objects.requireNonNull(world);
            permitted=Set.copyOf(permitted);
            if(sampledAt<0) throw new IllegalArgumentException("sample time");
        }
    }
    public record Request(int protocol, UUID session, ActionExecutor.Command command) {
        public Request { Objects.requireNonNull(session); Objects.requireNonNull(command); }
    }
    public enum Admission { ACCEPT, VERSION_MISMATCH, SESSION_MISMATCH, CHARACTER_MISMATCH,
        STALE_SNAPSHOT, STALE_REVISION, EXPIRED, FORBIDDEN, DUPLICATE, BUSY, UNKNOWN_SKILL, MISSING_FACT }
    /** Must be called against current authoritative snapshot, not one supplied by the requester. */
    public static Admission admit(Request request, Snapshot live, long now, long maxAge,
                                  Map<String,ActionPlanner.Action> trustedSkills, Set<UUID> seen, boolean busy) {
        if(maxAge<=0) throw new IllegalArgumentException("maxAge");
        var c=request.command();
        if(request.protocol()!=VERSION||live.protocol()!=VERSION) return Admission.VERSION_MISMATCH;
        if(!request.session().equals(live.session())) return Admission.SESSION_MISMATCH;
        if(!live.world().character().equals(c.character())) return Admission.CHARACTER_MISMATCH;
        if(now<live.sampledAt()||now-live.sampledAt()>=maxAge) return Admission.STALE_SNAPSHOT;
        if(now>=c.deadline()) return Admission.EXPIRED;
        if(seen.contains(c.id())) return Admission.DUPLICATE;
        if(busy) return Admission.BUSY;
        if(c.revision()!=live.world().revision()) return Admission.STALE_REVISION;
        if(!live.permitted().contains(c.skill())) return Admission.FORBIDDEN;
        var skill=trustedSkills.get(c.skill());
        if(skill==null||!skill.id().equals(c.skill())) return Admission.UNKNOWN_SKILL;
        if(!live.world().facts(now).containsAll(skill.requires())) return Admission.MISSING_FACT;
        return Admission.ACCEPT;
    }
}
