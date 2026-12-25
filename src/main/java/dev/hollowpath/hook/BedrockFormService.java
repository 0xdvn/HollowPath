package dev.hollowpath.hook;

import dev.hollowpath.HollowPathPlugin;
import dev.hollowpath.config.MazePreset;
import dev.hollowpath.party.MazeParty;
import dev.hollowpath.text.TextFormatter;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

/**
 * Soft-hooked Native Bedrock Form UI powered by Floodgate + Cumulus.
 * Only instantiated when Floodgate is present on the server so HollowPath stays 100% standalone.
 */
public final class BedrockFormService {

    private final HollowPathPlugin plugin;

    public BedrockFormService(HollowPathPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isBedrockPlayer(Player player) {
        return FloodgateApi.getInstance().isFloodgatePlayer(player.getUniqueId());
    }

    public boolean openMainMenu(Player player) {
        if (!plugin.globalConfig().bedrockNativeForms() || !isBedrockPlayer(player)) {
            return false;
        }

        List<MazePreset> enabled = new ArrayList<>();
        for (MazePreset p : plugin.mazeManager().presets()) {
            if (p.enabled()) enabled.add(p);
        }

        SimpleForm.Builder form = SimpleForm.builder()
                .title(toBedrockText(plugin.messages().raw("gui.title")))
                .content("§7Pilih labirin untuk mulai bermain, atau kelola Party Co-op:");

        for (MazePreset preset : enabled) {
            String name = toBedrockText(preset.displayName());
            int count = plugin.mazeManager().activePlayerCount(preset.id());
            String subtitle = "§8" + preset.mode().name() + " • " + preset.generator().floors()
                    + "F • " + count + "/" + preset.maxPlayers();
            form.button(name + "\n" + subtitle);
        }

        int partyBtnIndex = enabled.size();
        MazeParty party = plugin.partyManager().partyOf(player.getUniqueId()).orElse(null);
        String partyLabel = party != null
                ? "§b§lParty Co-op\n§8Anggota: " + party.size() + "/" + plugin.globalConfig().partyMaxSize()
                : (plugin.partyManager().hasPendingInvite(player.getUniqueId())
                    ? "§a§lParty Co-op (Ada Undangan!)\n§8Klik untuk menerima"
                    : "§b§lParty Co-op\n§8Buat / gabung party");
        form.button(partyLabel);

        form.validResultHandler(response -> {
            int clicked = response.clickedButtonId();
            player.getScheduler().run(plugin, t -> {
                if (!player.isOnline()) return;
                if (clicked == partyBtnIndex) {
                    openPartyMenu(player);
                } else if (clicked >= 0 && clicked < enabled.size()) {
                    plugin.mazeManager().joinMaze(player, enabled.get(clicked).id());
                }
            }, null);
        });

        FloodgateApi.getInstance().sendForm(player.getUniqueId(), form.build());
        return true;
    }

    public void openPartyMenu(Player player) {
        MazeParty party = plugin.partyManager().partyOf(player.getUniqueId()).orElse(null);
        List<Runnable> actions = new ArrayList<>();

        SimpleForm.Builder form = SimpleForm.builder()
                .title("§b§lHollowPath — Party Co-op");

        if (party == null) {
            form.content("§7Kamu belum berada di dalam party.\nMain bareng teman di mode §eINSTANCED§7 untuk berbagi kunci & waktu!");
            form.button("§a§lBuat Party Baru");
            actions.add(() -> plugin.partyManager().create(player));

            if (plugin.partyManager().hasPendingInvite(player.getUniqueId())) {
                form.button("§e§lTerima Undangan Party");
                actions.add(() -> plugin.partyManager().accept(player));
            }
        } else {
            StringBuilder sb = new StringBuilder("§7Anggota Party (")
                    .append(party.size()).append("/").append(plugin.globalConfig().partyMaxSize()).append("):\n");
            for (Player m : party.onlineMembers()) {
                sb.append(party.isLeader(m.getUniqueId()) ? "§6★ " : "§f• ").append(m.getName()).append("\n");
            }
            form.content(sb.toString());

            if (party.isLeader(player.getUniqueId())) {
                form.button("§a§lUndang Pemain");
                actions.add(() -> openInviteForm(player));

                form.button("§c§lBubarkan Party");
                actions.add(() -> plugin.partyManager().disband(player));
            }

            form.button("§e§lKeluar Party");
            actions.add(() -> plugin.partyManager().leave(player));
        }

        form.button("§7« Kembali ke Daftar Maze");
        actions.add(() -> openMainMenu(player));

        form.validResultHandler(response -> {
            int idx = response.clickedButtonId();
            if (idx >= 0 && idx < actions.size()) {
                player.getScheduler().run(plugin, t -> {
                    if (player.isOnline()) actions.get(idx).run();
                }, null);
            }
        });

        FloodgateApi.getInstance().sendForm(player.getUniqueId(), form.build());
    }

    private void openInviteForm(Player leader) {
        List<Player> candidates = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getUniqueId().equals(leader.getUniqueId())
                    && plugin.partyManager().partyOf(p.getUniqueId()).isEmpty()) {
                candidates.add(p);
                names.add(p.getName());
            }
        }

        if (names.isEmpty()) {
            plugin.messages().send(leader, "party.player-not-found", TextFormatter.unparsed("target", "-"));
            return;
        }

        CustomForm form = CustomForm.builder()
                .title("§a§lUndang ke Party")
                .dropdown("Pilih pemain online untuk diundang:", names)
                .validResultHandler(response -> {
                    int picked = response.asDropdown(0);
                    if (picked >= 0 && picked < candidates.size()) {
                        Player target = candidates.get(picked);
                        leader.getScheduler().run(plugin, t -> {
                            if (leader.isOnline()) {
                                plugin.partyManager().invite(leader, target);
                            }
                        }, null);
                    }
                })
                .build();

        FloodgateApi.getInstance().sendForm(leader.getUniqueId(), form);
    }

    private static String toBedrockText(String miniMessageRaw) {
        return TextFormatter.toBedrockLegacy(miniMessageRaw);
    }
}
