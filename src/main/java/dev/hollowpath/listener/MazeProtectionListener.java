package dev.hollowpath.listener;

import dev.hollowpath.config.MazePreset;
import dev.hollowpath.config.MessageConfig;
import dev.hollowpath.party.PartyManager;
import dev.hollowpath.session.ActiveRun;
import dev.hollowpath.session.MazeManager;
import dev.hollowpath.world.MazeWorldManager;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Enforces anti-grief, anti-exploit, and per-maze gameplay rules across all
 * HollowPath worlds.
 */
public final class MazeProtectionListener implements Listener {

    private final MazeManager mazeManager;
    private final MazeWorldManager worldManager;
    private final MessageConfig messages;
    private final PartyManager partyManager;

    public MazeProtectionListener(MazeManager mazeManager, MazeWorldManager worldManager, MessageConfig messages,
            PartyManager partyManager) {
        this.mazeManager = mazeManager;
        this.worldManager = worldManager;
        this.messages = messages;
        this.partyManager = partyManager;
    }

    private boolean isBypass(Player player) {
        return player.hasPermission("hollowpath.admin.bypass") && mazeManager.activeRun(player.getUniqueId()) == null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!worldManager.isMazeWorld(event.getBlock().getWorld()))
            return;
        if (isBypass(event.getPlayer()))
            return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!worldManager.isMazeWorld(event.getBlock().getWorld()))
            return;
        if (isBypass(event.getPlayer()))
            return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!worldManager.isMazeWorld(event.getBlock().getWorld()))
            return;
        if (isBypass(event.getPlayer()))
            return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!worldManager.isMazeWorld(event.getBlock().getWorld()))
            return;
        if (isBypass(event.getPlayer()))
            return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onElytraGlide(EntityToggleGlideEvent event) {
        if (!(event.getEntity() instanceof Player player))
            return;
        if (!event.isGliding())
            return;
        if (!worldManager.isMazeWorld(player.getWorld()))
            return;
        if (isBypass(player))
            return;
        event.setCancelled(true);
        messages.send(player, "session.action-disabled");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        if (!worldManager.isMazeWorld(player.getWorld()))
            return;
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || cause == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT) {
            if (!isBypass(player)) {
                event.setCancelled(true);
                messages.send(player, "session.action-disabled");
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player))
            return;
        ActiveRun run = mazeManager.activeRun(player.getUniqueId());
        if (run == null)
            return;
        MazePreset.WorldRules rules = run.instance().preset().worldRules();
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL && !rules.fallDamage()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent event) {
        if (!(event.getEntity() instanceof Player player))
            return;
        ActiveRun run = mazeManager.activeRun(player.getUniqueId());
        if (run == null)
            return;
        if (!run.instance().preset().worldRules().hunger() && event.getFoodLevel() < player.getFoodLevel()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND)
            return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK)
            return;
        Block block = event.getClickedBlock();
        if (block == null || !worldManager.isMazeWorld(block.getWorld()))
            return;

        Player player = event.getPlayer();
        ActiveRun run = mazeManager.activeRun(player.getUniqueId());
        if (run == null)
            return;

        if (block.getType() == Material.LEVER) {
            event.setCancelled(true); // Keep lever state clean for all players in SHARED mode
            mazeManager.handleKeyInteract(player, block.getX(), block.getY(), block.getZ());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (worldManager.isMazeWorld(event.getLocation().getWorld())) {
            event.blockList().clear();
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (worldManager.isMazeWorld(event.getBlock().getWorld())) {
            event.blockList().clear();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        ActiveRun run = mazeManager.activeRun(player.getUniqueId());
        if (run != null && !player.getWorld().equals(run.instance().world())) {
            mazeManager.abandonRunExternalWorldChange(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        ActiveRun run = mazeManager.activeRun(player.getUniqueId());
        if (run != null) {
            event.setRespawnLocation(run.instance().spawnLocation());
        } else if (worldManager.isMazeWorld(event.getRespawnLocation().getWorld())) {
            event.setRespawnLocation(mazeManager.fallbackSpawnLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (worldManager.isMazeWorld(player.getWorld())
                && mazeManager.activeRun(player.getUniqueId()) == null
                && !player.hasPermission("hollowpath.admin.bypass")) {
            // Crash-recovery guard: return stranded players safely to fallback world
            player.teleportAsync(mazeManager.fallbackSpawnLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        mazeManager.leaveMaze(event.getPlayer(), false);
        partyManager.handleQuit(event.getPlayer());
    }
}
