package dev.hamsads.hamsmp.config;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** One YAML file per feature in the plugin folder. Each file is created from its bundled default if missing. */
public final class Settings {
    private final JavaPlugin plugin;
    private final Map<String, YamlConfiguration> files = new HashMap<>();

    public Settings(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /** Returns the named file, loading it from disk the first time it is needed. */
    public YamlConfiguration get(String name) {
        return files.computeIfAbsent(name, this::load);
    }

    /** Changes one value and saves the file straight away. */
    public void set(String name, String path, Object value) {
        get(name).set(path, value);
        try {
            get(name).save(new File(plugin.getDataFolder(), name));
        } catch (IOException error) {
            plugin.getLogger().warning("Could not save " + name + ": " + error.getMessage());
        }
    }

    /** Forgets every cached file, so the next read comes from disk. */
    public void reload() {
        files.clear();
    }

    private YamlConfiguration load(String name) {
        File file = new File(plugin.getDataFolder(), name);
        if (!file.exists()) plugin.saveResource(name, false);
        return YamlConfiguration.loadConfiguration(file);
    }
}
