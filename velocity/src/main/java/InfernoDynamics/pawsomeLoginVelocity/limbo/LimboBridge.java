package InfernoDynamics.pawsomeLoginVelocity.limbo;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;

/**
 * Мост к виртуальному лимбо LimboAPI. Интерфейс не зависит от классов LimboAPI,
 * поэтому плагин работает и без установленного LimboAPI.
 */
public interface LimboBridge {

    boolean spawnCaptcha(Player player);

    void release(Player player, RegisteredServer nextServer);
}
