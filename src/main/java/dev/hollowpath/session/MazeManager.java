package dev.hollowpath.session;

import dev.hollowpath.config.GlobalConfig;
import dev.hollowpath.config.MazePreset;
import dev.hollowpath.config.MessageConfig;
import dev.hollowpath.generator.MazeGenerator;
import dev.hollowpath.generator.MazeLayout;
import dev.hollowpath.party.MazeParty;
import dev.hollowpath.party.PartyManager;
import dev.hollowpath.storage.LeaderboardCache;
import dev.hollowpath.storage.StorageService;
import dev.hollowpath.text.TextFormatter;
import dev.hollowpath.world.MazeWorldManager;
import dev.hollowpath.world.TickBudgetedPlacer;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;

/**
 * Central engine managing all multi-world mazes (SHARED & INSTANCED),
 * async generation, shifting walls, HUD updates, key/exit flow, and rewards.
 */
public final class MazeManager {

    private final Plugin plugin;
    private volatile GlobalConfig globalConfig;
    private final MessageConfig messages;
    private final MazeWorldManager worldManager;
    private final TickBudgetedPlacer placer;
    private final StorageService storage;
    private final LeaderboardCache leaderboardCache;
    private final PartyManager partyManager;

    private final Map<String, MazePreset> presets = new LinkedHashMap<>();
    private final Map<String, MazeInstance> sharedInstances = new ConcurrentHashMap<>();
    private final Map<String, Map<Integer, MazeInstance>> instancedSlots = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveRun> activeRuns = new ConcurrentHashMap<>();
    private final java.util.Set<ScheduledTask> activeBuildTasks = ConcurrentHashMap.newKeySet();

    private ScheduledTask hudTask;
    private ScheduledTask lifecycleTask;
    private int hudTickCounter = 0;

    public MazeManager(
            Plugin plugin,
            GlobalConfig globalConfig,
            MessageConfig messages,
            MazeWorldManager worldManager,
            TickBudgetedPlacer placer,
            StorageService storage,
            LeaderboardCache leaderboardCache,
            PartyManager partyManager) {
        this.plugin = plugin;
        this.globalConfig = globalConfig;
        this.messages = messages;
        this.worldManager = worldManager;
        this.placer = placer;
        this.storage = storage;
        this.leaderboardCache = leaderboardCache;
        this.partyManager = partyManager;
    }

    public void loadPresets(GlobalConfig newGlobalConfig, Map<String, MazePreset> loadedPresets) {
        this.globalConfig = newGlobalConfig;
        this.presets.clear();
        this.presets.putAll(loadedPresets);

        // Evacuate and remove shared instances for presets that were removed or disabled
        for (String existingId : new ArrayList<>(sharedInstances.keySet())) {
            MazePreset updated = loadedPresets.get(existingId);
            if (updated == null || !updated.enabled() || updated.mode() != MazePreset.MazeMode.SHARED) {
                MazeInstance removed = sharedInstances.remove(existingId);
                if (removed != null) {
                    for (UUID uuid : new ArrayList<>(removed.occupants())) {
                        Player p = Bukkit.getPlayer(uuid);
                        if (p != null) {
                            leaveMaze(p, true, false);
                        }
                    }
                }
            }
        }

        for (MazePreset preset : loadedPresets.values()) {
            if (!preset.enabled())
                continue;
            World world = worldManager.ensureWorld(preset);
            if (preset.mode() == MazePreset.MazeMode.SHARED) {
                MazeInstance existing = sharedInstances.get(preset.id());
                if (existing == null) {
                    MazeInstance inst = new MazeInstance(preset, world, 0, 0, preset.generator().baseY(), 0);
                    sharedInstances.put(preset.id(), inst);
                    regenerateInstance(inst, null);
                } else {
                    existing.updatePreset(preset);
                    worldManager.applyRules(world, preset);
                }
            } else {
                instancedSlots.computeIfAbsent(preset.id(), k -> new ConcurrentHashMap<>());
            }
        }
    }

