package dev.hollowpath.party;

import dev.hollowpath.config.GlobalConfig;
import dev.hollowpath.config.MessageConfig;
import dev.hollowpath.text.TextFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * Standalone Co-op Party system for Instanced & Shared mazes.
 */
public final class PartyManager {

    public record PendingInvite(UUID partyId, UUID leaderUuid, long expiresAtMillis) {}

    private volatile GlobalConfig config;
    private final MessageConfig messages;
    private final Map<UUID, MazeParty> partyByMember = new ConcurrentHashMap<>();
    private final Map<UUID, MazeParty> partyById = new ConcurrentHashMap<>();
    private final Map<UUID, PendingInvite> pendingInvites = new ConcurrentHashMap<>();

    public PartyManager(GlobalConfig config, MessageConfig messages) {
        this.config = config;
        this.messages = messages;
    }

    public void updateConfig(GlobalConfig config) {
        this.config = config;
    }

    public Optional<MazeParty> partyOf(UUID uuid) {
        return Optional.ofNullable(partyByMember.get(uuid));
    }

    public boolean hasPendingInvite(UUID uuid) {
        PendingInvite inv = pendingInvites.get(uuid);
        if (inv == null) return false;
        if (System.currentTimeMillis() > inv.expiresAtMillis() || !partyById.containsKey(inv.partyId())) {
            pendingInvites.remove(uuid);
            return false;
        }
        return true;
    }

    public void create(Player player) {
        if (partyByMember.containsKey(player.getUniqueId())) {
            messages.send(player, "party.already-in-party");
            return;
        }
        MazeParty party = new MazeParty(player.getUniqueId());
        partyById.put(party.id(), party);
        partyByMember.put(player.getUniqueId(), party);
        messages.send(player, "party.created");
    }

    public void invite(Player leader, String targetName) {
        Player target = targetName != null ? Bukkit.getPlayerExact(targetName) : null;
        if (target == null || !target.isOnline()) {
            messages.send(leader, "party.player-not-found", TextFormatter.unparsed("target", targetName == null ? "?" : targetName));
            return;
        }
        invite(leader, target);
    }

    public void invite(Player leader, Player target) {
        MazeParty party = partyByMember.get(leader.getUniqueId());
        if (party == null) {
            // Auto-create party on first invite for smooth UX
            party = new MazeParty(leader.getUniqueId());
            partyById.put(party.id(), party);
            partyByMember.put(leader.getUniqueId(), party);
            messages.send(leader, "party.created");
        }
        if (!party.isLeader(leader.getUniqueId())) {
            messages.send(leader, "party.not-leader");
            return;
        }
        if (target == null || !target.isOnline()) {
            messages.send(leader, "party.player-not-found", TextFormatter.unparsed("target", target == null ? "?" : target.getName()));
            return;
        }
        if (leader.getUniqueId().equals(target.getUniqueId())) {
            messages.send(leader, "party.cannot-invite-self");
            return;
        }
        if (party.size() >= config.partyMaxSize()) {
            messages.send(leader, "party.party-full", TextFormatter.unparsed("max", config.partyMaxSize()));
            return;
        }
        if (partyByMember.containsKey(target.getUniqueId())) {
            messages.send(leader, "party.target-in-party", TextFormatter.unparsed("target", target.getName()));
            return;
        }

        int timeoutSec = config.partyInviteTimeoutSeconds();
        pendingInvites.put(target.getUniqueId(), new PendingInvite(
                party.id(), leader.getUniqueId(), System.currentTimeMillis() + timeoutSec * 1000L
        ));
        messages.send(leader, "party.invite-sent", TextFormatter.unparsed("target", target.getName()));
        messages.send(target, "party.invite-received",
                TextFormatter.unparsed("leader", leader.getName()),
                TextFormatter.unparsed("seconds", timeoutSec));
    }

