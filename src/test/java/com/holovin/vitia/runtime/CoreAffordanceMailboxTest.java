package com.holovin.vitia.runtime;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CoreAffordanceMailboxTest {
    @TempDir Path directory;
    private static final long NOW=1000;
    private BridgeContract.Snapshot snapshot(Map<String,WorldModel.Truth> facts,Set<String> skills){
        var observations=new HashMap<String,WorldModel.Observation>();
        facts.forEach((k,v)->observations.put(k,new WorldModel.Observation(v,NOW,3000)));
        return new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),
            new WorldModel("vitia",1,observations),skills,NOW);
    }
    private Map<String,WorldModel.Truth> hungry(){
        return Map.of("body.alive",WorldModel.Truth.PRESENT,"body.food.ready",WorldModel.Truth.ABSENT,
            "inventory.bread",WorldModel.Truth.PRESENT);
    }
    @Test void onlyVerifiedFoodAndWorkAreOffered(){
        var s=snapshot(hungry(),Set.of(InventorySkills.EAT_BREAD));
        assertEquals(Set.of(IntelligenceIntent.Goal.EAT),CoreAffordances.evaluate(s,NOW));
        assertTrue(CoreAffordances.evaluate(snapshot(hungry(),Set.of(NavigationCommand.SKILL)),NOW).isEmpty());
        assertTrue(CoreAffordances.evaluate(s,NOW+3000).isEmpty());
        assertTrue(CoreAffordances.evaluate(s,NOW-1).isEmpty());
        assertTrue(CoreAffordances.evaluate(snapshot(Map.of(),Set.of(InventorySkills.EAT_BREAD)),NOW).isEmpty());
        var work=snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT),Set.of(InventorySkills.PLANT));
        assertEquals(Set.of(IntelligenceIntent.Goal.MAINTAIN),CoreAffordances.evaluate(work,NOW));
    }
    @Test void publishesOriginalTimestampWithoutWritingPaperMailbox()throws Exception{
        Path bridge=Files.createDirectory(directory.resolve("bridge"));
        Path core=Files.createDirectory(directory.resolve("core"));
        Path intent=bridge.resolve("goal.tsv"),sensor=core.resolve("snapshot.bin");
        Path paper=bridge.resolve("affordances.tsv"),published=core.resolve(CoreAffordanceMailbox.FILE);
        Files.writeString(paper,"paper remains unchanged");
        var s=snapshot(hungry(),Set.of(InventorySkills.EAT_BREAD));
        assertFalse(CoreAffordanceMailbox.publish(sensor,intent,s,NOW));
        assertFalse(Files.exists(published));
        for(String marker:List.of("enabled","goals-enabled","director-enabled"))Files.createFile(bridge.resolve(marker));
        assertTrue(CoreAffordanceMailbox.publish(sensor,intent,s,NOW+1));
        assertEquals("VITIA-AFFORDANCES\t1\t1000\tEAT\n",Files.readString(published));
        assertFalse(CoreAffordanceMailbox.publish(sensor,intent,s,NOW+3000));
        assertEquals("VITIA-AFFORDANCES\t1\t1000\tEAT\n",Files.readString(published));
        var blocked=snapshot(hungry(),Set.of());
        assertTrue(CoreAffordanceMailbox.publish(sensor,intent,blocked,NOW+2));
        assertEquals("VITIA-AFFORDANCES\t1\t1000\t-\n",Files.readString(published));
        assertEquals("paper remains unchanged",Files.readString(paper));
        assertFalse(Files.exists(intent));
        Files.delete(bridge.resolve("director-enabled"));
        assertFalse(CoreAffordanceMailbox.publish(sensor,intent,s,NOW+3));
    }
    @Test void rejectsSymlinkDestination()throws Exception{
        Path bridge=Files.createDirectory(directory.resolve("bridge"));
        for(String marker:List.of("enabled","goals-enabled","director-enabled"))Files.createFile(bridge.resolve(marker));
        Path target=Files.writeString(directory.resolve("untouched"),"sentinel");
        Files.createSymbolicLink(directory.resolve(CoreAffordanceMailbox.FILE),target);
        var s=snapshot(hungry(),Set.of(InventorySkills.EAT_BREAD));
        assertThrows(java.io.IOException.class,()->CoreAffordanceMailbox.publish(directory.resolve("snapshot.bin"),bridge.resolve("goal.tsv"),s,NOW));
        assertEquals("sentinel",Files.readString(target));
    }
}
