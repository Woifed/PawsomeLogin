package InfernoDynamics.pawsomeLogin.common.storage;

import InfernoDynamics.pawsomeLogin.common.platform.Platform;

import java.sql.SQLException;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Кэш аккаунтов поверх {@link DatabaseManager}.
 */
public class AccountStore {
    public record PendingPremiumLink(UUID playerUuid, String username, long timestamp) {}

    private static final long PENDING_LINK_TTL_MS = 10 * 60_000L;
    private static final long RECENT_LINK_TTL_MS = 60_000L;

    private final Platform platform;
    private final DatabaseManager databaseManager;

    private Map<UUID, PlayerData> cache = new ConcurrentHashMap<>();
    private final Map<String, UUID> usernameIndex = new ConcurrentHashMap<>();
    private final Map<String, PendingPremiumLink> pendingPremiumLinks = new ConcurrentHashMap<>();
    private final Map<UUID, Long> recentlyLinked = new ConcurrentHashMap<>();

    public AccountStore(Platform platform, DatabaseManager databaseManager) {
        this.platform = platform;
        this.databaseManager = databaseManager;
    }

    public void load() throws SQLException {
        cache = databaseManager.loadAllPlayers();
        rebuildUsernameIndex();
    }

    public PlayerData get(UUID uuid) {
        return cache.get(uuid);
    }

    public boolean contains(UUID uuid) {
        return cache.containsKey(uuid);
    }

    public boolean isEmpty() {
        return cache.isEmpty();
    }

    public int size() {
        return cache.size();
    }

    public Collection<Map.Entry<UUID, PlayerData>> entries() {
        return cache.entrySet();
    }

    public void put(UUID uuid, PlayerData data) {
        cache.put(uuid, data);
        if (data != null && data.username != null && !data.username.isEmpty()) {
            usernameIndex.put(data.username, uuid);
        }
    }

    public PlayerData remove(UUID uuid) {
        PlayerData removed = cache.remove(uuid);
        if (removed != null && removed.username != null) {
            usernameIndex.remove(removed.username, uuid);
        }
        return removed;
    }

    public PlayerData findByName(String username) {
        UUID rowUuid = usernameIndex.get(username);
        if (rowUuid != null) {
            PlayerData data = cache.get(rowUuid);
            if (data != null) {
                return data;
            }
        }
        return cache.get(offlineUuid(username));
    }

    public boolean isPremiumAccount(String username) {
        PlayerData data = findByName(username);
        return data != null && data.isPremium();
    }

    public boolean verifyPremium(String username, UUID mojangUuid) {
        PlayerData data = findByName(username);
        return data != null && data.isPremium() && mojangUuid.equals(data.premiumUUID);
    }

    public boolean isPremiumLinkedToOther(UUID premiumUuid, UUID exclude) {
        for (Map.Entry<UUID, PlayerData> entry : cache.entrySet()) {
            if (entry.getValue() != null && entry.getValue().isPremium()
                    && entry.getValue().premiumUUID.equals(premiumUuid)
                    && !entry.getKey().equals(exclude)) {
                return true;
            }
        }
        return false;
    }

    public void setPendingPremiumLink(UUID playerUuid, String username) {
        pendingPremiumLinks.put(username,
                new PendingPremiumLink(playerUuid, username, System.currentTimeMillis()));
    }

    public boolean hasPendingPremiumLink(String username) {
        PendingPremiumLink pending = pendingPremiumLinks.get(username);
        if (pending == null) {
            return false;
        }
        if (System.currentTimeMillis() - pending.timestamp() > PENDING_LINK_TTL_MS) {
            pendingPremiumLinks.remove(username, pending);
            return false;
        }
        return true;
    }

    public void clearPendingPremiumLink(String username) {
        pendingPremiumLinks.remove(username);
    }

    public boolean completePendingPremiumLink(String username, UUID premiumUuid) {
        PendingPremiumLink pending = pendingPremiumLinks.get(username);
        if (pending == null || System.currentTimeMillis() - pending.timestamp() > PENDING_LINK_TTL_MS) {
            pendingPremiumLinks.remove(username);
            return false;
        }

        UUID playerUuid = cache.containsKey(pending.playerUuid())
                ? pending.playerUuid()
                : findUuidByName(pending.username());
        PlayerData current = cache.get(playerUuid);
        if (current == null || current.isPremium() || isPremiumLinkedToOther(premiumUuid, playerUuid)) {
            pendingPremiumLinks.remove(username, pending);
            return false;
        }

        PlayerData previous = current;
        cache.put(playerUuid, new PlayerData(previous.passwordHash, premiumUuid, previous.username));
        pendingPremiumLinks.remove(username, pending);
        recentlyLinked.put(playerUuid, System.currentTimeMillis());

        platform.runAsync(() -> {
            try {
                databaseManager.updatePremiumUUID(playerUuid, premiumUuid);
            } catch (SQLException e) {
                platform.logger().warn("Не удалось сохранить привязку премиум UUID для {}: {}",
                        pending.username(), e.getMessage());
                platform.runSync(() -> {
                    PlayerData latest = cache.get(playerUuid);
                    if (latest != null && premiumUuid.equals(latest.premiumUUID)) {
                        cache.put(playerUuid, new PlayerData(latest.passwordHash,
                                previous.premiumUUID, latest.username));
                    }
                    recentlyLinked.remove(playerUuid);
                });
            }
        });
        return true;
    }

    public boolean takeRecentlyLinked(UUID uuid) {
        Long timestamp = recentlyLinked.remove(uuid);
        return timestamp != null && System.currentTimeMillis() - timestamp <= RECENT_LINK_TTL_MS;
    }

    public UUID findUuidByName(String username) {
        UUID rowUuid = usernameIndex.get(username);
        return rowUuid != null ? rowUuid : offlineUuid(username);
    }

    public void rememberUsername(UUID uuid, String name) {
        PlayerData data = cache.get(uuid);
        if (data == null) {
            return;
        }
        if (data.username != null && data.username.equals(name)) {
            return;
        }

        cache.put(uuid, new PlayerData(data.passwordHash, data.premiumUUID, name));
        usernameIndex.put(name, uuid);

        platform.runAsync(() -> {
            try {
                databaseManager.updateUsername(uuid, name);
            } catch (SQLException e) {
                platform.logger().warn("Не удалось сохранить имя игрока {}: {}", uuid, e.getMessage());
            }
        });
    }

    public static UUID offlineUuid(String username) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + username)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void rebuildUsernameIndex() {
        usernameIndex.clear();
        for (Map.Entry<UUID, PlayerData> entry : cache.entrySet()) {
            String name = entry.getValue().username;
            if (name != null && !name.isEmpty()) {
                usernameIndex.put(name, entry.getKey());
            }
        }
    }
}
