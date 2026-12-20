package com.holovin.vitia;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Only explicitly allowed, scalar measurements may leave the private report boundary. */
final class PublicReport {
    private PublicReport() {}
    private record Field(String name, Pattern value) {}
    private static final Pattern COUNT = Pattern.compile("[0-9]{1,9}");
    private static final Pattern RATIO = Pattern.compile("(?:[0-9]|1[0-9]|20)(?:\\.[0-9])?/20");
    private static final Pattern FLAG = Pattern.compile("true|false");
    private static final Pattern VERSION = Pattern.compile("builtin|[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");
    private static final List<Field> FIELDS = List.of(
            new Field("Brain module", VERSION), new Field("Brain API", COUNT),
            new Field("Brain module API", COUNT), new Field("Brain swaps", COUNT),
            new Field("Brain rejected", COUNT), new Field("Deaths this session", COUNT),
            new Field("Health", RATIO), new Field("Food", RATIO), new Field("Food reserve", COUNT),
            new Field("Private work active", FLAG), new Field("Registered secret sites", COUNT),
            new Field("Furnished base visits", COUNT), new Field("Private excavation blocks", COUNT),
            new Field("Concealed entrances", COUNT), new Field("Starter refuges", COUNT),
            new Field("Refuge nights started", COUNT), new Field("Refuge holding", FLAG),
            new Field("Harvested", COUNT), new Field("Bread made", COUNT),
            new Field("Mine stall retreats", COUNT), new Field("Upper blocks", COUNT));

    static String fromPrivate(String report) {
        String[] lines = report.split("\\R");
        if (lines.length < 2 || !lines[0].matches("Vitia report v[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))
            throw new IllegalArgumentException("Invalid report header");
        Instant date = Instant.parse(lines[1]);
        Map<String,String> values = new LinkedHashMap<>();
        for (String line : lines) {
            // Map rows and event history are never candidates for public output.
            if (line.contains(" MAP:") || line.startsWith("RECENT SAMPLES")) break;
            for (String part : line.split(" \\| ")) {
                int colon = part.indexOf(": ");
                if (colon < 0) continue;
                String name = part.substring(0,colon), value = part.substring(colon+2);
                for (Field field : FIELDS)
                    if (field.name.equals(name) && field.value.matcher(value).matches())
                        values.putIfAbsent(name,value);
            }
        }
        StringBuilder safe = new StringBuilder(lines[0]).append('\n').append(date).append('\n');
        for (Field field : FIELDS) {
            String value = values.get(field.name);
            if (value != null) safe.append(field.name).append(": ").append(value).append('\n');
        }
        return safe.toString();
    }
}
