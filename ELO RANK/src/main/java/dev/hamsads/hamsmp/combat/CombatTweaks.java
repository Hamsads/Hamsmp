package dev.hamsads.hamsmp.combat;

import dev.hamsads.hamsmp.config.Settings;
import dev.hamsads.hamsmp.mace.MaceRules;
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
    private static final String FILE = "combat.yml";
    private final JavaPlugin plugin;
    private final Settings settings;

    public CombatTweaks(JavaPlugin plugin, Settings settings) {
        this.plugin = plugin;
        this.settings = settings;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void minecartDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim) || !isMinecart(event.getDamager())) return;
        double finalDamage = event.getFinalDamage();
        if (finalDamage <= 0) return;
        var config = settings.get(FILE);
        // At or below the lethal threshold the minecart deals full damage and can kill.
        if (victim.getHealth() <= config.getDouble("combat.minecart.lethal-at-health", 8.0)) return;
        double multiplier = Math.max(0, config.getDouble("combat.minecart.multiplier", 0.8));
        double minHealth = Math.max(0, config.getDouble("combat.minecart.min-health", 4.0));
        // Above the threshold, the damage is capped so the player is left on at least min-health.
        double allowed = Math.max(0, victim.getHealth() - minHealth);
        double capped = Math.min(finalDamage * multiplier, allowed);
        // Scale the base damage so armour and other modifiers still apply to the capped amount.
        event.setDamage(event.getDamage() * (capped / finalDamage));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hitFeedback(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        if (!settings.get(FILE).getBoolean("combat.hit-feedback.enabled", true)) return;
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
        if (damager instanceof Player player && MaceRules.holdingMace(player)) return player;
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
