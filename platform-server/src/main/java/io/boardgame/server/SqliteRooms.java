package io.boardgame.server;

import io.boardgame.core.Room;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import java.io.IOException;
import java.nio.file.*;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/** Single-writer SQLite store. One atomic SQL statement per revision. */
@Repository
final class SqliteRooms implements AutoCloseable {
    record Row(String code, String game, int version, long rev, Long expiresAt, byte[] snapshot) {}
    private final Connection db;

    SqliteRooms(@Value("${platform.database}") String file) throws SQLException, IOException {
        if (!file.equals(":memory:")) Files.createDirectories(Path.of(file).toAbsolutePath().getParent());
        db = DriverManager.getConnection("jdbc:sqlite:" + file);
        try (var stmt = db.createStatement()) {
            stmt.execute("PRAGMA busy_timeout=5000");
            stmt.execute("PRAGMA journal_mode=WAL");
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS platform_rooms (
                        code TEXT PRIMARY KEY CHECK (length(code) = 6),
                        game TEXT NOT NULL,
                        version INTEGER NOT NULL,
                        rev INTEGER NOT NULL,
                        expires_at INTEGER,
                        snapshot BLOB NOT NULL
                    )
                    """);
        }
    }

    synchronized List<Row> load() {
        try (var stmt = db.createStatement(); var rs = stmt.executeQuery("SELECT * FROM platform_rooms")) {
            List<Row> rows = new ArrayList<>();
            while (rs.next()) {
                long expires = rs.getLong("expires_at");
                Long expiry = rs.wasNull() ? null : expires;
                rows.add(new Row(rs.getString("code"), rs.getString("game"), rs.getInt("version"),
                        rs.getLong("rev"), expiry, rs.getBytes("snapshot")));
            }
            return rows;
        } catch (SQLException e) { throw new IllegalStateException("Cannot load rooms", e); }
    }

    synchronized void save(Room<?> room, int version, Long expiresAt, byte[] snapshot) {
        String sql = room.rev == 1
                ? "INSERT INTO platform_rooms(game,version,rev,expires_at,snapshot,code) VALUES(?,?,?,?,?,?)"
                : "UPDATE platform_rooms SET game=?,version=?,rev=?,expires_at=?,snapshot=? WHERE code=? AND rev=?";
        try (var stmt = db.prepareStatement(sql)) {
            stmt.setString(1, room.game);
            stmt.setInt(2, version);
            stmt.setLong(3, room.rev);
            stmt.setObject(4, expiresAt);
            stmt.setBytes(5, snapshot);
            stmt.setString(6, room.code);
            if (room.rev != 1) stmt.setLong(7, room.rev - 1);
            if (stmt.executeUpdate() != 1) throw new IllegalStateException("Stale room revision");
        } catch (SQLException e) { throw new IllegalStateException("Cannot save room", e); }
    }

    synchronized void expiry(Room<?> room, Long expiresAt) {
        try (var stmt = db.prepareStatement("UPDATE platform_rooms SET expires_at=? WHERE code=? AND rev=?")) {
            stmt.setObject(1, expiresAt);
            stmt.setString(2, room.code);
            stmt.setLong(3, room.rev);
            if (stmt.executeUpdate() != 1) throw new IllegalStateException("Stale room expiry");
        } catch (SQLException e) { throw new IllegalStateException("Cannot set room expiry", e); }
    }

    synchronized void delete(Room<?> room) {
        try (var stmt = db.prepareStatement("DELETE FROM platform_rooms WHERE code=? AND rev=?")) {
            stmt.setString(1, room.code);
            stmt.setLong(2, room.rev);
            if (stmt.executeUpdate() != 1) throw new IllegalStateException("Stale room removal");
        } catch (SQLException e) { throw new IllegalStateException("Cannot delete room", e); }
    }

    @Override public synchronized void close() throws SQLException { db.close(); }
}
