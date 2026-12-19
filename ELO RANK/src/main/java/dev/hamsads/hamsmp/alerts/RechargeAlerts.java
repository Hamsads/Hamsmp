package dev.hamsads.hamsmp.alerts;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Shared "Recharged" messages and the recharge ding for spears and maces. Messages show one at a time,
 * so a mace and a spear finishing together take turns on the action bar, and only one ding plays per tick.
 */
public final class RechargeAlerts {
    private static final int SHOW_TICKS = 60;
    private final JavaPlugin plugin;
    private final Map<UUID, Deque<String>> queue = new HashMap<>();
    private final Map<UUID, String> current = new HashMap<>();
    private final Map<UUID, Integer> shownUntil = new HashMap<>();
    private final Map<UUID, Integer> lastDing = new HashMap<>();
    private BukkitTask task;

    public RechargeAlerts(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 0L, 5L);
    }

    public void stop() {
        if (task != null) task.cancel();
        current.clear();
        queue.clear();
        shownUntil.clear();
    }

    /** Plays the recharge ding and queues a green message such as "Mace Recharged". */
    public void announce(Player player, String text) {
        ding(player);
        queue.computeIfAbsent(player.getUniqueId(), id -> new ArrayDeque<>()).addLast(text);
    }

    /** Plays the ding once per tick, however many recharges finish on that tick. */
    public void ding(Player player) {
        int now = Bukkit.getCurrentTick();
        Integer previous = lastDing.put(player.getUniqueId(), now);
        if (previous != null && previous == now) return;
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.5f);
    }

    /** True while a recharged message is showing or waiting. Countdowns stay off the action bar meanwhile. */
    public boolean busy(Player player) {
        UUID id = player.getUniqueId();
        Deque<String> pending = queue.get(id);
        return current.containsKey(id) || (pending != null && !pending.isEmpty());
    }

    /** Removes a message that is waiting or showing, such as "Spear Recharged" when a lunge starts. */
    public void clear(Player player, String text) {
        UUID id = player.getUniqueId();
        Deque<String> pending = queue.get(id);
        if (pending != null) pending.removeIf(text::equals);
        if (text.equals(current.get(id))) {
            current.remove(id);
            shownUntil.remove(id);
        }
    }

    private void tick() {
        int now = Bukkit.getCurrentTick();
        Set<UUID> ids = new HashSet<>(queue.keySet());
        ids.addAll(current.keySet());
        for (UUID id : ids) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                forget(id);
                continue;
            }
            if (current.containsKey(id) && now >= shownUntil.get(id)) {
                current.remove(id);
                shownUntil.remove(id);
            }
            Deque<String> pending = queue.get(id);
            if (!current.containsKey(id) && pending != null && !pending.isEmpty()) {
                current.put(id, pending.pollFirst());
                shownUntil.put(id, now + SHOW_TICKS);
            }
            if (pending != null && pending.isEmpty()) queue.remove(id);
            if (current.containsKey(id)) {
                player.sendActionBar(Component.text(current.get(id), NamedTextColor.GREEN));
            } else if (!queue.containsKey(id)) {
                forget(id);
            }
        }
    }

    private void forget(UUID id) {
        queue.remove(id);
        current.remove(id);
        shownUntil.remove(id);
    }
}
