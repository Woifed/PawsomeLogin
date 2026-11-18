package InfernoDynamics.pawsomeLogin.common.auth;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class LoginAttemptTracker {
    private static final int MAX_ATTEMPTS = 3;

    private final Map<UUID, Integer> failedLoginAttempts = new ConcurrentHashMap<>();
    private final Set<UUID> authInProgress = ConcurrentHashMap.newKeySet();

    public boolean begin(UUID uuid) {
        return authInProgress.add(uuid);
    }

    public void end(UUID uuid) {
        authInProgress.remove(uuid);
    }

    public int fail(UUID uuid) {
        int attempts = failedLoginAttempts.getOrDefault(uuid, 0) + 1;
        failedLoginAttempts.put(uuid, attempts);
        return attempts;
    }

    public boolean isMaxAttemptsExceeded(int attempts) {
        return attempts >= MAX_ATTEMPTS;
    }

    public void clearFailures(UUID uuid) {
        failedLoginAttempts.remove(uuid);
    }

    public void cleanup(UUID uuid) {
        failedLoginAttempts.remove(uuid);
        authInProgress.remove(uuid);
    }

    public void clearAll() {
        failedLoginAttempts.clear();
        authInProgress.clear();
    }
}
