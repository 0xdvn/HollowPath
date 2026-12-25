package dev.hollowpath.storage;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * Lightweight standalone SQLite storage using a dedicated single-thread async executor.
 */
public final class SqliteStorage implements StorageService {

    private final File dbFile;
    private final Logger logger;
    private final ExecutorService executor;
    private Connection connection;

    public SqliteStorage(File dbFile, Logger logger) {
        this.dbFile = dbFile;
        this.logger = logger;
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "HollowPath-SQLite");
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public void init() {
        try {
            File parent = dbFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            Class.forName("org.sqlite.JDBC");
            this.connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL;");
                st.execute("PRAGMA synchronous=NORMAL;");
                st.execute("""
                        CREATE TABLE IF NOT EXISTS hollowpath_records (
                            player_uuid TEXT NOT NULL,
                            maze_id TEXT NOT NULL,
                            player_name TEXT NOT NULL,
                            best_time_ms INTEGER NOT NULL,
                            clears INTEGER NOT NULL DEFAULT 1,
                            last_clear_epoch INTEGER NOT NULL,
                            PRIMARY KEY (player_uuid, maze_id)
                        );
                        """);
                st.execute("""
                        CREATE INDEX IF NOT EXISTS idx_hp_top
                        ON hollowpath_records (maze_id, best_time_ms ASC);
                        """);
            }
        } catch (Exception ex) {
            logger.severe("[HollowPath] Failed to initialize SQLite storage: " + ex.getMessage());
        }
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException ignored) {
            }
        }
    }

    @Override
    public CompletableFuture<Boolean> recordCompletion(UUID playerUuid, String playerName, String mazeId, long elapsedMillis) {
        return CompletableFuture.supplyAsync(() -> {
            if (connection == null) return false;
            long now = System.currentTimeMillis() / 1000L;
            String uuidStr = playerUuid.toString();
            try {
                Long existingBest = null;
                try (PreparedStatement ps = connection.prepareStatement(
                        "SELECT best_time_ms FROM hollowpath_records WHERE player_uuid = ? AND maze_id = ?")) {
                    ps.setString(1, uuidStr);
                    ps.setString(2, mazeId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            existingBest = rs.getLong(1);
                        }
                    }
                }

                boolean newRecord = existingBest == null || elapsedMillis < existingBest;
                long nextBest = newRecord ? elapsedMillis : existingBest;

                try (PreparedStatement ps = connection.prepareStatement("""
                        INSERT INTO hollowpath_records (player_uuid, maze_id, player_name, best_time_ms, clears, last_clear_epoch)
                        VALUES (?, ?, ?, ?, 1, ?)
                        ON CONFLICT(player_uuid, maze_id) DO UPDATE SET
                            player_name = excluded.player_name,
                            best_time_ms = ?,
                            clears = hollowpath_records.clears + 1,
                            last_clear_epoch = excluded.last_clear_epoch
                        """)) {
                    ps.setString(1, uuidStr);
                    ps.setString(2, mazeId);
                    ps.setString(3, playerName);
                    ps.setLong(4, nextBest);
                    ps.setLong(5, now);
                    ps.setLong(6, nextBest);
                    ps.executeUpdate();
                }
                return newRecord;
            } catch (SQLException ex) {
                logger.warning("[HollowPath] SQLite recordCompletion error: " + ex.getMessage());
                return false;
            }
        }, executor);
    }

    @Override
    public CompletableFuture<Optional<PlayerRecord>> getPlayerRecord(UUID playerUuid, String mazeId) {
        return CompletableFuture.supplyAsync(() -> {
            if (connection == null) return Optional.empty();
            try (PreparedStatement ps = connection.prepareStatement("""
                    SELECT player_uuid, player_name, maze_id, best_time_ms, clears, last_clear_epoch
                    FROM hollowpath_records
                    WHERE player_uuid = ? AND maze_id = ?
                    """)) {
                ps.setString(1, playerUuid.toString());
                ps.setString(2, mazeId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(new PlayerRecord(
                                UUID.fromString(rs.getString(1)),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getLong(4),
                                rs.getInt(5),
                                rs.getLong(6)
                        ));
                    }
                }
            } catch (SQLException ex) {
                logger.warning("[HollowPath] SQLite getPlayerRecord error: " + ex.getMessage());
            }
            return Optional.empty();
        }, executor);
    }

    @Override
    public CompletableFuture<List<PlayerRecord>> getTopRecords(String mazeId, int limit) {
        return CompletableFuture.supplyAsync(() -> {
            List<PlayerRecord> list = new ArrayList<>();
            if (connection == null) return list;
            try (PreparedStatement ps = connection.prepareStatement("""
                    SELECT player_uuid, player_name, maze_id, best_time_ms, clears, last_clear_epoch
                    FROM hollowpath_records
                    WHERE maze_id = ?
                    ORDER BY best_time_ms ASC
                    LIMIT ?
                    """)) {
                ps.setString(1, mazeId);
                ps.setInt(2, Math.max(1, limit));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new PlayerRecord(
                                UUID.fromString(rs.getString(1)),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getLong(4),
                                rs.getInt(5),
                                rs.getLong(6)
                        ));
                    }
                }
            } catch (SQLException ex) {
                logger.warning("[HollowPath] SQLite getTopRecords error: " + ex.getMessage());
            }
            return list;
        }, executor);
    }
}
