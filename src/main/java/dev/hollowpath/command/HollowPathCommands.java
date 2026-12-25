package dev.hollowpath.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import dev.hollowpath.HollowPathPlugin;
import dev.hollowpath.config.MazePreset;
import dev.hollowpath.config.MessageConfig;
import dev.hollowpath.session.MazeInstance;
import dev.hollowpath.session.MazeManager;
import dev.hollowpath.storage.StorageService;
import dev.hollowpath.text.TextFormatter;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Modern Paper Brigadier command tree (/hollowpath, /maze, /hp).
 */
@SuppressWarnings("UnstableApiUsage")
public final class HollowPathCommands {

    private final HollowPathPlugin plugin;

    public HollowPathCommands(HollowPathPlugin plugin) {
        this.plugin = plugin;
    }

    public void register(Commands commands) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("hollowpath")
                .executes(ctx -> openGui(ctx.getSource().getSender()))
                .then(Commands.literal("join")
                        .then(Commands.argument("maze", StringArgumentType.word())
                                .suggests((ctx, b) -> suggestMazes(b))
                                .executes(ctx -> {
                                    CommandSender sender = ctx.getSource().getSender();
                                    if (!(sender instanceof Player player)) {
                                        plugin.messages().send(sender, "general.player-only");
                                        return Command.SINGLE_SUCCESS;
                                    }
                                    plugin.mazeManager().joinMaze(player, StringArgumentType.getString(ctx, "maze"));
                                    return Command.SINGLE_SUCCESS;
                                })))
                .then(Commands.literal("leave")
                        .executes(ctx -> {
                            CommandSender sender = ctx.getSource().getSender();
                            if (!(sender instanceof Player player)) {
                                plugin.messages().send(sender, "general.player-only");
                                return Command.SINGLE_SUCCESS;
                            }
                            if (!plugin.mazeManager().leaveMaze(player, true)) {
                                plugin.messages().send(player, "general.not-in-maze");
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(Commands.literal("list")
                        .executes(ctx -> listMazes(ctx.getSource().getSender())))
                .then(Commands.literal("top")
                        .then(Commands.argument("maze", StringArgumentType.word())
                                .suggests((ctx, b) -> suggestMazes(b))
                                .executes(ctx -> showTop(ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "maze")))))
                .then(Commands.literal("party")
                        .executes(ctx -> partyAction(ctx.getSource().getSender(), "info", null))
                        .then(Commands.literal("create")
                                .executes(ctx -> partyAction(ctx.getSource().getSender(), "create", null)))
                        .then(Commands.literal("accept")
                                .executes(ctx -> partyAction(ctx.getSource().getSender(), "accept", null)))
                        .then(Commands.literal("leave")
                                .executes(ctx -> partyAction(ctx.getSource().getSender(), "leave", null)))
                        .then(Commands.literal("disband")
                                .executes(ctx -> partyAction(ctx.getSource().getSender(), "disband", null)))
                        .then(Commands.literal("info")
                                .executes(ctx -> partyAction(ctx.getSource().getSender(), "info", null)))
                        .then(Commands.literal("invite")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .suggests((ctx, b) -> suggestOnlinePlayers(b))
                                        .executes(ctx -> partyAction(ctx.getSource().getSender(), "invite",
                                                StringArgumentType.getString(ctx, "player")))))
                        .then(Commands.literal("kick")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .suggests((ctx, b) -> suggestOnlinePlayers(b))
                                        .executes(ctx -> partyAction(ctx.getSource().getSender(), "kick",
                                                StringArgumentType.getString(ctx, "player"))))))
                .then(Commands.literal("admin")
                        .requires(src -> src.getSender().hasPermission("hollowpath.admin"))
                        .then(Commands.literal("reload")
                                .executes(ctx -> {
                                    int count = plugin.reloadAll();
                                    plugin.messages().send(ctx.getSource().getSender(), "general.reloaded",
                                            TextFormatter.unparsed("count", count));
                                    return Command.SINGLE_SUCCESS;
                                }))
                        .then(Commands.literal("regenerate")
                                .then(Commands.argument("maze", StringArgumentType.word())
                                        .suggests((ctx, b) -> suggestMazes(b))
                                        .executes(ctx -> regenerateMaze(ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "maze")))))
                        .then(Commands.literal("shift")
                                .then(Commands.argument("maze", StringArgumentType.word())
                                        .suggests((ctx, b) -> suggestMazes(b))
                                        .executes(ctx -> shiftMaze(ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "maze")))))
                        .then(Commands.literal("info")
                                .then(Commands.argument("maze", StringArgumentType.word())
                                        .suggests((ctx, b) -> suggestMazes(b))
                                        .executes(ctx -> infoMaze(ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "maze"))))));

        commands.register(root.build(), "HollowPath multi-world procedural maze command", List.of("maze", "hp"));
    }

    private int openGui(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            return listMazes(sender);
        }
        plugin.openMazeMenu(player);
        return Command.SINGLE_SUCCESS;
    }

    private int partyAction(CommandSender sender, String action, String targetName) {
        if (!(sender instanceof Player player)) {
            plugin.messages().send(sender, "general.player-only");
            return Command.SINGLE_SUCCESS;
        }
        switch (action) {
            case "create" -> plugin.partyManager().create(player);
            case "accept" -> plugin.partyManager().accept(player);
            case "leave" -> plugin.partyManager().leave(player);
            case "disband" -> plugin.partyManager().disband(player);
            case "info" -> plugin.partyManager().showInfo(player);
            case "invite" -> plugin.partyManager().invite(player, targetName);
            case "kick" -> plugin.partyManager().kick(player, targetName);
            default -> plugin.partyManager().showInfo(player);
        }
        return Command.SINGLE_SUCCESS;
    }

    private int listMazes(CommandSender sender) {
        MessageConfig msg = plugin.messages();
        MazeManager mgr = plugin.mazeManager();
        for (MazePreset p : mgr.presets()) {
            String status = p.enabled() ? "<green>ACTIVE</green>" : "<red>DISABLED</red>";
            sender.sendMessage(TextFormatter.parse(
                    "<gray>•</gray> <white>" + p.id() + "</white> <dark_gray>(</dark_gray>" + p.displayName()
                            + "<dark_gray>)</dark_gray> <gray>world:</gray> <aqua>" + p.worldName()
                            + "</aqua> <gray>mode:</gray> <yellow>" + p.mode() + "</yellow> " + status));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int showTop(CommandSender sender, String mazeId) {
        MessageConfig msg = plugin.messages();
        MazePreset preset = plugin.mazeManager().preset(mazeId).orElse(null);
        if (preset == null) {
            msg.send(sender, "general.maze-not-found", TextFormatter.unparsed("maze", mazeId));
            return Command.SINGLE_SUCCESS;
        }
        plugin.storage().getTopRecords(preset.id(), 10).thenAccept(records -> {
            msg.sendRaw(sender, "leaderboard.header", TextFormatter.parsed("display_name", preset.displayName()));
            if (records.isEmpty()) {
                msg.sendRaw(sender, "leaderboard.empty");
                return;
            }
            for (int i = 0; i < records.size(); i++) {
                StorageService.PlayerRecord r = records.get(i);
                msg.sendRaw(sender, "leaderboard.entry",
                        TextFormatter.unparsed("rank", i + 1),
                        TextFormatter.unparsed("player", r.playerName()),
                        TextFormatter.unparsed("time", TextFormatter.formatDuration(r.bestTimeMillis())),
                        TextFormatter.unparsed("clears", r.clears()));
            }
        });
        return Command.SINGLE_SUCCESS;
    }

    private int regenerateMaze(CommandSender sender, String mazeId) {
        MessageConfig msg = plugin.messages();
        MazePreset preset = plugin.mazeManager().preset(mazeId).orElse(null);
        if (preset == null) {
            msg.send(sender, "general.maze-not-found", TextFormatter.unparsed("maze", mazeId));
            return Command.SINGLE_SUCCESS;
        }
        if (preset.mode() == MazePreset.MazeMode.INSTANCED) {
            sender.sendMessage(TextFormatter.parse(
                    "<yellow>Maze <white>" + preset.id() + "</white> bertipe <aqua>INSTANCED</aqua> — otomatis di-generate baru setiap kali player/party masuk.</yellow>"));
            return Command.SINGLE_SUCCESS;
        }
        msg.send(sender, "admin.regenerating",
                TextFormatter.unparsed("maze", preset.id()),
                TextFormatter.unparsed("seed", "random"));
        plugin.mazeManager().regenerateShared(preset.id(), res -> msg.send(sender, "admin.regenerated",
                TextFormatter.unparsed("maze", preset.id()),
                TextFormatter.unparsed("ms", res.elapsedMillis()),
                TextFormatter.unparsed("blocks", res.blocksPlaced())));
        return Command.SINGLE_SUCCESS;
    }

    private int shiftMaze(CommandSender sender, String mazeId) {
        MessageConfig msg = plugin.messages();
        MazePreset preset = plugin.mazeManager().preset(mazeId).orElse(null);
        if (preset == null) {
            msg.send(sender, "general.maze-not-found", TextFormatter.unparsed("maze", mazeId));
            return Command.SINGLE_SUCCESS;
        }
        int changed = plugin.mazeManager().triggerShiftForPreset(preset.id());
        msg.send(sender, "admin.shifted",
                TextFormatter.unparsed("maze", preset.id()),
                TextFormatter.unparsed("changed", changed));
        return Command.SINGLE_SUCCESS;
    }

    private int infoMaze(CommandSender sender, String mazeId) {
        MessageConfig msg = plugin.messages();
        MazePreset preset = plugin.mazeManager().preset(mazeId).orElse(null);
        if (preset == null) {
            msg.send(sender, "general.maze-not-found", TextFormatter.unparsed("maze", mazeId));
            return Command.SINGLE_SUCCESS;
        }
        MazeInstance inst = plugin.mazeManager().sharedInstance(preset.id());
        msg.sendRaw(sender, "admin.info-header", TextFormatter.unparsed("maze", preset.id()));
        msg.sendRaw(sender, "admin.info-line", TextFormatter.unparsed("label", "World"),
                TextFormatter.unparsed("value", preset.worldName()));
        msg.sendRaw(sender, "admin.info-line", TextFormatter.unparsed("label", "Mode"),
                TextFormatter.unparsed("value", preset.mode().name()));
        msg.sendRaw(sender, "admin.info-line", TextFormatter.unparsed("label", "Algorithm"),
                TextFormatter.unparsed("value", preset.generator().algorithm().name()));
        msg.sendRaw(sender, "admin.info-line", TextFormatter.unparsed("label", "Size"),
                TextFormatter.unparsed("value", preset.generator().blockWidth() + "x" + preset.generator().blockLength()
                        + " (" + preset.generator().floors() + " floors)"));
        msg.sendRaw(sender, "admin.info-line", TextFormatter.unparsed("label", "Active Players"),
                TextFormatter.unparsed("value",
                        plugin.mazeManager().activePlayerCount(preset.id()) + "/" + preset.maxPlayers()));
        if (inst != null && inst.layout() != null) {
            msg.sendRaw(sender, "admin.info-line", TextFormatter.unparsed("label", "Seed"),
                    TextFormatter.unparsed("value", inst.layout().seed()));
        }
        return Command.SINGLE_SUCCESS;
    }

    private java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestMazes(
            SuggestionsBuilder builder) {
        String rem = builder.getRemainingLowerCase();
        for (MazePreset p : plugin.mazeManager().presets()) {
            if (p.id().startsWith(rem)) {
                builder.suggest(p.id());
            }
        }
        return builder.buildFuture();
    }

    private java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestOnlinePlayers(
            SuggestionsBuilder builder) {
        String rem = builder.getRemainingLowerCase();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getName().toLowerCase().startsWith(rem)) {
                builder.suggest(p.getName());
            }
        }
        return builder.buildFuture();
    }
}
