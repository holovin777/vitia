# Vitia

An independent, open-source VitiaCraft project: an autonomous Minecraft companion written in Java for Paper.

## v0.1.0 — The Birth

Initial prototype: one player-shaped mannequin with an admin-controlled lifecycle and a greeting on interaction. It is not yet a real connected player, does not navigate, and does not persist across restarts or unloaded chunks. No external AI or NPC plugins are required. Bedrock/Geyser rendering is not yet verified.

### Build
Requires JDK 25 and Maven 3.9+. Targets Paper 26.1.2 build 66.

```sh
mvn clean verify
```

Copy `target/vitia-0.1.0.jar` into the Paper server's plugins directory and restart the server. Test in a separate world or back up your server first.

### Commands
- `/vitia spawn` — spawn Vitia at your current position (operator).
- `/vitia status` — show whether Vitia is currently loaded.
- `/vitia remove` — remove Vitia (operator).
- Right-click Vitia to receive a greeting.

### Roadmap
Navigation, needs, resource gathering, inventory, crafting, persistent memory, cooperation, and optional language-model dialogue. Offline simulation and chunk loading will be designed with resource limits.

MIT licensed.
