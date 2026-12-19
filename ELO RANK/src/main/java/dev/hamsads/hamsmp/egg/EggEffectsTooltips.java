package dev.hamsads.hamsmp.egg;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

final class EggEffectsTooltips {
    private static final String LINE_MARKER = "hamsmp.egg.self_splash";
    private final Map<UUID, BitSet> displayed = new HashMap<>();
    private final Method getHandle;
    private final Field connection;
    private final Method asNmsCopy;
    private final Constructor<?> inventoryPacket;
    private final Method sendPacket;

    // Paper 26.3 has no API for a viewer-specific inventory slot. Its vanilla packet
    // targets the player's inventory directly, independent of which container is open.
    EggEffectsTooltips() {
        try {
            Class<?> craftPlayer = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer");
            getHandle = craftPlayer.getMethod("getHandle");
            connection = Class.forName("net.minecraft.server.level.ServerPlayer").getField("connection");
            Class<?> craftStack = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack");
            asNmsCopy = craftStack.getMethod("asNMSCopy", ItemStack.class);
            inventoryPacket = Class.forName("net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket")
                    .getConstructor(int.class, asNmsCopy.getReturnType());
            sendPacket = connection.getType().getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"));
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Cannot initialize the Paper 26.3 inventory tooltip adapter", ex);
        }
    }

    void refresh(Player player, boolean holder) {
        UUID id = player.getUniqueId();
        BitSet previous = displayed.remove(id);
        if (previous == null && !holder) return;
        BitSet current = new BitSet();
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack real = inventory.getItem(slot);
            ItemStack preview = holder && real != null ? preview(real) : null;
            if (preview != null) {
                send(player, slot, preview);
                current.set(slot);
            } else if (previous != null && previous.get(slot)) {
                send(player, slot, real);
            }
        }
        if (!current.isEmpty()) displayed.put(id, current);
    }

    private static ItemStack preview(ItemStack real) {
        if (real.getType() != Material.SPLASH_POTION) return null;
        var contents = real.getData(DataComponentTypes.POTION_CONTENTS);
        if (contents == null) return null;
        var existing = real.getData(DataComponentTypes.LORE);
        List<Component> lines = existing == null ? new ArrayList<>() : new ArrayList<>(existing.lines());
        int originalLines = lines.size();
        for (var effect : contents.allEffects()) {
            int base = EggEffects.baseDuration(real, effect);
            int full = EggEffects.enhancedDuration(base);
            if (full == 0 || lines.size() >= 256) continue;
            String range = base == 3600 ? "3:00–8:00" : "1:30–3:00";
            lines.add(Component.text("Dragon egg self-splash · ", NamedTextColor.LIGHT_PURPLE)
                    .append(Component.translatable(effect.getType().translationKey()))
                    .append(Component.text(" " + range))
                    .decoration(TextDecoration.ITALIC, false).insertion(LINE_MARKER));
        }
        if (originalLines == lines.size()) return null;
        ItemStack preview = real.clone();
        preview.setData(DataComponentTypes.LORE, ItemLore.lore(lines));
        return preview;
    }

    void stripClientLore(InventoryCreativeEvent event) {
        // Creative inventory packets can submit the client's displayed stack to the server.
        // Survival clicks only transmit hashes. The real potion never needs editing.
        ItemStack item = event.getCursor();
        if (item.getType() != Material.SPLASH_POTION) return;
        var lore = item.getData(DataComponentTypes.LORE);
        if (lore == null) return;
        var clean = lore.lines().stream().filter(line -> !LINE_MARKER.equals(line.insertion())).toList();
        if (clean.size() == lore.lines().size()) return;
        ItemStack copy = item.clone();
        if (clean.isEmpty()) copy.resetData(DataComponentTypes.LORE);
        else copy.setData(DataComponentTypes.LORE, ItemLore.lore(clean));
        event.setCursor(copy);
    }

    private void send(Player player, int slot, ItemStack item) {
        try {
            Object stack = asNmsCopy.invoke(null, item);
            Object packet = inventoryPacket.newInstance(slot, stack);
            sendPacket.invoke(connection.get(getHandle.invoke(player)), packet);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Cannot send the Paper 26.3 inventory tooltip", ex);
        }
    }
}
