package dev.hamsads.hamsmp.shield;

import dev.hamsads.hamsmp.config.Settings;
import io.papermc.paper.event.player.PlayerShieldDisableEvent;
import java.util.HashMap;
import java.util.Map;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.plugin.Plugin;

public final class ShieldStuns implements Listener {
    private final Plugin plugin;
    private final Settings settings;
    private final Map<Player, Integer> originalMaximum = new HashMap<>();
    private boolean restoreScheduled;

    public ShieldStuns(Plugin plugin, Settings settings) {
        this.plugin = plugin;
        this.settings = settings;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShieldDisabled(PlayerShieldDisableEvent event) {
        if (event.getCooldown() == 0 || !settings.get("shield.yml").getBoolean("shield-stuns.enabled", true)) {
            return;
        }
        Player player = event.getPlayer();
        originalMaximum.putIfAbsent(player, player.getMaximumNoDamageTicks());

        // Paper copies the maximum into the hurt timer *after* firing this event.
        // Clearing only the current timer here would still suppress a same-tick hit.
        player.setNoDamageTicks(0);
        player.setMaximumNoDamageTicks(0);
        if (!restoreScheduled) {
            restoreScheduled = true;
            plugin.getServer().getScheduler().runTask(plugin, this::restoreAll);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onNextDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            Integer maximum = originalMaximum.remove(player);
            if (maximum != null) {
                // This hit has passed Paper's immunity check. Its own damage, knockback,
                // and ensuing immunity are now all calculated by the normal damage path.
                restoreMaximum(player, maximum);
            }
        }
    }

    public void stop() {
        restoreAll();
    }

    private void restoreAll() {
        originalMaximum.forEach(this::restoreMaximum);
        originalMaximum.clear();
        restoreScheduled = false;
    }

    private void restoreMaximum(Player player, int maximum) {
        if (player.getMaximumNoDamageTicks() == 0) {
            player.setMaximumNoDamageTicks(maximum);
        }
    }
}
