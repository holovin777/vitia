package com.holovin.vitia;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PluginVersionTest {
    @Test void descriptorMatchesMavenVersion() throws Exception {
        var descriptor = new YamlConfiguration();
        try (var stream = getClass().getResourceAsStream("/plugin.yml")) {
            assertNotNull(stream);
            descriptor.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        assertNotNull(descriptor.getString("version"));
        assertEquals(System.getProperty("vitia.version"),descriptor.getString("version"));
    }

    @Test void allVitiaSubcommandsRequireManagementPermission() throws Exception {
        var descriptor = new YamlConfiguration();
        try (var stream = getClass().getResourceAsStream("/plugin.yml")) {
            assertNotNull(stream);
            descriptor.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        assertEquals("vitia.manage",descriptor.getString("commands.vitia.permission"));
        assertEquals("op",descriptor.getString("permissions.vitia.manage.default"));
        assertEquals("Unknown command.",descriptor.getString("commands.vitia.permission-message"));
    }

    @Test void hidesPlainAndNamespacedLabelsOnly() {
        assertTrue(VitiaPlugin.privateCommandLabel("vitia"));
        assertTrue(VitiaPlugin.privateCommandLabel("vitia:vitia"));
        assertTrue(VitiaPlugin.privateCommandLabel("VITIA"));
        assertFalse(VitiaPlugin.privateCommandLabel("help"));
        assertFalse(VitiaPlugin.privateCommandLabel("other:vitia"));
    }
}
