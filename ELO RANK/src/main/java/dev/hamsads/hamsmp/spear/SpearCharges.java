package dev.hamsads.hamsmp.spear;

import io.papermc.paper.event.entity.EntityLungeEvent;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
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
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class SpearCharges implements Listener {
    private record Rule(int capacity, int interval) {}

    private static final TextColor ORANGE = TextColor.color(0xFFA500);

    // Each spent charge keeps the interval of the spear that spent it. Extra slots
    // start filling when no spent charge is pending. Once started, a timer stays first.
    private static final class Pool {
        Rule rule;
        int charges;
        int extraSlotTicks;
        int lastTick;
        final ArrayDeque<Integer> spent = new ArrayDeque<>();

        Pool(Rule rule, int charges, int now) {
            this.rule = rule;
            this.charges = charges;
            lastTick = now;
        }

        void equip(Rule next) {
            rule = next;
            charges = Math.min(charges, next.capacity());
            prepareExtraSlot();
        }

        private void prepareExtraSlot() {
            if (charges >= rule.capacity()) {
                extraSlotTicks = 0;
            } else if (extraSlotTicks == 0 && spent.isEmpty()) {
                extraSlotTicks = rule.interval();
            }
        }

        int nextChargeTicks() {
            if (extraSlotTicks > 0) return extraSlotTicks;
            return spent.isEmpty() ? 0 : spent.getFirst();
        }

        int advance(int now) {
            int elapsed = now - lastTick;
            lastTick = now;
            int restored = 0;
            while (elapsed > 0 && nextChargeTicks() > 0) {
                boolean payingDebt = extraSlotTicks == 0;
                int left = payingDebt ? spent.removeFirst() : extraSlotTicks;
                int used = Math.min(elapsed, left);
                left -= used;
                elapsed -= used;
                if (payingDebt) {
                    if (left > 0) spent.addFirst(left);
                } else {
                    extraSlotTicks = left;
                }
                if (left == 0) {
                    if (charges < rule.capacity()) {
                        charges++;
                        restored++;
                    }
                    prepareExtraSlot();
                }
            }
            return restored;
        }

        void spend() {
            charges--;
            spent.addLast(rule.interval());
        }

        int[] snapshot() {
            int[] data = new int[4 + spent.size()];
            data[0] = rule.capacity();
            data[1] = rule.interval();
            data[2] = charges;
            data[3] = extraSlotTicks;
            int index = 4;
            for (int ticks : spent) data[index++] = ticks;
            return data;
        }

        static Pool restore(int[] data, int now) {
            if (data == null || data.length < 4 || data[0] < 1 || data[1] < 1
                    || data[2] < 0 || data[2] > data[0] || data[3] < 0) return null;
            Pool pool = new Pool(new Rule(data[0], data[1]), data[2], now);
            pool.extraSlotTicks = data[3];
            for (int index = 4; index < data.length; index++) {
                if (data[index] < 1) return null;
                pool.spent.addLast(data[index]);
            }
            pool.prepareExtraSlot();
            return pool;
        }
    }

    private final Map<Material, Rule> rules = new EnumMap<>(Material.class);
    private final Map<UUID, Pool> pools = new HashMap<>();
    private final Map<EntityLungeEvent, Rule> attempts = new IdentityHashMap<>();
    private final Set<UUID> displaying = new HashSet<>();
    private final JavaPlugin plugin;
    private final NamespacedKey stateKey;
    private BukkitTask task;

    public SpearCharges(JavaPlugin plugin) {
        this.plugin = plugin;
        stateKey = new NamespacedKey(plugin, "player_spear_pool");
        configure(Material.WOODEN_SPEAR, "wooden", 1, 60);
        configure(Material.STONE_SPEAR, "stone", 1, 60);
        configure(Material.COPPER_SPEAR, "copper", 1, 60);
        configure(Material.IRON_SPEAR, "iron", 2, 60);
        configure(Material.GOLDEN_SPEAR, "golden", 1, 45);
        configure(Material.DIAMOND_SPEAR, "diamond", 3, 90);
        configure(Material.NETHERITE_SPEAR, "netherite", 3, 60);
    }

    private void configure(Material material, String name, int defaultCapacity, int defaultSeconds) {
        String path = "spears." + name + ".";
        int capacity = plugin.getConfig().getInt(path + "capacity", defaultCapacity);
        int seconds = plugin.getConfig().getInt(path + "charge-cooldown-seconds", defaultSeconds);
        if (capacity <= 0 || seconds <= 0 || seconds > Integer.MAX_VALUE / 20) {
            throw new IllegalArgumentException("Invalid capacity or cooldown for " + path + " in config.yml");
        }
        rules.put(material, new Rule(capacity, seconds * 20));
    }

    public void start() {
        Bukkit.getOnlinePlayers().forEach(this::load);
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            int now = Bukkit.getCurrentTick();
            for (Player player : Bukkit.getOnlinePlayers()) {
                Rule held = heldRule(player);
                Pool pool = update(player, held, now);
                if (held != null) {
                    display(player, pool);
                } else if (displaying.remove(player.getUniqueId())) {
                    player.sendActionBar(Component.empty());
                }
            }
        }, 1, 5);
    }

    public void stop() {
        if (task != null) task.cancel();
        Bukkit.getOnlinePlayers().forEach(this::unload);
        attempts.clear();
    }

    private Rule ruleFor(ItemStack item) {
        Rule rule = rules.get(item.getType());
        return rule != null && item.containsEnchantment(Enchantment.LUNGE) ? rule : null;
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
        displaying.remove(player.getUniqueId());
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
        for (int i = 0; i < restored; i++) {
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.5f);
        }
        boolean changedTier = held != null && !held.equals(pool.rule);
        if (changedTier) pool.equip(held);
        if (counting || changedTier) save(player, pool);
        return pool;
    }

    private void display(Player player, Pool pool) {
        boolean full = pool.charges == pool.rule.capacity();
        TextColor color = full ? NamedTextColor.GREEN : pool.charges == 0 ? NamedTextColor.RED : ORANGE;
        String message = "Lunge " + pool.charges + "/" + pool.rule.capacity();
        if (!full) message += "  •  Next charge in " + Math.ceilDiv(pool.nextChargeTicks(), 20) + "s";
        player.sendActionBar(Component.text(message, color));
        displaying.add(player.getUniqueId());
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
        Pool pool = update(player, rule, Bukkit.getCurrentTick());
        if (pool.charges == 0) {
            event.setCancelled(true);
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            display(player, pool);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void spendCharge(EntityLungeEvent event) {
        Rule rule = attempts.remove(event);
        if (rule == null || event.isCancelled() || event.getLungePower() <= 0) return;
        Player player = (Player) event.getEntity();
        Pool pool = update(player, rule, Bukkit.getCurrentTick());
        if (pool.charges > 0) {
            pool.spend();
            save(player, pool);
            display(player, pool);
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
