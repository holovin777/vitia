package com.holovin.vitia.runtime;
import java.util.*;

/** Tick-thread transaction. Physical port must stop motion before releasing ownership. */
public final class NavigationExecution {
    public enum Start {REJECTED,STARTED,ARRIVED}
    public record Position(String world,String cell){}
    public interface PhysicalPort {
        Start start(MovementOwnership ownership,NavigationCommand command);
        boolean moving();
        void stop();
        Position position();
    }
    private final MovementOwnership ownership=new MovementOwnership();
    public MovementOwnership.Owner owner(){return ownership.owner();}
    public Optional<NavigationFeedback> begin(NavigationCommand command,BridgeContract.Snapshot snapshot,
            IntelligenceIntent intent,long now,boolean busy,PhysicalPort port){
        var admission=ownership.acquire(command,snapshot,intent,now,busy||port.moving());
        if(admission!=NavigationCommand.Admission.ACCEPT)return Optional.empty();
        var result=port.start(ownership,command);
        if(result==Start.STARTED)return Optional.empty();
        if(result==Start.REJECTED){
            if(port.moving())port.stop();
            if(port.moving())return Optional.empty();
            ownership.finish(command.id());
            return Optional.of(NavigationFeedback.terminal(command,now,NavigationFeedback.Outcome.REJECTED));
        }
        return tick(now,false,true,port);
    }
    public Optional<NavigationFeedback> tick(long now,boolean safety,boolean intentCurrent,PhysicalPort port){
        var active=ownership.active();
        if(active.isEmpty()){ownership.safety(safety);return Optional.empty();}
        var command=active.get();
        boolean expired=now>=command.deadline();
        boolean interrupted=safety||!intentCurrent;
        if(expired||interrupted){
            if(port.moving())port.stop();
            if(port.moving())return Optional.empty();
            ownership.finish(command.id());ownership.safety(safety);
            return Optional.of(NavigationFeedback.terminal(command,now,expired?NavigationFeedback.Outcome.EXPIRED:NavigationFeedback.Outcome.INTERRUPTED));
        }
        if(port.moving())return Optional.empty();
        var position=port.position();
        var feedback=NavigationFeedback.measure(command,now,false,position==null?null:position.world(),position==null?null:position.cell());
        ownership.finish(command.id());return Optional.of(feedback);
    }
}
