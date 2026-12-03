# Pride Ragdolls - NOTICE

Copyright 2026 crunkazcanbe. Licensed under the Apache License 2.0 (see LICENSE).
Made with AI (Claude Opus 5.5), directed by Josie.

## Credits / inspiration
- **Sable: Ragdolls** (Modrinth `sable-ragdolls`, Apache-2.0) - the idea and feel we aimed for
  (players and mobs tumbling, Create fans blowing you away). Sable Ragdolls runs on the Sable physics
  engine, which does not exist for 1.12.2, so Pride Ragdolls is a fresh implementation: our own verlet
  points + distance constraints + cone joint limits + block collisions. No Sable Ragdolls code is included.
- **Ragdoll Reactions** (Apache-2.0) and **Ragdoll mob corpses** (MIT) - looked at as references for
  triggers (death corpses, knockback); no code included.
- **Create Legacy+** (our 1.12.2 Create port) - Encased Fan streams are read by reflection
  (`TileEntityEncasedFan#getSpeed`, `range`); the push follows the fan's own formula. No Create code included.
