package dev.hollowpath.session;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Location;

public final class ActiveRun {

    private final UUID playerUuid;
    private final String mazeId;
    private final MazeInstance instance;
    private final Location returnLocation;
    private final long startTimeMillis;
    private final UUID coopGroupId;
    private final Set<Integer> foundKeyIndices;
    private final BossBar bossBar;
    private volatile long lastLockedNoticeMillis;
    private volatile long lastAmbientSoundSec;

    public ActiveRun(
            UUID playerUuid,
            String mazeId,
            MazeInstance instance,
            Location returnLocation,
            BossBar bossBar,
            UUID coopGroupId,
            Set<Integer> sharedKeyIndices
    ) {
        this.playerUuid = playerUuid;
        this.mazeId = mazeId;
        this.instance = instance;
        this.returnLocation = returnLocation;
        this.startTimeMillis = System.currentTimeMillis();
        this.coopGroupId = coopGroupId;
        this.foundKeyIndices = sharedKeyIndices != null ? sharedKeyIndices : ConcurrentHashMap.newKeySet();
        this.bossBar = bossBar;
        this.lastAmbientSoundSec = System.currentTimeMillis() / 1000L;
    }

    public long lastLockedNoticeMillis() { return lastLockedNoticeMillis; }
    public void setLastLockedNoticeMillis(long millis) { this.lastLockedNoticeMillis = millis; }

    public long lastAmbientSoundSec() { return lastAmbientSoundSec; }
    public void setLastAmbientSoundSec(long sec) { this.lastAmbientSoundSec = sec; }

    public UUID playerUuid() { return playerUuid; }
    public String mazeId() { return mazeId; }
    public MazeInstance instance() { return instance; }
    public Location returnLocation() { return returnLocation; }
    public long startTimeMillis() { return startTimeMillis; }
    public long elapsedMillis() { return Math.max(0L, System.currentTimeMillis() - startTimeMillis); }
    public UUID coopGroupId() { return coopGroupId; }
    public boolean isCoop() { return coopGroupId != null; }
    public Set<Integer> foundKeyIndices() { return foundKeyIndices; }
    public BossBar bossBar() { return bossBar; }

    public int keysFound() {
        return foundKeyIndices.size();
    }

    public int keysRequired() {
        return instance.keyLeverBlocks().size();
    }

    public boolean isExitUnlocked() {
        return keysFound() >= keysRequired();
    }
}
