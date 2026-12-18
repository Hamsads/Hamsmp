package dev.hamsads.hamsmp.egg;

import dev.hamsads.hamsmp.config.Settings;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

public final class EggEffects implements Listener {
    private final JavaPlugin plugin;
    private final Settings settings;
    private final EggProtection eggs;
    private final NamespacedKey thrower;
    private final NamespacedKey invisibility;
    private final NamespacedKey glowing;
    private final EggEffectsTooltips tooltips;
    private final Set<UUID> dirty = new HashSet<>();
    private final Map<UUID, Map<PotionEffectType, List<PotionEffect>>> incoming = new HashMap<>();
    private boolean changingOwnEffect;

    public EggEffects(JavaPlugin plugin, EggProtection eggs, Settings settings) {
        this.settings = settings;
        this.plugin = plugin;
        this.eggs = eggs;
        thrower = new NamespacedKey(plugin, "egg_splash_thrower");
        invisibility = new NamespacedKey(plugin, "egg_grants_invisibility");
        glowing = new NamespacedKey(plugin, "egg_grants_glowing");
        tooltips = new EggEffectsTooltips();
    }

    public void start() {
        refreshAll();
    }

    public void refreshAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            refresh(player, holdsEgg(player));
        }
    }

    public void stop() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            refresh(player, false);
        }
        dirty.clear();
        incoming.clear();
    }

    private boolean holdsEgg(Player player) {
        return !player.isDead() && eggs.isHolder(player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof ThrownPotion potion
                && potion.getShooter() instanceof Player holder && holdsEgg(holder)) {
            potion.getPersistentDataContainer().set(thrower, PersistentDataType.STRING, holder.getUniqueId().toString());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSplash(PotionSplashEvent event) {
        ThrownPotion potion = event.getPotion();
        if (!(potion.getShooter() instanceof Player holder) || !holdsEgg(holder)
                || !holder.getUniqueId().toString().equals(potion.getPersistentDataContainer().get(thrower, PersistentDataType.STRING))) {
            return;
        }

        double intensity = event.getIntensity(holder);
        if (intensity <= 0) return;
        ItemStack bottle = potion.getItem();
        for (PotionEffect effect : potion.getEffects()) {
            int base = baseDuration(bottle, effect);
            int full = enhancedDuration(base);
            if (full > 0) {
                // Vanilla proceeds to apply its normal shorter splash to everyone afterwards.
                int duration = Math.max(base, (int) Math.round(full * Math.min(1, intensity)));
                holder.addPotionEffect(effect.withDuration(duration));
            }
        }
    }

    static int baseDuration(ItemStack bottle, PotionEffect effect) {
        if (effect.isInfinite() || effect.getType().isInstant()
                || effect.getType().getEffectCategory() != PotionEffectType.Category.BENEFICIAL) {
            return 0;
        }
        float scale = bottle.getDataOrDefault(DataComponentTypes.POTION_DURATION_SCALE, 1.0F);
        return Math.round(effect.getDuration() * scale);
    }

    static int enhancedDuration(int ticks) {
        return switch (ticks) {
            case 3600 -> 9600;
            case 1800 -> 3600;
            default -> 0;
        };
    }

    private void refresh(Player player, boolean holder) {
        String dimension = switch (player.getWorld().getEnvironment()) {
            case NETHER -> "nether";
            case THE_END -> "end";
            default -> "overworld";
        };
        String prefix = "dragon-egg.effects.";
        boolean invisible = holder && settings.get("egg.yml").getBoolean(prefix + "invisibility." + dimension, true);
        boolean glow = holder && settings.get("egg.yml").getBoolean(prefix + "glowing." + dimension, !dimension.equals("overworld"));
        Map<PotionEffectType, List<PotionEffect>> replacements = incoming.remove(player.getUniqueId());
        changingOwnEffect = true;
        try {
            reconcile(player, PotionEffectType.INVISIBILITY, invisibility, invisible, replacements);
            reconcile(player, PotionEffectType.GLOWING, glowing, glow, replacements);
        } finally {
            changingOwnEffect = false;
        }
        tooltips.refresh(player, holder);
    }

    private void reconcile(Player player, PotionEffectType type, NamespacedKey marker, boolean enabled,
                           Map<PotionEffectType, List<PotionEffect>> replacements) {
        var data = player.getPersistentDataContainer();
        boolean granted = data.has(marker, PersistentDataType.BYTE);
        List<PotionEffect> external = replacements == null ? null : replacements.get(type);
        if (granted && (!enabled || external != null)) {
            // Clearing a lease also removes any hidden copy beneath a stronger external effect.
            // Replay same-tick external additions in order so vanilla handles their stacking.
            player.removePotionEffect(type);
            if (player.hasPotionEffect(type)) return; // Removal vetoed by another listener.
            data.remove(marker);
            if (external != null) {
                for (PotionEffect effect : external) player.addPotionEffect(effect);
            }
        }
        if (enabled && !player.hasPotionEffect(type)) {
            var permanent = new PotionEffect(type, PotionEffect.INFINITE_DURATION, 0, false, false, true);
            if (player.addPotionEffect(permanent)) data.set(marker, PersistentDataType.BYTE, (byte) 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEffect(EntityPotionEffectEvent event) {
        if (changingOwnEffect || !(event.getEntity() instanceof Player player)) return;
        PotionEffectType type = event.getModifiedType();
        if (!type.equals(PotionEffectType.INVISIBILITY) && !type.equals(PotionEffectType.GLOWING)) return;
        UUID id = player.getUniqueId();
        dirty.add(id);
        NamespacedKey marker = type.equals(PotionEffectType.INVISIBILITY) ? invisibility : glowing;
        if (!player.getPersistentDataContainer().has(marker, PersistentDataType.BYTE)) return;
        if (event.getNewEffect() == null) {
            player.getPersistentDataContainer().remove(marker);
            if (incoming.containsKey(id)) incoming.get(id).remove(type);
        } else {
            // An infinite effect of the same level would normally swallow e.g. a spectral
            // arrow or invisibility potion. Give that source precedence on the next refresh.
            incoming.computeIfAbsent(id, unused -> new HashMap<>())
                    .computeIfAbsent(type, unused -> new ArrayList<>()).add(event.getNewEffect());
        }
    }

    @EventHandler
    public void onTickEnd(ServerTickEndEvent event) {
        if (event.getTickNumber() % 20 == 0) {
            refreshAll(); // Also covers plugin inventory changes and client inventory resyncs.
        } else {
            for (UUID id : Set.copyOf(dirty)) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) refresh(player, holdsEgg(player));
            }
        }
        dirty.clear();
    }

    @EventHandler
    public void onSlotChange(PlayerInventorySlotChangeEvent event) {
        if (relevant(event.getOldItemStack()) || relevant(event.getNewItemStack())) {
            dirty.add(event.getPlayer().getUniqueId());
        }
    }

    private static boolean relevant(ItemStack item) {
        return item.getType() == Material.DRAGON_EGG || item.getType() == Material.SPLASH_POTION;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClick(InventoryClickEvent event) {
        dirty.add(event.getWhoClicked().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDrag(InventoryDragEvent event) {
        dirty.add(event.getWhoClicked().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOpen(InventoryOpenEvent event) {
        dirty.add(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        dirty.add(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCreative(InventoryCreativeEvent event) {
        tooltips.stripClientLore(event);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        dirty.add(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        refresh(event.getPlayer(), holdsEgg(event.getPlayer()));
        dirty.add(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        refresh(event.getPlayer(), false);
        dirty.remove(event.getPlayer().getUniqueId());
    }
}
