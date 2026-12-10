<div align="center">

<img src="docs/assets/social-preview.png" alt="DragSimQol — Fabric Client Mod for Minecraft 26.1.2" width="100%" />

# DragSimQol

**Fabric 26.1.2 Client QoL & Automation Mod for DragSim**

[![CI](https://img.shields.io/github/actions/workflow/status/gurenchang/DragSimQol/build.yml?branch=main&style=for-the-badge&logo=githubactions&logoColor=white&label=Build)](https://github.com/gurenchang/DragSimQol/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/gurenchang/DragSimQol?style=for-the-badge&color=8b5cf6&label=Release)](https://github.com/gurenchang/DragSimQol/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/gurenchang/DragSimQol/total?style=for-the-badge&color=38bdf8&label=Downloads)](https://github.com/gurenchang/DragSimQol/releases)
[![Minecraft](https://img.shields.io/badge/Minecraft-26.1.2-22c55e?style=for-the-badge)](https://fabricmc.net/)
[![Fabric](https://img.shields.io/badge/Fabric-0.19.5+-dbd0b4?style=for-the-badge)](https://fabricmc.net/)
[![License](https://img.shields.io/github/license/gurenchang/DragSimQol?style=for-the-badge&color=64748b)](LICENSE)

**English** | [日本語](readme_jp.md)

</div>

---

A client-side Fabric mod for **Minecraft 26.1.2** bundling mining and combat automation, staff/anomaly alerts, 3D pathfinding visualization, modern ESP, and QoL utilities for DragSim. No server-side installation is required, and all actions run strictly through vanilla input paths (zero raw packet injection).

## Quick Install

1. Install **Fabric Loader `0.19.5+`** for **Minecraft 26.1.2** and [**Fabric API**](https://modrinth.com/mod/fabric-api) (`0.155.3+26.1.2`).
2. Download the latest `DragSimQol-<version>.jar` from [**GitHub Releases**](https://github.com/gurenchang/DragSimQol/releases/latest).
3. Drop both jars into your `.minecraft/mods/` folder and launch Minecraft (requires **Java 25**).
4. Open the in-game settings menu via `/zealotgui` (or bind a key under **Controls → DragSim Macro**).

## Features

### Zealot Bot (Dragon's Nest & Bruiser Hideout)

Replay-tuned, cluster-aware Zealot & Zealot Bruiser farming bot using vanilla key inputs only.

- **Toggle**: `G` key, or `/zealot start` / `/zealot stop` (`/zealot status` for live status)
- **Weapon Modes (`Auto` / `Ability (FoT)` / `Death Bow`)**:
  - **Auto**: Automatically detects Death Bow / Shortbow from the Weapon Slot's item name and lore.
  - **Ability (FoT)**: Humanized short right-click holds reading `Cooldown` and `Mana Cost` from item lore, 3-target bounce cluster scoring, and optional **Melee Weave** during cooldown.
  - **Death Bow (Shortbow)**: Left-click instant arrow firing (`0` mana, never draws vanilla bow), exact Minecraft arrow ballistics (`v0 = 3.0 b/t`, gravity `0.05`, drag `0.99`) with moving-target velocity lead, curved parabolic LOS checks, distance-scaled Enderman hitbox tolerances, 8-bounce (9-mob) cluster scoring, and 2-shot soft target cycling to eliminate ping-delay overkill.
- **Targets**: Independently toggle `Zealot`, `Zealot Bruiser`, and priority `Special Zealot`.
- **3D Pathfinding, Warping & Water Rescue**:
  - Terrain-aware **3D A\*** pathfinding with shoulder-width string-pulling, wall/cliff/water clearance margins, Jump-Boost-aware apex landing guards, and latched mid-air water braking.
  - Corridor-verified **AOTE / AOTV** auto-warping with randomized burst timing and live action-bar mana reserve checks.
  - **2-Stage Water Escape**: Breaks out from under rock overhangs while holding the warp slot, warps vertically out of deep pools, and warps horizontally onto randomized verified dry inland ground.
  - **3D Holographic Path Visualizer**: Catmull-Rom floor ribbon, gliding directional chevrons, step-up rings, and parabolic warp trajectory arcs.
- **Humanized Inputs**: Minimum-jerk S-curve aiming + hand tremor + mouse sensitivity steps, `toggleSprint`-safe sprint handling, 2–5 tick jump holds, and WASD hysteresis.

### Mining Bot (Stationary Mining)

Automatically mines nearby target blocks within vanilla reach while standing in place.
Supported targets: `Obsidian`, `Crying Obsidian`, `Large Amethyst Bud` (downward, non-waterlogged only), and `Amethyst Block`.

- **Toggle**: `J` key, or `/miningbot start` / `/miningbot stop` (`/obsidian` alias supported)
- Only activates when a target block is loaded, visible, unobstructed, and within vanilla reach.
- Smooth minimum-jerk rotation curves, configurable **Aim Drift** and **Hand Tremor**, and mouse sensitivity quantization.
- Automated drill ability activation, drill fuel refilling, and compact mining efficiency HUD.

### Route Walker (Loop Mining)

Follows a saved waypoint loop while mining End Stone along the route.

- **Toggle**: `H` key
- **Route Editor**: Configurable in the GUI or via `/mining route add|remove|clear|list|show` (`/routewalker` alias supported).
- Supports **Auto Turn** and **WASD Only** movement modes, route deviation checking, `toggleSprint`-safe movement, and 3D route rendering.

### Combat Utilities

- **Auto Clicker**: Randomized CPS between Min and Max while holding left-click (vanilla input path only). Supports `Break Blocks` pause and automatically yields while any macro is active.
- **Bonemerang Throw**: Single hotkey cycles through every Bonemerang in the hotbar left-to-right at a configurable tick interval and returns to your chosen slot.

### Alerts & Safety

Notifies you of unexpected events during macro sessions via desktop notifications, red screen flashes, and in-game toasts:

- Nearby players, chat name mentions, and direct messages
- Staff check messages and server-opened GUIs
- Server-forced teleports (excluding the macro's own bounded AOTE/AOTV warps), view rotations, hotbar slot/held-item swaps, and damageless knockback
- Nearby entity spawns (`/spawnlog`), nearby block changes, harmful effects, damage taken, and world changes

### Visuals & QoL

- **Modern Zealot ESP** (`Off` / `Modern` / `Minimal`): Smoothly interpolated 3D wireframes with glass-pill HP & distance tags.
- **Dragon Spawn Timer**: Countdown overlay synced to altar frames and spawn events.
- **Mining Spot Waypoints** and **Target Block Highlight**.
- **Fullbright**, **Block Hit/Break Particle Suppression**, and **Stop Inertia** (smooth camera ease-out on manual stop).
- Client-only **Cape** and **China Hat** cosmetics.
- **Recording / Stealth Mode**: Completely hides all mod visuals (HUD, ESP, path ribbon, toasts, chat feedback, highlights) while macros and alerts keep running silently.

## Controls & Commands

| Action | Default Key | Command |
| --- | --- | --- |
| Zealot Bot ON/OFF | `G` | `/zealot start` · `/zealot stop` · `/zealot status` |
| Route Walker ON/OFF | `H` | `/mining route ...` · `/routewalker ...` |
| Mining Bot ON/OFF | `J` | `/miningbot start` · `/miningbot stop` |
| Open Settings GUI | Unbound | `/zealotgui` |
| Recording Mode ON/OFF | Unbound | — |
| Bonemerang Throw | Unbound | — |
| Spawn Log | — | `/spawnlog` |

<details>
<summary><b>All <code>/zealot</code> subcommands</b></summary>

- `/zealot mode auto|ability|deathbow` — Switch weapon mode
- `/zealot slot <1-9>` — Set main weapon hotbar slot
- `/zealot warpslot <1-9>` — Set teleport sword hotbar slot
- `/zealot warp on|off` — Toggle AOTE/AOTV auto-warping
- `/zealot bruiser on|off` — Toggle Zealot Bruiser targeting
- `/zealot melee on|off` — Toggle Melee Weave (Ability mode)
- `/zealot bowrange <12-48>` — Set Death Bow snipe range
- `/zealot path on|off` — Toggle 3D holographic path visualizer
- `/zealot roam on|off` — Toggle arena patrol roaming
- `/zealot range <20-80>` — Set target scan range
- `/zealot speed <80-540>` — Set reference camera turn speed (deg/s)

</details>

All keybindings can be customized under **Controls → DragSim Macro**. Settings save automatically to `config/dragsimmacro*.json`.

## Building from Source

Requires **JDK 25**.

```bash
./gradlew build       # Builds DragSimQol-<version>.jar in build/libs/ and runs all 339 unit tests
./gradlew test        # Runs the JUnit 5 test suite
./gradlew runClient   # Launches a development Minecraft client
```

## License

Released under [CC0 1.0](LICENSE). See [NOTICE.md](NOTICE.md) for bundled font and third-party attribution details.
