package dev.hamsads.hamsmp;

import io.papermc.paper.event.entity.EntityLungeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class SpearCharges implements Listener {
    private record Rule(int capacity, int interval) {}
    private record State(UUID id, int charges, int remaining) {}
    private final Map<Material, Rule> rules = new EnumMap<>(Material.class);
    private final Map<UUID, Map<UUID, Integer>> carriedSince = new HashMap<>();
    private final Map<EntityLungeEvent, ItemStack> attempts = new IdentityHashMap<>();
    private final Set<UUID> displaying = new HashSet<>();
    private final JavaPlugin plugin;
    private final NamespacedKey stateKey;
    private BukkitTask task;

    SpearCharges(JavaPlugin plugin) {
        this.plugin = plugin;
        stateKey = new NamespacedKey(plugin, "spear_recovery");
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

    void start() {
        Bukkit.getOnlinePlayers().forEach(this::scan);
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                scan(player);
                display(player);
            }
        }, 1, 10);
    }

    void stop() {
        if (task != null) task.cancel();
        Bukkit.getOnlinePlayers().forEach(this::scan);
        carriedSince.clear();
        attempts.clear();
        displaying.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void captureSource(EntityLungeEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        // Paper applies the effect to getWeaponItem() synchronously after the jab,
        // including when attack attributes came from a different hotbar item.
        ItemStack weapon = player.getInventory().getItemInMainHand();
        if (enchantedSpear(weapon)) attempts.put(event, weapon);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void checkCharge(EntityLungeEvent event) {
        ItemStack spear = attempts.get(event);
        if (spear == null) return;
        Player player = (Player) event.getEntity();
        State state = settle(player, spear);
        if (state != null && state.charges() == 0) {
            event.setCancelled(true);
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            display(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void spendCharge(EntityLungeEvent event) {
        ItemStack spear = attempts.remove(event);
        if (spear == null || event.isCancelled() || event.getLungePower() <= 0) return;
        Rule rule = rules.get(spear.getType());
        if (rule == null) return;
        Player player = (Player) event.getEntity();
        State state = settle(player, spear);
        if (state == null) state = new State(UUID.randomUUID(), rule.capacity(), rule.interval());
        if (state.charges() == 0) return;
        write(spear, new State(state.id(), state.charges() - 1, state.remaining()));
        clocks(player).put(state.id(), Bukkit.getCurrentTick());
        display(player);
    }

    private boolean enchantedSpear(ItemStack stack) {
        return stack != null && rules.containsKey(stack.getType()) && stack.containsEnchantment(Enchantment.LUNGE);
    }

    private Map<UUID, Integer> clocks(Player player) {
        return carriedSince.computeIfAbsent(player.getUniqueId(), unused -> new HashMap<>());
    }

    private State read(ItemStack stack) {
        if (stack == null || !rules.containsKey(stack.getType())) return null;
        long[] data = stack.getPersistentDataContainer().get(stateKey, PersistentDataType.LONG_ARRAY);
        if (data == null || data.length != 4) return null;
        Rule rule = rules.get(stack.getType());
        int charges = (int) Math.clamp(data[2], 0, rule.capacity());
        int remaining = (int) Math.clamp(data[3], 1, rule.interval());
        return new State(new UUID(data[0], data[1]), charges, remaining);
    }

    private void write(ItemStack stack, State state) {
        // Edit the live inventory stack in place so vanilla can still apply durability
        // to the exact same stack after its Lunge event returns.
        stack.editPersistentDataContainer(data -> {
            if (state == null) {
                data.remove(stateKey);
            } else {
                data.set(stateKey, PersistentDataType.LONG_ARRAY, new long[]{
                        state.id().getMostSignificantBits(), state.id().getLeastSignificantBits(),
                        state.charges(), state.remaining()
                });
            }
        });
    }

    private State settle(Player player, ItemStack stack) {
        State state = read(stack);
        if (state == null) return null;
        int now = Bukkit.getCurrentTick();
        Map<UUID, Integer> clocks = clocks(player);
        Integer previous = clocks.put(state.id(), now);
        int elapsed = previous == null ? 0 : Math.max(0, now - previous);
        Rule rule = rules.get(stack.getType());
        int remaining = state.remaining() - elapsed;
        long charges = state.charges();
        if (remaining <= 0) {
            charges += 1L + (-(long) remaining) / rule.interval();
            remaining = rule.interval() - (int) ((-(long) remaining) % rule.interval());
        }
        if (charges >= rule.capacity()) {
            clocks.remove(state.id());
            write(stack, null);
            return null;
        }
        if (elapsed == 0) return state;
        State advanced = new State(state.id(), (int) charges, remaining);
        write(stack, advanced);
        return advanced;
    }

    private void scan(Player player) {
        int now = Bukkit.getCurrentTick();
        for (ItemStack stack : player.getInventory().getContents()) settle(player, stack);
        settle(player, player.getItemOnCursor());
        Map<UUID, Integer> clocks = carriedSince.get(player.getUniqueId());
        if (clocks != null) {
            clocks.values().removeIf(last -> last != now);
            if (clocks.isEmpty()) carriedSince.remove(player.getUniqueId());
        }
    }

    private void display(Player player) {
        ItemStack held = player.getInventory().getItemInMainHand();
        if (!enchantedSpear(held)) held = player.getInventory().getItemInOffHand();
        if (!enchantedSpear(held)) {
            if (displaying.remove(player.getUniqueId())) player.sendActionBar(Component.empty());
            return;
        }
        Rule rule = rules.get(held.getType());
        State state = read(held);
        int charges = state == null ? rule.capacity() : state.charges();
        String text = "Lunge " + charges + "/" + rule.capacity();
        if (state != null) text += "  •  Next charge in " + Math.ceilDiv(state.remaining(), 20) + "s";
        player.sendActionBar(Component.text(text));
        displaying.add(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void drop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        State state = settle(player, event.getItemDrop().getItemStack());
        if (state != null) clocks(player).remove(state.id());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player) {
            State state = read(event.getItem().getItemStack());
            if (state != null) clocks(player).put(state.id(), Bukkit.getCurrentTick());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) inventoryTransition(player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void drag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player) inventoryTransition(player);
    }

    private void inventoryTransition(Player player) {
        // Settle the outgoing stacks before vanilla copies them to the destination.
        // Reobserve on the following tick to start any newly carried timers.
        scan(player);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) scan(player);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        scan(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        scan(player);
        carriedSince.remove(player.getUniqueId());
        displaying.remove(player.getUniqueId());
    }
}
