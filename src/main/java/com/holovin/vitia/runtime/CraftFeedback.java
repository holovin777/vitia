package com.holovin.vitia.runtime;
import java.util.*;
public record CraftFeedback(int protocol,UUID session,UUID id,String character,long revision,long observedAt,BreadExecution.Result result){
    public CraftFeedback {
        Objects.requireNonNull(session);Objects.requireNonNull(id);Objects.requireNonNull(character);Objects.requireNonNull(result);
        if(character.isBlank()||revision<0||observedAt<0)throw new IllegalArgumentException("invalid feedback");
    }
    public boolean matches(BridgeContract.Request request){
        var c=request.command();
        return protocol==BridgeContract.VERSION&&protocol==request.protocol()&&session.equals(request.session())
            &&id.equals(c.id())&&character.equals(c.character())&&revision==c.revision()
            &&(observedAt<c.deadline()
                ||(InventorySkills.executableTaskSkills().contains(c.skill())
                &&result==BreadExecution.Result.UNCERTAIN))&&observedAt>=Math.max(0,c.deadline()-InventorySkills.executionWindow(c.skill()));
    }
}
