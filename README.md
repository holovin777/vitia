# Vitia

An independent, open-source VitiaCraft project: an autonomous Minecraft companion written in Java for Paper.

## v0.9.1 — Free Roam

One player-shaped mannequin with an admin-controlled lifecycle, a greeting on interaction, and bounded autonomous wandering. Small synchronous teleport steps simulate movement on level, full-block terrain, within 12 blocks of the spawn point in normal mode only. The controller checks nearby blocks and loaded chunks; it does not generate terrain or edit blocks. It cannot yet jump, climb, or navigate complex obstacles. It is not a real connected player. No external AI or NPC plugins are required. Bedrock/Geyser rendering is not yet verified.

Every 40 server ticks Vitia samples nearby loaded blocks (horizontal radius 5, four vertical levels) for logs and water and nearby entities (radius 8) for players and monsters. This is proximity sensing, not line-of-sight vision. If a detected monster is within 5 blocks, Vitia attempts a safe step away, respecting the home radius only in normal mode. No combat yet.

Experimental health and hunger: both start at 20. Hunger decreases each simulated second (0.05 while moving; 1/60 while resting). At food <= 6, wandering pauses, but threat avoidance takes priority. At zero food, simulated health decreases every 10 seconds, stopping at 1 for now. Health regenerates when well fed. Right-click with supported food (e.g. bread, apple, carrot, cooked meat) to feed one item immediately; creative mode does not consume items. These are plugin-local survival values, not vanilla health, and are restored from life.yml after restart. The mannequin remains invulnerable; no actual combat damage, death, or independent food seeking yet. All needs advance only while loaded and the server ticks.

Vitia has a 27-slot backpack persisted in plugins/Vitia/inventory.yml, independently of the mannequin's lifecycle. Shift-right-click with a held stack in survival/adventure mode to donate it; alternatively sneak and drop an item within 3 blocks, and Vitia may collect it within 2 blocks for 30 seconds if it has line of sight. Ordinary drops are ignored. At food <= 14, Vitia consumes one supported plain food item per simulated second if available. Inventory changes are saved before transfers, with atomic file replacement; cross-file transactions with Minecraft player/world saves are not crash-atomic. Back up the inventory as part of the server backup. No chest access.

Experimental woodwork: an operator must aim at each individual unstripped log and run /vitia markwood. Up to 16 marks per spawn, within 12 horizontal blocks of home in normal mode and at home height through two blocks above. Vitia approaches on flat terrain, checks reach and block line of sight, works for 50 uninterrupted ticks, then adds one log to the backpack and removes that exact block without physics or normal drops. No axe required, no whole-tree felling. In normal mode no unmarked harvesting. Marks are cleared on remove/restart and invalidated by player break/place events. Hunger, danger and pause interrupt work. This uses direct plugin block edits, not player break events or claim integration; mark only expendable logs in a backed-up test area. Inventory and world saves are not crash-atomic.

Automatic crafting: every 60 ticks, while resting, not hungry and not near a detected threat, Vitia checks whether an axe is missing. He prepares a crafting table, sticks and a wooden axe from plain logs/planks, including mixed wood recipes. One recipe per check; existing axes prevent further production. Ingredients and outputs are committed together in the backpack file; modified items are not consumed. Crafting is enabled by default and can be toggled until restart. The table is virtual (kept in the backpack), and axes are not yet equipped or used for harvesting or durability. No world edits are made by crafting.

Persistent home and life: /vitia spawn initially sets a home on safe flat terrain; /vitia sethome relocates it while preserving needs and backpack. /vitia home reports the saved anchor. The plugin saves home, last position, simulated health, food and pause state to plugins/Vitia/life.yml every 600 ticks and on clean shutdown. On startup it restores at the last safe position within the applicable movement area, or at home if necessary. It will not substitute another world or spawn in an unsafe position. One explicit plugin chunk ticket follows Vitia; neighboring chunks may also be loaded by Minecraft. Movement still refuses unloaded terrain. /vitia remove persists a disabled state and releases the ticket; backpack remains. A stopped server cannot simulate, and an empty server may pause its ticks according to server.properties. Wood permissions and crafting toggle still reset on restart. Crash recovery may lose recent state and is not atomic across the life, backpack and world files.

Island mode (explicit operator opt-in): stand on an expendable, uninhabited island and run /vitia island. The arrival point is not the house site. Vitia has no artificial horizontal distance limit in island mode, but still walks on the same flat level, uses only loaded terrain and obeys the world border, and selects a clear 6x6 plot nearby with natural ground and a safe straight approach. He saves the chosen site in life.yml. He may authorize nearby logs with leaves above them and gather them automatically; this is a heuristic, not reliable natural-tree or island-boundary detection. Only enable on isolated expendable terrain: the island mode has no automatic geographic or claim boundary and may reach other connected land. Every accessible tree and eligible plot could be affected. Use normal mode near shared buildings. He converts logs to planks, prioritizes 38 planks for a 4x4 shelter with a 2x2 interior, open doorway and roof, then approaches and places blocks one at a time, consuming one plain plank per block. Existing nonmatching blocks stop construction; existing planks in planned positions count toward completion. The plan is reconstructed from the saved site and current blocks after restart. No swimming, slope climbing, sophisticated pathfinding, automatic food production, claim integration, doors or furniture yet. If no suitable plot, accessible logs or food are available, he may stop or wander. Construction uses direct block edits and is not crash-atomic with inventory/world saves. Normal mode retains its 12-block radius and manual harvesting. /vitia remove disables the settlement and restoration but leaves blocks and backpack intact. /vitia sethome switches back to normal mode.

### Build
Requires JDK 25 and Maven 3.9+. Targets Paper 26.1.2 build 66.

```sh
mvn clean verify
```

Copy `target/vitia-0.9.1.jar` into the Paper server's plugins directory and restart the server. Test in a separate world or back up your server first.

### Commands
- `/vitia spawn` — create a home on first spawn, or restore an existing one (operator).
- `/vitia sethome` — set home to your safe current position (operator).
- `/vitia home` — show selected shelter or arrival coordinates (operator).
- `/vitia island` — begin an autonomous settlement at your arrival position (operator; expendable terrain only).
- `/vitia where` — report the current coordinates and distance from arrival (operator).
- `/vitia house` — report shelter site and construction progress (operator).
- `/vitia status` — show whether Vitia is currently loaded.
- `/vitia remove` — remove Vitia and disable automatic restoration (operator).
- `/vitia pause` / `/vitia resume` — control wandering (operator).
- `/vitia look` — display the latest perception snapshot (operator).
- `/vitia needs` — view simulated health and food.
- `/vitia inventory` — list backpack contents (operator).
- `/vitia take` — retrieve the first stack while near Vitia with an empty slot (operator, survival/adventure).
- `/vitia markwood` — authorize the log you are looking at (operator).
- `/vitia wood` — show number of approved logs (operator).
- `/vitia clearwood` — revoke all marks (operator).
- `/vitia craft` — view auto-crafting state and last recipe (operator).
- `/vitia crafton` / `/vitia craftoff` — toggle automatic crafting (operator).
- Sneak-right-click to gift a held stack, or sneak-drop a nearby gift.
- Right-click Vitia with food to feed him, or without food to receive a greeting.

### Roadmap
Full navigation, autonomous food seeking, better resource gathering, tool use, advanced construction, persistent memory, cooperation, and optional language-model dialogue. Simulation without human players still requires the server to keep ticking.

MIT licensed.
