package com.holovin.vitia.runtime;
import java.util.*;

/** Terminal result; starting an animation is never evidence of arrival. */
public record NavigationFeedback(int protocol,UUID session,UUID id,String character,long revision,long observedAt,Outcome outcome){
    public enum Outcome {ARRIVED,REJECTED,INTERRUPTED,EXPIRED}
    public NavigationFeedback{
        Objects.requireNonNull(session);Objects.requireNonNull(id);Objects.requireNonNull(character);Objects.requireNonNull(outcome);
        if(character.isBlank()||revision<0||observedAt<0)throw new IllegalArgumentException("feedback");
    }
    public boolean matches(NavigationCommand command){
        return protocol==BridgeContract.VERSION&&protocol==command.protocol()&&session.equals(command.session())
                &&id.equals(command.id())&&character.equals(command.character())&&revision==command.revision()
                &&observedAt>=command.issued()&&(outcome!=Outcome.ARRIVED||observedAt<command.deadline());
    }
    /** Caller supplies authoritative centered body identity after the movement engine stops. */
    public static NavigationFeedback measure(NavigationCommand command,long now,boolean interrupted,String world,String cell){
        var outcome=now>=command.deadline()?Outcome.EXPIRED:interrupted?Outcome.INTERRUPTED:
                command.world().equals(world)&&command.to().equals(cell)?Outcome.ARRIVED:Outcome.INTERRUPTED;
        return terminal(command,now,outcome);
    }
    public static NavigationFeedback terminal(NavigationCommand command,long now,Outcome outcome){
        if(outcome==Outcome.ARRIVED&&now>=command.deadline())throw new IllegalArgumentException("late arrival");
        if(now<command.issued())throw new IllegalArgumentException("feedback time");
        return new NavigationFeedback(command.protocol(),command.session(),command.id(),command.character(),command.revision(),now,outcome);
    }
}
