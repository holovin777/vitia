# Intelligence world sensor (experimental)

The Core does not change planning or issue any new world actions. The optional sensor
publishes visible nearby entity types at most once per 30 seconds per type, confirmed
single-source health losses (when the observed change matches the event), and confirmed
deaths. No type-specific hostility labels, player names, UUIDs, coordinates or raw reports
are published. Uncertain concurrent or absorbed damage is skipped. Sightings do not
prove safety. Only scalar session telemetry appears in the private report.

Install this Core candidate on a separate test server only after owner approval.
Create a private plugins/Vitia/intelligence directory (restrict access to the Minecraft
and consumer service accounts) and an empty enabled marker inside it. The asynchronous
poll checks that marker once per second; absence disables further capture/publication.
Launch the Intelligence 0.4.0 bridge-watch with a dedicated database and vitia profile
pointing to the same directory. See the Intelligence repository's docs/WORLD-BRIDGE.md.
No restart is required to toggle the marker AFTER installation of this new Core.
Installing the Core itself requires the normal approved server restart; Brain API 4
cannot add live sensor callbacks.

One complete events.tsv batch is held until ack.txt matches its final sequence.
Never edit either file manually or delete one independently; keep the stream and
Intelligence database together in a protected stopped backup. Consumer loss
backpressures publication; queue overflow increments the dropped counter. Unpublished
queue contents can be lost on crash or shutdown. Atomic rename requires a local
filesystem that supports it; invalid inputs fail closed and increment errors.
One producer and one consumer per directory; no network endpoint or authentication.
Inspect sensor enabled, published/dropped/outbox error counts in the private report
and consumer cursor after actual test encounters. No live testing or production release
is included; action/outcome attribution, blocks, inventory and control are future work.

## Expanded observations (Core 1.2.220 / Intelligence 0.5.0)

The sensor still checks nearby visible entity types every two seconds at most
64 candidates per scan. Visible dropped item material types share that scan.
Every 30 seconds with an active body, it queues a heartbeat, coarse health/food
bands (LOW <= 6, MEDIUM <= 12, otherwise HIGH), the non-air block below its feet,
the first non-air sample along its gaze (up to five blocks), and up to 36 carried
stack types. The coarse ray stops before unloaded chunks and does not search
behind the first non-air sample; no complete map is inferred. No quantities,
coordinates, item metadata, player identities or chat are sent. A sighting is
not an action result. Observations are deduplicated by category and type for
30 seconds, except the periodic heartbeat. Protocol 1 remains compatible
with Intelligence 0.4.0 and 0.5.0.

Check active sensor scans and queued heartbeats in the private report, then
queued/staged counts, published events, last batch and acknowledged sequence,
and transport state (NOT_POLLED, DISABLED, IDLE, WAITING_ACK, ERROR).
A queued heartbeat is not proof of receipt; only the acknowledged sequence
and consumer summary confirm receipt. These are session diagnostics except
for the on-disk sequence values, read during the last successful poll.

## Goal mailbox (Core 1.2.221 / Intelligence 0.7.0)

The existing enabled marker is insufficient to activate control. The owner must
also create goals-enabled in the private intelligence directory after staging.
An expiring, cursor-correlated goal.tsv file carries one intent. The only
supported bounded influence is EAT -> best existing FOOD, FARM or COOK candidate, at most eight
utility points within eight points of the top candidate, during daylight with
settlement, real reserve shortage, health >= 14 and food > 8 and <= 12.
Existing emergency, commitments, mandatory priorities and local path/action
checks remain in force. No direct eating, movement, combat, commands or edits
are authorized by the mailbox. Other intents receive UNSUPPORTED. Expired
requests receive EXPIRED. A matched ordinary probe reports PROBED or HANDLED
and immediate food/reserve deltas for a handled probe only. This is not a
completed goal or proof that the hint alone caused the probe. No result or
memory reset is needed when disabling. Remove goals-enabled to disable after
the next asynchronous poll. The sensor continues with enabled alone.
One process per side; local atomic rename, no authentication beyond ownership.
A crash before final result publication can lose or repeat a bounded probe.

## Available work (Core 1.2.222 / Intelligence 0.8.0)

