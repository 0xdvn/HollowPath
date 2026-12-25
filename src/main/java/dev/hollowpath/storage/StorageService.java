package dev.hollowpath.storage;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface StorageService {

    record PlayerRecord(UUID playerUuid, String playerName, String mazeId, long bestTimeMillis, int clears, long lastClearEpoch) {}

    void init();

    void close();

    /**
     * Records a completed maze run. Returns true if it is a new personal best time.
     */
    CompletableFuture<Boolean> recordCompletion(UUID playerUuid, String playerName, String mazeId, long elapsedMillis);

    CompletableFuture<Optional<PlayerRecord>> getPlayerRecord(UUID playerUuid, String mazeId);

    CompletableFuture<List<PlayerRecord>> getTopRecords(String mazeId, int limit);
}
