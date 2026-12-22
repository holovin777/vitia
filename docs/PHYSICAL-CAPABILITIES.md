# Core 1.2.229 physical capabilities

## Why a healthy body could wait

In 1.2.227, a settled daytime body with health 20, hunger 17, reserve 45 and
22 occupied slots could lose all four offers simultaneously. EAT required
hunger above 8 and at most 12. EXPLORE required 60 carried nutrition.
MAINTAIN required 65 and was limited to landscaping. GATHER looked at the
tree work queue. The Intelligence-only branch returned before legacy code
could turn observations into physical jobs. Neither the number of remembered
resources nor the number of ripe plants establishes a legal work stand.

The new branch checks actual controllers without running BrainHost or
LifePlanner.rank. An expired idle return may release near home with a safe
reversible exit and no active mine return. The dry recovery timer ignores
ordinary waiting on connected ground near or above settlement level.
Falling, threats, water, burial, verified trap escape, curfew, mine exits,
committed supply returns and emergency feeding retain priority.

## Intelligence 1.2.5 contract

The existing enabled, goals-enabled and director-enabled markers, 8-second
affordance freshness, acknowledgement fence, 15-second request lifetime
and result versions remain unchanged. Core never sends a new intent to
this reader. A short-lived request can span multiple movement or work ticks.
The body checks authorization again before continuing. A failed controller
probe returns PROBED. Expired work cannot claim a later result.

| Intent | Physical evidence and completion |
| --- | --- |
| EAT | Above critical hunger and with health 14+, replenish carried nutrition below 60 regardless of current satiety. Look for an owned ready-food withdrawal, reachable bread recipe or harvest. A blocked owned pantry may offer a bounded access inspection/repair under the same authorization. Only an actual carried nutrition increase counts as handled. |
| GATHER | Check loaded observations and queued trees against a reversible stand, tool reach, visibility and protected areas. Require a real cut and positive carried log delta. |
| MAINTAIN | Use an owned chest for permitted surplus at 22+ slots or travel food below 60. Otherwise harvest a reachable ripe crop below the food target or perform a verified grading job with reserve 65+. Require a transfer, harvest or terrain edit. |
| EXPLORE | Search at most 40 nodes per AI tick, 1,600 cells total and 24 steps within 32 blocks of the settlement. Require the existing daylight, nutrition, weather and danger gates. Confirm arrival on a previously unvisited dry cell. |

The survey checks the whole route before departure and rechecks edges while
walking. Only actual outbound arrivals add return steps. After arrival or
interruption Core retraces them. Changed geometry hands control to homeward
recovery. Survey arrival and completed return are distinct counters.
Exhausting the wider search still permits local offers. There is no unlimited
roaming or guarantee of a fresh frontier.

In 1.2.229, EAT includes reserve replenishment and MAINTAIN can harvest or transfer below 30 carried nutrition. The body no longer requires hunger at most 12 for a verified Intelligence-only EAT; legacy hints retain their original hunger window. Stock access repair is an attempt, not proof of a path. An inaccessible or changed source may still fail, triggering a bounded retry delay. A wheat harvest may be useful preparation but does not count as a nutrition gain until bread is actually crafted.

MAINTAIN does not grant food or wood project credit in Intelligence 1.2.5.
A pantry withdrawal changes carried reserve without producing food. A new
Intelligence contract would need to distinguish production from transfers
before learning new rewards. Ordinary resource memories, mine and tree
journals, private base files and inventory formats remain unchanged.

## Diagnostics and optional discovery protocol

Inspect Physical capabilities, Available goal groups, Goal mailbox,
Directed logs/harvests/items transferred/terrain edits/survey returns this
session, Survey arrivals and Survey interrupted. Compare session counters
with actual changes in stock and the world. Reserve provisioning distinguishes an owned food source with a verified stand from an offered access inspection or an unavailable route. The physical snapshot records
a blocking reason per capability, including active safety or movement
ownership. During a search, SEARCHING is transient. Local probes are
refreshed after movement, inventory revision or 40 AI ticks. A cached stand
can still become invalid before execution.

With the optional regular file capabilities-v2-enabled in the private
bridge directory, the asynchronous writer also replaces capabilities-v2.tsv
atomically. The five tab-separated ASCII fields on one newline-terminated
line are VITIA-CAPABILITIES, 2, sample Unix milliseconds, the exact v1
offer list or dash, and comma-separated NAME=REASON pairs. Reject future
timestamps and samples aged eight seconds or more. Ignore unknown reasons
and unsupported versions. Never infer authorization from a diagnostic.
There are no coordinates, identities, paths or private base identifiers.

FARMING and STORAGE describe verified suboperations of MAINTAIN. MINING
checks preparation demand, BUILDING checks outstanding shelter work,
CRAFTING checks controller availability and equipment demand, and TRANSPORT
indicates whether a verified survey route exists. NEEDS_CONTRACT means the
physical controller or route exists without a standalone dispatch contract.
No new verbs are accepted. Future independent commands need negotiation,
typed parameters, validation, interruption and measured result definitions
in both repositories.

## Upgrade and verification

Installing the Core JAR requires an approved Paper restart. Keep the existing
Intelligence-only JVM property, private directory, profile and SQLite
database. No change to Intelligence 1.2.5 is required. Later Intelligence
updates can change learning, preferences, goal selection and cooldowns, or
read the advisory snapshot, by restarting only its watcher. New physical
controllers or command handlers require a Core upgrade and restart.

Before deployment, verify a private staging world with reachable and blocked
trees, full and unowned chests, ripe plots, a changed return edge, dusk and
threat preemption. Automated checks cover policy, mailbox and graph behavior.
They do not simulate Paper physics, world edits or the production terrain.


### Mining contract (Core 1.2.230)

When a verified mine and safe preparation window exist, MINE is offered in Intelligence-only mode. A 180-second lease bounds work; schema 3 result carries actual mined-block delta (no reward for walking). Existing safety and return routes remain authoritative.
