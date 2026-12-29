package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class IntelligenceIntentTest {
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir;
    @Test void terminalReceiptFencesOnlyCompletedOrder()throws Exception{
        var goal=dir.resolve("goal.tsv");var result=dir.resolve("goal-result.tsv");
        java.nio.file.Files.writeString(goal,"VITIA-GOAL\t1\t42\t1000\tEXPLORE\n");
        assertTrue(IntelligenceIntent.read(goal,1100).isPresent());
        java.nio.file.Files.writeString(result,"VITIA-GOAL-RESULT\t1\t41\t900\tEXPLORE\tHANDLED\t0.0\t0\n");
        assertTrue(IntelligenceIntent.read(goal,1100).isPresent());
        java.nio.file.Files.writeString(result,"VITIA-GOAL-RESULT\t1\t42\t1000\tEXPLORE\tHANDLED\t0.0\t0\n");
        assertTrue(IntelligenceIntent.read(goal,1100).isEmpty());
        java.nio.file.Files.writeString(goal,"VITIA-GOAL\t1\t43\t1050\tGATHER\n");
        assertTrue(IntelligenceIntent.read(goal,1100).isPresent());
        java.nio.file.Files.writeString(result,"VITIA-GOAL-RESULT\t1\t43\t999\tGATHER\tHANDLED\t0.0\t0\n");
        assertThrows(java.io.IOException.class,()->IntelligenceIntent.read(goal,1100));
        java.nio.file.Files.writeString(goal,"VITIA-GOAL\t1\t"+HomeReturn.CURSOR+"\t1000\tEXPLORE\n");
        assertThrows(java.io.IOException.class,()->IntelligenceIntent.read(goal,1100));
    }
    @Test void parsesExistingMailbox(){
        var i=IntelligenceIntent.parse("VITIA-GOAL\t1\t42\t1000\tMINE\n");
        assertEquals(42,i.cursor());assertTrue(i.fresh(180999));assertFalse(i.fresh(181000));assertFalse(i.fresh(999));
    }
    @Test void respectsWorkAndOrdinaryExpiry(){
        assertTrue(IntelligenceIntent.parse("VITIA-GOAL\t1\t1\t1000\tEAT\n").fresh(60999));
        assertFalse(IntelligenceIntent.parse("VITIA-GOAL\t1\t1\t1000\tEAT\n").fresh(61000));
        assertTrue(IntelligenceIntent.parse("VITIA-GOAL\t1\t1\t1000\tCRAFT\n").fresh(16000));
    }
    @Test void rejectsUnsupportedOrMalformed(){
        assertThrows(IllegalArgumentException.class,()->IntelligenceIntent.parse("VITIA-GOAL\t1\t1\t1000\tOBSERVE\n"));
        assertThrows(IllegalArgumentException.class,()->IntelligenceIntent.parse("VITIA-GOAL\t2\t1\t1000\tEAT\n"));
    }

    @Test void healthyBodyCanProvisionReserveBeforeHungerButNotAtNight(){
        long now=1000;
        var facts=new java.util.HashMap<String,WorldModel.Observation>();
        for(String key:java.util.List.of("body.alive","body.health.ready","body.food.ready","world.daylight"))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000));
        for(String key:java.util.List.of("inventory.food.reserve30","inventory.bread","world.storm"))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.ABSENT,now,3000));
        var session=java.util.UUID.randomUUID();
        var snapshot=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,facts),java.util.Set.of(),now);
        assertEquals(IntelligenceIntent.Goal.EAT,IntelligenceIntent.survival(snapshot,now).orElseThrow().goal());
        assertTrue(IntelligenceIntent.survival(snapshot,now+3000).isEmpty());
        for(String key:java.util.List.of("world.daylight","world.storm","inventory.food.reserve30","body.health.ready")){
            var changed=new java.util.HashMap<>(facts);
            changed.put(key,new WorldModel.Observation(facts.get(key).truth()==WorldModel.Truth.PRESENT?WorldModel.Truth.ABSENT:WorldModel.Truth.PRESENT,now,3000));
            assertTrue(IntelligenceIntent.survival(new BridgeContract.Snapshot(1,session,new WorldModel("vitia",2,changed),java.util.Set.of(),now),now).isEmpty(),key);
        }
        facts.put("inventory.bread",new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000));
        assertTrue(IntelligenceIntent.survival(new BridgeContract.Snapshot(1,session,new WorldModel("vitia",3,facts),java.util.Set.of(),now),now).isPresent());
        facts.remove("inventory.bread");
        assertTrue(IntelligenceIntent.survival(new BridgeContract.Snapshot(1,session,new WorldModel("vitia",3,facts),java.util.Set.of(),now),now).isEmpty());
    }
}
