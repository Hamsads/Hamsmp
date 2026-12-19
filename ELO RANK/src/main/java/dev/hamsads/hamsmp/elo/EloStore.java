package dev.hamsads.hamsmp.elo;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** One file per player in plugins/Hamsmp/players, holding their elo and which advancements already paid out. */
public final class EloStore {
    private final JavaPlugin plugin;
    private final File folder;
    private final Map<UUID, Data> cache = new HashMap<>();

    /** A player's saved data. */
    public static final class Data {
        int elo;
        final Set<String> rewarded = new HashSet<>();

        public int elo() {
            return elo;
        }
    }

    public EloStore(JavaPlugin plugin) {
        this.plugin = plugin;
        folder = new File(plugin.getDataFolder(), "players");
    }

    /** Loads the player's file the first time it is needed. Players with no file start at 0. */
    public Data get(UUID id) {
        return cache.computeIfAbsent(id, this::load);
    }

    public int elo(UUID id) {
        return get(id).elo;
    }

    /** Sets elo, never below 0, and saves straight away. Returns the new value. */
    public int set(UUID id, int value) {
        Data data = get(id);
        data.elo = Math.max(0, value);
        save(id, data);
        return data.elo;
    }

    /** Adds a positive or negative amount, never going below 0. Returns the new value. */
    public int adjust(UUID id, int amount) {
        long next = (long) elo(id) + amount;
        return set(id, (int) Math.max(0, Math.min(Integer.MAX_VALUE, next)));
    }

    /** True the first time an advancement is rewarded for this player, false if it already paid out. */
    public boolean markRewarded(UUID id, String advancement) {
        Data data = get(id);
        if (!data.rewarded.add(advancement)) return false;
        save(id, data);
        return true;
    }

    /** Drops the cached copy when a player leaves. The file stays on disk. */
    public void unload(UUID id) {
        cache.remove(id);
    }

    private Data load(UUID id) {
        Data data = new Data();
        File file = file(id);
        if (!file.exists()) return data;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        data.elo = Math.max(0, yaml.getInt("elo", 0));
        data.rewarded.addAll(yaml.getStringList("rewarded-advancements"));
        return data;
    }

    private void save(UUID id, Data data) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("elo", data.elo);
        yaml.set("rewarded-advancements", List.copyOf(data.rewarded));
        try {
            if (!folder.exists() && !folder.mkdirs()) throw new IOException("could not create " + folder);
            yaml.save(file(id));
        } catch (IOException error) {
            plugin.getLogger().warning("Could not save elo for " + id + ": " + error.getMessage());
        }
    }

    private File file(UUID id) {
        return new File(folder, id + ".yml");
    }
}
