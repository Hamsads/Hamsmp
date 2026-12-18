package dev.hamsads.hamsmp.mace;

import dev.hamsads.hamsmp.config.Settings;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;

/** Mace rules: optional enchanting block, capped and lethal damage, and a cooldown between hits. */
public final class MaceRules implements Listener {
    private static final String FILE = "mace.yml";
    private final JavaPlugin plugin;
    private final Settings settings;
    // Tick at which each player's mace is ready again. Held in memory, so restarts clear it.
    private final Map<UUID, Integer> readyAt = new HashMap<>();

    public MaceRules(JavaPlugin plugin, Settings settings) {
        this.plugin = plugin;
        this.settings = settings;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void blockEnchanting(PrepareItemEnchantEvent event) {
        if (blockEnchants() && event.getItem().getType() == Material.MACE) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void blockAnvil(PrepareAnvilEvent event) {
        ItemStack result = event.getResult();
        ItemStack base = event.getInventory().getFirstItem();
        if (!blockEnchants() || result == null || base == null || result.getType() != Material.MACE) return;
        // Renaming keeps the same enchantments, so only results with new enchantments are removed.
        if (!result.getEnchantments().equals(base.getEnchantments())) event.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void maceDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker) || !holdingMace(attacker)) return;
        var config = settings.get(FILE);
        int now = Bukkit.getCurrentTick();
        Integer ready = readyAt.get(attacker.getUniqueId());
        if (ready != null && now < ready) {
            event.setCancelled(true);
            int seconds = (int) Math.ceil((ready - now) / 20.0);
            attacker.sendActionBar(Component.text("Mace recharging: " + seconds + "s", NamedTextColor.RED));
            return;
        }
        if (!(event.getEntity() instanceof Player victim)) return;
        double finalDamage = event.getFinalDamage();
        if (finalDamage <= 0) return;
        // At or below the lethal threshold the mace deals full damage and can kill.
        if (victim.getHealth() <= config.getDouble("mace.lethal-at-health", 10.0)) return;
        double multiplier = Math.max(0, config.getDouble("mace.multiplier", 0.8));
        double minHealth = Math.max(0, config.getDouble("mace.min-health", 6.0));
        double allowed = Math.max(0, victim.getHealth() - minHealth);
        double capped = Math.min(finalDamage * multiplier, allowed);
        event.setDamage(event.getDamage() * (capped / finalDamage));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void startCooldown(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker) || !holdingMace(attacker)) return;
        if (event.getFinalDamage() <= 0) return;
        long seconds = Math.max(0, settings.get(FILE).getLong("mace.cooldown-seconds", 180));
        readyAt.put(attacker.getUniqueId(), Bukkit.getCurrentTick() + (int) (seconds * 20));
    }

    public void resetCooldown(Player player) {
        readyAt.remove(player.getUniqueId());
    }

    /** Strips enchantments from maces held by online players or lying in loaded worlds. Returns the count. */
    public int refresh() {
        int stripped = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerInventory inventory = player.getInventory();
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                ItemStack item = inventory.getItem(slot);
                if (strip(item)) {
                    inventory.setItem(slot, item);
                    stripped++;
                }
            }
        }
        for (World world : Bukkit.getWorlds()) {
            for (Item drop : world.getEntitiesByClass(Item.class)) {
                ItemStack item = drop.getItemStack();
                if (strip(item)) {
                    drop.setItemStack(item);
                    stripped++;
                }
            }
        }
        return stripped;
    }

    private boolean blockEnchants() {
        return settings.get(FILE).getBoolean("mace.block-enchants", true);
    }

    private static boolean holdingMace(Player player) {
        return player.getInventory().getItemInMainHand().getType() == Material.MACE;
    }

    private static boolean strip(ItemStack item) {
        if (item == null || item.getType() != Material.MACE || item.getEnchantments().isEmpty()) return false;
        for (Enchantment enchantment : java.util.List.copyOf(item.getEnchantments().keySet())) {
            item.removeEnchantment(enchantment);
        }
        return true;
    }
}
