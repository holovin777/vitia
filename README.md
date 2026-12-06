# Vitia

An independent, open-source VitiaCraft project: an autonomous Minecraft companion written in Java for Paper.

## v0.9.8 — Renewal

One player-shaped mannequin with an admin-controlled lifecycle, a greeting on interaction, and autonomous wandering. Block-center movement simulates walking across full-block terrain without an artificial distance limit. Vitia can ascend and descend one-block steps, with overhead clearance and solid safe landings. The controller checks nearby blocks and loaded chunks; it does not generate terrain or edit blocks. Movement is discrete teleportation, not vanilla jump physics. Slabs, stairs, swimming and complex terrain remain unsupported. It is not a real connected player. No external AI or NPC plugins are required. Bedrock/Geyser rendering is not yet verified.

Every 40 server ticks Vitia samples nearby loaded blocks (horizontal radius 5, four vertical levels) for logs and water and nearby entities (radius 8) for players and monsters. This is proximity sensing, not line-of-sight vision. If a detected monster is within 5 blocks, Vitia attempts a safe step away, subject to safe movement checks. No combat yet.

Experimental health and hunger: both start at 20. Hunger decreases each simulated second (0.05 while moving; 1/60 while resting). At food <= 6, construction and woodwork pause, but wandering and food seeking continue; threat avoidance takes priority. At zero food, simulated health decreases every 10 seconds, stopping at 1 for now. Health regenerates when well fed. Right-click with supported food (e.g. bread, apple, carrot, cooked meat) to feed one item immediately; creative mode does not consume items. These are plugin-local survival values, not vanilla health, and are restored from life.yml after restart. The mannequin remains invulnerable; no actual combat damage, or death yet. All needs advance only while loaded and the server ticks.

Vitia has a 27-slot backpack persisted in plugins/Vitia/inventory.yml, independently of the mannequin's lifecycle. Shift-right-click with a held stack in survival/adventure mode to donate it; alternatively sneak and drop an item within 3 blocks, and Vitia may collect it within 2 blocks for 30 seconds if it has line of sight. Ordinary drops are ignored. At food <= 14, Vitia consumes one supported plain food item per simulated second if available. Inventory changes are saved before transfers, with atomic file replacement; cross-file transactions with Minecraft player/world saves are not crash-atomic. Back up the inventory as part of the server backup. No chest access.

Experimental woodwork: Vitia chooses nearby unstripped logs when he needs building materials. Operators can optionally add a log to the queue with /vitia markwood. The queue holds up to 16 targets at a time; there is no horizontal distance cap. Harvesting searches around the current elevation rather than the arrival elevation, and temporarily defers unreachable logs. Vitia approaches over walkable terrain, checks reach and block line of sight, works for 50 uninterrupted ticks, then adds one log to the backpack and removes that exact block without physics or normal drops. No axe required, no whole-tree felling. No manual marks are required for autonomous gathering. Marks are cleared on remove/restart and invalidated by player break/place events. Hunger, danger and pause interrupt work. This uses direct plugin block edits, not player break events or claim integration; use only on a dedicated island or expendable world. Inventory and world saves are not crash-atomic.

Automatic crafting: every 60 ticks, while resting, not hungry and not near a detected threat, Vitia checks whether an axe is missing. He prepares a crafting table, sticks and a wooden axe from plain logs/planks, including mixed wood recipes. One recipe per check; existing axes prevent further production. Ingredients and outputs are committed together in the backpack file; modified items are not consumed. Crafting is enabled by default and can be toggled until restart. The table is virtual (kept in the backpack), and axes are not yet equipped or used for harvesting or durability. No world edits are made by crafting.

Persistent home and life: /vitia spawn initially sets an arrival point on safe flat terrain; /vitia sethome relocates Vitia and starts a new settlement while preserving needs and backpack. /vitia home reports the saved anchor. The plugin saves home, last position, simulated health, food and pause state to plugins/Vitia/life.yml every 600 ticks and on clean shutdown. On startup it restores at the last safe position within the applicable movement area, or at home if necessary. It will not substitute another world or spawn in an unsafe position. One explicit plugin chunk ticket follows Vitia; neighboring chunks may also be loaded by Minecraft. Movement still refuses unloaded terrain. /vitia remove persists a disabled state and releases the ticket; backpack remains. A stopped server cannot simulate, and an empty server may pause its ticks according to server.properties. Wood permissions and crafting toggle still reset on restart. Crash recovery may lose recent state and is not atomic across the life, backpack and world files.

Independent settlement is now the only mode, including migrated existing saves. Stand on an uninhabited island and run /vitia spawn (or /vitia island). The arrival point is not the house site. Vitia has no artificial horizontal distance limit, but uses only loaded terrain and obeys the world border, and selects a clear 6x6 plot nearby with natural ground and a safe straight approach. He saves the chosen site in life.yml. He automatically selects nearby unstripped logs without a leaf requirement or player authorization. This does not distinguish trees from wooden structures. Only enable on isolated expendable terrain: the plugin has no automatic geographic or claim boundary and may reach other connected land. Every accessible tree and eligible plot could be affected. He converts logs to planks, prioritizes 38 planks for a 4x4 shelter with a 2x2 interior, open doorway and roof, then approaches and places blocks one at a time, consuming one plain plank per block. Existing nonmatching blocks stop construction; existing planks in planned positions count toward completion. The plan is reconstructed from the saved site and current blocks after restart. No swimming, multi-block climbing, claim integration, doors or furniture yet. If no suitable plot, accessible logs or food are available, he may stop or wander. Construction uses direct block edits and is not crash-atomic with inventory/world saves. /vitia remove disables the settlement and restoration but leaves blocks and backpack intact. /vitia sethome starts a new settlement without deleting old structures.

