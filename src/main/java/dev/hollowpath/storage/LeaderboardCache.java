package dev.hollowpath.storage;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Non-blocking async cache for leaderboard Top-N and per-player best records,
 * ensuring PlaceholderAPI and hologram refreshes never block the main server thread.
 */
public final class LeaderboardCache {

    private static final int TOP_LIMIT = 10;

    private final StorageService storage;
    private final Map<String, List<StorageService.PlayerRecord>> topByMaze = new ConcurrentHashMap<>();
    private final Map<String, Optional<StorageService.PlayerRecord>> playerCache = new ConcurrentHashMap<>();
    private final Map<String, Long> playerFetchTimestamps = new ConcurrentHashMap<>();
    private static final long PLAYER_TTL_MS = 30_000L;

    public LeaderboardCache(StorageService storage) {
        this.storage = storage;
    }

    public void refreshAll(Collection<String> mazeIds) {
        for (String id : mazeIds) {
            refreshMaze(id);
        }
    }

    public void refreshMaze(String mazeId) {
        String key = mazeId.toLowerCase();
        storage.getTopRecords(key, TOP_LIMIT).thenAccept(list -> topByMaze.put(key, List.copyOf(list)));
    }

    public void invalidatePlayer(UUID uuid, String mazeId) {
        String key = uuid + ":" + mazeId.toLowerCase();
        playerFetchTimestamps.remove(key);
        storage.getPlayerRecord(uuid, mazeId.toLowerCase()).thenAccept(opt -> {
            playerCache.put(key, opt);
            playerFetchTimestamps.put(key, System.currentTimeMillis());
        });
        refreshMaze(mazeId);
    }

    public List<StorageService.PlayerRecord> topRecords(String mazeId) {
        return topByMaze.getOrDefault(mazeId.toLowerCase(), List.of());
    }

    public Optional<StorageService.PlayerRecord> topAt(String mazeId, int rank1Based) {
        List<StorageService.PlayerRecord> list = topRecords(mazeId);
        int idx = rank1Based - 1;
        if (idx < 0 || idx >= list.size()) {
            return Optional.empty();
        }
        return Optional.of(list.get(idx));
    }

    public Optional<StorageService.PlayerRecord> playerRecord(UUID uuid, String mazeId) {
        String key = uuid + ":" + mazeId.toLowerCase();
        long now = System.currentTimeMillis();
        Long last = playerFetchTimestamps.get(key);
        if (last == null || (now - last) > PLAYER_TTL_MS) {
            playerFetchTimestamps.put(key, now);
            storage.getPlayerRecord(uuid, mazeId.toLowerCase()).thenAccept(opt -> playerCache.put(key, opt));
        }
        return playerCache.getOrDefault(key, Optional.empty());
    }
}
