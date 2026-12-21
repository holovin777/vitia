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
