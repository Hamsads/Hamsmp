# Hamsmp

Hamsmp is a Minecraft Java Edition plugin by **Hamsads** for Paper **26.3**. It targets Paper build **262** and Java **25**.

## Install

1. Stop Paper, replace the previous Hamsmp JAR in `plugins` with `dist/Hamsmp-1.1.0.jar`, and start the server.
2. Run `/version Hamsmp` to see the plugin version and author. Plain `/version` still shows the Minecraft and server version.

   ```text
   Hamsmp VERSION: 1.1.0
   Welcome to the official Hamsmp Plugin!
   Author(s): Hamsads
   ```

3. Edit `plugins/Hamsmp/spears.yml` for spear capacities and recharge times, `egg.yml` for dimension effects and the egg’s void recovery location, `shield.yml` for shield stuns, and `combat.yml` for minecart damage and hit feedback. Restart Paper after editing the file. The admin commands below apply immediately and save their changes. Use `/version Hamsmp` for the plugin description and Discord invite, and `/bukkit:version` for the server's own version.

## Combat

A shield blocks the disabling blow. A follow-up that strikes the player directly can deal damage and apply normal knockback, even in the same tick. The shield still goes on its usual cooldown.

All Lunge-enchanted spears draw from one charge pool per player. The first enchanted spear a player holds starts full. Each successful Lunge spends one charge at any enchantment level, including an attribute-swapped Lunge. An empty charge pool plays the villager refusal sound when the player attempts to Lunge.

The action bar is green at full capacity, orange when at least one charge is available below capacity, and red at zero. It shows the current count, capacity, and, while below capacity, the time until the next charge. The player hears a short ding each time a charge returns, even with no spear in hand.

| Spear | Charges | Time per charge |
| --- | ---: | ---: |
| Wooden | 1 | 180 seconds |
| Stone | 1 | 150 seconds |
| Copper | 1 | 120 seconds |
| Iron | 1 | 120 seconds |
| Golden | 1 | 90 seconds |
| Diamond | 1 | 100 seconds |
| Netherite | 1 | 99 seconds |

Recovery runs one charge at a time while the player is online. Each spent charge uses the longest recharge time among every Lunge spear the player carries, including spears inside containers such as bundles. Carrying a faster spear therefore can't shorten the recharge. Shulker boxes are skipped by default, and you can change which containers are skipped with `spears.excluded-containers` in `spears.yml`. Ender chest storage is never checked, because it isn't part of the inventory. The timer runs only while the player is online. Storing or trading a spear leaves the cooldown with the player. Logging out or stopping the server pauses it. `/hamsmp lunge reset <player>` clears a player's Lunge charges and timers, so the next Lunge spear they hold starts full. Shield stuns can be turned on or off with `enabled` in `shield.yml` or with `/hamsmp shield on` and `/hamsmp shield off`. After editing a config file by hand, run `/hamsmp reload` to apply the changes without restarting.

Switching to a spear with a smaller capacity caps the available balance at that spear’s maximum. Switching to a larger spear opens empty slots. These examples only apply if you raise a capacity in `config.yml`, since every spear defaults to one charge. For example, with netherite capacity set to 3, after spending the only wooden charge, switching to netherite shows `0/3`. The first charge returns when the original wooden timer finishes. Additional empty slots fill one by one at the netherite rate.

On upgrade from 1.0.0, each player starts with a fresh shared pool. Old per-item timers are ignored because they record the spear's identity but have no player owner.

## Dragon egg

In survival, right-click the dragon egg block to collect it as an item. Once collected, the egg stays portable. A carrier can drop it, pass it to another player or log out with it. Death follows the world's inventory rules.

On an existing server, Hamsmp adopts the first individual egg it finds in an online player's inventory or as a loaded drop. Only that egg grants the holder effects. Hamsmp preserves any additional ordinary eggs already present. A stack of several eggs must be split before an individual egg can be adopted.

Carrying the egg in the hotbar, main inventory or offhand grants its effects. Invisibility starts enabled in all three dimension types. Glowing starts enabled in the Nether and End. Operators and players with `hamsmp.admin` can change either effect using the following commands.

```text
/hamsmp egg glowing overworld on
/hamsmp egg invisibility nether off
```

The command accepts `invisibility` or `glowing`, then `overworld`, `nether` or `end`, followed by `on` or `off`.

For the holder’s own beneficial splash potions, a direct splash changes a 3:00 effect to 8:00 and a 1:30 effect to 3:00. A glancing splash gives a shorter duration, down to the original 3:00 or 1:30. Nearby players get the usual splash effect. Hover over an eligible potion in the holder’s inventory to see its personal duration.

The egg can move between player inventory slots and can be dropped for another player. It cannot be packed into storage or collected by a hopper. The signed egg can be placed as a block. Breaking the placed egg, in either game mode, returns it to whoever breaks it. Admins can run `/hamsmp egg purge` to delete every egg, or `/hamsmp egg restore <player>` to delete every egg and give one to that player. Void recovery defaults to the primary Overworld spawn. To set a destination, set `dragon-egg.recovery.world` to the loaded world name, set `use-world-spawn` to `false`, and set `x`, `y` and `z` to a safe landing position in that world. The `void-depth` setting controls how far below the world's minimum build height the egg can fall before recovery. If the server removes the egg in the void first, it returns at that point.

## Configuration

Each feature has its own file in `plugins/Hamsmp`, created on first start:

- `spears.yml`: Lunge capacities, recharge times, and excluded containers.
- `egg.yml`: dragon egg effects by dimension, and where a void-fallen egg returns.
- `shield.yml`: shield stuns on or off.
- `combat.yml`: minecart damage limits and hit feedback.
- `mace.yml`: mace enchanting block, cooldown, and damage limits.

Run `/hamsmp reload` after editing a file by hand.

## Combat

**Minecarts.** Minecart damage is multiplied by `combat.minecart.multiplier` (0.8 by default) and capped so the player stays at or above `min-health` (4.0, two hearts, by default). At or below `lethal-at-health` (8.0, four hearts, by default), minecarts deal full damage and can kill. The rider of a minecart counts as the attacker. A player who hits someone with an arrow or minecart sees the victim's remaining health in their chat only.

**Maces.** When `mace.block-enchants` is on, maces can't be enchanted at an enchanting table or anvil (this includes Mending). When `mace.block-repair` is on, breeze rods and other repair items can't repair maces at an anvil. Renaming still works. `/hamsmp mace refresh` strips enchantments from maces held by online players and from dropped items in loaded worlds. Mace damage is capped so the player stays at or above `min-health` (6.0, three hearts). At or below `lethal-at-health` (10.0, five hearts), maces deal full damage and can kill. After a mace smash (a hit while falling at least `smash-fall-distance`, 1.5 blocks by default), the mace is on cooldown for `cooldown-seconds` (180 by default). The held mace shows the time left on the action bar as `Xm Ys` and is greyed out in the inventory, and a ding sounds when it is ready. During the cooldown, smash hits do no damage. Normal hits still work and do not start the cooldown. A mace hit shows the victim's remaining health in the attacker's chat, like arrows and minecarts. `/hamsmp mace cooldown reset <player>` clears a player's cooldown and rings the ding. Players can run `/timer spear on|off` and `/timer mace on|off` to show or hide their own action bar timers. The spear timer is on by default and the mace timer is off by default. Cooldowns are not saved, so a restart clears them.

## Build from source

Install JDK 25, open a terminal in `ELO RANK` and run `./mvnw clean package`. On Windows, run `mvnw.cmd clean package`. The plugin JAR is written to `target/Hamsmp-1.1.0.jar`.
