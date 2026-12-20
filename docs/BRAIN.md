# Brain API 4: hot domain strategy

Core 1.2.207 and independent Brain 1.3.0 extend the existing API 3 policy table.
Install the new core once during an explicitly approved maintenance window before
publishing an API 4 brain. No Minecraft restart is needed for subsequent compatible
brain-only strategy changes. This is not a hot reload of arbitrary Paper classes.

## Boundary and state ownership

The host constructs a trusted Java provider on a staging worker, compiles all 432
`BrainSituation` contexts and validates both the existing `BrainPlan` and the new
`BrainWorkPlan`. Values are immutable records and are selected together at a tick
boundary. No provider callbacks, Bukkit references, coordinates or mutable
controller objects cross the strategy boundary. Java providers are trusted code,
not sandboxed plugins.

The existing `LifePlanner`, `WanderController`, `SecretBases`, `MineBrain`,
terrain memory, inventory, world and needs remain the same objects during a swap.
No state migration, file deletion, entity respawn or task cancellation occurs.
All current routes, work commitments, search cursors, counters, cooldown deadlines
and persisted YAML formats are retained. The next eligible probe uses the new
plan; a policy swap does not shorten an existing cooldown. The dusk transition
explicitly bypasses a daytime refuge scan delay.

## Domain parameters

The provider can implement `BrainPolicy.workPlan(BrainSituation)` or use the core
defaults. Invalid values in any context reject the entire candidate. APIs 1–3
use the defaults, even if a provider happens to expose the new method.

| Parameter | Default | Accepted range | Application |
| --- | ---: | ---: | --- |
| refugeScanBatch | 48 | 12–48 | Optional daytime refuge search slice |
| refugeRetryMillis | 10000 | 10000–30000 | New daytime site probe delay |
| cacheFailureRetryMillis | 45000 | 45000–120000 | Failed main-cache search retry |
| mineEntranceScanBatch | 36 | 12–36 | Columns per new staircase survey |
| mineEntranceScanRetryMillis | 150 | 150–600 | Delay between survey slices |
| mineEntranceFailureRetryMillis | 30000 | 30000–120000 | Failed entrance survey retry |
| minePassageLengthWeight | 1 | 1–3 | Supply branch path-cost weight |
| minePassageTravelWeight | 1 | 1–3 | Supply branch stair travel-cost weight |
| explorationVisitWeight | 5 | 3–10 | Penalty for revisiting cells |
| frontierRetryTicks | 40 | 40–120 | Optional terrain-memory exploration probe |
| explorationDirectionBias | 1 | 0–3 | Preference for continuing direction |

Night refuge work retains its original batch and cadence. Verified requested ore
still beats unknown passages; policy only ranks eligible paths. Collision,
loaded-chunk, material, privacy, protective geometry, lit and reversible route
checks, hunger/health gates, emergency returns, direct defense and the underground
stall watchdog are unchanged. New geometry, world editing mechanisms and engine
changes still require a core release. The API can grow by adding validated data,
not by running arbitrary provider logic on the main thread.

## Activation and rollback

Use the existing console commands `vitia brain status`, `vitia brain apply VERSION`
and `vitia brain rollback`. Stage failure preserves active and previous snapshots.
The worker atomically persists the validated selection before handing it to the
tick thread. If the process stops in that small interval, startup can restore the
validated selection. Rollback restores the previous policy, not past world edits
or past inventory (which would corrupt the ongoing game). Keep the selected JARs
and their checksums. On startup, a missing or invalid active JAR falls back to
the valid previous JAR or built-in policy; an invalid previous JAR is replaced
with the built-in fallback. Recovery is recorded in `Brain recoveries`.

Use the updated delivery helper to skip brain families incompatible with the
installed core filename. The already-installed older helper cannot know this
new mapping; do not publish Brain 1.3.0 before the API 4 core is installed.
Production releases and installer upgrades are not part of this source change.

## Report privacy

`debug-report.txt` remains a restricted administrator diagnostic, not a public
artifact. It may contain current position, normal navigation and mine locations,
inventory, and player metadata. Exact registered/active secret-entry coordinates
are no longer included in the secret summary. While private work is active or
within 16 horizontal blocks of a registered entrance, maps are omitted and
position history is cleared. If the private ledger cannot be read, maps/history
are withheld. Private ledger coordinates remain in `secret-bases.yml`.

A separate `public-report.txt` is written atomically, using a fixed allowlist
of scalar values and validated timestamps/version strings only. It never includes
position history, maps, coordinate triples, world IDs, names, inventories,
arbitrary state text or private ledger contents. A public publisher must use this
file or independently enforce an equivalent allowlist. It is not a drop-in
replacement for an existing raw-report parser expecting the full schema.

The existing GitHub report repository is private; its existing synchronization and
Vercel dashboard are not changed here. The dashboard source uses numeric and
categorical fields and suppresses local map views when a secret summary is
present. Its historical numeric metrics include mining depth (Y), and its
home-map views can be displayed when private work is inactive. The core map guard
reduces this exposure but is not a guarantee of absolute secrecy or an audit of
deployed Vercel configuration. Keep raw report access authenticated, don't publish
raw report history, and migrate a public-only publisher independently if needed.

## Verification

Run the standard JDK 25 / Maven verify workflow, including the packaged brain
smoke test. The tests cover all contexts, atomic rejection, older defaults,
experience preservation, missing-module recovery, rollback, requested ore
precedence, and synthetic report privacy. Live Paper motion and block geometry
must still be checked in a staging world before production installation.
