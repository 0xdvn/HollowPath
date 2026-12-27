package dev.hollowpath;

import dev.hollowpath.command.HollowPathCommands;
import dev.hollowpath.config.GlobalConfig;
import dev.hollowpath.config.MazePreset;
import dev.hollowpath.config.MazePresetLoader;
import dev.hollowpath.config.MessageConfig;
import dev.hollowpath.gui.MazeMenuGui;
import dev.hollowpath.hook.BedrockFormService;
import dev.hollowpath.hook.HollowPathExpansion;
import dev.hollowpath.listener.MazeProtectionListener;
import dev.hollowpath.party.PartyManager;
import dev.hollowpath.session.MazeManager;
import dev.hollowpath.storage.LeaderboardCache;
import dev.hollowpath.storage.SqliteStorage;
import dev.hollowpath.storage.StorageService;
import dev.hollowpath.world.MazeWorldManager;
import dev.hollowpath.world.TickBudgetedPlacer;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.File;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class HollowPathPlugin extends JavaPlugin {

    private GlobalConfig globalConfig;
    private MessageConfig messages;
    private MazePresetLoader presetLoader;
    private StorageService storage;
    private LeaderboardCache leaderboardCache;
    private PartyManager partyManager;
    private MazeWorldManager worldManager;
    private TickBudgetedPlacer placer;
    private MazeManager mazeManager;
    private MazeMenuGui menuGui;
    private BedrockFormService bedrockFormService;
    private ScheduledTask cacheRefreshTask;

    @Override
    @SuppressWarnings("UnstableApiUsage")
    public void onEnable() {
        saveDefaultConfig();
        this.globalConfig = GlobalConfig.from(getConfig());
        this.messages = new MessageConfig(this);
        this.presetLoader = new MazePresetLoader(this);

        this.storage = new SqliteStorage(new File(getDataFolder(), globalConfig.sqliteFile()), getLogger());
        this.storage.init();
        this.leaderboardCache = new LeaderboardCache(storage);

        this.partyManager = new PartyManager(globalConfig, messages);
        this.worldManager = new MazeWorldManager(getLogger());
        this.placer = new TickBudgetedPlacer(this);
        this.mazeManager = new MazeManager(this, globalConfig, messages, worldManager, placer, storage, leaderboardCache, partyManager);
        this.menuGui = new MazeMenuGui(this, mazeManager, messages, storage);

        // Register listeners
        Bukkit.getPluginManager().registerEvents(new MazeProtectionListener(mazeManager, worldManager, messages, partyManager), this);
        Bukkit.getPluginManager().registerEvents(menuGui, this);

        // Register modern Paper Brigadier commands
        HollowPathCommands cmdHandler = new HollowPathCommands(this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> cmdHandler.register(event.registrar()));

        // Load presets & create/load dedicated maze worlds
        Map<String, MazePreset> loaded = presetLoader.loadAll(globalConfig);
        mazeManager.loadPresets(globalConfig, loaded);
        mazeManager.startTasks();

        // Warm & periodically refresh non-blocking leaderboard cache
        leaderboardCache.refreshAll(loaded.keySet());
        this.cacheRefreshTask = Bukkit.getAsyncScheduler().runAtFixedRate(
                this,
                task -> leaderboardCache.refreshAll(mazeManager.presets().stream().map(MazePreset::id).toList()),
                30L, 30L, TimeUnit.SECONDS
        );

        // Optional PlaceholderAPI soft-hook
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new HollowPathExpansion(this).register();
            getLogger().info("Hooked into PlaceholderAPI.");
        }

        // Optional Floodgate Native Bedrock Forms soft-hook
        if (Bukkit.getPluginManager().getPlugin("floodgate") != null) {
            this.bedrockFormService = new BedrockFormService(this);
            getLogger().info("Hooked into Floodgate (Native Bedrock Forms enabled).");
        }

        getLogger().info("Enabled v" + getPluginMeta().getVersion() + " with " + loaded.size() + " maze preset(s).");
    }

    @Override
    public void onDisable() {
        if (cacheRefreshTask != null) {
            cacheRefreshTask.cancel();
            cacheRefreshTask = null;
        }
        if (mazeManager != null) {
            mazeManager.shutdown();
        }
        if (storage != null) {
            storage.close();
        }
    }

    public int reloadAll() {
        reloadConfig();
        this.globalConfig = GlobalConfig.from(getConfig());
        this.messages.reload();
        this.partyManager.updateConfig(globalConfig);
        Map<String, MazePreset> loaded = presetLoader.loadAll(globalConfig);
        mazeManager.loadPresets(globalConfig, loaded);
        mazeManager.startTasks();
        leaderboardCache.refreshAll(loaded.keySet());
        return loaded.size();
    }

    public void openMazeMenu(Player player) {
        if (bedrockFormService != null && bedrockFormService.openMainMenu(player)) {
            return;
        }
        menuGui.open(player);
    }

    public GlobalConfig globalConfig() { return globalConfig; }
    public MessageConfig messages() { return messages; }
    public StorageService storage() { return storage; }
    public LeaderboardCache leaderboardCache() { return leaderboardCache; }
    public PartyManager partyManager() { return partyManager; }
    public MazeManager mazeManager() { return mazeManager; }
    public MazeMenuGui menuGui() { return menuGui; }
}
