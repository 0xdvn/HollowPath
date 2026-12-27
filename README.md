# HollowPath

Standalone multi-world procedural maze plugin for Paper, Purpur, and Leaf (**1.21 – 26.4+**), built with modern Paper API, zero NMS, and full Java + Bedrock (Geyser/Floodgate) support.

## Features

- **Dedicated World per Maze**: Built-in void chunk generator creates an isolated world for each maze preset (`mazes/<id>.yml`) without needing Multiverse.
- **Async Procedural Generation**: Supports `DFS`, `PRIMS`, and `BRAIDED` algorithms, multi-floor staircases, key levers, loot chests, and tick-budgeted block placement to maintain 20 TPS.
- **Shared & Instanced Modes**:
  - `SHARED`: All players explore the same labyrinth with scheduled auto-resets.
  - `INSTANCED`: Private maze slots per player or Co-op Party with automatic cleanup.
- **Built-in Co-op Party**: Share key progress and completion rewards across party members in instanced mazes.
- **Shifting Walls**: Periodically toggles non-critical walls while guaranteeing the maze remains solvable and never suffocating players.
- **Java & Bedrock Native UI**: Chest GUI for Java players and automatic Native Bedrock Forms (`SimpleForm` / `CustomForm`) when Floodgate is installed.
- **Modern Text & Storage**: Full MiniMessage + Hex (`<#RRGGBB>`, `&#RRGGBB`, `&a`) support and standalone async SQLite leaderboards.

## Requirements

- **Server**: Paper, Purpur, Leaf, or Folia (`1.21` – `26.4+`)
- **Java**: Java 21 or newer
- **Optional**: `Floodgate` (Native Bedrock Forms), `PlaceholderAPI`

## Installation

1. Drop `HollowPath-1.0.0.jar` into your server's `plugins/` folder.
2. Start the server to generate `config.yml`, `messages.yml`, and default presets in `plugins/HollowPath/mazes/` (`hedge.yml`, `crypt.yml`, `backrooms.yml`).
3. Run `/maze` in-game to open the menu and join a maze.

## Commands

Aliases: `/hollowpath`, `/maze`, `/hp`

| Command | Description | Permission |
| :--- | :--- | :--- |
| `/maze` | Open the Maze Selector GUI (or Native Bedrock Form) | None |
| `/maze join <id>` | Join a maze | None |
| `/maze leave` | Leave your current maze and return safely | None |
| `/maze list` | List all configured mazes and their status | None |
| `/maze top <id>` | View top 10 fastest clears for a maze | None |
| `/maze party create` | Create a co-op party | None |
| `/maze party invite <player>` | Invite an online player to your party | None |
| `/maze party accept` | Accept a pending party invite | None |
| `/maze party leave` | Leave your current party | None |
| `/maze party kick <player>` | Kick a member (leader only) | None |
| `/maze party disband` | Disband the party (leader only) | None |
| `/maze party info` | Show current party members | None |
| `/maze admin reload` | Reload configs, messages, and maze presets | `hollowpath.admin` |
| `/maze admin regenerate <id>` | Force async regeneration of a shared maze | `hollowpath.admin` |
| `/maze admin shift <id>` | Trigger a Shifting Walls cycle | `hollowpath.admin` |
| `/maze admin info <id>` | Inspect seed, world, mode, and active players | `hollowpath.admin` |

Additional permission: `hollowpath.admin.bypass` — allows admins (outside active runs) to build or fly in maze worlds.

## Placeholders (PlaceholderAPI)

| Placeholder | Description |
| :--- | :--- |
| `%hollowpath_maze%` | Current maze ID (`none` if not in a maze) |
| `%hollowpath_time%` | Current run elapsed time |
| `%hollowpath_keys%` | Keys found in the current run |
| `%hollowpath_keys_required%` | Total keys required for the current run |
| `%hollowpath_players_<id>%` | Active player count in maze `<id>` |
| `%hollowpath_best_<id>%` | Player's personal best time in maze `<id>` |
| `%hollowpath_clears_<id>%` | Player's total clears in maze `<id>` |
| `%hollowpath_top_<id>_<rank>_name%` | Player name at leaderboard rank `1`–`10` |
| `%hollowpath_top_<id>_<rank>_time%` | Best time at leaderboard rank `1`–`10` |
| `%hollowpath_top_<id>_<rank>_clears%` | Total clears at leaderboard rank `1`–`10` |

## Configuration

- `config.yml`: Global tick budget (`max-millis-per-tick`), instance slot spacing, party limits, Bedrock form toggle, and SQLite settings.
- `messages.yml`: All chat, ActionBar, BossBar, Title, and GUI text (MiniMessage + Hex supported).
- `mazes/<id>.yml`: One file per maze world. Duplicate any preset file to add a new maze theme and world, then run `/maze admin reload`.

## Building from Source

```bash
./gradlew clean build
```

The compiled JAR is output to `build/libs/HollowPath-1.0.0.jar`.
