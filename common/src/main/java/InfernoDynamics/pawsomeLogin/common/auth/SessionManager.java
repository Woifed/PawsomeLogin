package InfernoDynamics.pawsomeLogin.common.auth;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SessionManager {
    private static final long SESSION_TTL_MS = 10 * 60 * 1000;

    private final Map<UUID, Long> sessionExpiry = new ConcurrentHashMap<>();
    private final Map<UUID, String> sessionIPs = new ConcurrentHashMap<>();

    public boolean checkAndConsume(UUID uuid, String currentIp) {
        Long expiry = sessionExpiry.get(uuid);
        String sessionIp = sessionIPs.get(uuid);
        if (expiry == null || expiry <= System.currentTimeMillis() || sessionIp == null) {
            return false;
        }

        sessionExpiry.remove(uuid);
        sessionIPs.remove(uuid);
        return currentIp.equals(sessionIp);
    }

    public void store(UUID uuid, String ip) {
        sessionExpiry.put(uuid, System.currentTimeMillis() + SESSION_TTL_MS);
        sessionIPs.put(uuid, ip);
    }

    public void clear(UUID uuid) {
        sessionExpiry.remove(uuid);
        sessionIPs.remove(uuid);
    }

    public void cleanupExpired() {
        long currentTime = System.currentTimeMillis();
        sessionExpiry.entrySet().removeIf(entry -> {
            if (entry.getValue() < currentTime) {
                sessionIPs.remove(entry.getKey());
                return true;
            }
            return false;
        });
    }

    public void clearAll() {
        sessionExpiry.clear();
        sessionIPs.clear();
    }
}
