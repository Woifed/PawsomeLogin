package InfernoDynamics.pawsomeLogin.storage;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class AccountStore {
    public record PendingPremiumLink(UUID playerUuid, String username, long timestamp) {}

    private static final long PENDING_LINK_TTL_MS = 10 * 60_000L;
    private static final long RECENT_LINK_TTL_MS = 60_000L;

    private final JavaPlugin plugin;
    private final DatabaseManager databaseManager;

    private Map<UUID, PlayerData> cache = new ConcurrentHashMap<>();
    private final Map<String, UUID> usernameIndex = new ConcurrentHashMap<>();
    private final Map<String, PendingPremiumLink> pendingPremiumLinks = new ConcurrentHashMap<>();
    private final Map<UUID, Long> recentlyLinked = new ConcurrentHashMap<>();

    public AccountStore(JavaPlugin plugin, DatabaseManager databaseManager) {
        this.plugin = plugin;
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
            usernameIndex.put(data.username.toLowerCase(Locale.ROOT), uuid);
        }
    }

    public PlayerData remove(UUID uuid) {
        PlayerData removed = cache.remove(uuid);
        if (removed != null && removed.username != null) {
            usernameIndex.remove(removed.username.toLowerCase(Locale.ROOT), uuid);
        }
        return removed;
    }

    public PlayerData findByName(String username) {
        UUID rowUuid = usernameIndex.get(username.toLowerCase(Locale.ROOT));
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
        pendingPremiumLinks.put(username.toLowerCase(Locale.ROOT),
                new PendingPremiumLink(playerUuid, username, System.currentTimeMillis()));
    }

    public boolean hasPendingPremiumLink(String username) {
        String key = username.toLowerCase(Locale.ROOT);
        PendingPremiumLink pending = pendingPremiumLinks.get(key);
        if (pending == null) {
            return false;
        }
        if (System.currentTimeMillis() - pending.timestamp() > PENDING_LINK_TTL_MS) {
            pendingPremiumLinks.remove(key, pending);
            return false;
        }
        return true;
    }

    public void clearPendingPremiumLink(String username) {
        pendingPremiumLinks.remove(username.toLowerCase(Locale.ROOT));
    }

    public boolean completePendingPremiumLink(String username, UUID premiumUuid) {
        String key = username.toLowerCase(Locale.ROOT);
        PendingPremiumLink pending = pendingPremiumLinks.get(key);
        if (pending == null || System.currentTimeMillis() - pending.timestamp() > PENDING_LINK_TTL_MS) {
            pendingPremiumLinks.remove(key);
            return false;
        }

        UUID playerUuid = cache.containsKey(pending.playerUuid())
                ? pending.playerUuid()
                : findUuidByName(pending.username());
        PlayerData current = cache.get(playerUuid);
        if (current == null || current.isPremium() || isPremiumLinkedToOther(premiumUuid, playerUuid)) {
            pendingPremiumLinks.remove(key, pending);
            return false;
        }

        PlayerData previous = current;
        cache.put(playerUuid, new PlayerData(previous.passwordHash, premiumUuid, previous.username));
        pendingPremiumLinks.remove(key, pending);
        recentlyLinked.put(playerUuid, System.currentTimeMillis());

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                databaseManager.updatePremiumUUID(playerUuid, premiumUuid);
            } catch (SQLException e) {
                plugin.getLogger().warning("Не удалось сохранить привязку премиум UUID для "
                        + pending.username() + ": " + e.getMessage());
                Bukkit.getScheduler().runTask(plugin, () -> {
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
        UUID rowUuid = usernameIndex.get(username.toLowerCase(Locale.ROOT));
        return rowUuid != null ? rowUuid : offlineUuid(username);
    }

    public void rememberUsername(Player player) {
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        PlayerData data = cache.get(uuid);
        if (data == null) {
            return;
        }
        if (data.username != null && data.username.equalsIgnoreCase(name)) {
            return;
        }

        cache.put(uuid, new PlayerData(data.passwordHash, data.premiumUUID, name));
        usernameIndex.put(name.toLowerCase(Locale.ROOT), uuid);

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                databaseManager.updateUsername(uuid, name);
            } catch (SQLException e) {
                plugin.getLogger().warning("Не удалось сохранить имя игрока для " + uuid + ": " + e.getMessage());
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
                usernameIndex.put(name.toLowerCase(Locale.ROOT), entry.getKey());
            }
        }
    }
}
