package com.holovin.vitia;

import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.bukkit.scoreboard.Team.Option.NAME_TAG_VISIBILITY;
import static org.bukkit.scoreboard.Team.OptionStatus.NEVER;

/** Suppresses overhead labels without replacing scoreboards or moving existing team members. */
final class NameTagVisibility {
    private final Map<Scoreboard, BoardState> boards = new HashMap<>();

    void refresh(Scoreboard main, Collection<? extends Player> players) {
        Set<String> entries = new HashSet<>();
        Set<Scoreboard> active = new HashSet<>();
        active.add(main);
        for (Player player : players) {
            entries.add(player.getName());
            active.add(player.getScoreboard());
        }
        boards.entrySet().removeIf(entry -> {
            if (active.contains(entry.getKey())) return false;
            entry.getValue().apply(Set.of());
            return true;
        });
        for (Scoreboard board : active) {
            boards.computeIfAbsent(board, BoardState::new).apply(entries);
        }
    }

    int boardCount() { return boards.size(); }

    void close() {
        for (BoardState state : boards.values()) state.apply(Set.of());
        boards.clear();
    }

    static final class BoardState {
        private final Scoreboard board;
        private final Map<String, Team.OptionStatus> original = new HashMap<>();
        private final Map<String, String> owned = new HashMap<>();
        private int nextId;

        BoardState(Scoreboard board) { this.board = board; }

        void apply(Set<String> entries) {
            Set<String> needed = new HashSet<>();
            for (String entry : entries) {
                Team team = board.getEntryTeam(entry);
                if (team == null) {
                    // One member per new team: do not make formerly unrelated players allies.
                    String name;
                    do { name = "vt_hide_" + Integer.toUnsignedString(nextId++, 36); }
                    while (board.getTeam(name) != null);
                    team = board.registerNewTeam(name);
                    team.setAllowFriendlyFire(true);
                    team.setCanSeeFriendlyInvisibles(false);
                    team.setOption(NAME_TAG_VISIBILITY, NEVER);
                    team.addEntry(entry);
                    owned.put(name, entry);
                }
                String name = team.getName();
                needed.add(name);
                Team.OptionStatus current = team.getOption(NAME_TAG_VISIBILITY);
                if (current != NEVER) {
                    if (!owned.containsKey(name)) original.putIfAbsent(name, current);
                    team.setOption(NAME_TAG_VISIBILITY, NEVER);
                }
            }

            // Reclaim our temporary teams as players leave or are moved by another plugin.
            owned.entrySet().removeIf(record -> {
                Team team = board.getTeam(record.getKey());
                if (team == null) return true;
                String member = record.getValue();
                if (needed.contains(record.getKey()) && team.hasEntry(member)) return false;
                team.removeEntry(member);
                if (team.getEntries().isEmpty()) team.unregister();
                else if (team.getOption(NAME_TAG_VISIBILITY) == NEVER)
                    team.setOption(NAME_TAG_VISIBILITY, Team.OptionStatus.ALWAYS);
                return true;
            });
            original.entrySet().removeIf(record -> {
                if (needed.contains(record.getKey())) return false;
                Team team = board.getTeam(record.getKey());
                if (team != null && team.getOption(NAME_TAG_VISIBILITY) == NEVER)
                    team.setOption(NAME_TAG_VISIBILITY, record.getValue());
                return true;
            });
        }
    }
}
