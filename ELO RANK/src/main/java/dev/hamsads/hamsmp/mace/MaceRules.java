package dev.hamsads.hamsmp.mace;

import dev.hamsads.hamsmp.config.Settings;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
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
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/** Mace rules: enchanting and repair blocks, capped and lethal damage, and a cooldown after each smash. */
public final class MaceRules implements Listener {
    private static final String FILE = "mace.yml";
    private final JavaPlugin plugin;
    private final Settings settings;
    private final NamespacedKey timerKey;
    // Cooldowns are held in memory, so restarts clear them.
    private final Map<UUID, Cooldown> cooldowns = new HashMap<>();

    /** readyAt is the tick the mace is ready; display refreshes the action bar; ready plays the ding. */
    private record Cooldown(int readyAt, BukkitTask display, BukkitTask ready) {}

    public MaceRules(JavaPlugin plugin, Settings settings) {
        this.plugin = plugin;
        this.settings = settings;
        timerKey = new NamespacedKey(plugin, "mace_timer");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void blockEnchanting(PrepareItemEnchantEvent event) {
        if (blockEnchants() && event.getItem().getType() == Material.MACE) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void blockAnvil(PrepareAnvilEvent event) {
        ItemStack result = event.getResult();
        ItemStack base = event.getInventory().getFirstItem();
        if (result == null || base == null || result.getType() != Material.MACE) return;
        // Renaming keeps the same enchantments, so only results with new enchantments are removed.
        if (blockEnchants() && !result.getEnchantments().equals(base.getEnchantments())) {
            event.setResult(null);
            return;
        }
        // Breeze rods and other repair items cannot restore durability. Renaming is still allowed.
        if (blockRepair() && repaired(base, result)) event.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void maceDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker) || !holdingMace(attacker)) return;
        var config = settings.get(FILE);
        boolean smash = isSmash(attacker, settings);
        if (smash && cooldowns.containsKey(attacker.getUniqueId())) {
            // Smashes do no damage until the cooldown ends. Normal hits still work.
            event.setCancelled(true);
            return;
        }
        // Only a smash (a hit while falling) starts the cooldown. Normal hits do not.
        if (smash && event.getFinalDamage() > 0) {
            startCooldown(attacker, Math.max(0, config.getLong("mace.cooldown-seconds", 180)));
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

    private void startCooldown(Player attacker, long seconds) {
        UUID id = attacker.getUniqueId();
        clear(id);
        int ticks = (int) (seconds * 20);
        int readyAt = Bukkit.getCurrentTick() + ticks;
        attacker.setCooldown(Material.MACE, ticks);
        BukkitTask display = Bukkit.getScheduler().runTaskTimer(plugin, () -> showCountdown(id), 0L, 5L);
        BukkitTask ready = Bukkit.getScheduler().runTaskLater(plugin, () -> finish(id), ticks);
        cooldowns.put(id, new Cooldown(readyAt, display, ready));
    }

    private void showCountdown(UUID id) {
        Cooldown cooldown = cooldowns.get(id);
        Player player = Bukkit.getPlayer(id);
        if (cooldown == null || player == null || !player.isOnline()) {
            clear(id);
            return;
        }
        if (holdingMace(player) && timerOn(player)) {
            player.sendActionBar(Component.text(format(cooldown.readyAt() - Bukkit.getCurrentTick()), NamedTextColor.RED));
        }
    }

    private void finish(UUID id) {
        clear(id);
        Player player = Bukkit.getPlayer(id);
        if (player != null && player.isOnline()) ding(player);
    }

    // Removes the cooldown, its tasks and the item overlay. Used when the cooldown ends or is reset.
    private void clear(UUID id) {
        Cooldown cooldown = cooldowns.remove(id);
        if (cooldown != null) {
            cooldown.display().cancel();
            cooldown.ready().cancel();
        }
        Player player = Bukkit.getPlayer(id);
        if (player != null) player.setCooldown(Material.MACE, 0);
    }

    /** Admin reset: clears the cooldown straight away and rings the ding if one was running. */
    public void resetCooldown(Player player) {
        boolean active = cooldowns.containsKey(player.getUniqueId());
        clear(player.getUniqueId());
        if (active) ding(player);
    }

    /** Whether the player wants the mace countdown on the action bar. Off by default. */
    public boolean timerOn(Player player) {
        Boolean value = player.getPersistentDataContainer().get(timerKey, PersistentDataType.BOOLEAN);
        return value != null && value;
    }

    public void setTimer(Player player, boolean on) {
        player.getPersistentDataContainer().set(timerKey, PersistentDataType.BOOLEAN, on);
    }

    private static void ding(Player player) {
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.5f);
    }

    /** Formats ticks as "Xm Ys", rounding seconds up. */
    static String format(int ticks) {
        int seconds = Math.max(0, (int) Math.ceil(ticks / 20.0));
        return (seconds / 60) + "m " + (seconds % 60) + "s";
    }

    /** A smash is a hit made while falling at least smash-fall-distance blocks. */
    public static boolean isSmash(Player player, Settings settings) {
        return player.getFallDistance() >= settings.get(FILE).getDouble("mace.smash-fall-distance", 1.5);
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

    private boolean blockRepair() {
        return settings.get(FILE).getBoolean("mace.block-repair", true);
    }

    public static boolean holdingMace(Player player) {
        return player.getInventory().getItemInMainHand().getType() == Material.MACE;
    }

    // True when the result has less damage than the base mace, meaning it was repaired.
    private static boolean repaired(ItemStack base, ItemStack result) {
        if (!(base.getItemMeta() instanceof Damageable before) || !(result.getItemMeta() instanceof Damageable after)) {
            return false;
        }
        return after.getDamage() < before.getDamage();
    }

    private static boolean strip(ItemStack item) {
        if (item == null || item.getType() != Material.MACE || item.getEnchantments().isEmpty()) return false;
        for (Enchantment enchantment : List.copyOf(item.getEnchantments().keySet())) {
            item.removeEnchantment(enchantment);
        }
        return true;
    }
}