Terrain navigation: local A* explores up to 160 nodes in a 16-block horizontal lookahead around the current position; these are per-search budgets, not a global travel radius. Longer routes are replanned in segments and may get stuck at large obstacles. Only cardinal steps with a height change of at most one block are permitted. Arrival and shelter may have different elevations and last position restores at its saved height. Site selection still requires a clear flat plot with a straight flat approach from the current position. Construction is not animated. No new terrain is generated intentionally; unloaded chunks remain off limits.

Food seeking: at food <=16 with less than 8 points of plain food in reserve, Vitia searches nearby loaded blocks for mature berry bushes, carrots, or a shoreline next to surface water at least two blocks deep. Harvesting yields two items and resets the plant age for regrowth. Simulated hand fishing produces one raw cod or salmon after 300 uninterrupted server ticks (15 seconds at 20 TPS); it is not vanilla fishing, does not remove a fish entity, and requires no rod. Raw cod and salmon provide 2 food points. Threats interrupt gathering. The local search is bounded and cached, not a global range limit; inaccessible sources are temporarily deferred. No guarantee of survival on dry or inaccessible terrain. The existing inventory and world saves are not crash-atomic. /vitia food reports the food activity and reserve.

Farming: after a shelter site is selected, Vitia checks plots three to seven blocks from the site and within one block of its elevation. He seeks up to eight berry bushes and eight carrot plants (observed plants in loaded plots), spends one inventory item per planting, tills and moistens carrot soil only near existing water, and uses normal Minecraft crop growth. Ripe crops give two items and are reset to a younger growth stage; no instant growth. Farm work is attempted above 10 food points, and ordinary eating reserves the last plain berry or carrot while food is above six. Plants persist as world blocks; the garden is rediscovered rather than stored separately. Without initial seeds, suitable soil or water, he cannot start the corresponding crop. No automatic seed creation, hoe durability, irrigation digging or full farm navigation yet. /vitia farm reports observed plants and activity.

Cooking and surface mining: after the shelter is complete and food is above eight, Vitia attempts to craft a virtual workbench, sticks, a wooden pickaxe and a furnace (eight cobblestone). He searches exposed stone/cobblestone at or above his feet, approaches with local navigation, checks direct reach, and harvests one cobblestone per 50 ticks with an inventory pickaxe. A stone pickaxe can be crafted if three spare cobblestone and two sticks are available. No tool durability, equipment animation, deep mining, or real placed furnace yet. The virtual furnace cooks one raw cod or salmon after 200 uninterrupted ticks, consuming one plank and one fish in the same inventory transaction as the cooked output. Fuel is deliberately simplified (one plank per fish). Raw fish is reserved for cooking when the furnace exists and food is above eight; emergency eating resumes below that threshold. Interrupted cooking loses progress but not ingredients. /vitia cook reports activity.

Livestock: Vitia observes real pigs, chickens, cows and sheep within a local 12-block horizontal / 6-block vertical search. When hungry with low reserves he may hunt an adult only if at least three same-species adults are observed locally (rechecked before each hit). Juveniles are never selected. Attacks use vanilla entity damage; only drops from the synchronous death event during Vitia's own attack are transferred into his backpack, with unaccepted drops left to the world. Once settled and adequately fed, he can consume two carrots (pigs, keeping one spare), wheat seeds (chickens), or wheat (cows/sheep) to put two nearby breed-ready adults into vanilla love mode. The local breeding target is fewer than six observed same-species animals. Births and growth are vanilla, not guaranteed. Wheat and wheat seeds can now be acquired through farming and vegetation gathering. The virtual furnace now cooks raw beef, pork, chicken and mutton in addition to fish. Raw food can be eaten in emergencies; no food poisoning is simulated. No pens, herding, animal spawning, or global population accounting yet. Death drops and world/backpack saves are not crash-atomic. /vitia animals reports local observations and activity.

Renewal: after the shelter is complete and food is above fourteen, Vitia gathers server-provided drops of short grass, ferns and reachable supported tree leaves. Empty drops are possible. He plants supported single saplings from his inventory on clear soil at least nine horizontal blocks from the shelter, targeting fewer than four locally observed saplings, with vanilla growth. Wheat joins the garden (up to eight observed plants), with one seed per planting and a fixed simulated net harvest of one wheat and one seed after replanting. Three surplus wheat become bread when at least seven wheat are present and food reserves are low. Chicken breeding preserves a spare seed. Crops and saplings persist as world blocks. There is no global forest inventory, forced growth, automatic pens or herding yet. World and backpack transactions are not crash-atomic. /vitia renewal reports activity.

### Build
Requires JDK 25 and Maven 3.9+. Targets Paper 26.1.2 build 66.

```sh
mvn clean verify
```

Copy `target/vitia-0.9.8.jar` into the Paper server's plugins directory and restart the server. Test in a separate world or back up your server first.

### Commands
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

### Roadmap
Full navigation, better resource gathering, tool use, advanced construction, persistent memory, cooperation, and optional language-model dialogue. Simulation without human players still requires the server to keep ticking.

MIT licensed.
