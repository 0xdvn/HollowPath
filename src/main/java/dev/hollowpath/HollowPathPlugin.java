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
import dev.hollowpath.storage.SqliteStorage;
import dev.hollowpath.storage.StorageService;
import dev.hollowpath.world.MazeWorldManager;
import dev.hollowpath.world.TickBudgetedPlacer;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.File;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class HollowPathPlugin extends JavaPlugin {

    private GlobalConfig globalConfig;
    private MessageConfig messages;
    private MazePresetLoader presetLoader;
    private StorageService storage;
    private PartyManager partyManager;
    private MazeWorldManager worldManager;
    private TickBudgetedPlacer placer;
    private MazeManager mazeManager;
    private MazeMenuGui menuGui;
    private BedrockFormService bedrockFormService;

    @Override
    @SuppressWarnings("UnstableApiUsage")
    public void onEnable() {
        saveDefaultConfig();
        this.globalConfig = GlobalConfig.from(getConfig());
        this.messages = new MessageConfig(this);
        this.presetLoader = new MazePresetLoader(this);

        this.storage = new SqliteStorage(new File(getDataFolder(), globalConfig.sqliteFile()), getLogger());
        this.storage.init();

        this.partyManager = new PartyManager(globalConfig, messages);
        this.worldManager = new MazeWorldManager(getLogger());
        this.placer = new TickBudgetedPlacer(this);
        this.mazeManager = new MazeManager(this, globalConfig, messages, worldManager, placer, storage, partyManager);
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

        // Optional PlaceholderAPI soft-hook
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new HollowPathExpansion(this).register();
            getLogger().info("[HollowPath] Hooked into PlaceholderAPI.");
        }

        // Optional Floodgate Native Bedrock Forms soft-hook
        if (Bukkit.getPluginManager().getPlugin("floodgate") != null) {
            this.bedrockFormService = new BedrockFormService(this);
            getLogger().info("[HollowPath] Hooked into Floodgate (Native Bedrock Forms enabled).");
        }

        getLogger().info("[HollowPath] Enabled v" + getPluginMeta().getVersion() + " with " + loaded.size() + " maze preset(s).");
    }

    @Override
    public void onDisable() {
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
    public PartyManager partyManager() { return partyManager; }
    public MazeManager mazeManager() { return mazeManager; }
    public MazeMenuGui menuGui() { return menuGui; }
}
