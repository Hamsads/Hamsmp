package dev.hamsads.hamsmp.elo;

import dev.hamsads.hamsmp.config.Settings;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Gives elo for each advancement a player completes, including ones granted by command.
 * Recipe unlocks and tab roots give nothing, and each advancement only pays out once per player.
 */
public final class AdvancementElo implements Listener {
    private static final String FILE = "elo.yml";
    private final Settings settings;
    private final EloStore store;

    public AdvancementElo(Settings settings, EloStore store) {
        this.settings = settings;
        this.store = store;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void completed(PlayerAdvancementDoneEvent event) {
        Advancement advancement = event.getAdvancement();
        if (!counts(advancement)) return;
        Player player = event.getPlayer();
        String key = advancement.getKey().toString();
        if (!store.markRewarded(player.getUniqueId(), key)) return;
        store.adjust(player.getUniqueId(), settings.get(FILE).getInt("elo.per-advancement", 20));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        store.unload(event.getPlayer().getUniqueId());
    }

    /** Only advancements shown in the advancement screen count. Recipe unlocks and tab roots do not. */
    public static boolean counts(Advancement advancement) {
        NamespacedKey key = advancement.getKey();
        String path = key.getKey();
        if (path.startsWith("recipes/") || path.endsWith("/root")) return false;
        return advancement.getDisplay() != null;
    }
}
