package dev.hamsads.hamsmp.egg;

import dev.hamsads.hamsmp.config.Settings;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import io.papermc.paper.event.block.DragonEggFormEvent;
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Shelf;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/** Protects the portable egg through ordinary Paper inventory, item and block events. */
public final class EggProtection implements Listener {
    private final JavaPlugin plugin;
    private final Settings settings;
    private final NamespacedKey identityKey;
    private final NamespacedKey ownerKey;
    private final NamespacedKey firstNestKey;
    private final NamespacedKey recoveryItemKey;
    private final NamespacedKey placedKey;
    private final Map<UUID, Item> drops = new LinkedHashMap<>();
    private World primaryWorld;
    private String identity;
    private String owner;
    private final Set<String> placed = new LinkedHashSet<>();
    private final Set<UUID> fallingEggs = new HashSet<>();
    private BukkitTask task;
    private int ticks;
    private boolean auditRequested;
    private Location deathDrop;

    public EggProtection(JavaPlugin plugin, Settings settings) {
        this.plugin = plugin;
        this.settings = settings;
        identityKey = new NamespacedKey(plugin, "dragon_egg_identity");
        ownerKey = new NamespacedKey(plugin, "dragon_egg_owner");
        firstNestKey = new NamespacedKey(plugin, "dragon_egg_nest");
        recoveryItemKey = new NamespacedKey(plugin, "dragon_egg_pending_recovery");
        placedKey = new NamespacedKey(plugin, "dragon_egg_placed");
    }

    public void start() {
        primaryWorld = Bukkit.getWorlds().stream()
                .filter(world -> world.getEnvironment() == World.Environment.NORMAL)
                .findFirst().orElse(Bukkit.getWorlds().getFirst());
        identity = primaryWorld.getPersistentDataContainer().get(identityKey, PersistentDataType.STRING);
        owner = primaryWorld.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        String savedPlaced = primaryWorld.getPersistentDataContainer().get(placedKey, PersistentDataType.STRING);
        if (savedPlaced != null) placed.addAll(java.util.List.of(savedPlaced.split(";")));
        if (primaryWorld.getPersistentDataContainer().has(recoveryItemKey, PersistentDataType.BYTE_ARRAY)) {
            recoverPending();
        }
        for (World world : Bukkit.getWorlds()) {
            for (Item item : world.getEntitiesByClass(Item.class)) track(item);
        }
        audit();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void stop() {
        if (task != null) task.cancel();
        drops.clear();
    }

    private static boolean isEgg(ItemStack item) {
        return item != null && item.getType() == Material.DRAGON_EGG;
    }

    private static boolean isEgg(Block block) {
        return block.getType() == Material.DRAGON_EGG;
    }

    public boolean isHolder(Player player) {
        if (player.isDead() || !player.getUniqueId().toString().equals(owner)) return false;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (signed(item)) return true;
        }
        return signed(player.getInventory().getItemInOffHand());
    }

    private boolean signed(ItemStack item) {
        return identity != null && isEgg(item)
                && identity.equals(item.getPersistentDataContainer().get(identityKey, PersistentDataType.STRING));
    }

    private void track(Item item) {
        if (!isEgg(item.getItemStack())) return;
        item.setInvulnerable(true);
        item.setUnlimitedLifetime(true);
        item.setCanMobPickup(false);
        drops.put(item.getUniqueId(), item);
    }

    private void tick() {
        deathDrop = null;
        // Teleport the actual item before the native void discard, including cross-world returns.
        int voidDepth = Math.max(0, settings.get("egg.yml").getInt("dragon-egg.recovery.void-depth", 60));
        for (Item item : java.util.List.copyOf(drops.values())) {
            if (item.isValid() && item.getY() <= (double) item.getWorld().getMinHeight() - voidDepth) {
                if (item.teleport(recoveryLocation())) {
                    Entity moved = Bukkit.getEntity(item.getUniqueId());
                    if (moved instanceof Item recovered) {
                        recovered.setVelocity(new Vector());
                        track(recovered);
                    }
                }
            }
        }
        if (++ticks >= 20 || auditRequested) {
            ticks = 0;
            auditRequested = false;
            audit();
        }
    }

