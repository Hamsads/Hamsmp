# Hamsmp status

Snapshot of the features built so far, for picking up the work later. The dragon egg is listed
separately because it is not finished.

## Branch and build

- Repo: `Hamsads/Hamsmp`, branch `restructure`. `main` is untouched.
- Java 25, Paper 26.3. Build from the `ELO RANK` folder with `.\mvnw.cmd clean package`.
- Patches 0001 to 0032 were made with `git format-patch` and applied with `git am`.

## Config files (`plugins/Hamsmp/`)

Each feature has its own file. All are created on first start, and `/hamsmp reload` re-reads them.

- `spears.yml`: spear capacity and recharge times, excluded containers (ender chest), and the overlay
  (`overlay.enabled`, `overlay.seconds`; -1 shows the overlay for the whole cooldown).
- `shield.yml`: `shield-stuns.enabled`.
- `combat.yml`: minecart multiplier, min and lethal health, hit feedback on/off, and
  `absorption-max-hearts` (default 8).
- `mace.yml`: enchant and repair blocks, cooldown seconds, smash distance, multiplier, min and lethal health.
- `egg.yml`: dragon egg effects (not finished).

## Lunge spears

- One shared charge pool per player. Each spent charge recharges on the longest spear timer in the
  inventory, including bundles and containers. Only the ender chest is skipped by default.
- Recharge times: wooden 180s, stone 150s, copper 120s, iron 120s, golden 90s, diamond 100s, netherite 99s.
- Action bar: `Charge: x/1` in each spear's colour. Netherite fades in when taken out.
  "Next charge in" can be hidden per player with `/timer spear off`.
- Item cooldown overlay on every spear type for the configured window before the next charge.
  It is sent once, so the bar drains like the mace.
- `/hamsmp lunge reset <player>`: restores charges, dings, shows "Spear Recharged".

## Shield

- `/hamsmp shield on|off` and the `shield.yml` setting.

## Version

- `/version` and `/ver` with no argument show Paper's output.
- `/version Hamsmp` and `/ver Hamsmp` show the styled block, with blank lines before and after.

## Combat

- Minecart damage is multiplied by 0.8. The player stays at 2 hearts or more, and at 4 hearts or below
  carts deal full damage and can kill.
- Hit messages for arrows, minecarts and mace smashes: `<name> - x/y ❤ a/b ❤`. Health is red, absorption
  is yellow. Absorption max is 8 hearts.

## Maces

- Enchanting is blocked, including Mending. `/hamsmp mace refresh` strips existing enchants.
- Anvil repair with breeze rods is blocked. Renaming still works. Config: `mace.block-repair`.
- Damage is multiplied by 0.8, capped at 3 hearts, and lethal at 5 hearts or below.
- A smash (hit while falling at least 1.5 blocks) starts a 180s cooldown, held in memory only.
  During it, smashes do no damage but normal hits still work. The item shows the greyed cooldown.
- Held-mace countdown `Xm Ys` on the action bar, shown when `/timer mace on` (default off).
- On finish or `/hamsmp mace cooldown reset <player>`: "Mace Recharged" and a ding.

## Shared

- `/timer spear|mace on|off`: per player, no permission needed.
- Recharge messages and dings go through one place, so they take turns instead of overwriting each other.

## Commands

- `/hamsmp egg purge|restore <player>|glowing|invisibility <dimension> on|off` (egg not finished)
- `/hamsmp lunge reset <player>`
- `/hamsmp shield on|off`
- `/hamsmp mace block-enchants on|off|refresh|cooldown reset <player>`
- `/hamsmp reload`
- `/version`, `/ver`, `/timer`

## Not yet tested in game

Most of the mace, minecart, hit message, spear overlay, timer and alert changes made in this session.

## Dragon egg (not finished)

- The signed egg is portable and can be placed. A placed egg can't be mined and drops as the signed item if its support is removed.
- A creative duplication bug was fixed but not confirmed. Multiple falling eggs are untested.

## EloRank (in progress)

- Elo is stored per player in `plugins/Hamsmp/players/<uuid>.yml`. It starts at 0 and never goes below 0.
- Every advancement gives `elo.per-advancement` (20) once, including ones granted by command.
  Recipe unlocks and the tab roots give nothing.
- `/hamsmp elo check <player>`, `/hamsmp elo adjust <player> <amount>`, `/hamsmp elo set <player> <amount>`.
- Planned next: Easy track menu item and tree menu, Nether lock, `/tasks` special tasks, overhead elo label.

## Next: EloRank (old notes)

EloRank was a separate Gradle plugin. Its features are being ported into Hamsmp one at a time.
Nothing from it has been merged yet.
