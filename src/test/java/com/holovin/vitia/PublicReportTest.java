package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PublicReportTest {
    @Test void exportsOnlyValidatedScalarsAndNeverPrivateLocations() {
        String raw = """
            Vitia report v1.2.207
            2026-01-01T00:00:00Z
            Brain module: 1.3.0 | Brain API: 4
            Position: 999,66,-999 | State: secret refuge
            Secret bases: work | Private work active: true | Registered secret sites: 1 | Registered refuge entries: fake-world,999,66,-999 | Active private entry: fake-world,999,66,-999
            Health: 20.0/20 | Food: 18.0/20 | Food reserve: 35
            Refuge holding: true | Refuge nights started: 2
            Upper blocks: 1,2,3
            HOME MAP: material at x,y,z
            z=999 x=-999..-990: DIRT
            RECENT SAMPLES (normally 30s apart, max 20)
            2026-01-01T00:00:00Z pos=999,66,-999 goal=REST | Food reserve: 999
            """;
        String safe=PublicReport.fromPrivate(raw);
        assertTrue(safe.contains("Brain API: 4"));
        assertTrue(safe.contains("Registered secret sites: 1"));
        assertTrue(safe.contains("Refuge holding: true"));
        assertTrue(safe.contains("Food reserve: 35"));
        for(String forbidden:new String[]{"999","fake-world","Position:","MAP:","RECENT","Upper blocks:","secret refuge"})
            assertFalse(safe.contains(forbidden),forbidden);
    }

    @Test void rejectsInvalidHeaderAndIgnoresUnexpectedText() {
        assertThrows(IllegalArgumentException.class,()->PublicReport.fromPrivate("private text"));
        String safe=PublicReport.fromPrivate("Vitia report v1.2.207\n2026-01-01T00:00:00Z\nBrain module: secret\nPrivate work active: 12,13,14\n");
        assertFalse(safe.contains("secret"));
        assertFalse(safe.contains("12,13,14"));
    }
}
