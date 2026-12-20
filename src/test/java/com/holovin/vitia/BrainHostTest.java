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
        Path directory = Files.createTempDirectory(temp, "compiler");
        Path source = directory.resolve("BrainModule.java");
        Files.writeString(source, """
            package com.holovin.vitia.brain;
            import com.holovin.vitia.api.BrainPolicy;
            import java.util.Map;
            public final class BrainModule implements BrainPolicy {
                public int apiVersion() { return %d; }
                public Map<String, Double> goalOffsets() { %s }
            }
            """.formatted(api, expression));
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
        module("2.0.0", 2, "return Map.of();");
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
}
