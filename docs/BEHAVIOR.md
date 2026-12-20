# Vitia behavior and design priorities

These are goals, not claims that all behavior is implemented or verified.

## World and resources
- Vitia lives independently in a shared survival world while the server is ticking. Use actual world blocks, actual inventory, realistic crafting costs, tool wear and item drops.
- Prefer remembered reachable routes, adapt when a route fails, and defer failed targets. Preserve knowledge across restart and respawn. Avoid teleporting through solid blocks, creating free items or repeatedly walking the same unproductive route.
- Recovery from water, falling, burial and trapped terrain takes priority over ordinary goals. Keep safe exits and real support blocks. Health and food outrank optional work.
- Defense should distinguish threats, use carried gear and remember confirmed hostile players. Hostile player behavior is limited to the game, follows server damage rules, and can be forgiven by the owner. Never globally enable PvP or bypass another plugin's permissions.

## Settlement
- Maintain a safe house, coherent materials, usable access and storage; finish ongoing construction before unnecessary expansion.
- Ground garden plants should be at house feet Y, with farmland below and correctly placed water. Preserve productive old crops until replacement plots are established. A roof garden is optional only after safe access and a completed roof.
- Level the courtyard with real dirt and stone foundation fills, preserve useful structures, avoid new pits beside home, and pave practical connections to the garden, mine, storage and pen. Do not destroy player builds or occupied cells.
- Prefer real resource supply work when blocked: timber, coal/charcoal, iron, dirt, replacement tools. Avoid repeated unsuccessful stock requests. Manage surplus stock without discarding valuable equipment.
- Livestock pen, useful storage, protected valuables and a finished second floor are longer-term objectives.

## Mining
- Follow already verified shaft and mapped passages, including night shifts where the commute and work route are suitable.
- Do not abandon an otherwise productive expedition merely because an arbitrary short survey limit was reached. Seek useful ore, remember unreachable resources, try alternative areas, and return with resources when possible. No guarantee of mineral yield.
- Preserve reversibility, light, food, pickaxe durability and inventory capacity. Real hazards or exhausted safe alternatives justify retreat.
- Preserve natural caves and existing underground architecture; avoid indiscriminate tunneling near structures. Use real materials to stabilize floors and control ordinary water; never treat lava as an acceptable route.

## Refuge reuse (1.2.209)

Check `Registered secret sites`, `Main island sites`, `Main island refuge sites`, `Main island cache sites`, `Refuge reuses`, `Refuge reuse deferrals`, `Refuge restart recoveries`, `Refuge replacements` and `Cache reuse deferrals` over the same session. A blocked or unloaded site is not evidence that a replacement is needed. A completed starter refuge and a furnished reserve serve different purposes; existing ledgers and stock remain intact. A verified reversible dry route excludes an unnecessary boat crossing, but a failed bounded search cannot prove that two shores are different islands. Check actual shelter entry and exit, restored cover, and absence of new sites during temporary access failures. No coordinates belong in the public report.

## Refuge cache expansion (1.2.210)

Inspect `Registered refuge expansions`, `Refuge expansion plans`, `Refuge expansion probes`, `Refuge expansion deferrals`, `Refuge expansion cuts`, `Refuge expansion furniture`, `Refuge expansion secured visits`, `Registered secret sites` and actual stock transfers. A registered plan is not a finished cache. The existing vestibule and three-step exit remain open until the normal holding or covering logic; compact geometry may be unavailable in shallow, sandy, flooded, protected or unloaded terrain. Expansion is optional and tool-backed, with no free furniture. The backup refuge remains registered. Compare actual cut and furniture counters, safe exits and unchanged site count after deployment. Back up world and private ledger together; older Core releases cannot operate the new expanded geometry safely.

## Current review priorities (1.2.132)

- Confirm the exact main mine entrance hands off a stale cave exit to homeward navigation; verify arrival, actual meals, return retries, and absence of repeated starvation. Confirm durable cave memory and productive mining remain intact.

- Check new cells or real ore/light gains versus empty survey shifts, preserved routes, blocked frontier deferrals, replacement workbench and limited starter timber trip. Confirm existing rescue remains intact.

- Check actual field tool crafting and workbench recovery, return commitment, bounded tunnel cuts, generated chunk ticket cap and loaded shaft prefix.

- Verify real timber inventory gains, bounded safe work positions and charcoal production from a recovered log. Bamboo uses four actual fuel items per smelt; two bamboo produce one stick. Check ore candidate visibility/rejection diagnostics and unchanged safe shaft returns.

- Check actual requested resource gains, shaft ore observations, barren branch deferrals and new reversible frontier steps. Preserve at least five carried torches during optional frontier lighting and the full deep expedition kit. Do not trigger generic low-ground rescue on a verified committed mine approach.

- Inspect return stair/approach/completed counts; verify that an interrupted underground trip reaches home, including at curfew or after restart. Verify upper lit stair coal collection only when safe and visible.

- Verify dedicated staircase planning, actual cuts/placements and reversible arrivals at the existing mine mouth. Keep traversed access cells protected across restart. Verify lit resource runs without loosening full deep expedition preparation.

