package InfernoDynamics.pawsomeLogin.common.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Общая для Paper и Velocity SQLite-база: аккаунты и состояние лимбо.
 */
public class DatabaseManager {
    private Connection connection;

    public DatabaseManager(String path) throws SQLException {
        Path dbPath = Paths.get(path).getParent();
        if (dbPath != null && !Files.exists(dbPath)) {
            try {
                Files.createDirectories(dbPath);
            } catch (IOException e) {
                throw new SQLException("Не удалось создать каталог базы данных: " + e.getMessage());
            }
        }

        connection = openConnection("jdbc:sqlite:" + path);
        initializeDatabase();
    }

    /**
     * Драйвер SQLite лежит в этом же jar (Velocity) или поднимается через
     * libraries из plugin.yml (Paper). DriverManager не видит драйверы из
     * classloader плагина, поэтому соединение создаём через SQLiteDataSource.
     */
    private static Connection openConnection(String url) throws SQLException {
        org.sqlite.SQLiteDataSource dataSource = new org.sqlite.SQLiteDataSource();
        dataSource.setUrl(url);
        return dataSource.getConnection();
    }

    private void initializeDatabase() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS players (" +
                    "uuid TEXT PRIMARY KEY, " +
                    "password_hash TEXT NOT NULL)");

            addColumn(stmt, "players", "premium_uuid TEXT");
            addColumn(stmt, "players", "username TEXT");

            stmt.execute("CREATE TABLE IF NOT EXISTS limbo_state (" +
                    "uuid TEXT PRIMARY KEY, " +
                    "world TEXT, " +
                    "x REAL, y REAL, z REAL, " +
                    "yaw REAL, pitch REAL, " +
                    "server TEXT, " +
                    "inventory BLOB)");

