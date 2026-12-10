# DragSimQol

> **English** | [日本語](readme_jp.md)

A client-side Fabric mod for **Minecraft 26.1.2** bundling mining and combat automation, staff/anomaly alerts, and visual QoL utilities for DragSim. No server-side installation is required.

## Requirements

- **Minecraft**: 26.1.2
- **Fabric Loader**: 0.19.5+
- **Fabric API**: `0.155.3+26.1.2`
- **Java**: 25

## Features

### Zealot Bot (Dragon's Nest & Bruiser Hideout)

Cluster-aware Zealot farming bot supporting both right-click ability weapons and left-click Shortbows, using vanilla key inputs only (no raw packets).

- **Toggle**: `G` key, or `/zealot start` / `/zealot stop` (`/zealot status` for live status)
- **Weapon Modes (`Auto` / `Ability (FoT)` / `Death Bow`)**:
  - **Auto** detects Death Bow / Shortbow automatically from the configured weapon slot's name and lore.
  - **Ability (FoT)**: Humanized short right-click holds reading `Cooldown` and `Mana Cost` from item lore, 3-target bounce cluster scoring, and optional **Melee Weave** during cooldown.
  - **Death Bow (Shortbow)**: Left-click instant arrow firing (`0` mana, never draws vanilla bow), exact Minecraft arrow ballistics (`v0 = 3.0 b/t`, gravity & air drag) with moving-target velocity lead, curved parabolic LOS checks, distance-scaled hitbox aim tolerances, 8-bounce (9-mob) cluster scoring, and 2-shot soft target cycling to minimize ping-delay overkill.
- **Targets**: Toggle `Zealot`, `Zealot Bruiser`, and high-priority `Special Zealot` independently.
- **3D Pathfinding & Teleporting**:
  - Terrain-aware 3D A* pathfinding with width-aware string-pulling, wall/cliff/water clearance margins, Jump-Boost-aware landing checks, and latched mid-air water braking.
  - Corridor-verified **AOTE / AOTV** auto-warping with randomized human-like burst timing and live action-bar mana reserve checks.
  - **2-Stage Water Escape**: Automatically breaks out from under rock overhangs, warps vertically out of deep pools, and warps horizontally onto verified dry inland ground.
  - Catmull-Rom 3D holographic path ribbon & warp arc visualizer (toggleable).
- **Commands**: `/zealot mode auto|ability|deathbow`, `/zealot slot <1-9>`, `/zealot warpslot <1-9>`, `/zealot warp on|off`, `/zealot bruiser on|off`, `/zealot melee on|off`, `/zealot bowrange <m>`, `/zealot path on|off`, `/zealot roam on|off`, `/zealot range <m>`, `/zealot speed <dps>`.

### Mining Bot (Stationary Mining)

Automatically mines nearby target blocks within vanilla reach while standing in place.
Supported targets: `Obsidian`, `Crying Obsidian`, `Large Amethyst Bud` (downward, non-waterlogged only), and `Amethyst Block`.

- **Toggle**: `J` key, or `/miningbot start` / `/miningbot stop` (`/obsidian` alias also supported)
- Only activates when a target block is loaded, visible, unobstructed, and within vanilla reach.
- Smooth minimum-jerk rotation curves, configurable **Aim Drift** and **Hand Tremor**, and mouse sensitivity quantization.
- Automated drill ability usage and drill fuel refilling, plus a compact mining efficiency HUD.

### Route Walker (Loop Mining)

Follows a saved waypoint loop while mining End Stone along the route.

- **Toggle**: `H` key
- **Route Editor**: Configurable in the GUI or via `/mining route add|remove|clear|list|show` (`/routewalker` alias also supported).
- Supports Auto Turn and WASD-Only movement modes, route deviation checking, and in-world route rendering.

### Combat Utilities

- **Auto Clicker**: When enabled in the GUI, holding left-click clicks at a randomized CPS between Min and Max through vanilla input paths (no raw packets). Optionally pauses while targeting blocks (`Break Blocks`) and automatically pauses while any macro is active.
- **Bonemerang Throw**: Single hotkey throws every Bonemerang in the hotbar left-to-right at a configurable tick interval and returns to a chosen slot.

### Alerts & Safety

Notifies you of unexpected events during macro sessions via desktop notifications, red screen flashes, and in-game toasts:

- Nearby players, chat name mentions, and direct messages
- Staff check messages and server-opened GUIs
- Server-forced teleports (excluding macro's own bounded AOTE/AOTV warps), view rotations, hotbar slot/held-item swaps, and damageless knockback
- Nearby entity spawns (`/spawnlog`), nearby block changes, harmful effects, damage taken, and world changes

### Visuals & QoL

- **Modern Zealot ESP** (`Off` / `Modern` / `Minimal`): Smoothly interpolated 3D wireframes with compact glass-pill HP/distance tags.
- **Dragon Spawn Timer**: Countdown overlay triggered from altar frames and spawn events.
- **Mining Spot Waypoints** and **Target Block Highlight**.
- **Fullbright**, **Block Hit/Break Particle Suppression**, and **Stop Inertia** (smooth camera ease-out on manual stop).
- Client-only **Cape** and **China Hat** cosmetics.
- **Recording / Stealth Mode**: Completely hides all mod visuals (HUD, ESP, path ribbon, toasts, chat feedback, highlights) while macros and alerts keep running silently.

## Controls

| Action | Default Key |
| --- | --- |
| Zealot Bot ON/OFF | `G` |
| Route Walker ON/OFF | `H` |
| Mining Bot ON/OFF | `J` |
| Open Settings GUI | Unbound (or `/zealotgui`) |
| Recording Mode ON/OFF | Unbound |
| Bonemerang Throw | Unbound |

All keybindings can be customized under Minecraft **Controls → DragSim Macro**.
All settings are editable in the GUI and saved automatically to `config/dragsimmacro*.json`.

## Building

Requires **JDK 25**.

```bash
./gradlew build       # Builds the mod jar in build/libs/
./gradlew test        # Runs the JUnit 5 test suite
./gradlew runClient   # Launches a development Minecraft client
```

Place the built jar in `.minecraft/mods/` alongside **Fabric API**.

## License

Released under [CC0 1.0](LICENSE). See [NOTICE.md](NOTICE.md) for bundled font and third-party attribution details.