    public void accept(Player player) {
        if (partyByMember.containsKey(player.getUniqueId())) {
            messages.send(player, "party.already-in-party");
            return;
        }
        PendingInvite inv = pendingInvites.remove(player.getUniqueId());
        if (inv == null || System.currentTimeMillis() > inv.expiresAtMillis()) {
            messages.send(player, "party.no-invite");
            return;
        }
        MazeParty party = partyById.get(inv.partyId());
        if (party == null) {
            messages.send(player, "party.no-invite");
            return;
        }
        if (party.size() >= config.partyMaxSize()) {
            messages.send(player, "party.party-full", TextFormatter.unparsed("max", config.partyMaxSize()));
            return;
        }

        party.addMember(player.getUniqueId());
        partyByMember.put(player.getUniqueId(), party);
        for (Player m : party.onlineMembers()) {
            messages.send(m, "party.joined",
                    TextFormatter.unparsed("player", player.getName()),
                    TextFormatter.unparsed("size", party.size()),
                    TextFormatter.unparsed("max", config.partyMaxSize()));
        }
    }

    public void leave(Player player) {
        MazeParty party = partyByMember.remove(player.getUniqueId());
        if (party == null) {
            messages.send(player, "party.not-in-party");
            return;
        }
        party.removeMember(player.getUniqueId());
        messages.send(player, "party.left", TextFormatter.unparsed("player", player.getName()));

        if (party.size() == 0) {
            partyById.remove(party.id());
            return;
        }

        if (party.isLeader(player.getUniqueId())) {
            UUID nextLeader = party.members().iterator().next();
            party.setLeader(nextLeader);
        }

        for (Player m : party.onlineMembers()) {
            messages.send(m, "party.left", TextFormatter.unparsed("player", player.getName()));
        }
    }

    public void kick(Player leader, String targetName) {
        Player target = targetName != null ? Bukkit.getPlayerExact(targetName) : null;
        if (target == null) {
            messages.send(leader, "party.player-not-found", TextFormatter.unparsed("target", targetName == null ? "?" : targetName));
            return;
        }
        kick(leader, target);
    }

    public void kick(Player leader, Player target) {
        MazeParty party = partyByMember.get(leader.getUniqueId());
        if (party == null) {
            messages.send(leader, "party.not-in-party");
            return;
        }
        if (!party.isLeader(leader.getUniqueId())) {
            messages.send(leader, "party.not-leader");
            return;
        }
        if (target == null || !party.isMember(target.getUniqueId()) || leader.getUniqueId().equals(target.getUniqueId())) {
            messages.send(leader, "party.player-not-found", TextFormatter.unparsed("target", target == null ? "?" : target.getName()));
            return;
        }

        party.removeMember(target.getUniqueId());
        partyByMember.remove(target.getUniqueId());
        messages.send(target, "party.kicked");
        for (Player m : party.onlineMembers()) {
            messages.send(m, "party.kicked-broadcast", TextFormatter.unparsed("target", target.getName()));
        }
    }

    public void disband(Player leader) {
        MazeParty party = partyByMember.get(leader.getUniqueId());
        if (party == null) {
            messages.send(leader, "party.not-in-party");
            return;
        }
        if (!party.isLeader(leader.getUniqueId())) {
            messages.send(leader, "party.not-leader");
            return;
        }
        disbandInternal(party);
    }

    private void disbandInternal(MazeParty party) {
        partyById.remove(party.id());
        List<Player> online = party.onlineMembers();
        for (UUID member : new ArrayList<>(party.members())) {
            partyByMember.remove(member);
        }
        for (Player m : online) {
            messages.send(m, "party.disbanded");
        }
    }

    public void showInfo(Player player) {
        MazeParty party = partyByMember.get(player.getUniqueId());
        if (party == null) {
            messages.send(player, "party.not-in-party");
            return;
        }
        Player leaderP = Bukkit.getPlayer(party.leader());
        String leaderName = leaderP != null ? leaderP.getName() : party.leader().toString();
        List<String> names = new ArrayList<>();
        for (UUID u : party.members()) {
            Player mp = Bukkit.getPlayer(u);
            names.add(mp != null ? mp.getName() : u.toString().substring(0, 8));
        }
        messages.sendRaw(player, "party.info-header");
        messages.sendRaw(player, "party.info-leader", TextFormatter.unparsed("leader", leaderName));
        messages.sendRaw(player, "party.info-members",
                TextFormatter.unparsed("size", party.size()),
                TextFormatter.unparsed("max", config.partyMaxSize()),
                TextFormatter.unparsed("members", String.join(", ", names)));
    }

    public void handleQuit(Player player) {
        pendingInvites.remove(player.getUniqueId());
        if (partyByMember.containsKey(player.getUniqueId())) {
            leave(player);
        }
    }
}
