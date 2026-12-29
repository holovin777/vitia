# Vitia

An autonomous Minecraft companion written in Java for Paper, part of the [VitiaCraft](https://github.com/holovin777/vitiacraft) project.

Vitia is a player-shaped mannequin driven by Intelligence and standalone Core. He attempts to survive, gather resources and develop his own settlement while the server is running. No external language model or NPC plugin is required.

**Core-only migration (development branch).** Intelligence supplies goals, standalone Core plans actions, and Paper executes physical operations. Legacy Brain activation, publication and local utility ranking have been removed; Paper retains physical safety and authorized execution. Autonomous survival is not yet verified.

## Core-owned goal offers

Core derives strategic goal availability from fresh bridge observations and permitted skills. With explicit director markers and both dispatchers configured, the standalone runtime atomically writes `/var/lib/vitia-core/core-affordances.tsv` (protocol 1, original sensor timestamp, goal names only). Intelligence 1.2.14 can prefer this mailbox, treating a fresh empty offer as authoritative, rejecting malformed/future data, and falling back to the existing Paper mailbox if Core is missing or expired. No additional Paper write privileges are required. The Paper adapter remains responsible for authorization, safety, and physical execution; its existing mailbox is retained for compatibility and rollback. Updating only the standalone runtime and Intelligence does not require restarting Minecraft. Changes to the Paper adapter itself still require a separately approved plugin release.

## Runtime diagnostics

The running standalone JAR supplies its own manifest version (`ShadowRuntime --version`), independent of Paper's reported plugin version. Each runtime heartbeat emits a bounded, coordinate-free status record and the stateful watcher atomically writes `core-runtime-status.tsv` beside its sensor snapshot. The private Paper report reads that record asynchronously and labels absent, invalid or expired heartbeats as unknown. The IPC field distinguishes missing, invalid, stale, future, protocol mismatch, unavailable body and fresh snapshots. A protocol match is evidence of snapshot compatibility, not proof of successful navigation or crafting; dispatch states and offered goals are separate. No diagnostic observation grants permission.

For authoritative systemd status, run `bash scripts/core-report-json.sh` on the host with journal access, or use `append-core-report.sh report.json` in the existing private report collector. It verifies the current invocation and matching fresh heartbeat, never the selected symlink's version. Older runtimes and stopped services report UNKNOWN. The server-side collector is separately installed: merging this PR does not replace its local scripts or deploy Paper. Existing heartbeat syntax remains unchanged for health checks and rollback.

## Features

- Survival needs, food reserves, threat avoidance and safe return to shelter.
- Intelligence-selected goals, persistent resource memory and terrain-aware navigation.
- Shelter building, repairs, workshops, farming and storage.
- Material-backed tools, timber gathering, staircase mining and lighting.
- Settlement engineering, garden paths and experimental animal care.
- Diagnostic reports for inspecting decisions, failed tasks and actual progress.

## Requirements

- JDK 25 and Maven 3.9+
- Paper 26.1.2 (API build 66)
- A server that continues ticking when no players are online, if unattended simulation is desired.

## Build and install

```sh
mvn -B -ntp clean verify
```

Verification runs JUnit tests for mine progress, supply and survival decisions, mine memory persistence and plugin version alignment. Tests use synthetic data and temporary files. They require no production credentials or Minecraft server.

Back up the server and plugin data, stop the server, replace the previous Vitia JAR in the plugins directory with `target/vitia-<version>.jar`, and restart. Test on a separate world before using on a valued world. Do not delete the plugin data directory during an ordinary upgrade.

## Commands
- `/vitia spawn` — set an arrival point on first spawn, or restore an existing one (operator).
- `/vitia sethome` — relocate to your safe current position and start a new settlement (operator).
- `/vitia home` — show selected shelter or arrival coordinates (operator).
- `/vitia island` — alias for beginning an autonomous settlement at your arrival position (operator; expendable terrain only).
- `/vitia where` — report the current coordinates and distance from arrival (operator).
- `/vitia house` — report shelter site and construction progress (operator).
- `/vitia status` — show whether Vitia is currently loaded.
- `/vitia remove` — remove Vitia and disable automatic restoration (operator).
- `/vitia pause` / `/vitia resume` — control wandering (operator).
- `/vitia look` — display the latest perception snapshot (operator).
- `/vitia spawnpoint` — show original arrival and respawn coordinates (operator).
- `/vitia gear` — tool and bed resource progress.
- `/vitia report` — generate a diagnostic report.
- `/vitia mine` — inspect mine activity and eligibility.
- `/vitia nav` — inspect navigation and safety.
- `/vitia plan` — inspect current activity, capabilities and experience (operator).
- `/vitia memory` — report remembered locations (operator).
- `/vitia renewal` — report seed gathering, tree planting and bread crafting.
- `/vitia animals` — report livestock activity and local observations.
- `/vitia cook` — report mining, tool crafting and cooking activity.
- `/vitia farm` — report garden activity and observed plant counts.
- `/vitia food` — report food search, reserve and needs.
- `/vitia needs` — view simulated health and food.
- `/vitia inventory` — list backpack contents (operator).
- `/vitia take` — retrieve the first stack while near Vitia with an empty slot (operator, survival/adventure).
- `/vitia markwood` — optionally queue the log you are looking at (operator).
- `/vitia wood` — show number of approved logs (operator).
- `/vitia clearwood` — revoke all marks (operator).
- `/vitia craft` — view auto-crafting state and last recipe (operator).
- `/vitia crafton` / `/vitia craftoff` — toggle automatic crafting (operator).
- Sneak-right-click to gift a held stack, or sneak-drop a nearby gift.
- Right-click Vitia with food to feed him, or without food to receive a greeting.

## Expedition camps and approved pirate raids

A small tool-independent survival refuge is attempted before optional construction and furniture; this is separate from a fully equipped cache. A dry loaded site and stable roof are still required. Starter cache preparation before optional house construction is prioritized after immediate survival. Main island and new coastal reserve sites are prioritized before optional improvements; remote jobs wait for a verified concealed chest and underground light. The main hidden reserve receives plain valuables from registered settlement storage and carried surplus, with working iron retained and requested resources retrievable. Sites require a verified dry route from their island anchor. New coastal outposts use verified natural hillsides: Vitia progressively excavates a concealed room with real tools, installs an actual chest, bed and torch when supplied, caches eligible surplus, and restores the original two entrance blocks on exit when available. If no hillside is found, the experimental flat-terrain option surveys a covered four-step descent, opens it using real tools, and restores three soil caps only when outside. Grass can regrow on the dirt; incomplete or emergency-interrupted excavation may remain visible. Old hillside records retain their original format. Private locations and stock summaries persist separately from public aggregate diagnostics. Players nearby defer work. Existing covered bed camps remain supported; no absolute secrecy is guaranteed. The camp ledger is persistent and preserves the main home. On death far from home, a valid loaded nearby camp can be used as a respawn anchor. A destroyed bed cannot be used.

Autonomous raids are possible after confirmed repeated hostility and observed enemy bed placement or successful use in sight. The ledger records the actual bed and supported wall/door/chest cells of a bounded, enclosed room. It excludes Vitia's own shelter and invalidates claims when players edit blocks. It does not infer arbitrary distant buildings as enemy assets. No manual target permit is necessary for observed targets. A remote outpost is useful, not compulsory. Raids follow actual food, tools, backpack capacity, reachability and server combat rules. Use `vitia forgive <player>` to stop enemy actions, `vitia raidstatus` for totals, or optional `vitia raidpermit <player> loot/breach` for a precise manual target. `vitia raidclear` revokes unused manual permits only.

Repeated attacks near Vitia's home or existing repeated-hostility memory activate durable defensive mode. He records hostile shell damage, reclaims confirmed enemy beds at home, can reinstall a reclaimed bed in a safe free space, and reinforces the actual enclosed shell with stone or deepslate while retaining its door and work cell. If there is no safe placement, the bed stays in the backpack for a future outpost. Actual raid, building and boat behavior remains to be verified on a live server.

## Coastal visits

Vitia can prepare an ordinary boat using five matching planks, then attempt a reversible coastal visit to a nearby non-hostile online player when healthy, fed and stocked. Without an available player crossing, it can attempt an inland reconnaissance of an observed opposite shore with multiple dry waypoints, real resource observations, ripe berry harvesting away from structures, and a concealed underground cache when materials and natural terrain permit. It uses the original verified return shore; exposed camps are not treated as safe overnight shelters. The first implementation requires a loaded straight water corridor of up to 48 blocks and safe dry shores. It does not open or modify other players' houses or access their chests. A visit can be interrupted by hunger, danger, sunset or obstacles. Live boat physics and actual arrivals still require verification. Fishing uses an owned rod and simulated shore catches, with real rod durability; an ordinary boat can also be recovered from owned storage.

## Player name tags

Vitia hides overhead names for all connected players and its own mannequin. The plugin preserves existing scoreboard team membership and other team options, using individual temporary teams for unteamed players. Chat and tab-list names are not changed. Java and Bedrock visibility should be verified after installation.

## Project status and limitations

Vitia is experimental. Navigation and work are bounded by loaded terrain, resources, accessible positions and safety rules. Not every world supports all construction or mining tasks. The agent can still fail, idle or need intervention; it is not a real connected player. World edits and inventory persistence are not a single crash-atomic transaction.

## Documentation

- [Changelog](CHANGELOG.md) — full version history and historical implementation notes.
- [Roadmap](ROADMAP.md) — future development goals.
- [Behavior](docs/BEHAVIOR.md) — design goals and review priorities.
- [Codex Cloud](docs/CODEX.md) — development, verification and approved production release workflow.

MIT licensed.

## Public railway prototype

Vitia can plan a short straight flat route between a known mine approach and registered public storage, craft and lay real rails from surplus iron, and preserve the route across restart. It excludes hidden sites and protected plots. Cart operation, powered tracks, bridges and inter-island railways remain future work.



## Runtime architecture

Intelligence → Core → Paper Adapter → Minecraft. Historical Brain releases are not supported by this runtime. Preserve world and memory backups during upgrades.

### Core weather and sheltered work (1.3.16)

Paper publishes `world.thunder` separately from the legacy precipitation fact `world.storm`. Core permits ordinary daytime work in rain only with fresh explicit non-thunder evidence; old Paper adapters remain conservative during precipitation. Navigation still requires the live physical safety checks, reversible geometry, route, ownership and current intent. Thunder and dusk remain outdoor vetoes except the existing critical-hunger recovery policy. Closed, verified shelter permits stationary recipes and reachable owned-stock transactions without granting travel or outdoor construction. Both Core and Paper must be updated for the rain behavior; no IPC protocol version or SQLite schema change is required.
