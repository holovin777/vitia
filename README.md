# Vitia

An autonomous Minecraft companion written in Java for Paper, part of the [VitiaCraft](https://github.com/holovin777/vitiacraft) project.

Vitia is a player-shaped mannequin with an independent life planner. He attempts to survive, gather resources and develop his own settlement while the server is running. No external language model or NPC plugin is required.

**Current experimental version 1.2.207 — Brain API 4 domain strategy.** Independently tune bounded refuge, mine and exploration decisions while retaining core-owned state and safety checks. First API 4 core installation requires an approved restart; later compatible brain-only releases do not. Live-world verification is pending.

## Features

- Survival needs, food reserves, threat avoidance and safe return to shelter.
- Utility-ranked activities, persistent resource memory and terrain-aware navigation.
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
- `/vitia plan` — inspect current goal, utility ranking and experience (operator).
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


## Hot-swappable brain policy (APIs 1–4)

Install the 1.2.197 or later core normally once. CI includes a separate `vitia-brain-VERSION.jar` and SHA-256 checksum in its verified Actions artifact. Only install modules built from trusted source: Java modules execute with the server process's privileges during staging; the API is not a security sandbox.

1. Extract the CI artifact and verify the brain checksum with `sha256sum -c vitia-brain-VERSION.jar.sha256`.
2. Create `plugins/Vitia/brains/` if needed. Copy the module there (not directly into `plugins/`), staging under a temporary filename before renaming it to `vitia-brain-VERSION.jar`.
3. From the server console or RCON, run `vitia brain apply VERSION`. Check `vitia brain status` and the server log for the result.
4. Use `vitia brain rollback` to restore the previous policy without disconnecting players.

The API loads a trusted Java provider once on a worker thread and copies validated numeric offsets into the core. No provider object or class loader is retained in the tick loop. Invalid files or incompatible APIs leave the active policy unchanged. From core 1.2.198, the active and previous policies persist in an atomic selection file. The core restores them asynchronously after restart; invalid or missing modules leave the built-in policy available. Core 1.2.199 adds API 2: optional completion-project ordering, minimum reserves for coastal/rail/deep-mine work, lit-shaft probe interval, and minimum health/food for surface pursuit. API 1 modules still use the original core defaults. API 2 parameters cannot lower core safety requirements, change direct defense, run world edits, or replace mechanics and memory schemas. The module supplies validated data, not live callbacks. Install core 1.2.199 before publishing brain 1.1.0. The existing production core release workflow remains separate.


### Independent brain delivery (core 1.2.198+)

The brain version is now independent of the core version and is stored in `src/brain/version.txt` (initially 1.0.0). Build and verify with the normal workflow. To publish only a brain, the owner dispatches Verify Vitia on main with **publish_brain** checked, **brain_version** matching that file, and **publish_production** unchecked. This publishes a non-latest `brain-vVERSION` release; it cannot trigger the existing latest-production-core installer.

For automatic delivery, once the new core is installed, review and copy the following three files from a verified main checkout onto the server. As the server owner:

```bash
sudo install -m 0755 scripts/deploy-brain.sh /usr/local/sbin/vitia-brain-deploy
sudo install -m 0644 scripts/vitia-brain-deploy.service /etc/systemd/system/
sudo install -m 0644 scripts/vitia-brain-deploy.timer /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now vitia-brain-deploy.timer
sudo systemctl start vitia-brain-deploy.service
```

The service checks the newest approved brain among the 50 most recent releases, verifies its checksum and archive identity, and atomically delivers a versioned JAR and local request file. It never stops or reloads Minecraft. The core checks local requests every five seconds and records the active and previous selection after validation. The installer records delivery, not activation; inspect `vitia brain status`, the report, and `journalctl -u vitia-brain-deploy.service` separately. Rollback persists and is not automatically undone by the same delivered version. A failed activation can be retried manually with `vitia brain apply VERSION`; keep both selected JARs present and never overwrite a published version. Stop future delivery with `sudo systemctl disable --now vitia-brain-deploy.timer`. Core updates still require the normal approved release process.

### Contextual strategy (API 3, core 1.2.200+)

A trusted provider implements `BrainPolicy.plan(BrainSituation)` and returns a `BrainPlan` of optional goal offsets, validated operational thresholds and a complete project rotation. The core enumerates 432 bounded contexts off-thread (health, hunger, carried reserve, inventory pressure, night, low torches and low timber). A single invalid result rejects the entire candidate. Provider code and loaders are discarded before activation; live ticks only select the matching immutable snapshot. The current context and active strategy appear in the report. API 1 and 2 modules remain supported. Core 1.2.200 must be installed before publishing brain 1.2.0. World mechanics, memory, emergency actions, material checks and server permissions remain in the core. Future module-only strategy code may change independently within this API.

Brain-only strategy releases change `src/brain/version.txt`, not the Maven or plugin version. CI stages the built JAR through the production loader and verifies all 432 contexts and rollback before publishing. Core 1.2.200 is required for API 3 brain versions 1.2.x.

### API 4 domain strategy (core 1.2.207+)

See [Brain API 4](docs/BRAIN.md) for the typed domain plan, safety bounds, state ownership, rollback recovery and report privacy. Brain 1.3.0 requires core 1.2.207 or newer. Do not publish it to an older running core.