            // Миграции старых баз: колонки могли отсутствовать в обеих схемах.
            addColumn(stmt, "limbo_state", "server TEXT");
            addColumn(stmt, "limbo_state", "world TEXT");
            addColumn(stmt, "limbo_state", "x REAL");
            addColumn(stmt, "limbo_state", "y REAL");
            addColumn(stmt, "limbo_state", "z REAL");
            addColumn(stmt, "limbo_state", "yaw REAL");
            addColumn(stmt, "limbo_state", "pitch REAL");
            addColumn(stmt, "limbo_state", "inventory BLOB");
        }
    }

    private static void addColumn(Statement stmt, String table, String definition) {
        try {
            stmt.execute("ALTER TABLE " + table + " ADD COLUMN " + definition);
        } catch (SQLException ignored) {
            // колонка уже есть
        }
    }

    public void insertPlayer(UUID uuid, String passwordHash) throws SQLException {
        insertPlayer(uuid, passwordHash, null, null);
    }

    public void insertPlayer(UUID uuid, String passwordHash, UUID premiumUUID) throws SQLException {
        insertPlayer(uuid, passwordHash, premiumUUID, null);
    }

    public void insertPlayer(UUID uuid, String passwordHash, UUID premiumUUID, String username) throws SQLException {
        String sql = "INSERT INTO players(uuid, password_hash, premium_uuid, username) VALUES(?,?,?,?)";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, uuid.toString());
            pstmt.setString(2, passwordHash);
            pstmt.setString(3, premiumUUID != null ? premiumUUID.toString() : null);
            pstmt.setString(4, username);
            pstmt.executeUpdate();
        }
    }

    public void updateUsername(UUID uuid, String username) throws SQLException {
        String sql = "UPDATE players SET username = ? WHERE uuid = ?";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, username);
            pstmt.setString(2, uuid.toString());
            pstmt.executeUpdate();
        }
    }

    public void updatePremiumUUID(UUID uuid, UUID premiumUUID) throws SQLException {
        String sql = "UPDATE players SET premium_uuid = ? WHERE uuid = ?";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, premiumUUID != null ? premiumUUID.toString() : null);
            pstmt.setString(2, uuid.toString());
            pstmt.executeUpdate();
        }
    }

    public void updatePlayerPassword(UUID uuid, String newHash) throws SQLException {
        String sql = "UPDATE players SET password_hash = ? WHERE uuid = ?";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, newHash);
            pstmt.setString(2, uuid.toString());
            pstmt.executeUpdate();
        }
    }

    public void deletePlayer(UUID uuid) throws SQLException {
        String sql = "DELETE FROM players WHERE uuid = ?";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, uuid.toString());
            pstmt.executeUpdate();
        }
    }

    public Map<UUID, PlayerData> loadAllPlayers() throws SQLException {
        Map<UUID, PlayerData> players = new HashMap<>();
        String sql = "SELECT uuid, password_hash, premium_uuid, username FROM players";
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                UUID uuid = UUID.fromString(rs.getString("uuid"));
                String hash = rs.getString("password_hash");
                String premiumUuidStr = rs.getString("premium_uuid");
                UUID premiumUUID = premiumUuidStr != null ? UUID.fromString(premiumUuidStr) : null;
                players.put(uuid, new PlayerData(hash, premiumUUID, rs.getString("username")));
            }
        }
        return players;
    }

    public void saveLimboState(UUID uuid, LimboState state) throws SQLException {
        String sql = "INSERT INTO limbo_state(uuid, world, x, y, z, yaw, pitch, server, inventory) VALUES(?,?,?,?,?,?,?,?,?) " +
                "ON CONFLICT(uuid) DO UPDATE SET " +
                "world = COALESCE(excluded.world, limbo_state.world), " +
                "x = COALESCE(excluded.x, limbo_state.x), " +
                "y = COALESCE(excluded.y, limbo_state.y), " +
                "z = COALESCE(excluded.z, limbo_state.z), " +
                "yaw = COALESCE(excluded.yaw, limbo_state.yaw), " +
                "pitch = COALESCE(excluded.pitch, limbo_state.pitch), " +
                "server = COALESCE(excluded.server, limbo_state.server), " +
                "inventory = COALESCE(excluded.inventory, limbo_state.inventory)";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, uuid.toString());
            if (state != null && state.hasLocation()) {
                pstmt.setString(2, state.world());
                pstmt.setDouble(3, state.x());
                pstmt.setDouble(4, state.y());
                pstmt.setDouble(5, state.z());
                pstmt.setFloat(6, state.yaw());
                pstmt.setFloat(7, state.pitch());
            } else {
                pstmt.setNull(2, Types.VARCHAR);
                pstmt.setNull(3, Types.REAL);
                pstmt.setNull(4, Types.REAL);
                pstmt.setNull(5, Types.REAL);
                pstmt.setNull(6, Types.REAL);
                pstmt.setNull(7, Types.REAL);
            }
            if (state != null && state.server() != null) {
                pstmt.setString(8, state.server());
            } else {
                pstmt.setNull(8, Types.VARCHAR);
            }
            byte[] inventory = state != null ? state.inventory() : null;
            if (inventory != null) {
                pstmt.setBytes(9, inventory);
            } else {
                pstmt.setNull(9, Types.BLOB);
            }
            pstmt.executeUpdate();
        }
    }

    public LimboState loadLimboState(UUID uuid) throws SQLException {
        String sql = "SELECT world, x, y, z, yaw, pitch, server, inventory FROM limbo_state WHERE uuid = ?";
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, uuid.toString());
            try (ResultSet rs = pstmt.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new LimboState(rs.getString("world"), rs.getDouble("x"), rs.getDouble("y"),
                        rs.getDouble("z"), rs.getFloat("yaw"), rs.getFloat("pitch"),
                        rs.getString("server"), rs.getBytes("inventory"));
            }
        }
    }

    public void deleteLimboState(UUID uuid) throws SQLException {
        try (PreparedStatement pstmt = connection.prepareStatement("DELETE FROM limbo_state WHERE uuid = ?")) {
            pstmt.setString(1, uuid.toString());
            pstmt.executeUpdate();
        }
    }

    public void close() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }
}
