package InfernoDynamics.pawsomeLogin.common.auth;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PlayerStateStore {
    public static final String UNREGISTERED = "UNREGISTERED";
    public static final String REGISTERED = "REGISTERED";
    public static final String AUTHENTICATED = "AUTHENTICATED";

    private static final long NOTICE_THROTTLE_MS = 2000L;

    private final Map<UUID, String> playerState = new ConcurrentHashMap<>();
    private final Map<UUID, Long> blockedActionNoticeAt = new ConcurrentHashMap<>();

    public String get(UUID uuid) {
        return playerState.get(uuid);
    }

    public void set(UUID uuid, String state) {
        playerState.put(uuid, state);
    }

    public void remove(UUID uuid) {
        playerState.remove(uuid);
    }

    public boolean isAuthenticated(UUID uuid) {
        return AUTHENTICATED.equals(playerState.get(uuid));
    }

    public boolean isRegistered(UUID uuid) {
        return REGISTERED.equals(playerState.get(uuid));
    }

    public boolean shouldNotifyActionBlocked(UUID uuid) {
        long now = System.currentTimeMillis();
        Long last = blockedActionNoticeAt.get(uuid);
        if (last != null && now - last < NOTICE_THROTTLE_MS) {
            return false;
        }
        blockedActionNoticeAt.put(uuid, now);
        return true;
    }

    public void cleanup(UUID uuid) {
        playerState.remove(uuid);
        blockedActionNoticeAt.remove(uuid);
    }

    public void clearAll() {
        playerState.clear();
        blockedActionNoticeAt.clear();
    }
}
