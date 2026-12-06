# Vitia

An independent, open-source VitiaCraft project: an autonomous Minecraft companion written in Java for Paper.

## v0.3.0 — Vision

One player-shaped mannequin with an admin-controlled lifecycle, a greeting on interaction, and bounded autonomous wandering. Small synchronous teleport steps simulate movement on level, full-block terrain within 12 blocks of the spawn point. The controller checks nearby blocks and loaded chunks; it does not generate terrain or edit blocks. It cannot yet jump, climb, navigate complex obstacles, or persist across restarts or unloaded chunks. It is not a real connected player. No external AI or NPC plugins are required. Bedrock/Geyser rendering is not yet verified.

Every 40 server ticks Vitia samples nearby loaded blocks (horizontal radius 5, four vertical levels) for logs and water and nearby entities (radius 8) for players and monsters. This is proximity sensing, not line-of-sight vision. If a detected monster is within 5 blocks, Vitia attempts a safe step away, still within its home radius. No combat or resource gathering yet.

### Build
Requires JDK 25 and Maven 3.9+. Targets Paper 26.1.2 build 66.

```sh
mvn clean verify
```

Copy `target/vitia-0.3.0.jar` into the Paper server's plugins directory and restart the server. Test in a separate world or back up your server first.

### Commands
- `/vitia spawn` — spawn Vitia at your current position (operator).
- `/vitia status` — show whether Vitia is currently loaded.
- `/vitia remove` — remove Vitia (operator).
- `/vitia pause` / `/vitia resume` — control wandering (operator).
- `/vitia look` — display the latest perception snapshot (operator).
- Right-click Vitia to receive a greeting.

### Roadmap
Full navigation, needs, resource gathering, inventory, crafting, persistent memory, cooperation, and optional language-model dialogue. Offline simulation and chunk loading will be designed with resource limits.

MIT licensed.
