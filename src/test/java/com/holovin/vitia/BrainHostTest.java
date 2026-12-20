package com.holovin.vitia;

import com.holovin.vitia.api.BrainPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.tools.ToolProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import static org.junit.jupiter.api.Assertions.*;

class BrainHostTest {
    @TempDir Path temp;

    private void module(String version, int api, String expression) throws Exception {
        module(version, api, expression, "");
    }

    private void module(String version, int api, String expression, String extra) throws Exception {
        Path directory = Files.createTempDirectory(temp, "compiler");
        Path source = directory.resolve("BrainModule.java");
        Files.writeString(source, """
            package com.holovin.vitia.brain;
            import com.holovin.vitia.api.BrainPolicy;
            import java.util.Map;
            public final class BrainModule implements BrainPolicy {
                public int apiVersion() { return %d; }
                public Map<String, Double> goalOffsets() { %s }
                %s
            }
            """.formatted(api, expression, extra));
        String cp = Path.of(BrainPolicy.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-classpath", cp, "-d", directory.toString(), source.toString()));
        String entry = "com/holovin/vitia/brain/BrainModule.class";
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(temp.resolve("vitia-brain-" + version + ".jar")))) {
            jar.putNextEntry(new JarEntry(entry));
            Files.copy(directory.resolve(entry), jar);
            jar.closeEntry();
        }
    }

    @Test void swapAndRollbackKeepCorePriorities() throws Exception {
        module("1.0.0", 1, "return Map.of(\"MINE\", 8.0);");
        BrainHost host = new BrainHost(temp);
        assertEquals(70, host.adjust("MINE", 70));
        assertTrue(host.begin("1.0.0"));
        host.stage("1.0.0");
        assertEquals(70, host.adjust("MINE", 70));
        assertFalse(host.beginRollback());
        assertTrue(host.commitPending().contains("active"));
        assertEquals(78, host.adjust("MINE", 70));
        assertEquals(99, host.adjust("MINE", 98));
        assertEquals(100, host.adjust("MINE", 100));
        assertEquals(90, host.adjust("FOOD", 90));
        assertTrue(host.beginRollback());
        host.stageRollback(); host.commitPending();
        assertEquals(70, host.adjust("MINE", 70));
        assertTrue(host.beginRollback());
        host.stageRollback(); host.commitPending();
        assertEquals(78, host.adjust("MINE", 70));
        assertFalse(host.begin("../bad"));
    }

    @Test void failedUpdatesDoNotReplaceActivePolicy() throws Exception {
        module("1.0.0", 1, "return Map.of(\"ESTATE\", 3.0);");
        module("2.0.0", 5, "return Map.of();");
        module("3.0.0", 1, "return Map.of(\"FOOD\", 8.0);");
        module("4.0.0", 1, "return Map.of(\"MINE\", Double.NaN);");
        module("5.0.0", 1, "throw new IllegalStateException();");
        BrainHost host = new BrainHost(temp);
        assertTrue(host.begin("1.0.0"));
        host.stage("1.0.0"); host.commitPending();
        for(String version : new String[]{"2.0.0", "3.0.0", "4.0.0", "5.0.0", "6.0.0"}){
            assertTrue(host.begin(version));
            assertFalse(host.begin("7.0.0"));
            host.stage(version);
            assertTrue(host.commitPending().contains("rejected"));
            assertEquals(73, host.adjust("ESTATE", 70));
        }
        assertTrue(host.describe().contains("Brain rejected: 5"));
        assertTrue(host.beginRollback());
        host.stageRollback(); host.commitPending();
        assertEquals(70, host.adjust("ESTATE", 70));
    }

    @Test void closingDiscardsStagedPolicy() throws Exception {
        module("1.0.0", 1, "return Map.of(\"MINE\", 2.0);");
        BrainHost host = new BrainHost(temp);
        assertTrue(host.begin("1.0.0"));
        host.stage("1.0.0");
        host.close();
        assertNull(host.commitPending());
        assertFalse(host.begin("1.0.0"));
        assertEquals(70, host.adjust("MINE", 70));
    }
    @Test void restoresSelectionAndConsumesRequests() throws Exception {
        module("1.0.0", 1, "return Map.of(\"MINE\", 2.0);");
        module("1.0.1", 1, "return Map.of(\"MINE\", 4.0);");
        BrainHost first = new BrainHost(temp);
        Files.writeString(temp.resolve("request.txt"), "1.0.0\n");
        first.poll();
        assertTrue(first.commitPending().contains("active"));
        assertFalse(Files.exists(temp.resolve("request.txt")));
        Files.writeString(temp.resolve("request.txt"), "1.0.1\n");
        first.poll(); first.commitPending();
        assertEquals(74, first.adjust("MINE", 70));
        first.close();

        BrainHost restored = new BrainHost(temp);
        restored.poll();
        assertTrue(restored.commitPending().contains("active"));
        assertEquals(74, restored.adjust("MINE", 70));
        assertTrue(restored.beginRollback());
        restored.stageRollback(); restored.commitPending();
        assertEquals(72, restored.adjust("MINE", 70));
        restored.close();

        BrainHost again = new BrainHost(temp);
        again.poll(); again.commitPending();
        assertEquals(72, again.adjust("MINE", 70));
        Files.writeString(temp.resolve("request.txt"), "9.0.0\n");
        again.poll();
        assertTrue(again.commitPending().contains("rejected"));
        assertEquals(72, again.adjust("MINE", 70));
    }
    @Test void upgradesOperationalDecisionsAndRollsBackToApiOne() throws Exception {
        module("1.0.0", 1, "return Map.of(\"MINE\", 2.0);");
        module("1.1.0", 2, "return Map.of();", """
            public Map<String,Integer> operationalParameters() {
                return Map.of("COAST_RESERVE", 45, "DEEP_MINE_RESERVE", 60, "PURSUIT_HEALTH", 16);
            }
            public java.util.List<String> projectOrder() {
                return java.util.List.of("MINE_ACCESS","GARDEN","PEN","UPPER_FLOOR","TREE_CLEANUP","HOMESTEAD");
            }
            """);
        module("1.2.0", 2, "return Map.of();", """
            public Map<String,Integer> operationalParameters() {return Map.of("DEEP_MINE_RESERVE", 1);}
            """);
        BrainHost host = new BrainHost(temp);
        assertTrue(host.begin("1.0.0"));
        host.stage("1.0.0"); host.commitPending();
        assertEquals(55, host.decisions().value(BrainDecisions.Parameter.DEEP_MINE_RESERVE));
        assertEquals(0, host.decisions().projectAfter(-1, 0));
        assertTrue(host.begin("1.1.0"));
        host.stage("1.1.0");
        assertEquals(0, host.decisions().projectAfter(-1, 0));
        assertTrue(host.commitPending().contains("active"));
        assertEquals(2, host.decisions().projectAfter(-1, 0));
        assertEquals(0, host.decisions().projectAfter(2, 0));
        assertEquals(60, host.decisions().value(BrainDecisions.Parameter.DEEP_MINE_RESERVE));
        assertFalse(host.decisions().allowPursuit(15, 20));
        assertTrue(host.decisions().allowPursuit(16, 20));
        assertTrue(host.begin("1.2.0"));
        host.stage("1.2.0");
        assertTrue(host.commitPending().contains("rejected"));
        assertEquals(60, host.decisions().value(BrainDecisions.Parameter.DEEP_MINE_RESERVE));
        host.close();
        BrainHost restored = new BrainHost(temp);
        restored.poll(); restored.commitPending();
        assertEquals(60, restored.decisions().value(BrainDecisions.Parameter.DEEP_MINE_RESERVE));
        assertTrue(restored.beginRollback());
        restored.stageRollback(); restored.commitPending();
        assertEquals(55, restored.decisions().value(BrainDecisions.Parameter.DEEP_MINE_RESERVE));
        assertTrue(restored.describe().contains("Brain module API: 1"));
    }
    @Test void compilesSituationalPlansAndRejectsAnyInvalidContext() throws Exception {
        module("1.2.0", 3, "return Map.of();", """
            public com.holovin.vitia.api.BrainPlan plan(com.holovin.vitia.api.BrainSituation s) {
                return new com.holovin.vitia.api.BrainPlan(
                    Map.of("STORAGE", s.inventoryPressure()?8.0:0.0),
                    Map.of("COAST_RESERVE", s.inventoryPressure()?65:45), java.util.List.of());
            }
            """);
        module("1.3.0", 3, "return Map.of();", """
            public com.holovin.vitia.api.BrainPlan plan(com.holovin.vitia.api.BrainSituation s) {
                return new com.holovin.vitia.api.BrainPlan(Map.of(),
                    Map.of("COAST_RESERVE", s.night()?1:45), java.util.List.of());
            }
            """);
        BrainHost host = new BrainHost(temp);
        var pressure = com.holovin.vitia.api.BrainSituation.from(20,18,70,25,1000,10,10);
        host.select(pressure);
        assertTrue(host.begin("1.2.0"));
        host.stage("1.2.0");
        assertEquals(30, host.decisions().value(BrainDecisions.Parameter.COAST_RESERVE));
        assertTrue(host.commitPending().contains("active"));
        assertEquals(65, host.decisions().value(BrainDecisions.Parameter.COAST_RESERVE));
        assertEquals(88, host.adjust("STORAGE",80));
        assertEquals(100, host.adjust("STORAGE",100));
        assertTrue(host.describe().contains("Brain situations: 432"));
        host.select(com.holovin.vitia.api.BrainSituation.DEFAULT);
        assertEquals(45, host.decisions().value(BrainDecisions.Parameter.COAST_RESERVE));
        assertEquals(80, host.adjust("STORAGE",80));
        assertTrue(host.begin("1.3.0"));
        host.stage("1.3.0");
        assertTrue(host.commitPending().contains("rejected"));
        assertEquals(45, host.decisions().value(BrainDecisions.Parameter.COAST_RESERVE));
        assertTrue(host.beginRollback());
        host.stageRollback(); host.commitPending();
        assertEquals(30, host.decisions().value(BrainDecisions.Parameter.COAST_RESERVE));
    }

    @Test void apiFourCommitsAllDomainsTogetherAndPreservesExperience() throws Exception {
        module("1.2.2", 3, "return Map.of();");
        module("1.3.0", 4, "return Map.of(\"MINE\", 4.0);", """
            public com.holovin.vitia.api.BrainWorkPlan workPlan(com.holovin.vitia.api.BrainSituation s) {
                return new com.holovin.vitia.api.BrainWorkPlan(s.night()?48:24,10000,45000,
                    18,300,60000,2,3,8,80,2);
            }
            """);
        module("1.3.1", 4, "return Map.of();", """
            public com.holovin.vitia.api.BrainWorkPlan workPlan(com.holovin.vitia.api.BrainSituation s) {
                return new com.holovin.vitia.api.BrainWorkPlan(s.night()?49:24,10000,45000,
                    18,300,60000,2,3,8,80,2);
            }
            """);
        BrainHost host = new BrainHost(temp);
        var planner = new LifePlanner(temp.resolve("experience.yml"), java.util.logging.Logger.getAnonymousLogger());
        planner.attachBrain(host);
        planner.observe(LifePlanner.Goal.MINE,true,3);
        planner.save();
        byte[] saved = Files.readAllBytes(temp.resolve("experience.yml"));
        String experience = planner.describe();
        assertTrue(host.begin("1.2.2")); host.stage("1.2.2"); host.commitPending();
        assertEquals(com.holovin.vitia.api.BrainWorkPlan.DEFAULT, planner.workPolicy());
        assertTrue(host.begin("1.3.0")); host.stage("1.3.0");
        assertEquals(com.holovin.vitia.api.BrainWorkPlan.DEFAULT, planner.workPolicy());
        assertTrue(host.commitPending().contains("active"));
        assertEquals(24,planner.workPolicy().refugeScanBatch());
        assertEquals(18,planner.workPolicy().mineEntranceScanBatch());
        assertEquals(8,planner.workPolicy().explorationVisitWeight());
        assertEquals(74,host.adjust("MINE",70));
        planner.updateSituation(com.holovin.vitia.api.BrainSituation.from(20,18,70,0,14000,10,10));
        assertEquals(48,planner.workPolicy().refugeScanBatch());
        assertTrue(host.begin("1.3.1")); host.stage("1.3.1");
        assertTrue(host.commitPending().contains("rejected"));
        assertEquals(48,planner.workPolicy().refugeScanBatch());
        assertTrue(host.beginRollback()); host.stageRollback(); host.commitPending();
        assertEquals(com.holovin.vitia.api.BrainWorkPlan.DEFAULT,planner.workPolicy());
        assertEquals(LifePlanner.Goal.MINE,planner.active());
        assertEquals(experience,planner.describe());
        assertArrayEquals(saved,Files.readAllBytes(temp.resolve("experience.yml")));
    }

    @Test void restoresValidPreviousWhenSelectedJarIsMissing() throws Exception {
        module("1.0.0",1,"return Map.of(\"MINE\",2.0);");
        module("1.0.1",1,"return Map.of(\"MINE\",4.0);");
        BrainHost host=new BrainHost(temp);
        assertTrue(host.begin("1.0.0"));host.stage("1.0.0");host.commitPending();
        assertTrue(host.begin("1.0.1"));host.stage("1.0.1");host.commitPending();
        host.close();
        Files.delete(temp.resolve("vitia-brain-1.0.1.jar"));
        BrainHost restored=new BrainHost(temp);
        restored.poll();
        assertTrue(restored.commitPending().contains("recovered"));
        assertEquals(72,restored.adjust("MINE",70));
        assertTrue(restored.describe().contains("Brain recoveries: 1"));
        assertEquals("1.0.0\nbuiltin\n",Files.readString(temp.resolve("selection.txt")));
        assertTrue(restored.beginRollback());restored.stageRollback();restored.commitPending();
        assertEquals(70,restored.adjust("MINE",70));
    }

    @Test void validActiveSurvivesMissingRollbackJar() throws Exception {
        module("1.0.0",1,"return Map.of(\"MINE\",2.0);");
        module("1.0.1",1,"return Map.of(\"MINE\",4.0);");
        Files.writeString(temp.resolve("selection.txt"),"1.0.1\n1.0.0\n");
        Files.delete(temp.resolve("vitia-brain-1.0.0.jar"));
        BrainHost restored=new BrainHost(temp);
        restored.poll(); assertTrue(restored.commitPending().contains("recovered"));
        assertEquals(74,restored.adjust("MINE",70));
        assertTrue(restored.beginRollback());restored.stageRollback();restored.commitPending();
        assertEquals(70,restored.adjust("MINE",70));
    }
}
