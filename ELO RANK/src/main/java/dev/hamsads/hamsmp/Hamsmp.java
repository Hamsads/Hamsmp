package dev.hamsads.hamsmp;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import dev.hamsads.hamsmp.egg.EggEffects;
import dev.hamsads.hamsmp.egg.EggProtection;
import dev.hamsads.hamsmp.shield.ShieldStuns;
import dev.hamsads.hamsmp.spear.SpearCharges;
import org.bukkit.command.CommandSender;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class Hamsmp extends JavaPlugin {
    private SpearCharges spears;
    private ShieldStuns stuns;
    private EggProtection egg;
    private EggEffects effects;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        spears = new SpearCharges(this);
        stuns = new ShieldStuns(this);
        egg = new EggProtection(this);
        effects = new EggEffects(this, egg);
        for (Listener listener : List.of(stuns, spears, egg, effects)) {
            getServer().getPluginManager().registerEvents(listener, this);
        }
        egg.start();
        effects.start();
        spears.start();
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            var version = Commands.literal("version")
                    .executes(context -> sendVersion(context.getSource().getSender()));
            // Keep Paper's existing plugin lookup, permissions and tab completion.
            var original = event.registrar().getDispatcher().getRoot().getChild("bukkit:version");
            if (original != null) {
                original.getChildren().forEach(child -> version.then(
                        child.createBuilder().requires(source -> original.canUse(source) && child.canUse(source))));
            }
            event.registrar().register(version.build(), "Show the Hamsmp plugin version");
            event.registrar().register(adminCommand().build(), "Configure dragon egg effects");
        });
    }

    private int sendVersion(CommandSender sender) {
        sender.sendPlainMessage("Hamsmp VERSION: " + getPluginMeta().getVersion());
        sender.sendPlainMessage("Welcome to the official Hamsmp Plugin!");
        sender.sendPlainMessage("Author(s): Hamsads");
        return Command.SINGLE_SUCCESS;
    }

    private LiteralArgumentBuilder<CommandSourceStack> adminCommand() {
        var eggCommand = Commands.literal("egg");
        for (String effect : List.of("invisibility", "glowing")) {
            var effectCommand = Commands.literal(effect);
            for (String dimension : List.of("overworld", "nether", "end")) {
                var dimensionCommand = Commands.literal(dimension);
                for (String value : List.of("on", "off")) {
                    dimensionCommand.then(Commands.literal(value).executes(context -> {
                        getConfig().set("dragon-egg.effects." + effect + "." + dimension, value.equals("on"));
                        saveConfig();
                        effects.refreshAll();
                        context.getSource().getSender().sendPlainMessage(
                                "Dragon egg " + effect + " in the " + dimension + " is " + value + ".");
                        return Command.SINGLE_SUCCESS;
                    }));
                }
                effectCommand.then(dimensionCommand);
            }
            eggCommand.then(effectCommand);
        }
        return Commands.literal("hamsmp").requires(source -> source.getSender().hasPermission("hamsmp.admin"))
                .then(eggCommand);
    }

    @Override
    public void onDisable() {
        if (effects != null) effects.stop();
        if (egg != null) egg.stop();
        if (spears != null) spears.stop();
        if (stuns != null) stuns.stop();
    }
}
