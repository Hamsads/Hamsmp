package dev.hamsads.hamsmp.spear;

import dev.hamsads.hamsmp.alerts.RechargeAlerts;
import dev.hamsads.hamsmp.config.Settings;
import io.papermc.paper.event.entity.EntityLungeEvent;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Container;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class SpearCharges implements Listener {
    private record Rule(int capacity, int interval, TextColor color, boolean fadeIn) {}

    // One timer per missing charge, front first. Only the front timer counts down, and each
    // timer keeps the interval of the spear that created it. After every change:
    // charges + timers.size() == capacity.
    private static final class Pool {
        Rule rule;
        int charges;
        int lastTick;
        final ArrayDeque<Integer> timers = new ArrayDeque<>();

        Pool(Rule rule, int charges, int now) {
            this.rule = rule;
            this.charges = charges;
            lastTick = now;
        }

        void equip(Rule next, int interval) {
            rule = next;
            charges = Math.min(charges, next.capacity());
            normalise(interval);
        }

        // Drop timers for slots that no longer exist, then start timers for empty slots.
        private void normalise(int interval) {
            while (charges + timers.size() > rule.capacity()) timers.removeLast();
            while (charges + timers.size() < rule.capacity()) timers.addLast(interval);
        }

        int nextChargeTicks() {
            return timers.isEmpty() ? 0 : timers.getFirst();
        }

        int advance(int now) {
            int elapsed = now - lastTick;
            lastTick = now;
            int restored = 0;
            while (elapsed > 0 && !timers.isEmpty()) {
                int left = timers.removeFirst();
                int used = Math.min(elapsed, left);
                left -= used;
                elapsed -= used;
                if (left > 0) {
                    timers.addFirst(left);
                    break;
                }
                if (charges < rule.capacity()) {
                    charges++;
                    restored++;
                }
            }
            return restored;
        }

        void spend(int interval) {
            charges--;
            timers.addLast(interval);
        }

        // Layout: capacity, interval, charges, unused (0), then one timer per missing charge.
        int[] snapshot() {
            int[] data = new int[4 + timers.size()];
            data[0] = rule.capacity();
            data[1] = rule.interval();
            data[2] = charges;
            data[3] = 0;
            int index = 4;
            for (int ticks : timers) data[index++] = ticks;
            return data;
        }

        static Pool restore(int[] data, int now) {
            if (data == null || data.length < 4 || data[0] < 1 || data[1] < 1
                    || data[2] < 0 || data[2] > data[0] || data[3] < 0) return null;
            // The real colour is set on the first update, when the held spear is compared with this rule.
            Pool pool = new Pool(new Rule(data[0], data[1], TextColor.color(0xFFFFFF), false), data[2], now);
            // Saves from earlier versions may hold an extra-slot timer in data[3].
            if (data[3] > 0) pool.timers.addLast(data[3]);
            for (int index = 4; index < data.length; index++) {
                if (data[index] < 1) return null;
                pool.timers.addLast(data[index]);
            }
            pool.normalise(data[1]);
            return pool;
        }
    }

    private static final int MAX_CONTAINER_DEPTH = 4;
    // Overlay settings from spears.yml. overlayTicks is the largest number of ticks before a charge at which
    // the overlay shows. Integer.MAX_VALUE means the whole cooldown.
    private boolean overlayEnabled = true;
    private int overlayTicks = 30 * 20;
    // Changes smaller than this (half a second) do not resend the overlay.
    private static final int OVERLAY_TOLERANCE = 10;

    private Map<Material, Rule> rules;
    private Set<String> excludedContainers;
    private final Map<UUID, Pool> pools = new HashMap<>();
    private final RechargeAlerts alerts;
    private final Map<UUID, Integer> heldSince = new HashMap<>();
    private final Map<UUID, Rule> heldRuleSeen = new HashMap<>();
    private final Map<EntityLungeEvent, Rule> attempts = new IdentityHashMap<>();
    // Players whose spears show the item cooldown overlay, with the tick the overlay should end.
    private final Map<UUID, Integer> overlayEnd = new HashMap<>();
    private final JavaPlugin plugin;
    private final Settings settings;
    private final NamespacedKey stateKey;
    private final NamespacedKey timerKey;
    private BukkitTask task;

    public SpearCharges(JavaPlugin plugin, Settings settings, RechargeAlerts alerts) {
        this.plugin = plugin;
        this.settings = settings;
        this.alerts = alerts;
        stateKey = new NamespacedKey(plugin, "player_spear_pool");
        timerKey = new NamespacedKey(plugin, "spear_timer");
        readOverlay();
        rules = readRules();
        excludedContainers = readExcludedContainers();
    }

    // Keeps the current settings if the config is invalid.
    public void reload() {
        readOverlay();
        rules = readRules();
        excludedContainers = readExcludedContainers();
    }

    private void readOverlay() {
        var config = settings.get("spears.yml");
        boolean enabled = config.getBoolean("spears.overlay.enabled", true);
        int seconds = config.getInt("spears.overlay.seconds", 30);
        if (seconds != -1 && (seconds <= 0 || seconds > Integer.MAX_VALUE / 20)) {
            throw new IllegalArgumentException("Invalid spears.overlay.seconds in spears.yml, use -1 or a positive number");
        }
        overlayEnabled = enabled;
        overlayTicks = seconds == -1 ? Integer.MAX_VALUE : seconds * 20;
    }

    private Map<Material, Rule> readRules() {
        Map<Material, Rule> loaded = new EnumMap<>(Material.class);
        readSpear(loaded, Material.WOODEN_SPEAR, "wooden", 180, TextColor.color(0x8B5A2B), false);
        readSpear(loaded, Material.STONE_SPEAR, "stone", 150, TextColor.color(0x9E9E9E), false);
        readSpear(loaded, Material.COPPER_SPEAR, "copper", 120, TextColor.color(0xB8733A), false);
        readSpear(loaded, Material.IRON_SPEAR, "iron", 120, TextColor.color(0xF2F2F2), false);
        readSpear(loaded, Material.GOLDEN_SPEAR, "golden", 90, TextColor.color(0xFCDB3C), false);
        readSpear(loaded, Material.DIAMOND_SPEAR, "diamond", 100, TextColor.color(0x5DECF5), false);
        // Pure black would vanish on the action bar, so netherite uses a very dark grey.
        readSpear(loaded, Material.NETHERITE_SPEAR, "netherite", 99, TextColor.color(0x9B4DCA), true);
        return loaded;
    }

    private void readSpear(Map<Material, Rule> target, Material material, String name, int defaultSeconds,
                           TextColor color, boolean fadeIn) {
        String path = "spears." + name + ".";
        int capacity = settings.get("spears.yml").getInt(path + "capacity", 1);
        int seconds = settings.get("spears.yml").getInt(path + "charge-cooldown-seconds", defaultSeconds);
        if (capacity <= 0 || seconds <= 0 || seconds > Integer.MAX_VALUE / 20) {
            throw new IllegalArgumentException("Invalid capacity or cooldown for " + path + " in config.yml");
        }
        target.put(material, new Rule(capacity, seconds * 20, color, fadeIn));
    }

    private Set<String> readExcludedContainers() {
        // Ender chest is the default when the key is missing; bundles and shulker boxes are checked.
        List<String> configured = settings.get("spears.yml").contains("spears.excluded-containers")
                ? settings.get("spears.yml").getStringList("spears.excluded-containers")
                : List.of("ENDER_CHEST");
        Set<String> names = new HashSet<>();
        for (String name : configured) {
            names.add(name.trim().toUpperCase(java.util.Locale.ROOT));
        }
        return names;
    }

    // Matches a whole material name, or one that ends with it (SHULKER_BOX matches every colour).
    private boolean excluded(Material material) {
        String name = material.name();
        for (String entry : excludedContainers) {
            if (name.equals(entry) || name.endsWith("_" + entry)) return true;
        }
        return false;
    }

    public void start() {
        Bukkit.getOnlinePlayers().forEach(this::load);
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            int now = Bukkit.getCurrentTick();
            for (Player player : Bukkit.getOnlinePlayers()) {
                Rule held = heldRule(player);
                Pool pool = update(player, held, now);
                updateOverlay(player, pool);
                // A new spear type starts its own fade, including when switching straight from another spear.
                if (held == null) {
                    heldSince.remove(player.getUniqueId());
                    heldRuleSeen.remove(player.getUniqueId());
                } else if (!held.equals(heldRuleSeen.get(player.getUniqueId()))) {
                    heldRuleSeen.put(player.getUniqueId(), held);
                    heldSince.put(player.getUniqueId(), now);
                }
                // Recharged messages from the shared alerts take the action bar while they show.
                if (held != null && !alerts.busy(player)) display(player, pool, now);
            }
        }, 1, 5);
    }

    public void stop() {
        if (task != null) task.cancel();
        Bukkit.getOnlinePlayers().forEach(this::unload);
        for (UUID id : overlayEnd.keySet()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) clearOverlay(player);
        }
        overlayEnd.clear();
        attempts.clear();
    }

    /** Whether the player wants the recharge countdown on the action bar. On by default. */
    public boolean timerOn(Player player) {
        Boolean value = player.getPersistentDataContainer().get(timerKey, PersistentDataType.BOOLEAN);
        return value == null || value;
    }

    public void setTimer(Player player, boolean on) {
        player.getPersistentDataContainer().set(timerKey, PersistentDataType.BOOLEAN, on);
    }

    // Admin reset: forget the saved pool so the next time a spear is held, it starts full.
    public void reset(Player player) {
        pools.remove(player.getUniqueId());
        player.getPersistentDataContainer().remove(stateKey);
        alerts.announce(player, "Spear Recharged");
    }

    private Rule ruleFor(ItemStack item) {
        Rule rule = rules.get(item.getType());
        return rule != null && item.containsEnchantment(Enchantment.LUNGE) ? rule : null;
    }

    // Longest recharge among every lunge spear the player carries, including inside containers.
    private int longestInterval(Player player, Rule held) {
        int longest = held.interval();
        for (ItemStack item : player.getInventory().getContents()) {
            longest = Math.max(longest, longestIn(item, 0));
        }
        return longest;
    }

    private int longestIn(ItemStack item, int depth) {
        if (item == null || item.getType().isAir()) return 0;
        int best = 0;
        Rule rule = ruleFor(item);
        if (rule != null) best = rule.interval();
        if (depth >= MAX_CONTAINER_DEPTH || excluded(item.getType())) return best;
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof BundleMeta bundle) {
            for (ItemStack child : bundle.getItems()) best = Math.max(best, longestIn(child, depth + 1));
        } else if (meta instanceof BlockStateMeta blockMeta && blockMeta.getBlockState() instanceof Container container) {
            for (ItemStack child : container.getInventory().getContents()) best = Math.max(best, longestIn(child, depth + 1));
        }
        return best;
    }

    // Shows the item cooldown on every spear type for the last 30 seconds before the next charge, like the
    // shield and mace. It is sent once, when the window starts, so the bar drains instead of resetting.
    private void updateOverlay(Player player, Pool pool) {
        UUID id = player.getUniqueId();
        int now = Bukkit.getCurrentTick();
        int ticks = pool != null && pool.charges < pool.rule.capacity() ? pool.nextChargeTicks() : 0;
        if (!overlayEnabled || ticks > overlayTicks) ticks = 0;
        if (ticks == 0) {
            if (overlayEnd.remove(id) != null) clearOverlay(player);
            return;
        }
        int end = now + ticks;
        Integer shown = overlayEnd.get(id);
        // The timer only needs resending when it really changes, such as when another charge comes back.
        if (shown != null && Math.abs(shown - end) <= OVERLAY_TOLERANCE) return;
        for (Material material : rules.keySet()) player.setCooldown(material, ticks);
        overlayEnd.put(id, end);
    }

    private void clearOverlay(Player player) {
        for (Material material : rules.keySet()) player.setCooldown(material, 0);
    }

    private Rule heldRule(Player player) {
        var inventory = player.getInventory();
        Rule main = ruleFor(inventory.getItemInMainHand());
        return main != null ? main : ruleFor(inventory.getItemInOffHand());
    }

    private void save(Player player, Pool pool) {
        player.getPersistentDataContainer().set(stateKey, PersistentDataType.INTEGER_ARRAY, pool.snapshot());
    }

    private void load(Player player) {
        var data = player.getPersistentDataContainer().get(stateKey, PersistentDataType.INTEGER_ARRAY);
        Pool pool = Pool.restore(data, Bukkit.getCurrentTick());
        if (pool != null) pools.put(player.getUniqueId(), pool);
    }

    private void unload(Player player) {
        Pool pool = update(player, null, Bukkit.getCurrentTick());
        if (pool != null) {
            save(player, pool);
        }
        pools.remove(player.getUniqueId());
    }

    private Pool update(Player player, Rule held, int now) {
        UUID id = player.getUniqueId();
        Pool pool = pools.get(id);
        if (pool == null) {
            if (held == null) return null;
            pool = new Pool(held, held.capacity(), now);
            pools.put(id, pool);
            save(player, pool);
            return pool;
        }
        boolean counting = pool.nextChargeTicks() > 0 && now != pool.lastTick;
        int restored = pool.advance(now);
        if (restored > 0) alerts.ding(player);
        boolean changedTier = held != null && !held.equals(pool.rule);
        if (changedTier) pool.equip(held, longestInterval(player, held));
        if (counting || changedTier) save(player, pool);
        return pool;
    }

    private void display(Player player, Pool pool, int now) {
        String message = "Charge: " + pool.charges + "/" + pool.rule.capacity();
        if (pool.charges < pool.rule.capacity() && timerOn(player)) {
            message += "  •  Next charge in " + Math.ceilDiv(pool.nextChargeTicks(), 20) + "s";
        }
        player.sendActionBar(Component.text(message, fadedColour(player, pool.rule, now)));
    }

    // Fades the spear colour in from dark over the first second after the spear is taken out.
    private TextColor fadedColour(Player player, Rule rule, int now) {
        Integer since = heldSince.get(player.getUniqueId());
        if (since == null || !rule.fadeIn()) return rule.color();
        float progress = Math.min(1f, Math.max(0f, (now - since) / 20f));
        int target = rule.color().value();
        int dark = 0x202020;
        int r = channel(dark, target, 16, progress);
        int g = channel(dark, target, 8, progress);
        int b = channel(dark, target, 0, progress);
        return TextColor.color((r << 16) | (g << 8) | b);
    }

    private static int channel(int from, int to, int shift, float progress) {
        int a = (from >> shift) & 0xFF;
        int b = (to >> shift) & 0xFF;
        return Math.round(a + (b - a) * progress);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void captureSource(EntityLungeEvent event) {
        if (event.getEntity() instanceof Player player) {
            Rule rule = ruleFor(player.getInventory().getItemInMainHand());
            if (rule != null) attempts.put(event, rule);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void checkCharge(EntityLungeEvent event) {
        Rule rule = attempts.get(event);
        if (rule == null) return;
        Player player = (Player) event.getEntity();
        // A lunge replaces the "Spear Recharged" message with the charge display.
        alerts.clear(player, "Spear Recharged");
        Pool pool = update(player, rule, Bukkit.getCurrentTick());
        if (pool.charges == 0) {
            event.setCancelled(true);
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            display(player, pool, Bukkit.getCurrentTick());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void spendCharge(EntityLungeEvent event) {
        Rule rule = attempts.remove(event);
        if (rule == null || event.isCancelled() || event.getLungePower() <= 0) return;
        Player player = (Player) event.getEntity();
        Pool pool = update(player, rule, Bukkit.getCurrentTick());
        if (pool.charges > 0) {
            pool.spend(longestInterval(player, rule));
            save(player, pool);
            display(player, pool, Bukkit.getCurrentTick());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        load(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        unload(event.getPlayer());
    }
}
