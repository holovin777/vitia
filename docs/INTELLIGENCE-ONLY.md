# Core 1.2.227 — Brain Removal

For Core 1.2.228 execution and feedback semantics, see [physical capabilities](PHYSICAL-CAPABILITIES.md). The following describes the 1.2.227 baseline.
This is an experimental mode for an established settlement. Test with a private copy first. A new world can stall because Intelligence 1.2.4 cannot yet request settlement construction. Legacy mode remains the default.

## Operation and rollback

1. Preserve the entire private Vitia data directory, including the brains selection and JARs, YAML, bridge files and counters. Back up the Intelligence SQLite database consistently. Keep the existing profile and RETAIN policy. Do not initialize a new profile, reset learning or copy secret base data into the bridge.
2. Run one separately supervised Intelligence process with the existing Java 25 command `java -jar vitia-intelligence-1.2.4.jar bridge-watch PRIVATE_DB PROFILE PRIVATE_BRIDGE 2`. PRIVATE_BRIDGE is the same local plugins/Vitia/intelligence directory used by Core. Keep it private to the two processes. The owner must opt in using regular marker files named `enabled`, `goals-enabled` and `director-enabled` there.
3. At an approved Core startup supply the JVM option `-Dvitia.intelligenceOnly=true` before `-jar`. Core checks the property at enable time. Missing markers, invalid orders or loss of the watcher leave ordinary work waiting. A previously accepted request can remain valid until its 15-second expiry. Emergency responses remain local.
4. To update Intelligence independently, stop only the watcher, replace its JAR with a compatible build and start it with the same arguments. Core polls each second. After a Minecraft restart the mailbox resumes from the existing acknowledgement and result cursor. Keep both sides' files together. Never run two writers. No in-process JAR reload or automatic binary download occurs.
5. For rollback omit the JVM option at the next approved startup. Brain 1.3.2 and its selection remain untouched. Remove the director and goals markers for legacy operation without external hints. Core 1.2.226 can read the same formats.

## Dependency audit

- VitiaPlugin skips BrainHost initialization, staging, polling and commits. Brain commands report the disabled state. LifePlanner rejects attachment and bypasses ranking, near-tie offsets and project ranking. Brain API classes, packaging, BrainWorkPlan.DEFAULT and BrainDecisions.DEFAULT remain for compatibility and physical controller parameters.
- GoalInbox and PerceptionOutbox reuse the existing asynchronous protocol. Only intent names are added to the available work snapshot. No new location, private ledger, player identity or report fields enter the bridge. Core checks local eligibility again before execution.
- WanderController delegates EAT to meal retrieval, farming or foraging, GATHER to queued woodwork, MAINTAIN to bounded landscaping and EXPLORE to verified dry frontier navigation. HANDLED can mean an approach. Check measured food, reserve and log deltas or survey arrivals before inferring progress.
- Core retains perception, inventory, physics, navigation, immediate defense, hunger, emergency shelter, mine exits, rescue and returns. Existing private refuge and committed cache routines, maritime transit, night shelter repair and passive pickup still run locally. Classes such as MineBrain and FarmingBrain are Core controllers. They do not load a policy JAR.
- No equivalent orders yet cover construction, new mining shifts, raids, logistics, herd management or long expeditions. Ordinary local scheduling for these is bypassed. The mailbox cannot represent the full legacy project queue. Existing saved work, experience and world memory stay in place for rollback. SQLite retains learned associations, traits and Intelligence history. There is no conversion of Brain parameters into learned traits or persistence of every in-flight movement. A crash between an action and asynchronous result publication can replay a still-fresh request.

## Staging checks

Inspect Intelligence director, Goal mailbox, Available goal groups, Transport, Last batch sequence, Acknowledged sequence, Survey arrivals and Survey interrupted. Compare fresh session counters separately from durable state. Stop and restart the watcher, then restart a test server while retaining all files. Verify a fresh cursor advances, acknowledged orders stay closed, survival preempts work and the private ledger stays local. These live checks remain pending.
