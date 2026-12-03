# Pride Ragdolls for 1.12.2 — PREVIEW

**Ragdoll physics for Minecraft 1.12.2** (Forge or Cleanroom). Players and mobs tumble: corpses fall over
realistically, big hits and explosions knock you off your feet (then you get back up), long falls flail — and
**Create Legacy+ Encased Fans blow you away** when you stand in a fast air stream.

> **PREVIEW / beta.** Play-tested, but expect bugs. Please **[report them here](../../issues/new?template=bug_report.md)**.

![Blown away by a 256 RPM fan](docs/images/f05.png)

## Features
- **Our own light limb physics:** verlet points, distance constraints, cone joint limits and block collisions with
  bounce and friction. The torso is a rigid box; every limb (head, arms, legs, modded parts) swings from its pivot.
- **Works for any mob with a normal model** — bipeds, quadrupeds, spiders and most modded mobs. The mob's own
  renderer builds the pose, so scale and custom rotations match.
- **Triggers:** death (corpse lingers 12 s, then fades), strong knockback (sprint hit / Knockback I+), explosions,
  falls over 5 blocks, sudden pushes (trains, vehicles, modded knockback), Create Legacy+ Encased Fans at ≥ 96 RPM,
  the `/ragdoll` command and the **Ragdoll yourself** key (J).
- **Armor stays on** (vanilla + Forge custom armor models, leather dye).
- **First person:** the camera rides your tumbling head. Third person: watch yourself fly.
- **Server-authoritative:** the server decides who ragdolls and tells clients; tumbling mobs can't walk.
- **Fast:** max-ragdoll cap, distance culling, settled corpses sleep, no allocation in the physics/render loop
  (tested with 20 live ragdolls + 20 corpses at the 120 fps cap).

## Screenshots
| | |
|---|---|
| ![Mobs in a fan stream](docs/images/m06.png) | ![TNT knock-down](docs/images/e13.png) |
| ![Armored corpses](docs/images/armor_corpses.png) | ![Knockback II hit](docs/images/knockback.png) |
| ![20 ragdolls alive](docs/images/twenty_alive.png) | |

## Commands & keys
- `/ragdoll [targets] [seconds] [power]` (op) — e.g. `/ragdoll @e[type=zombie,r=10] 5 1`
- Key **J** (Controls → Pride Ragdolls): ragdoll yourself (once per second).

## Requirements
- Minecraft **1.12.2** with **Forge 14.23.5.2860+** or **[Cleanroom](https://github.com/CleanroomMC/Cleanroom)**
- Standalone — no other mods needed, no block ids used.
- Optional: Create Legacy+ (our unofficial Create port, published separately) for fan airflow (read by reflection).

## Config
`config/prideragdolls.cfg` (also in-game Mod Options): master switch, players / mobs, death corpses + linger time,
knockback / impulse / fall thresholds, knock-down time, fan airflow (min RPM, push boost, lift), max ragdolls (32),
cull distance (64 blocks), first-person head camera, bounce, friction, entity blacklist.

## Known issues
- Joints are cones (no knees/elbows: 1.12 models have one box per limb); limbs don't collide with each other.
- Mobs with GeckoLib / custom renderers are not ragdolled (they render normally).
- Held items, capes and elytra are hidden while ragdolled.
- A burning mob's fire overlay stays upright over its hitbox (vanilla draws it, not the model).
- Not yet tested on a dedicated multiplayer server or inside a big modpack.

## Please report bugs!
Found something broken? **[Open an issue](../../issues/new?template=bug_report.md)** with your `logs/latest.log`
and mod list. Every report helps.

## Credits & license
- Our own code, **Apache-2.0** (see `LICENSE`, `NOTICE.md`).
- Inspired by **[Sable: Ragdolls](https://modrinth.com/mod/sable-ragdolls)** (Apache-2.0) — the idea and feel we
  aimed for. Sable's physics engine doesn't exist on 1.12.2, so this is a fresh implementation; **no Sable code is
  included**. Ragdoll Reactions (Apache-2.0) and Ragdoll mob corpses (MIT) were looked at as references only.
- Made with AI (Claude Opus 5.5), directed by Josie. Built with Claude Code and Blockbench.
