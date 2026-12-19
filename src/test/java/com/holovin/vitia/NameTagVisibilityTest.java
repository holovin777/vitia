package com.holovin.vitia;

import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.bukkit.scoreboard.Team.Option.NAME_TAG_VISIBILITY;
import static org.bukkit.scoreboard.Team.OptionStatus.*;
import static org.junit.jupiter.api.Assertions.*;

final class NameTagVisibilityTest {
    @Test
    void keepsExistingTeamsAndRestoresOnlyChangedVisibility() {
        FakeBoard fake = new FakeBoard();
        Team existing = fake.board.registerNewTeam("existing");
        existing.addEntry("Alice");
        existing.addEntry("Bob");
        existing.setOption(NAME_TAG_VISIBILITY, FOR_OTHER_TEAMS);
        NameTagVisibility.BoardState state = new NameTagVisibility.BoardState(fake.board);
        state.apply(Set.of("Alice", "Bob", "Cara"));
        assertSame(existing, fake.board.getEntryTeam("Alice"));
        assertSame(existing, fake.board.getEntryTeam("Bob"));
        assertEquals(NEVER, existing.getOption(NAME_TAG_VISIBILITY));
        assertEquals(NEVER, fake.board.getEntryTeam("Cara").getOption(NAME_TAG_VISIBILITY));
        state.apply(Set.of());
        assertEquals(FOR_OTHER_TEAMS, existing.getOption(NAME_TAG_VISIBILITY));
        assertNull(fake.board.getEntryTeam("Cara"));
        assertEquals(Set.of("Alice", "Bob"), existing.getEntries());
    }

    @Test
    void unteamedPlayersRemainSeparateAndOwnTeamsAreReusedAndCleaned() {
        FakeBoard fake = new FakeBoard();
        NameTagVisibility.BoardState state = new NameTagVisibility.BoardState(fake.board);
        state.apply(Set.of("Alice", "Bob"));
        Team a = fake.board.getEntryTeam("Alice");
        Team b = fake.board.getEntryTeam("Bob");
        assertNotSame(a, b);
        assertEquals(NEVER, a.getOption(NAME_TAG_VISIBILITY));
        state.apply(Set.of("Alice", "Bob"));
        assertSame(a, fake.board.getEntryTeam("Alice"));
        state.apply(Set.of("Bob"));
        assertNull(fake.board.getEntryTeam("Alice"));
        assertSame(b, fake.board.getEntryTeam("Bob"));
        state.apply(Set.of());
        assertTrue(fake.teams.isEmpty());
    }

    @Test
    void teamReassignmentIsRespectedAndNameVisibilityReconciled() {
        FakeBoard fake = new FakeBoard();
        NameTagVisibility.BoardState state = new NameTagVisibility.BoardState(fake.board);
        state.apply(Set.of("Alice"));
        Team old = fake.board.getEntryTeam("Alice");
        old.removeEntry("Alice");
        Team newTeam = fake.board.registerNewTeam("newteam");
        newTeam.addEntry("Alice");
        state.apply(Set.of("Alice"));
        assertSame(newTeam, fake.board.getEntryTeam("Alice"));
        assertEquals(NEVER, newTeam.getOption(NAME_TAG_VISIBILITY));
        assertNull(fake.board.getTeam(old.getName()));
        state.apply(Set.of());
        assertEquals(ALWAYS, newTeam.getOption(NAME_TAG_VISIBILITY));
        assertTrue(newTeam.hasEntry("Alice"));
    }

    private static final class FakeBoard {
        final Map<String, Team> teams = new HashMap<>();
        final Scoreboard board = (Scoreboard) Proxy.newProxyInstance(Scoreboard.class.getClassLoader(),
                new Class<?>[]{Scoreboard.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getTeam" -> teams.get(args[0]);
                    case "getEntryTeam" -> teams.values().stream().filter(t -> t.hasEntry((String) args[0])).findFirst().orElse(null);
                    case "registerNewTeam" -> create((String) args[0]);
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        Team create(String name) {
            Set<String> entries = new HashSet<>();
            Team.OptionStatus[] visibility = {ALWAYS};
            Team team = (Team) Proxy.newProxyInstance(Team.class.getClassLoader(),
                    new Class<?>[]{Team.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "getName" -> name;
                        case "getEntries" -> Set.copyOf(entries);
                        case "hasEntry" -> entries.contains(args[0]);
                        case "addEntry" -> { entries.add((String) args[0]); yield null; }
                        case "removeEntry" -> entries.remove(args[0]);
                        case "getOption" -> visibility[0];
                        case "setOption" -> { visibility[0] = (Team.OptionStatus) args[1]; yield null; }
                        case "setAllowFriendlyFire", "setCanSeeFriendlyInvisibles" -> null;
                        case "unregister" -> { teams.remove(name); yield null; }
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
            teams.put(name, team);
            return team;
        }
    }
}
