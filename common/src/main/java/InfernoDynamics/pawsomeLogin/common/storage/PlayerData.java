package InfernoDynamics.pawsomeLogin.common.storage;

import java.util.UUID;

public class PlayerData {
    public final String passwordHash;
    public final UUID premiumUUID;
    public final String username;

    public PlayerData(String passwordHash) {
        this(passwordHash, null, null);
    }

    public PlayerData(String passwordHash, UUID premiumUUID) {
        this(passwordHash, premiumUUID, null);
    }

    public PlayerData(String passwordHash, UUID premiumUUID, String username) {
        this.passwordHash = passwordHash;
        this.premiumUUID = premiumUUID;
        this.username = username;
    }

    public boolean isPremium() {
        return premiumUUID != null;
    }
}
