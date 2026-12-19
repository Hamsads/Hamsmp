package dev.hamsads.hamsmp;

import dev.hamsads.hamsmp.config.Settings;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.hamsads.hamsmp.alerts.RechargeAlerts;
import dev.hamsads.hamsmp.combat.CombatTweaks;
import dev.hamsads.hamsmp.egg.EggEffects;
import dev.hamsads.hamsmp.elo.AdvancementElo;
import dev.hamsads.hamsmp.elo.EloStore;
import dev.hamsads.hamsmp.egg.EggProtection;
import dev.hamsads.hamsmp.mace.MaceRules;
import dev.hamsads.hamsmp.shield.ShieldStuns;
import dev.hamsads.hamsmp.spear.SpearCharges;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class Hamsmp extends JavaPlugin {
    private static final String DISCORD = "https://discord.gg/PJWhDk2htC";

    private Settings settings;
    private SpearCharges spears;
    private ShieldStuns stuns;
    private EggProtection egg;
    private EggEffects effects;
    private CombatTweaks combat;
    private MaceRules mace;
    private RechargeAlerts alerts;
    private EloStore elo;
    private AdvancementElo advancementElo;

    @Override
    public void onEnable() {
        settings = new Settings(this);
        // Create every settings file now, so each one is visible in the folder from the start.
        settings.get("spears.yml");
        settings.get("egg.yml");
        settings.get("shield.yml");
        settings.get("combat.yml");
        settings.get("mace.yml");
        settings.get("elo.yml");
        alerts = new RechargeAlerts(this);
        spears = new SpearCharges(this, settings, alerts);
        stuns = new ShieldStuns(this, settings);
        egg = new EggProtection(this, settings);
        effects = new EggEffects(this, egg, settings);
        combat = new CombatTweaks(this, settings);
        mace = new MaceRules(this, settings, alerts);
        elo = new EloStore(this);
        advancementElo = new AdvancementElo(settings, elo);
        for (Listener listener : List.of(stuns, spears, egg, effects, combat, mace, advancementElo)) {
            getServer().getPluginManager().registerEvents(listener, this);
        }
        egg.start();
        effects.start();
        spears.start();
        alerts.start();
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(versionCommand("version").build(), "Show the Hamsmp plugin version");
            event.registrar().register(versionCommand("ver").build(), "Show the Hamsmp plugin version");
            event.registrar().register(adminCommand().build(), "Configure Hamsmp features");
            event.registrar().register(timerCommand().build(), "Turn your own cooldown timers on or off");
        });
    }

    // Builds the same command under a given name, so /ver and /version behave identically.
    private LiteralArgumentBuilder<CommandSourceStack> versionCommand(String label) {
        return Commands.literal(label)
                .executes(context -> {
                    // Plain /version keeps Paper's own Minecraft and server version output.
                    CommandSender sender = context.getSource().getSender();
                    return Bukkit.dispatchCommand(sender, "bukkit:version") ? Command.SINGLE_SUCCESS : 0;
                })
                .then(Commands.argument("plugin", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            for (Plugin plugin : getServer().getPluginManager().getPlugins()) {
                                builder.suggest(plugin.getName());
                            }
                            return builder.buildFuture();
                        })
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            String name = StringArgumentType.getString(context, "plugin");
                            if (name.equalsIgnoreCase(getPluginMeta().getName())) {
                                return sendVersion(sender);
                            }
                            // Other plugins keep Paper's own version output.
                            return Bukkit.dispatchCommand(sender, "bukkit:version " + name) ? Command.SINGLE_SUCCESS : 0;
                        }));
    }

    private int sendVersion(CommandSender sender) {
        sender.sendMessage(Component.empty());
        sender.sendMessage(Component.text("Hamsmp ", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD)
                .append(Component.text("v" + getPluginMeta().getVersion(), NamedTextColor.GREEN)));
        sender.sendMessage(Component.text("Author(s): ", NamedTextColor.DARK_PURPLE)
                .append(Component.text("Hamsads", NamedTextColor.GREEN)));
        sender.sendMessage(Component.text("Discord: ", NamedTextColor.DARK_PURPLE)
                .append(Component.text("discord.gg/PJWhDk2htC", NamedTextColor.BLUE, TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.openUrl(DISCORD))));
        sender.sendMessage(Component.empty());
        sender.sendMessage(Component.text("Welcome to the official Hamsmp Plugin!", NamedTextColor.GRAY));
        sender.sendMessage(Component.empty());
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
                        settings.set("egg.yml", "dragon-egg.effects." + effect + "." + dimension, value.equals("on"));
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

        eggCommand.then(Commands.literal("purge").executes(context -> {
            int removed = egg.purge();
            context.getSource().getSender().sendMessage(Component.text(
                    "Removed " + removed + " dragon egg(s). Use /hamsmp egg restore <player> to give a new one.",
                    NamedTextColor.GREEN));
            return Command.SINGLE_SUCCESS;
        }));
        eggCommand.then(Commands.literal("restore").then(Commands.argument("player", StringArgumentType.word())
                .suggests((context, builder) -> {
                    for (Player player : Bukkit.getOnlinePlayers()) {
                        builder.suggest(player.getName());
                    }
                    return builder.buildFuture();
                })
                .executes(context -> {
                    CommandSender sender = context.getSource().getSender();
                    Player target = Bukkit.getPlayerExact(StringArgumentType.getString(context, "player"));
                    if (target == null) {
                        sender.sendMessage(Component.text("That player is not online.", NamedTextColor.RED));
                        return 0;
                    }
                    int removed = egg.purge();
                    egg.restore(target);
                    sender.sendMessage(Component.text("Removed " + removed + " dragon egg(s) and gave one to "
                            + target.getName() + ".", NamedTextColor.GREEN));
                    return Command.SINGLE_SUCCESS;
                })));

        var lungeCommand = Commands.literal("lunge").then(Commands.literal("reset")
                .then(Commands.argument("player", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            for (Player player : Bukkit.getOnlinePlayers()) {
                                builder.suggest(player.getName());
                            }
                            return builder.buildFuture();
                        })
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            Player target = Bukkit.getPlayerExact(StringArgumentType.getString(context, "player"));
                            if (target == null) {
                                sender.sendMessage(Component.text("That player is not online.", NamedTextColor.RED));
                                return 0;
                            }
                            spears.reset(target);
                            sender.sendMessage(Component.text(
                                    "Reset Lunge charges for " + target.getName() + ".", NamedTextColor.GREEN));
                            return Command.SINGLE_SUCCESS;
                        })));

        var shieldCommand = Commands.literal("shield")
                .then(Commands.literal("on").executes(context ->
                        setShieldStuns(context.getSource().getSender(), true)))
                .then(Commands.literal("off").executes(context ->
                        setShieldStuns(context.getSource().getSender(), false)));

        var reloadCommand = Commands.literal("reload").executes(context -> {
            reloadPlugin(context.getSource().getSender());
            return Command.SINGLE_SUCCESS;
        });

        var maceCommand = Commands.literal("mace");
        maceCommand.then(Commands.literal("block-enchants")
                .then(Commands.literal("on").executes(context -> setBlockEnchants(context.getSource().getSender(), true)))
                .then(Commands.literal("off").executes(context -> setBlockEnchants(context.getSource().getSender(), false))));
        maceCommand.then(Commands.literal("refresh").executes(context -> {
            int stripped = mace.refresh();
            context.getSource().getSender().sendMessage(Component.text(
                    "Stripped enchantments from " + stripped + " mace(s).", NamedTextColor.GREEN));
            return Command.SINGLE_SUCCESS;
        }));
        maceCommand.then(Commands.literal("cooldown").then(Commands.literal("reset")
                .then(Commands.argument("player", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            for (Player player : Bukkit.getOnlinePlayers()) {
                                builder.suggest(player.getName());
                            }
                            return builder.buildFuture();
                        })
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            Player target = Bukkit.getPlayerExact(StringArgumentType.getString(context, "player"));
                            if (target == null) {
                                sender.sendMessage(Component.text("That player is not online.", NamedTextColor.RED));
                                return 0;
                            }
                            mace.resetCooldown(target);
                            sender.sendMessage(Component.text(
                                    "Reset Mace cooldown for " + target.getName() + ".", NamedTextColor.GREEN));
                            return Command.SINGLE_SUCCESS;
                        }))));

        var eloCommand = Commands.literal("elo");
        eloCommand.then(Commands.literal("check").then(playerArgument().executes(context -> {
            OfflinePlayer target = findPlayer(context);
            if (target == null) return 0;
            context.getSource().getSender().sendMessage(Component.text(
                    target.getName() + " has " + elo.elo(target.getUniqueId()) + " elo.", NamedTextColor.GREEN));
            return Command.SINGLE_SUCCESS;
        })));
        eloCommand.then(Commands.literal("adjust").then(playerArgument()
                .then(Commands.argument("amount", IntegerArgumentType.integer()).executes(context -> {
                    OfflinePlayer target = findPlayer(context);
                    if (target == null) return 0;
                    int amount = IntegerArgumentType.getInteger(context, "amount");
                    int now = elo.adjust(target.getUniqueId(), amount);
                    context.getSource().getSender().sendMessage(Component.text("Adjusted " + target.getName()
                            + "'s elo by " + amount + ". They now have " + now + " elo.", NamedTextColor.GREEN));
                    return Command.SINGLE_SUCCESS;
                }))));
        eloCommand.then(Commands.literal("set").then(playerArgument()
                .then(Commands.argument("amount", IntegerArgumentType.integer(0)).executes(context -> {
                    OfflinePlayer target = findPlayer(context);
                    if (target == null) return 0;
                    int now = elo.set(target.getUniqueId(), IntegerArgumentType.getInteger(context, "amount"));
                    context.getSource().getSender().sendMessage(Component.text(
                            "Set " + target.getName() + "'s elo to " + now + ".", NamedTextColor.GREEN));
                    return Command.SINGLE_SUCCESS;
                }))));

        return Commands.literal("hamsmp")
                .requires(source -> source.getSender().hasPermission("hamsmp.admin"))
                .then(eloCommand)
                .then(eggCommand)
                .then(lungeCommand)
                .then(shieldCommand)
                .then(maceCommand)
                .then(reloadCommand);
    }

    // A player name argument that suggests online players.
    private com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> playerArgument() {
        return Commands.argument("player", StringArgumentType.word())
                .suggests((context, builder) -> {
                    for (Player player : Bukkit.getOnlinePlayers()) builder.suggest(player.getName());
                    return builder.buildFuture();
                });
    }

    // Finds an online player, or one who has joined before. Sends an error and returns null otherwise.
    private OfflinePlayer findPlayer(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "player");
        OfflinePlayer target = Bukkit.getPlayerExact(name);
        if (target == null) target = Bukkit.getOfflinePlayerIfCached(name);
        if (target == null) {
            context.getSource().getSender().sendMessage(
                    Component.text("No player called " + name + " has joined this server.", NamedTextColor.RED));
        }
        return target;
    }

    // Players turn their own action bar timers on or off. This command needs no admin permission.
    private LiteralArgumentBuilder<CommandSourceStack> timerCommand() {
        var timer = Commands.literal("timer");
        for (String feature : List.of("spear", "mace")) {
            var featureCommand = Commands.literal(feature);
            featureCommand.then(Commands.literal("on").executes(context ->
                    setTimer(context.getSource().getSender(), feature, true)));
            featureCommand.then(Commands.literal("off").executes(context ->
                    setTimer(context.getSource().getSender(), feature, false)));
            timer.then(featureCommand);
        }
        return timer;
    }

    private int setTimer(CommandSender sender, String feature, boolean on) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players have their own timers.", NamedTextColor.RED));
            return 0;
        }
        String label = feature.equals("spear") ? "Spear" : "Mace";
        if (feature.equals("spear")) spears.setTimer(player, on);
        else mace.setTimer(player, on);
        sender.sendMessage(Component.text(label + " cooldown timer is now " + (on ? "on" : "off") + ".",
                NamedTextColor.GREEN));
        return Command.SINGLE_SUCCESS;
    }

    private int setShieldStuns(CommandSender sender, boolean enabled) {
        settings.set("shield.yml", "shield-stuns.enabled", enabled);
        sender.sendMessage(Component.text("Shield stuns are now " + (enabled ? "on" : "off") + ".",
                NamedTextColor.GREEN));
        return Command.SINGLE_SUCCESS;
    }

    private int setBlockEnchants(CommandSender sender, boolean on) {
        settings.set("mace.yml", "mace.block-enchants", on);
        sender.sendMessage(Component.text("Mace enchanting is now " + (on ? "blocked" : "allowed") + ".",
                NamedTextColor.GREEN));
        return Command.SINGLE_SUCCESS;
    }

    private void reloadPlugin(CommandSender sender) {
        settings.reload();
        try {
            spears.reload();
        } catch (IllegalArgumentException error) {
            sender.sendMessage(Component.text("Config error, Lunge settings were not changed: "
                    + error.getMessage(), NamedTextColor.RED));
            return;
        }
        effects.refreshAll();
        sender.sendMessage(Component.text("Hamsmp config reloaded.", NamedTextColor.GREEN));
    }

    @Override
    public void onDisable() {
        if (effects != null) effects.stop();
        if (egg != null) egg.stop();
        if (spears != null) spears.stop();
        if (alerts != null) alerts.stop();
        if (stuns != null) stuns.stop();
    }
}