    private Location recoveryLocation() {
        FileConfiguration config = settings.get("egg.yml");
        String section = "dragon-egg.recovery.";
        String name = config.getString(section + "world", "");
        World world = name == null || name.isBlank() ? primaryWorld : Bukkit.getWorld(name);
        if (world == null) return primaryWorld.getSpawnLocation();
        Location spawn = world.getSpawnLocation().getBlock().getLocation().add(0.5, 0.5, 0.5);
        if (config.getBoolean(section + "use-world-spawn", true)) return spawn;
        double x = config.getDouble(section + "x", 0.5);
        double y = config.getDouble(section + "y", 80);
        double z = config.getDouble(section + "z", 0.5);
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || Math.abs(x) > 29_999_984 || Math.abs(z) > 29_999_984
                || y < world.getMinHeight() || y >= world.getMaxHeight()) return spawn;
        return new Location(world, x, y, z);
    }

    /** A player inventory / cursor or a loaded ground entity can own the egg. Unloaded holders retain their data. */
    private void audit() {
        // Prefer the last known holder when a duplicate of an already signed egg is observed.
        Audit check = new Audit();
        if (owner != null) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (owner.equals(player.getUniqueId().toString())) {
                    check.canClaim = true;
                    check.player(player);
                }
            }
            for (Item item : java.util.List.copyOf(drops.values())) {
                if (owner.equals(item.getUniqueId().toString()) && item.isValid()) {
                    check.canClaim = true;
                    check.item(item);
                }
            }
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!player.getUniqueId().toString().equals(owner)) check.player(player);
        }
        for (Item item : java.util.List.copyOf(drops.values())) {
            if (!item.getUniqueId().toString().equals(owner)) check.item(item);
        }
        if (check.holder != null) setOwner(check.holder);
    }

    private void setOwner(UUID id) {
        String next = id.toString();
        if (next.equals(owner)) return;
        owner = next;
        primaryWorld.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, owner);
    }

    private final class Audit {
        UUID holder;
        boolean canClaim = owner == null;

        void player(Player player) {
            PlayerInventory inventory = player.getInventory();
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                ItemStack stack = inventory.getItem(slot);
                if (isEgg(stack)) {
                    ItemStack kept = keep(stack, player.getUniqueId());
                    if (kept != stack) inventory.setItem(slot, kept);
                }
            }
            ItemStack cursor = player.getItemOnCursor();
            if (isEgg(cursor)) {
                ItemStack kept = keep(cursor, player.getUniqueId());
                if (kept != cursor) player.setItemOnCursor(kept);
            }
        }

        void item(Item item) {
            if (!item.isValid()) {
                drops.remove(item.getUniqueId(), item);
                return;
            }
            ItemStack stack = item.getItemStack();
            ItemStack kept = keep(stack, item.getUniqueId());
            if (kept == null) item.remove();
            else if (kept != stack) item.setItemStack(kept);
        }

        ItemStack keep(ItemStack stack, UUID location) {
            String signature = stack.getPersistentDataContainer().get(identityKey, PersistentDataType.STRING);
            // A legacy stack may be split to nominate a single egg without discarding existing items.
            if (identity == null && stack.getAmount() != 1) return stack;
            // Preserve other pre-existing eggs for the operator. They never confer possession.
            if (identity != null && !identity.equals(signature)) {
                // A signature from an earlier purge belongs to a deleted identity, so remove it.
                return signature != null ? null : stack;
            }
            if (holder != null) return null;
            // An offline player's inventory or an unloaded ground entity still owns its egg.
            // A matching copy seen elsewhere must not displace it when that holder is unavailable.
            if (!canClaim) return stack;
            boolean adopting = identity == null;
            if (adopting) {
                identity = signature == null ? UUID.randomUUID().toString() : signature;
                primaryWorld.getPersistentDataContainer().set(identityKey, PersistentDataType.STRING, identity);
            }
            holder = location;
            if (!adopting && stack.getAmount() == 1) return stack;
            ItemStack single = stack.clone();
            single.setAmount(1);
            ItemMeta meta = single.getItemMeta();
            meta.getPersistentDataContainer().set(identityKey, PersistentDataType.STRING, identity);
            single.setItemMeta(meta);
            return single;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTask(plugin, this::audit);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void spawn(ItemSpawnEvent event) {
        Item item = event.getEntity();
        if (!isEgg(item.getItemStack())) return;
        if (!fallingEggs.isEmpty() && identity != null && !signed(item.getItemStack())) {
            // The egg dropped from its fall: it is the same egg, so it keeps its identity.
            fallingEggs.clear();
            item.setItemStack(signedEgg());
        }
        if (identity == null && item.getItemStack().getAmount() == 1) {
            Audit first = new Audit();
            item.setItemStack(first.keep(item.getItemStack(), item.getUniqueId()));
            setOwner(item.getUniqueId());
        } else if (signed(item.getItemStack()) && deathDrop != null && item.getWorld().equals(deathDrop.getWorld())
                && item.getLocation().distanceSquared(deathDrop) < 9) {
            setOwner(item.getUniqueId());
            deathDrop = null;
        }
        track(item);
        auditRequested = true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (event.getPlayer().getUniqueId().toString().equals(owner) && signed(event.getItemDrop().getItemStack())) {
            setOwner(event.getItemDrop().getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && event.getRemaining() == 0
                && event.getItem().getUniqueId().toString().equals(owner) && signed(event.getItem().getItemStack())) {
            setOwner(player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void death(PlayerDeathEvent event) {
        if (event.getPlayer().getUniqueId().toString().equals(owner) && event.getDrops().stream().anyMatch(this::signed)) {
            deathDrop = event.getPlayer().getLocation();
        }
    }

    @EventHandler
    public void onSlot(PlayerInventorySlotChangeEvent event) {
        if (isEgg(event.getNewItemStack()) || isEgg(event.getOldItemStack())) auditRequested = true;
    }

    @EventHandler
    public void load(EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) if (entity instanceof Item item) track(item);
    }

    @EventHandler
    public void unload(EntitiesUnloadEvent event) {
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Item item) drops.remove(item.getUniqueId(), item);
        }
    }

    @EventHandler
    public void remove(EntityRemoveEvent event) {
        if (!(event.getEntity() instanceof Item item) || !isEgg(item.getItemStack())) return;
        drops.remove(item.getUniqueId(), item);
        // Covers an item spawned already below the kill plane, e.g. a player's void death drop.
        if (event.getCause() == EntityRemoveEvent.Cause.OUT_OF_WORLD) {
            ItemStack stack = item.getItemStack().clone();
            if (signed(stack) && item.getUniqueId().toString().equals(owner)) {
                primaryWorld.getPersistentDataContainer().set(recoveryItemKey, PersistentDataType.BYTE_ARRAY, stack.serializeAsBytes());
                Bukkit.getScheduler().runTask(plugin, this::recoverPending);
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                Location destination = recoveryLocation();
                destination.getWorld().dropItem(destination, stack, recovered -> recovered.setVelocity(new Vector()));
            });
        }
    }

    private void recoverPending() {
        var data = primaryWorld.getPersistentDataContainer();
        byte[] bytes = data.get(recoveryItemKey, PersistentDataType.BYTE_ARRAY);
        if (bytes == null) return;
        Location location = recoveryLocation();
        Item recovered = location.getWorld().dropItem(location, ItemStack.deserializeBytes(bytes),
                item -> item.setVelocity(new Vector()));
        if (recovered.isValid()) {
            setOwner(recovered.getUniqueId());
            data.remove(recoveryItemKey);
        } else {
            Bukkit.getScheduler().runTaskLater(plugin, this::recoverPending, 20L);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void damage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Item item && isEgg(item.getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void despawn(ItemDespawnEvent event) {
        if (isEgg(event.getEntity().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void merge(ItemMergeEvent event) {
        if (isEgg(event.getEntity().getItemStack()) || isEgg(event.getTarget().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player) && isEgg(event.getItem().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void hopper(InventoryPickupItemEvent event) {
        if (isEgg(event.getItem().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void move(InventoryMoveItemEvent event) {
        if (isEgg(event.getItem())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void dispense(BlockDispenseEvent event) {
        if (isEgg(event.getItem())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void click(InventoryClickEvent event) {
        ItemStack cursor = event.getCursor();
        ItemStack current = event.getCurrentItem();
        boolean onPlayer = event.getClickedInventory() instanceof PlayerInventory;
        boolean inTop = event.getClickedInventory() != null && !onPlayer;
        PlayerInventory inventory = event.getWhoClicked().getInventory();
        int hotbarSlot = event.getHotbarButton();
        ItemStack swapped = event.getClick() == ClickType.SWAP_OFFHAND ? inventory.getItemInOffHand()
                : hotbarSlot >= 0 && hotbarSlot <= 8 ? inventory.getItem(hotbarSlot) : null;
        if (event instanceof InventoryCreativeEvent && (isEgg(cursor) || isEgg(current))) {
            event.setCancelled(true);
            resync(event.getWhoClicked());
            return;
        }
        if (event.getAction() == InventoryAction.CLONE_STACK && isEgg(current)
                || inTop && (isEgg(cursor) || isEgg(swapped))
                || event.isShiftClick() && onPlayer && isEgg(current)
                        && event.getView().getTopInventory().getType() != InventoryType.CRAFTING
                || isEgg(cursor) && isBundle(current)
                || isEgg(current) && isBundle(cursor)
                || event.getAction() == InventoryAction.COLLECT_TO_CURSOR && isEgg(cursor)) {
            event.setCancelled(true);
            resync(event.getWhoClicked());
        }
    }

    // A cancelled click can leave the client showing an item the server removed, so resend the real inventory.
    private void resync(HumanEntity who) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (who instanceof Player player) player.updateInventory();
            auditRequested = true;
        });
    }

    private static boolean isBundle(ItemStack item) {
        return item != null && item.getItemMeta() instanceof BundleMeta;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drag(InventoryDragEvent event) {
        if (isEgg(event.getOldCursor()) && event.getRawSlots().stream()
                .anyMatch(slot -> !(event.getView().getInventory(slot) instanceof PlayerInventory))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interact(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null || event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (isEgg(block) && event.getHand() == EquipmentSlot.HAND
                && event.useInteractedBlock() != Event.Result.DENY) {
            event.setCancelled(true);
            if (event.getPlayer().getGameMode() == GameMode.SURVIVAL && !isPlaced(block)) {
                event.getPlayer().breakBlock(block);
            }
        } else if (block.getType() == Material.DECORATED_POT && isEgg(event.getItem())) {
            event.setCancelled(true);
        } else if (event.getHand() == EquipmentSlot.HAND && block.getBlockData() instanceof Shelf shelf
                && shelf.getFacing() == event.getBlockFace() && shelfWouldStoreEgg(event.getPlayer(), block, shelf)) {
            event.setCancelled(true);
        }
    }

    private boolean shelfWouldStoreEgg(Player player, Block block, Shelf shelf) {
        PlayerInventory inventory = player.getInventory();
        if (!shelf.isPowered()) return isEgg(inventory.getItemInMainHand());
        // Each connected powered shelf exchanges three slots starting at the right end of the hotbar.
        int firstSlot = switch (shelf.getSideChain()) {
            case UNCONNECTED -> 6;
            case CENTER -> 0;
            case LEFT, RIGHT -> {
                BlockFace side = shelf.getFacing().getModX() == 0 ? BlockFace.EAST : BlockFace.NORTH;
                yield connectsToCenter(block.getRelative(side), shelf) || connectsToCenter(block.getRelative(side.getOppositeFace()), shelf) ? 0 : 3;
            }
        };
        for (int slot = firstSlot; slot < 9; slot++) {
            if (isEgg(inventory.getItem(slot))) return true;
        }
        return false;
    }

    private boolean connectsToCenter(Block block, Shelf shelf) {
        return block.getBlockData() instanceof Shelf neighbor && neighbor.isPowered()
                && neighbor.getFacing() == shelf.getFacing() && neighbor.getSideChain() == Shelf.ChainPart.CENTER;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void form(DragonEggFormEvent event) {
        if (identity != null || primaryWorld.getPersistentDataContainer().has(firstNestKey)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void rememberFirstNest(DragonEggFormEvent event) {
        primaryWorld.getPersistentDataContainer().set(firstNestKey, PersistentDataType.BYTE, (byte) 1);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interactEntity(PlayerInteractEntityEvent event) {
        if (isEgg(event.getPlayer().getInventory().getItem(event.getHand()))) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interactAtEntity(PlayerInteractAtEntityEvent event) {
        interactEntity(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void armorStand(PlayerArmorStandManipulateEvent event) {
        if (isEgg(event.getPlayerItem())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) {
        if (!isEgg(event.getItemInHand())) return;
        // Only the signed egg can be placed, and only one placed egg is tracked at a time.
        if (!signed(event.getItemInHand())) {
            event.setCancelled(true);
            return;
        }
        placed.add(encode(event.getBlockPlaced().getLocation()));
        savePlaced();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void breakEgg(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!isEgg(block)) return;
        // A placed egg cannot be broken directly. It is only obtained by letting it fall.
        if (isPlaced(block)) {
            event.setCancelled(true);
            return;
        }
        if (identity != null || event.getPlayer().getGameMode() == GameMode.CREATIVE) {
            event.setCancelled(true);
        }
    }

    private static String encode(Location location) {
        return location.getWorld().getName() + "|" + location.getBlockX() + "|" + location.getBlockY()
                + "|" + location.getBlockZ();
    }

    private static Location decode(String value) {
        String[] parts = value.split("\\|");
        if (parts.length != 4) return null;
        World world = Bukkit.getWorld(parts[0]);
        if (world == null) return null;
        try {
            return new Location(world, Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private ItemStack signedEgg() {
        if (identity == null) {
            identity = UUID.randomUUID().toString();
            primaryWorld.getPersistentDataContainer().set(identityKey, PersistentDataType.STRING, identity);
        }
        ItemStack egg = ItemStack.of(Material.DRAGON_EGG);
        ItemMeta meta = egg.getItemMeta();
        meta.getPersistentDataContainer().set(identityKey, PersistentDataType.STRING, identity);
        egg.setItemMeta(meta);
        return egg;
    }

    /** Admin purge: removes every loaded egg item, the placed egg and any copies held by players online. */
    public int purge() {
        int removed = 0;
        for (World world : Bukkit.getWorlds()) {
            for (FallingBlock falling : world.getEntitiesByClass(FallingBlock.class)) {
                if (falling.getBlockData().getMaterial() == Material.DRAGON_EGG) {
                    falling.remove();
                    removed++;
                }
            }
            for (Item item : world.getEntitiesByClass(Item.class)) {
                if (isEgg(item.getItemStack())) {
                    drops.remove(item.getUniqueId(), item);
                    item.remove();
                    removed++;
                }
            }
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerInventory inventory = player.getInventory();
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                if (isEgg(inventory.getItem(slot))) {
                    inventory.setItem(slot, null);
                    removed++;
                }
            }
            if (isEgg(player.getItemOnCursor())) {
                player.setItemOnCursor(null);
                removed++;
            }
        }
        for (String spot : placed) {
            Location location = decode(spot);
            if (location != null && isEgg(location.getBlock())) {
                location.getBlock().setType(Material.AIR);
                removed++;
            }
        }
        placed.clear();
        fallingEggs.clear();
        // A new identity makes every older copy stale. Copies in unloaded chunks or offline inventories
        // are removed the next time they are seen.
        identity = UUID.randomUUID().toString();
        primaryWorld.getPersistentDataContainer().set(identityKey, PersistentDataType.STRING, identity);
        owner = null;
        var data = primaryWorld.getPersistentDataContainer();
        data.remove(ownerKey);
        data.remove(placedKey);
        data.remove(recoveryItemKey);
        drops.clear();
        auditRequested = true;
        return removed;
    }

    /** Gives the target the single signed egg. Call purge first so no other copy remains. */
    public void restore(Player target) {
        for (ItemStack rest : target.getInventory().addItem(signedEgg()).values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), rest);
        }
        setOwner(target.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectFirstHarvest(BlockDropItemEvent event) {
        if (identity != null || event.getBlockState().getType() != Material.DRAGON_EGG || isEgg(event.getBlock())) return;
        if (event.getItems().stream().noneMatch(item -> isEgg(item.getItemStack()))) {
            // Paper fires the drop event even when block drops are disabled in this world.
            Location location = event.getBlock().getLocation().add(0.5, 0.5, 0.5);
            Item drop = location.getWorld().createEntity(location, Item.class);
            drop.setItemStack(ItemStack.of(Material.DRAGON_EGG));
            event.getItems().add(drop);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void fall(EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof FallingBlock falling && fallingEggs.contains(falling.getUniqueId())
                && event.getTo() == Material.DRAGON_EGG) {
            // The falling egg has come to rest as a block again, so it is tracked as placed here.
            fallingEggs.remove(falling.getUniqueId());
            placed.add(encode(event.getBlock().getLocation()));
            savePlaced();
            return;
        }
        if (!isEgg(event.getBlock())) return;
        if (isPlaced(event.getBlock()) && event.getEntity() instanceof FallingBlock falling) {
            // A placed egg with nothing under it falls, and drops as the signed egg when it lands.
            fallingEggs.add(falling.getUniqueId());
            Bukkit.getScheduler().runTaskLater(plugin, () -> fallingEggs.remove(falling.getUniqueId()), 100L);
            placed.remove(encode(event.getBlock().getLocation()));
            savePlaced();
            return;
        }
        event.setCancelled(true);
    }

    private boolean isPlaced(Block block) {
        return placed.contains(encode(block.getLocation()));
    }

    private void savePlaced() {
        var data = primaryWorld.getPersistentDataContainer();
        if (placed.isEmpty()) data.remove(placedKey);
        else data.set(placedKey, PersistentDataType.STRING, String.join(";", placed));
    }

    // A placed egg cannot be mined, so the crack animation never starts. It is only obtained by falling.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void mineEgg(BlockDamageEvent event) {
        if (isPlaced(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void teleportBlock(BlockFromToEvent event) {
        if (isEgg(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void extend(BlockPistonExtendEvent event) {
        if (event.getBlocks().stream().anyMatch(EggProtection::isEgg)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void retract(BlockPistonRetractEvent event) {
        if (event.getBlocks().stream().anyMatch(EggProtection::isEgg)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void explosion(EntityExplodeEvent event) {
        event.blockList().removeIf(EggProtection::isEgg);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void explosion(BlockExplodeEvent event) {
        event.blockList().removeIf(EggProtection::isEgg);
    }
}