- Inspect survey budget limits, revisits, frontier graph routes and actual mine entry/return. A completed safe survey is periodically rechecked; a limited route never proves a cave exhausted. No claim that all entrances connect to one network.

- Preserve alternative underground entrances and mapped routes. Recover the active shaft mouth first, then inspect recorded dirt caps on retired shafts with mapped passages preferred. Verify actual safe stands, reversible steps beyond the cap, and surface approach before marking a shaft reopened; do not assume it connects to the same network.

- Verify measurable timber/light progress, retained target during short access retries, and forest return safety. Verify storage expansion only under actual pressure, preservation of existing owned inventories across restart, and safe covered placement using real materials.

- Verify real timber gains and an actual reversible path to the lit supply corridor. Inspect directed terrain edits, ordinary rain behavior and supply access retries; no automatic resource creation or lowered deep departure thresholds.

- Verify that missing torch ingredients can be collected without filling the final expedition slots, that charcoal production finishes, and that timber trips gain resources before daylight retreat. Preserve the existing departure thresholds.

### Committed cave return

Check `Cave return index/target`, `Cave return plans/steps/rejections/arrivals`, `Cave return detour left` and `Cave return blocker`. A successful return must actually reach an earlier saved index and eventually the staircase. A detour may cross cells outside the original route without switching to surface planning. A blocked or unloaded exit can still require terrain repair or assistance; the bounded search cannot guarantee a path. Food use, threats and current-session deaths remain relevant.


### Emergency dry recovery

Check recent position samples, `Burial intermediate steps/yields/torch recoveries`, `Burial cuts/pillars/escapes`, `Burial verified steps/stairs/hand cuts/descent blocks`, `Burial pillar`, `Burial visited`, `Remembered dry traps`, food reserve and session deaths. Inspect `VITIA LOCAL MAP` privately when the geometry is unclear. During a low-ground recovery, an intermediate descent requires a verified higher exit or an immediate hazard; cooldowns retain the visit history. A failed search must yield to other survival actions; a reported escape is not proof of food access. Existing protected structures, fluids, collision checks and real materials remain constraints. The bounded policy tests do not simulate Paper physics.


### Resource expeditions

Compare `Requested supply items collected` with `Supply runs/cuts` over the same session. `Empty supply runs` counts ended trips without ore cuts, including interrupted trips. Incidental ore can still increase `Supply miss streak (capped)` if neither requested fuel nor iron was obtained. Only `Current/last supply cuts` resets each trip. Passage steps count arrivals on the outbound branch. The preferred nutrition target is 65 and the minimum for a packed deep trip is 55.

A settlement with a registered pantry needs at least 75 nutrition across the backpack and ready pantry, including at least 30 carried, before a new distant forest, supply or deep mining trip. Existing stricter requirements still apply, including 40 carried for a supply trip. Survival exits remain available. A healthy, fed worker can gather grain for up to three loaves within 30 seconds. Hunger, lack of another reachable crop or enough wheat for the food target ends batching.

Compare `Supply branches without requested items` and `Supply ore approach steps` with actual requested items and outbound steps. An inspection without requested drops rests the passage for an hour. Two such inspections end a trip, or one after an earlier miss. An interrupted or blocked approach leaves the full-inspection counter unchanged. An unchanged empty shaft can rest after a follow-up survey. A newly eligible passage or longer lit shaft permits an earlier check. These delays are session-local.

Compare `Unproductive forest returns` with `Supply logs harvested`. A return without a supply-log harvest increments the counter even when danger or hunger caused the return. Check `Harvested`, `Bread made`, `Ready pantry`, `Irrigated cells`, `Upper blocks`, `Site changes` and `Perimeter` over the same session.

Live behavior still requires verification. Review supply-run route recovery, resource yield, wood acquisition, irrigation dependency, courtyard work, upper-floor access, and combat before expanding features.
Use the report's actual measurements (supply runs/cuts, empty runs, path steps, inventory, farm level, courtyard fills, roof progress, deaths) to establish whether a change worked. Do not confuse a planned task or route with completed work.

### Local settlement work rotation (1.2.215)

Compare `Local project actions`, `Local project result actions`, `Local project stall deferrals`, `Standby work/inspections/pauses`, `Standby project result actions`, `Standby project stall deferrals` and `Verified project results` in the same session. A successful movement or work-animation tick alone does not rotate a local or standby job. A measured edit, harvest or inventory revision permits rotation; an unavailable controller yields to alternatives, and an expired no-result commitment rests for 60 seconds. Result actions are not completed structures or a guarantee of net resource gain. The bounded lease does not override urgent needs, travel, maintenance quotas or previously established controller safety checks. State remains session-local; persisted memory and private site coordinates are unchanged.

### Reachable coastal exploration (1.2.218)

Compare `Coastal surveys`, `Launch shore options` (latest bounded survey, maximum six), `Dry-connected crossing deferrals`, `Sail departures`, `Sail landings` and `Sail returns`. The start stands come from the bounded reversible dry navigation survey; selection prefers distinct launch directions. Eight survey bearings still require loaded, clearance-checked water, viable shores, food and safety. No new persistent schema, coordinates, or private map data. A failed bounded probe does not establish that no coast exists; verify an actual round trip and secured island cache before claiming success.
