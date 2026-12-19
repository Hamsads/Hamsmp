package dev.hamsads.hamsmp.combat;

import dev.hamsads.hamsmp.config.Settings;
import dev.hamsads.hamsmp.mace.MaceRules;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Limits minecart damage and tells the attacker how many hearts the victim has left. */
public final class CombatTweaks implements Listener {
    private static final String FILE = "combat.yml";
    // A heart symbol for the hit messages.
    private static final String HEART = "\u2764";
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
        Player attacker = attackerOf(event);
        if (attacker == null || attacker.equals(victim)) return;
        // Health is read on the next tick, once the damage has been applied.
        plugin.getServer().getScheduler().runTask(plugin, () -> sendHearts(attacker, victim));
    }

    // Sends "<name> - x/y <red heart>" for health, then "a/b <yellow heart>" for absorption when present.
    private void sendHearts(Player attacker, Player victim) {
        // No message when the hit killed them.
        if (victim.isDead() || victim.getHealth() <= 0) return;
        double health = Math.max(0, victim.getHealth());
        double absorption = Math.max(0, victim.getAbsorptionAmount());
        AttributeInstance maxAttribute = victim.getAttribute(Attribute.MAX_HEALTH);
        double max = maxAttribute == null ? 20 : maxAttribute.getValue();
        Component line = Component.text(victim.getName(), NamedTextColor.WHITE, TextDecoration.BOLD)
                .append(Component.text(" - ", NamedTextColor.DARK_GRAY))
                .append(Component.text(hearts(health / 2) + "/" + hearts(max / 2) + " " + HEART,
                        NamedTextColor.RED));
        if (absorption > 0) {
            double absorptionMax = Math.max(0, settings.get(FILE).getDouble("combat.hit-feedback.absorption-max-hearts", 8));
            line = line.append(Component.text("  ", NamedTextColor.GRAY))
                    .append(Component.text(hearts(absorption / 2) + "/" + hearts(absorptionMax) + " " + HEART,
                            NamedTextColor.YELLOW));
        }
        attacker.sendMessage(line);
    }

    // Whole numbers show without a decimal, and halves show as .5.
    static String hearts(double value) {
        if (value == Math.rint(value)) return String.valueOf((long) value);
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private Player attackerOf(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        if (damager instanceof Player player) {
            // Spear hits are always reported. Mace hits only when they are smashes.
            if (holdingSpear(player)) return player;
            return MaceRules.holdingMace(player) && MaceRules.isSmash(player, settings) ? player : null;
        }
        if (damager instanceof AbstractArrow arrow && arrow.getShooter() instanceof Player shooter) return shooter;
        if (isMinecart(damager)) {
            // The damage source names the rider even when the passenger list is empty.
            if (event.getDamageSource().getCausingEntity() instanceof Player causer) return causer;
            for (Entity passenger : damager.getPassengers()) {
                if (passenger instanceof Player rider) return rider;
            }
        }
        return null;
    }

    // Matches every spear type, such as WOODEN_SPEAR and NETHERITE_SPEAR.
    private static boolean holdingSpear(Player player) {
        return player.getInventory().getItemInMainHand().getType().name().endsWith("_SPEAR");
    }

    // Matches MINECART, TNT_MINECART, HOPPER_MINECART and the other minecart types.
    private static boolean isMinecart(Entity entity) {
        return entity.getType().name().endsWith("MINECART");
    }
}