    public void startTasks() {
        stopTasks();
        // 1-second HUD + shifting-wall + effects ticker
        hudTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> tickHudAndShifts(), 20L, 20L);
        // Auto-reset scheduler for SHARED mazes
        long periodTicks = Math.max(5, globalConfig.schedulerCheckSeconds()) * 20L;
        lifecycleTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> tickAutoResets(), periodTicks,
                periodTicks);
    }

    public void stopTasks() {
        if (hudTask != null) {
            hudTask.cancel();
            hudTask = null;
        }
        if (lifecycleTask != null) {
            lifecycleTask.cancel();
            lifecycleTask = null;
        }
    }

    public void shutdown() {
        stopTasks();
        for (ScheduledTask t : activeBuildTasks) {
            t.cancel();
        }
        activeBuildTasks.clear();
        for (UUID uuid : new ArrayList<>(activeRuns.keySet())) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                leaveMaze(p, false, true);
            }
        }
        activeRuns.clear();
    }

    public Collection<MazePreset> presets() {
        return Collections.unmodifiableCollection(presets.values());
    }

    public Optional<MazePreset> preset(String id) {
        if (id == null)
            return Optional.empty();
        return Optional.ofNullable(presets.get(id.toLowerCase()));
    }

    public ActiveRun activeRun(UUID uuid) {
        return activeRuns.get(uuid);
    }

    public MazeInstance sharedInstance(String mazeId) {
        return sharedInstances.get(mazeId);
    }

    public int activePlayerCount(String mazeId) {
        int count = 0;
        for (ActiveRun run : activeRuns.values()) {
            if (run.mazeId().equals(mazeId))
                count++;
        }
        return count;
    }

    public void joinMaze(Player player, String mazeId) {
        MazePreset preset = presets.get(mazeId.toLowerCase());
        if (preset == null) {
            messages.send(player, "general.maze-not-found", TextFormatter.unparsed("maze", mazeId));
            return;
        }
        if (!preset.enabled()) {
            messages.send(player, "general.maze-disabled", TextFormatter.unparsed("maze", preset.id()));
            return;
        }
        ActiveRun current = activeRuns.get(player.getUniqueId());
        if (current != null) {
            messages.send(player, "general.already-in-maze", TextFormatter.unparsed("maze", current.mazeId()));
            return;
        }

        // Resolve solo vs party co-op participants
        List<Player> participants = new ArrayList<>();
        UUID coopGroupId = null;
        MazeParty party = partyManager.partyOf(player.getUniqueId()).orElse(null);
        if (party != null && party.size() > 1) {
            if (!party.isLeader(player.getUniqueId())) {
                Player leader = Bukkit.getPlayer(party.leader());
                messages.send(player, "party.only-leader-can-join",
                        TextFormatter.unparsed("leader", leader != null ? leader.getName() : "Leader"));
                return;
            }
            participants.addAll(party.onlineMembers());
            for (Player member : participants) {
                if (activeRuns.containsKey(member.getUniqueId())) {
                    messages.send(player, "party.member-in-maze", TextFormatter.unparsed("player", member.getName()));
                    return;
                }
            }
            if (preset.mode() == MazePreset.MazeMode.INSTANCED) {
                coopGroupId = party.id();
            }
        } else {
            participants.add(player);
        }

        int currentPlayers = activePlayerCount(preset.id());
        if (currentPlayers + participants.size() > preset.maxPlayers()) {
            messages.send(player, "general.maze-full",
                    TextFormatter.unparsed("maze", preset.id()),
                    TextFormatter.unparsed("current", currentPlayers),
                    TextFormatter.unparsed("max", preset.maxPlayers()));
            return;
        }

        if (preset.mode() == MazePreset.MazeMode.SHARED) {
            MazeInstance inst = sharedInstances.get(preset.id());
            if (inst == null || inst.isGenerating() || inst.layout() == null) {
                int pct = inst != null ? inst.generationPercent() : 0;
                messages.send(player, "general.maze-generating",
                        TextFormatter.unparsed("maze", preset.id()),
                        TextFormatter.unparsed("percent", pct));
                return;
            }
            for (Player p : participants) {
                enterInstance(p, preset, inst, null, null);
            }
        } else {
            // INSTANCED mode: allocate a single shared slot for the solo player or co-op
            // party
            World world = worldManager.ensureWorld(preset);
            Map<Integer, MazeInstance> slots = instancedSlots.computeIfAbsent(preset.id(),
                    k -> new ConcurrentHashMap<>());
            int slot = allocateFreeSlot(slots);
            int originX = slot * globalConfig.instanceSlotSpacing();
            MazeInstance inst = new MazeInstance(preset, world, slot, originX, preset.generator().baseY(), 0);
            slots.put(slot, inst);

            for (Player p : participants) {
                messages.send(p, "general.maze-generating",
                        TextFormatter.unparsed("maze", preset.id()),
                        TextFormatter.unparsed("percent", 0));
            }

            final UUID finalCoopId = coopGroupId;
            final java.util.Set<Integer> sharedKeys = finalCoopId != null ? ConcurrentHashMap.newKeySet() : null;
            regenerateInstance(inst, result -> {
                List<Player> ready = new ArrayList<>();
                for (Player p : participants) {
                    if (p.isOnline() && !activeRuns.containsKey(p.getUniqueId())) {
                        ready.add(p);
                    }
                }
                if (ready.isEmpty()) {
                    cleanupInstancedSlot(inst);
                    return;
                }
                for (Player p : ready) {
                    enterInstance(p, preset, inst, finalCoopId, sharedKeys);
                }
            });
        }
    }

    private void enterInstance(Player player, MazePreset preset, MazeInstance instance, UUID coopGroupId,
            java.util.Set<Integer> sharedKeys) {
        Location returnLoc = player.getLocation().clone();
        BossBar bar = BossBar.bossBar(
                messages.component("hud.bossbar-locked",
                        TextFormatter.parsed("display_name", preset.displayName()),
                        TextFormatter.unparsed("keys_found", 0),
                        TextFormatter.unparsed("keys_required", instance.keyLeverBlocks().size()),
                        TextFormatter.unparsed("time", "00:00.0")),
                0.0f,
                BossBar.Color.YELLOW,
                BossBar.Overlay.PROGRESS);

        ActiveRun run = new ActiveRun(player.getUniqueId(), preset.id(), instance, returnLoc, bar, coopGroupId,
                sharedKeys);
        activeRuns.put(player.getUniqueId(), run);
        instance.addOccupant(player.getUniqueId());

        Location spawn = instance.spawnLocation();
        player.teleportAsync(spawn).thenRun(() -> player.getScheduler().run(plugin, t -> {
            if (!player.isOnline())
                return;
            player.showBossBar(bar);
            applyMazeEffects(player, preset);
            player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.1f);
            int req = instance.keyLeverBlocks().size();
            if (req > 0) {
                messages.send(player, "session.joined-with-keys",
                        TextFormatter.parsed("display_name", preset.displayName()),
                        TextFormatter.unparsed("keys_required", req));
                syncVirtualExitGate(player, run, true);
            } else {
                messages.send(player, "session.joined",
                        TextFormatter.parsed("display_name", preset.displayName()));
            }
        }, null));
    }

    public boolean leaveMaze(Player player, boolean notify) {
        return leaveMaze(player, notify, false);
    }

    public boolean leaveMaze(Player player, boolean notify, boolean syncTeleport) {
        ActiveRun run = activeRuns.remove(player.getUniqueId());
        if (run == null)
            return false;

        cleanupRunWithoutTeleport(player, run);

        Location target = resolveReturnLocation(run.returnLocation());
        if (player.isOnline()) {
            if (syncTeleport) {
                player.teleport(target);
            } else {
                player.teleportAsync(target);
            }
            if (notify) {
                messages.send(player, "session.left",
                        TextFormatter.parsed("display_name", run.instance().preset().displayName()));
            }
        }
        return true;
    }

    /**
     * Cleans up a player's active run without teleporting them (e.g. when they changed world via /tp or /spawn).
     */
    public void abandonRunExternalWorldChange(Player player) {
        ActiveRun run = activeRuns.remove(player.getUniqueId());
        if (run == null) return;
        cleanupRunWithoutTeleport(player, run);
    }

    private void cleanupRunWithoutTeleport(Player player, ActiveRun run) {
        MazeInstance inst = run.instance();
        inst.removeOccupant(player.getUniqueId());

        player.hideBossBar(run.bossBar());
        clearMazeEffects(player, inst.preset());

        if (inst.preset().mode() == MazePreset.MazeMode.INSTANCED && inst.occupantCount() == 0) {
            cleanupInstancedSlot(inst);
        }
    }

    public Location fallbackSpawnLocation() {
        return resolveReturnLocation(null);
    }

    public void handleKeyInteract(Player player, int bx, int by, int bz) {
        ActiveRun run = activeRuns.get(player.getUniqueId());
        if (run == null)
            return;
        int keyIdx = run.instance().indexOfKeyLever(bx, by, bz);
        if (keyIdx < 0)
            return;

        if (!run.foundKeyIndices().add(keyIdx)) {
            return; // already activated by this player or co-op party
        }

        int found = run.keysFound();
        int req = run.keysRequired();
        player.spawnParticle(Particle.END_ROD, bx + 0.5, by + 0.5, bz + 0.5, 18, 0.3, 0.3, 0.3, 0.05);

        if (run.isCoop()) {
            if (found >= req) {
                unlockExitGate(run);
            }
            for (UUID mateId : run.instance().occupants()) {
                Player mate = Bukkit.getPlayer(mateId);
                ActiveRun mateRun = activeRuns.get(mateId);
                if (mate == null || !mate.isOnline() || mateRun == null)
                    continue;
                mate.playSound(mate.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.2f);
                if (found >= req) {
                    messages.send(mate, "session.all-keys-found");
                    mate.playSound(mate.getLocation(), Sound.BLOCK_IRON_DOOR_OPEN, 1.0f, 0.85f);
                    mate.playSound(mate.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
                } else {
                    messages.send(mate, "party.coop-key-found",
                            TextFormatter.unparsed("player", player.getName()),
                            TextFormatter.unparsed("keys_found", found),
                            TextFormatter.unparsed("keys_required", req));
                }
                updatePlayerHud(mate, mateRun);
            }
        } else {
            player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.2f);
            if (found >= req) {
                unlockExitGate(run);
                messages.send(player, "session.all-keys-found");
                player.playSound(player.getLocation(), Sound.BLOCK_IRON_DOOR_OPEN, 1.0f, 0.85f);
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
            } else {
                messages.send(player, "session.key-found",
                        TextFormatter.unparsed("keys_found", found),
                        TextFormatter.unparsed("keys_required", req));
            }
            updatePlayerHud(player, run);
        }
    }

    public void handleExitStep(Player player, int bx, int by, int bz) {
        ActiveRun run = activeRuns.get(player.getUniqueId());
        if (run == null)
            return;
        if (!run.instance().isExitPad(bx, by, bz))
            return;

        if (!run.isExitUnlocked()) {
            long now = System.currentTimeMillis();
            if (now - run.lastLockedNoticeMillis() >= 3000L) {
                run.setLastLockedNoticeMillis(now);
                int rem = run.keysRequired() - run.keysFound();
                messages.send(player, "session.exit-locked", TextFormatter.unparsed("keys_remaining", rem));
                player.playSound(player.getLocation(), Sound.BLOCK_IRON_DOOR_CLOSE, 0.8f, 0.8f);
            }
            return;
        }

        completeRun(player, run);
    }

    private void completeRun(Player triggerPlayer, ActiveRun run) {
        MazeInstance inst = run.instance();
        // Prevent double completion in the same tick (especially in Co-op or before teleportAsync lands)
        if (inst.preset().mode() == MazePreset.MazeMode.INSTANCED) {
            synchronized (inst) {
                if (inst.isCompleted()) return;
                inst.setCompleted(true);
            }
        } else if (activeRuns.get(triggerPlayer.getUniqueId()) != run) {
            return;
        }

        long elapsed = run.elapsedMillis();
        MazePreset preset = inst.preset();
        String formattedTime = TextFormatter.formatDuration(elapsed);

        List<Player> finishers = new ArrayList<>();
        if (run.isCoop()) {
            for (UUID mateId : new ArrayList<>(inst.occupants())) {
                if (activeRuns.get(mateId) == null) continue;
                Player mate = Bukkit.getPlayer(mateId);
                if (mate != null && mate.isOnline()) {
                    finishers.add(mate);
                }
            }
        } else {
            finishers.add(triggerPlayer);
        }

        boolean coop = run.isCoop() && finishers.size() > 1;
        for (Player player : finishers) {
            // Atomically claim completion so duplicate rewards are impossible
            if (!leaveMaze(player, false, false)) {
                continue;
            }

            messages.send(player, coop ? "party.coop-completed" : "session.completed",
                    TextFormatter.parsed("display_name", preset.displayName()),
                    TextFormatter.unparsed("time", formattedTime));

            player.showTitle(Title.title(
                    messages.component("hud.title-complete"),
                    messages.component("hud.subtitle-complete", TextFormatter.unparsed("time", formattedTime)),
                    Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(3), Duration.ofMillis(500))));
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);

            // Dispatch configured rewards
            for (String cmd : preset.rewards().commands()) {
                String resolved = cmd.replace("<player>", player.getName())
                        .replace("<maze>", preset.id())
                        .replace("<time>", formattedTime);
                Bukkit.getGlobalRegionScheduler().run(plugin,
                        t -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), resolved));
            }

            // Persist to SQLite async and refresh leaderboard cache
            storage.recordCompletion(player.getUniqueId(), player.getName(), preset.id(), elapsed)
                    .thenAccept(isNewRecord -> {
                        leaderboardCache.invalidatePlayer(player.getUniqueId(), preset.id());
                        if (isNewRecord && player.isOnline()) {
                            player.getScheduler().run(plugin, t -> messages.send(player, "session.new-record",
                                    TextFormatter.parsed("display_name", preset.displayName()),
                                    TextFormatter.unparsed("time", formattedTime)), null);
                        }
                    });
        }
    }

    public void regenerateShared(String mazeId, Consumer<TickBudgetedPlacer.BuildResult> callback) {
        MazeInstance inst = sharedInstances.get(mazeId.toLowerCase());
        if (inst == null)
            return;

        // Safely evacuate occupants before regenerating
        for (UUID uuid : new ArrayList<>(inst.occupants())) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                messages.send(p, "session.reset-kick",
                        TextFormatter.parsed("display_name", inst.preset().displayName()));
                leaveMaze(p, false);
            }
        }
        regenerateInstance(inst, callback);
    }

    public void regenerateInstance(MazeInstance inst, Consumer<TickBudgetedPlacer.BuildResult> callback) {
        if (inst.isGenerating())
            return;
        inst.setGenerating(true);
        inst.setCompleted(false);
        inst.setGenerationPercent(0);

        MazePreset preset = inst.preset();
        MazePreset.GeneratorSettings g = preset.generator();
        MazeLayout oldLayout = inst.layout();
        long seed = ThreadLocalRandom.current().nextLong();

        Runnable buildStep = () -> Bukkit.getAsyncScheduler().runNow(plugin, task -> {
            MazeLayout layout = MazeGenerator.generate(
                    seed, g.algorithm(), g.braidChance(),
                    g.cellsX(), g.cellsZ(), g.floors(),
                    g.corridorWidth(), g.wallHeight(), g.ceiling(),
                    g.keysRequired(), g.lootChests());
            TickBudgetedPlacer.PreparedBuild prepared = placer.prepareBuild(
                    layout, preset, inst.originX(), inst.originY(), inst.originZ());

            final ScheduledTask[] handle = new ScheduledTask[1];
            handle[0] = placer.executeBuild(
                    inst.world(),
                    prepared,
                    preset,
                    globalConfig.maxMillisPerTick(),
                    inst::setGenerationPercent,
                    result -> {
                        if (handle[0] != null) activeBuildTasks.remove(handle[0]);
                        inst.setLayout(layout);
                        inst.setKeyLeverBlocks(result.keyLeverBlocks());
                        inst.setExitPadBlock(result.exitPadBlock());
                        inst.setGenerating(false);
                        inst.setGenerationPercent(100);
                        if (preset.mode() == MazePreset.MazeMode.SHARED && preset.autoResetMinutes() > 0) {
                            inst.setNextResetEpochSec(
                                    (System.currentTimeMillis() / 1000L) + preset.autoResetMinutes() * 60L);
                        }
                        plugin.getLogger()
                                .info("Generated maze '" + preset.id() + "' (slot " + inst.slotIndex()
                                        + ", seed=" + seed + ", " + result.blocksPlaced() + " blocks in "
                                        + result.elapsedMillis() + "ms)");
                        if (callback != null) {
                            callback.accept(result);
                        }
                    });
            if (handle[0] != null) activeBuildTasks.add(handle[0]);
        });

        // If a previous maze existed and shrank in any dimension, clear old leftover blocks first
        if (oldLayout != null && (oldLayout.blockWidth() > g.blockWidth()
                || oldLayout.blockLength() > g.blockLength()
                || oldLayout.totalHeight() > g.totalHeight())) {
            final ScheduledTask[] clearHandle = new ScheduledTask[1];
            clearHandle[0] = placer.clearRegion(
                    inst.world(),
                    inst.originX(), inst.originY(), inst.originZ(),
                    oldLayout.blockWidth(), oldLayout.totalHeight() + 2, oldLayout.blockLength(),
                    globalConfig.maxMillisPerTick(),
                    () -> {
                        if (clearHandle[0] != null) activeBuildTasks.remove(clearHandle[0]);
                        buildStep.run();
                    }
            );
            if (clearHandle[0] != null) activeBuildTasks.add(clearHandle[0]);
        } else {
            buildStep.run();
        }
    }

    public int triggerShiftForPreset(String mazeId) {
        MazeInstance shared = sharedInstances.get(mazeId.toLowerCase());
        if (shared != null) {
            return triggerShiftWalls(shared);
        }
        Map<Integer, MazeInstance> slots = instancedSlots.get(mazeId.toLowerCase());
        if (slots == null || slots.isEmpty()) return 0;
        int total = 0;
        for (MazeInstance inst : slots.values()) {
            total += triggerShiftWalls(inst);
        }
        return total;
    }

    public int triggerShiftWalls(MazeInstance inst) {
        if (inst == null || inst.isGenerating() || inst.layout() == null)
            return 0;
        MazeLayout layout = inst.layout();
        List<MazeLayout.WallSegment> shiftable = layout.shiftableWalls();
        if (shiftable.isEmpty())
            return 0;

        // Gather current occupant locations to guarantee Shifting Walls NEVER suffocate a player
        List<Location> occupantLocs = new ArrayList<>();
        for (UUID uuid : inst.occupants()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                occupantLocs.add(p.getLocation());
            }
        }

        int targetCount = Math.min(inst.preset().shifting().segmentsPerShift(), shiftable.size());
        Random rng = ThreadLocalRandom.current();
        int changed = 0;
        int attempts = 0;
        int maxAttempts = targetCount * 4;

        while (changed < targetCount && attempts < maxAttempts) {
            attempts++;
            MazeLayout.WallSegment seg = shiftable.get(rng.nextInt(shiftable.size()));
            boolean wasOpen = inst.wallOpenState().getOrDefault(seg, false);
            boolean nextOpen = !wasOpen;
            if (!nextOpen && placer.isAnyPlayerNearWall(layout, inst.originX(), inst.originY(), inst.originZ(), seg, occupantLocs)) {
                continue; // skip closing a doorway while a player is standing in it
            }
            placer.setWallSegmentState(inst.world(), layout, inst.preset(), inst.originX(), inst.originY(),
                    inst.originZ(), seg, nextOpen);
            inst.wallOpenState().put(seg, nextOpen);
            changed++;
        }

        inst.setLastShiftEpochSec(System.currentTimeMillis() / 1000L);

        if (changed > 0) {
            for (UUID uuid : inst.occupants()) {
                Player p = Bukkit.getPlayer(uuid);
                if (p != null && p.isOnline()) {
                    messages.send(p, "session.shifting-warning");
                    p.playSound(p.getLocation(), Sound.BLOCK_PISTON_EXTEND, 0.9f, 0.6f);
                }
            }
        }
        return changed;
    }

    private void tickHudAndShifts() {
        long nowSec = System.currentTimeMillis() / 1000L;
        hudTickCounter++;
        boolean doAtmosphereTick = (hudTickCounter % 2 == 0);

        for (ActiveRun run : activeRuns.values()) {
            Player p = Bukkit.getPlayer(run.playerUuid());
            if (p == null || !p.isOnline())
                continue;
            updatePlayerHud(p, run);

            // Keep configured world effects refreshed
            MazePreset preset = run.instance().preset();
            if (!preset.worldRules().effects().isEmpty()) {
                applyMazeEffects(p, preset);
            }

            // Atmosphere: key proximity hints, exit beacon, virtual gate sync, ambient audio
            if (doAtmosphereTick) {
                tickPlayerAtmosphere(p, run, nowSec);
            }

            // Check if player is standing on the exit pad
            Location loc = p.getLocation();
            int bx = loc.getBlockX();
            int by = loc.getBlockY() - 1;
            int bz = loc.getBlockZ();
            if (run.instance().isExitPad(bx, by, bz)) {
                handleExitStep(p, bx, by, bz);
            }
        }

        // Shifting walls for active SHARED instances
        for (MazeInstance inst : sharedInstances.values()) {
            checkAndShift(inst, nowSec);
        }
        // Shifting walls for active INSTANCED slots
        for (Map<Integer, MazeInstance> slots : instancedSlots.values()) {
            for (MazeInstance inst : slots.values()) {
                checkAndShift(inst, nowSec);
            }
        }
    }

    private void tickPlayerAtmosphere(Player player, ActiveRun run, long nowSec) {
        MazeInstance inst = run.instance();
        MazePreset.AtmosphereSettings atm = inst.preset().atmosphere();
        Location pLoc = player.getLocation();

        // 1. Key proximity shimmer + soft chime for unfound keys
        int proxRadius = atm.keyProximityRadius();
        if (proxRadius > 0 && !run.isExitUnlocked()) {
            double maxDistSq = (double) proxRadius * proxRadius;
            List<TickBudgetedPlacer.BlockPos> keys = inst.keyLeverBlocks();
            double closestSq = Double.MAX_VALUE;
            for (int i = 0; i < keys.size(); i++) {
                if (run.foundKeyIndices().contains(i)) continue;
                TickBudgetedPlacer.BlockPos kp = keys.get(i);
                double dx = (kp.x() + 0.5) - pLoc.getX();
                double dy = (kp.y() + 0.5) - pLoc.getY();
                double dz = (kp.z() + 0.5) - pLoc.getZ();
                double distSq = dx * dx + dy * dy + dz * dz;
                if (distSq <= maxDistSq) {
                    player.spawnParticle(Particle.END_ROD, kp.x() + 0.5, kp.y() + 0.6, kp.z() + 0.5, 4, 0.25, 0.35, 0.25, 0.01);
                    if (distSq < closestSq) {
                        closestSq = distSq;
                    }
                }
            }
            if (closestSq <= maxDistSq) {
                float closeness = (float) Math.clamp(1.0 - (Math.sqrt(closestSq) / proxRadius), 0.15, 0.85);
                player.playSound(pLoc, Sound.BLOCK_AMETHYST_CLUSTER_STEP, closeness * 0.55f, 1.35f);
            }
        }

        // 2. Exit beacon particles & SHARED virtual gate sync
        TickBudgetedPlacer.BlockPos exit = inst.exitPadBlock();
        if (exit != null) {
            if (atm.exitBeaconParticles() && run.isExitUnlocked()) {
                double dx = (exit.x() + 0.5) - pLoc.getX();
                double dz = (exit.z() + 0.5) - pLoc.getZ();
                if (dx * dx + dz * dz <= 1600.0) {
                    for (int dy = 1; dy <= 5; dy++) {
                        player.spawnParticle(Particle.HAPPY_VILLAGER, exit.x() + 0.5, exit.y() + dy, exit.z() + 0.5, 2, 0.18, 0.2, 0.18, 0.0);
                    }
                }
            }
            if (atm.exitGate() && inst.preset().mode() == MazePreset.MazeMode.SHARED && !run.isExitUnlocked()) {
                syncVirtualExitGate(player, run, true);
            }
        }

        // 3. Theme ambient soundscape
        String soundKey = atm.ambientSoundKey();
        if (soundKey != null && !soundKey.isBlank() && nowSec - run.lastAmbientSoundSec() >= atm.ambientIntervalSeconds()) {
            run.setLastAmbientSoundSec(nowSec);
            Sound sound = resolveSound(soundKey);
            if (sound != null) {
                player.playSound(pLoc, sound, atm.ambientVolume(), atm.ambientPitch());
            }
        }
    }

    private void unlockExitGate(ActiveRun run) {
        MazeInstance inst = run.instance();
        if (!inst.preset().atmosphere().exitGate()) return;
        TickBudgetedPlacer.BlockPos exit = inst.exitPadBlock();
        if (exit == null) return;

        if (inst.preset().mode() == MazePreset.MazeMode.INSTANCED) {
            World w = inst.world();
            w.getBlockAt(exit.x(), exit.y() + 1, exit.z()).setType(Material.AIR, false);
            w.getBlockAt(exit.x(), exit.y() + 2, exit.z()).setType(Material.AIR, false);
            w.spawnParticle(Particle.CLOUD, exit.x() + 0.5, exit.y() + 1.5, exit.z() + 0.5, 20, 0.35, 0.6, 0.35, 0.05);
        } else {
            Player p = Bukkit.getPlayer(run.playerUuid());
            if (p != null && p.isOnline()) {
                syncVirtualExitGate(p, run, false);
                p.spawnParticle(Particle.CLOUD, exit.x() + 0.5, exit.y() + 1.5, exit.z() + 0.5, 20, 0.35, 0.6, 0.35, 0.05);
            }
        }
    }

    private void syncVirtualExitGate(Player player, ActiveRun run, boolean locked) {
        MazeInstance inst = run.instance();
        if (!inst.preset().atmosphere().exitGate() || inst.preset().mode() != MazePreset.MazeMode.SHARED) return;
        TickBudgetedPlacer.BlockPos exit = inst.exitPadBlock();
        if (exit == null) return;
        var blockData = (locked ? Material.IRON_BARS : Material.AIR).createBlockData();
        player.sendBlockChange(new Location(inst.world(), exit.x(), exit.y() + 1, exit.z()), blockData);
        player.sendBlockChange(new Location(inst.world(), exit.x(), exit.y() + 2, exit.z()), blockData);
    }

    private static Sound resolveSound(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String keyStr = raw.trim().toLowerCase(Locale.ROOT);
        NamespacedKey key = keyStr.contains(":") ? NamespacedKey.fromString(keyStr) : NamespacedKey.minecraft(keyStr);
        return key != null ? Registry.SOUNDS.get(key) : null;
    }

    private void checkAndShift(MazeInstance inst, long nowSec) {
        if (inst.occupantCount() == 0 || inst.isGenerating() || inst.layout() == null)
            return;
        MazePreset.ShiftingSettings shift = inst.preset().shifting();
        if (!shift.enabled())
            return;
        if (nowSec - inst.lastShiftEpochSec() >= shift.intervalSeconds()) {
            triggerShiftWalls(inst);
        }
    }

    private void tickAutoResets() {
        long nowSec = System.currentTimeMillis() / 1000L;
        for (MazeInstance inst : sharedInstances.values()) {
            if (inst.isGenerating() || inst.preset().autoResetMinutes() <= 0)
                continue;
            long next = inst.nextResetEpochSec();
            if (next <= 0L)
                continue;
            long remaining = next - nowSec;
            if (remaining <= 0L) {
                regenerateShared(inst.preset().id(), null);
            } else if (remaining <= 60L && remaining > (60L - globalConfig.schedulerCheckSeconds())) {
                for (UUID uuid : inst.occupants()) {
                    Player p = Bukkit.getPlayer(uuid);
                    if (p != null) {
                        messages.send(p, "session.reset-warning",
                                TextFormatter.parsed("display_name", inst.preset().displayName()),
                                TextFormatter.unparsed("seconds", remaining));
                    }
                }
            }
        }
    }

    private void updatePlayerHud(Player player, ActiveRun run) {
        MazePreset preset = run.instance().preset();
        String timeStr = TextFormatter.formatDuration(run.elapsedMillis());
        int found = run.keysFound();
        int req = run.keysRequired();

        player.sendActionBar(messages.component("hud.actionbar",
                TextFormatter.parsed("display_name", preset.displayName()),
                TextFormatter.unparsed("time", timeStr),
                TextFormatter.unparsed("keys_found", found),
                TextFormatter.unparsed("keys_required", req)));

        BossBar bar = run.bossBar();
        if (run.isExitUnlocked()) {
            bar.name(messages.component("hud.bossbar-unlocked",
                    TextFormatter.parsed("display_name", preset.displayName()),
                    TextFormatter.unparsed("time", timeStr)));
            bar.color(BossBar.Color.GREEN);
            bar.progress(1.0f);
        } else {
            bar.name(messages.component("hud.bossbar-locked",
                    TextFormatter.parsed("display_name", preset.displayName()),
                    TextFormatter.unparsed("keys_found", found),
                    TextFormatter.unparsed("keys_required", req),
                    TextFormatter.unparsed("time", timeStr)));
            bar.color(BossBar.Color.YELLOW);
            bar.progress(req > 0 ? Math.clamp((float) found / req, 0.0f, 1.0f) : 1.0f);
        }
    }

    private void applyMazeEffects(Player player, MazePreset preset) {
        for (MazePreset.EffectSpec eff : preset.worldRules().effects()) {
            player.addPotionEffect(new PotionEffect(eff.type(), 100, eff.amplifier(), true, false, false));
        }
    }

    private void clearMazeEffects(Player player, MazePreset preset) {
        for (MazePreset.EffectSpec eff : preset.worldRules().effects()) {
            player.removePotionEffect(eff.type());
        }
    }

    private int allocateFreeSlot(Map<Integer, MazeInstance> slots) {
        int slot = 0;
        while (slots.containsKey(slot)) {
            slot++;
        }
        return slot;
    }

    private void cleanupInstancedSlot(MazeInstance inst) {
        Map<Integer, MazeInstance> slots = instancedSlots.get(inst.preset().id());
        if (slots != null) {
            slots.remove(inst.slotIndex());
        }
        MazeLayout l = inst.layout();
        if (l != null) {
            final ScheduledTask[] clearHandle = new ScheduledTask[1];
            clearHandle[0] = placer.clearRegion(
                    inst.world(),
                    inst.originX(), inst.originY(), inst.originZ(),
                    l.blockWidth(), l.totalHeight() + 2, l.blockLength(),
                    globalConfig.maxMillisPerTick(),
                    () -> {
                        if (clearHandle[0] != null) activeBuildTasks.remove(clearHandle[0]);
                    }
            );
            if (clearHandle[0] != null) activeBuildTasks.add(clearHandle[0]);
        }
    }

    private Location resolveReturnLocation(Location saved) {
        if (saved != null && saved.getWorld() != null && !worldManager.isMazeWorld(saved.getWorld())) {
            return saved;
        }
        World fallback = Bukkit.getWorld(globalConfig.fallbackWorld());
        if (fallback == null && !Bukkit.getWorlds().isEmpty()) {
            fallback = Bukkit.getWorlds().getFirst();
        }
        return fallback != null ? fallback.getSpawnLocation() : saved;
    }
}
