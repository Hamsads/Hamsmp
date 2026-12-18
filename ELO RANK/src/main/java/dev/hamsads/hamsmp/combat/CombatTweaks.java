package dev.hamsads.hamsmp.combat;

import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Limits minecart damage and tells the player who landed a hit how much health the victim has left. */
public final class CombatTweaks implements Listener {
    private final JavaPlugin plugin;

    public CombatTweaks(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void minecartDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim) || !isMinecart(event.getDamager())) return;
        double finalDamage = event.getFinalDamage();
        if (finalDamage <= 0) return;
        double multiplier = Math.max(0, plugin.getConfig().getDouble("combat.minecart.multiplier", 0.8));
        double minHealth = Math.max(0, plugin.getConfig().getDouble("combat.minecart.min-health", 2.0));
        // The cap is the health the victim can lose without going below the minimum.
        double allowed = Math.max(0, victim.getHealth() - minHealth);
        double capped = Math.min(finalDamage * multiplier, allowed);
        // Scale the base damage so armour and other modifiers still apply to the capped amount.
        event.setDamage(event.getDamage() * (capped / finalDamage));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hitFeedback(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        if (!plugin.getConfig().getBoolean("combat.hit-feedback.enabled", true)) return;
        Player attacker = attackerOf(event.getDamager());
        if (attacker == null || attacker.equals(victim)) return;
        // Health is read on the next tick, once the damage has been applied.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            double health = Math.max(0, victim.getHealth());
            NamedTextColor colour = health <= 6 ? NamedTextColor.RED : NamedTextColor.GREEN;
            attacker.sendMessage(Component.text("Hit ", NamedTextColor.GRAY)
                    .append(Component.text(victim.getName(), NamedTextColor.WHITE))
                    .append(Component.text(" - ", NamedTextColor.GRAY))
                    .append(Component.text(String.format(Locale.ROOT, "%.1f", health) + " HP left", colour)));
        });
    }

    private static Player attackerOf(Entity damager) {
        if (damager instanceof AbstractArrow arrow && arrow.getShooter() instanceof Player shooter) return shooter;
        if (isMinecart(damager)) {
            for (Entity passenger : damager.getPassengers()) {
                if (passenger instanceof Player rider) return rider;
            }
        }
        return null;
    }

    // Matches MINECART, TNT_MINECART, HOPPER_MINECART and the other minecart types.
    private static boolean isMinecart(Entity entity) {
        return entity.getType().name().endsWith("MINECART");
    }
}