The asynchronous worker publishes an atomic, timestamped affordances.tsv
snapshot under the sensor marker, even when goals-enabled is absent. It lists
near-tied EAT, GATHER or MAINTAIN groups from the most recent ordinary rank call.
An eight-second lifetime bounds the consumer's use; actual runtime conditions
are rechecked. This does not guarantee routes or completed work. GATHER maps
to WOOD; MAINTAIN maps to REPAIR, LANDSCAPE or WORKSHOP. Both require settled
daytime, no reserve shortage, food >=16, health >=14. Same +8 maximum, no
new controllers or bypasses. Extended result version 2 adds measured carried
log delta, which is not an edit or harvest counter; maintenance has no reward.
Check Available goal groups and Goal mailbox in the private report. Older
Intelligence/Core pairs do not understand new intents; disable and archive the
three goal mailbox/snapshot files before rollback, preserving perception and DB.

## Mailbox status recovery (Core 1.2.223)

After a temporary disable/re-enable (for example during an Intelligence-only
upgrade), an already acknowledged request now reports WAITING, rather than
retaining a misleading DISABLED or previous result status. The previous result
file remains intact. A pending request reports PENDING; disabled markers take
precedence over a just-flushed result. An empty affordance set is not a failure:
it means no currently eligible work was offered by the ordinary planner.
The existing eight-second freshness and action authorization checks are unchanged.
No changes to perception protocol, database, or action capabilities.

## Ordinary action learning (Core 1.2.224)

When the perception sensor is enabled, ordinary ranked FOOD/FARM/COOK/HUNT and
WOOD probes may emit an ACTION/OUTCOME pair when a handled call has a measured
food-bar change, positive food-reserve gain or positive carried-log gain.
Independent survival eating emits the same pair when it changes the food bar.
These samples do not require goals-enabled. Mailbox-influenced calls are
excluded to avoid double reward. Progress is bounded to one (reserve gain / 12,
log gain / 16). Inventory consumption and zero-change movement are not
treated as failure or task completion. Health deltas remain in the existing
attributed IMPACT stream. One sample per action per two seconds limits volume.
This is a partial, outcome-selected sample of observed immediate effects,
not a representative probability of success or proof of causal attribution.

Pairs are indivisible in the queue, numbered together during staging, and
never split between batches; existing acknowledgement/replay rules apply.
Overflow drops the complete pair, increments dropped by two. Queue capacity
is bounded to 512 entries (one or two event rows per entry), batches to 128
rows. Report includes queued measured action pairs (not acknowledged count).
Existing Intelligence 1.1+ already parses the same perception protocol 1 and
stores forecasts. No world edits, goal policy changes, new permissions or
SQLite modifications. No arbitrary construction/mining action measurements yet.

## Optional-work director (Core 1.2.225)

After owner-approved installation, create an empty `director-enabled` marker
beside `enabled` and `goals-enabled` to delegate ordinary optional-work ordering
during healthy, settled daytime life (food >=16, health >=14, no reserve shortage).
No additional restart is needed to enable or disable this marker. Without all
three regular-file markers the existing near-tie policy remains the default.

GATHER may select an existing WOOD candidate and MAINTAIN an existing LANDSCAPE
candidate even when its original utility is more than eight points below the top.
The selected candidate rotates into the first optional rank slot; other optional
candidates rotate behind it, without changing any score or the position of any
protected candidate. Optional slots are WOOD, LANDSCAPE, RENEW, EXPAND, PEN, HERD,
ESTATE. Food, repair, workshop, construction, supply, mines and storage remain
protected, including score thresholds; EAT retains its old narrow authorization.
All existing emergency, commitment, retry, physical and world-action checks remain.
The snapshot still describes possible work, not a guarantee of work or success.

When no valid eligible request is present, the old planner (including Brain)
continues unchanged. Remove `director-enabled` to restore near-tie hints or
`goals-enabled` to disable all goal influence. Report contains Intelligence director
mode; goal-result.tsv and Intelligence feedback remain the evidence of actual
probes. Protocol 1/2 is unchanged, so Intelligence 1.2.2 remains compatible.
No Brain removal, database migration or production release is performed by this change.
