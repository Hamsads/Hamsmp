# Hamsmp

Hamsmp is a Minecraft Java Edition plugin by **Hamsads** for Paper **26.3**. It targets Paper build **262** and Java **25**.

## Install

1. Copy `dist/Hamsmp-1.0.0.jar` into the server’s `plugins` directory and start Paper.
2. Run `/version` to see the plugin version and author.

   ```text
   Hamsmp VERSION: 1.0.0
   Welcome to the official Hamsmp Plugin!
   Author(s): Hamsads
   ```

3. Edit `plugins/Hamsmp/config.yml` to change spear capacities, recharge times, dimension effects or the egg’s void recovery location. Restart Paper after editing the file. The admin commands below apply immediately and save their changes. Use `/bukkit:version` for the server's own version.

## Combat

A shield blocks the disabling blow. A follow-up that strikes the player directly can deal damage and apply normal knockback, even in the same tick. The shield still goes on its usual cooldown.

Each Lunge-enchanted spear carries its own charges. The action bar shows the current count, capacity and time until the next charge. A successful Lunge costs one charge at any enchantment level. At zero charges the player hears a villager refuse sound. Damage, hunger and durability otherwise follow the native spear mechanics.

| Spear | Charges | Time per charge |
| --- | ---: | ---: |
| Wooden, stone, copper | 1 | 60 seconds |
| Iron | 2 | 60 seconds |
| Golden | 1 | 45 seconds |
| Diamond | 3 | 90 seconds |
| Netherite | 3 | 60 seconds |

Recovery runs one charge at a time while the spear is in an online player’s inventory. A netherite spear emptied at once returns to one, two and three charges after 60, 120 and 180 seconds of carried time. Moving it out of the active hand keeps the timer running. Dropping it, storing it or logging out pauses recovery. Giving it to another player transfers its remaining charges and progress.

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

The egg can move between player inventory slots and can be dropped for another player. It cannot be packed into storage or collected by a hopper. Void recovery defaults to the primary Overworld spawn. To set a destination, set `dragon-egg.recovery.world` to the loaded world name, set `use-world-spawn` to `false`, and set `x`, `y` and `z` to a safe landing position in that world. The `void-depth` setting controls how far below the world's minimum build height the egg can fall before recovery. If the server removes the egg in the void first, it returns at that point.

## Build from source

Install JDK 25, open a terminal in `ELO RANK` and run `./mvnw clean package`. On Windows, run `mvnw.cmd clean package`. The plugin JAR is written to `target/Hamsmp-1.0.0.jar`.
