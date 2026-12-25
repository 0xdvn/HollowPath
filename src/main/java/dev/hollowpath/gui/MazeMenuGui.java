package dev.hollowpath.gui;

import dev.hollowpath.config.MazePreset;
import dev.hollowpath.config.MessageConfig;
import dev.hollowpath.session.MazeManager;
import dev.hollowpath.storage.StorageService;
import dev.hollowpath.text.TextFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/**
 * Clean, Java & Bedrock (Geyser) compatible Chest GUI for browsing and joining mazes.
 */
public final class MazeMenuGui implements Listener {

    private final Plugin plugin;
    private final MazeManager mazeManager;
    private final MessageConfig messages;
    private final StorageService storage;

    public MazeMenuGui(Plugin plugin, MazeManager mazeManager, MessageConfig messages, StorageService storage) {
        this.plugin = plugin;
        this.mazeManager = mazeManager;
        this.messages = messages;
        this.storage = storage;
    }

    public static final class MenuHolder implements InventoryHolder {
        private final Map<Integer, String> slotToMazeId = new HashMap<>();
        private int closeSlot = -1;
        private Inventory inventory;

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }
    }

    public void open(Player player) {
        List<MazePreset> enabled = new ArrayList<>();
        for (MazePreset p : mazeManager.presets()) {
            if (p.enabled()) enabled.add(p);
        }

        int rows = Math.clamp(((enabled.size() + 6) / 7) + 2, 3, 6);
        int size = rows * 9;
        MenuHolder holder = new MenuHolder();
        Inventory inv = Bukkit.createInventory(holder, size, messages.guiComponent("gui.title"));
        holder.inventory = inv;

        // Subtle glass border
        ItemStack filler = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta fm = filler.getItemMeta();
        if (fm != null) {
            fm.displayName(TextFormatter.parseNoItalic(" "));
            filler.setItemMeta(fm);
        }
        for (int s = 0; s < size; s++) {
            int row = s / 9;
            int col = s % 9;
            if (row == 0 || row == rows - 1 || col == 0 || col == 8) {
                inv.setItem(s, filler);
            }
        }

        // Close button
        int closeSlot = size - 5;
        holder.closeSlot = closeSlot;
        ItemStack closeItem = new ItemStack(Material.BARRIER);
        ItemMeta cm = closeItem.getItemMeta();
        if (cm != null) {
            cm.displayName(messages.guiComponent("gui.close-button"));
            closeItem.setItemMeta(cm);
        }
        inv.setItem(closeSlot, closeItem);

        // Place maze preset icons inside the inner area
        int idx = 0;
        for (int row = 1; row < rows - 1 && idx < enabled.size(); row++) {
            for (int col = 1; col <= 7 && idx < enabled.size(); col++) {
                int slot = row * 9 + col;
                MazePreset preset = enabled.get(idx++);
                holder.slotToMazeId.put(slot, preset.id());
                inv.setItem(slot, buildMazeItem(preset, "..."));

                // Asynchronously fill personal best time
                storage.getPlayerRecord(player.getUniqueId(), preset.id()).thenAccept(opt -> {
                    String best = opt.map(r -> TextFormatter.formatDuration(r.bestTimeMillis())).orElse("-");
                    player.getScheduler().run(plugin, t -> {
                        if (player.getOpenInventory().getTopInventory().getHolder() == holder) {
                            inv.setItem(slot, buildMazeItem(preset, best));
                        }
                    }, null);
                });
            }
        }

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.1f);
    }

    private ItemStack buildMazeItem(MazePreset preset, String bestTime) {
        ItemStack item = new ItemStack(preset.icon().isItem() ? preset.icon() : Material.COMPASS);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(TextFormatter.parseNoItalic(preset.displayName()));
            meta.lore(messages.guiLore("gui.item-lore",
                    TextFormatter.unparsed("description", preset.description()),
                    TextFormatter.unparsed("mode", preset.mode().name()),
                    TextFormatter.unparsed("floors", preset.generator().floors()),
                    TextFormatter.unparsed("width", preset.generator().blockWidth()),
                    TextFormatter.unparsed("length", preset.generator().blockLength()),
                    TextFormatter.unparsed("keys", preset.generator().keysRequired()),
                    TextFormatter.unparsed("players", mazeManager.activePlayerCount(preset.id()) + "/" + preset.maxPlayers()),
                    TextFormatter.unparsed("best_time", bestTime)));
            item.setItemMeta(meta);
        }
        return item;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof MenuHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() != event.getInventory()) return;

        int slot = event.getSlot();
        if (slot == holder.closeSlot) {
            player.closeInventory();
            return;
        }
        String mazeId = holder.slotToMazeId.get(slot);
        if (mazeId != null) {
            player.closeInventory();
            mazeManager.joinMaze(player, mazeId);
        }
    }
}
