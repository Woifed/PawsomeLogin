package InfernoDynamics.pawsomeLogin.common.platform;

import net.kyori.adventure.text.Component;

/**
 * Отправитель команды: игрок или консоль.
 */
public interface AuthSource {

    void sendMessage(Component message);

    boolean hasPermission(String node);

    /** Игрок-отправитель или null, если это консоль. */
    AuthPlayer player();
}
