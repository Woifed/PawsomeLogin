package InfernoDynamics.pawsomeLogin.common.platform;

import net.kyori.adventure.text.Component;

import java.util.UUID;

/**
 * Игрок в терминах общего ядра: UUID, имя, сообщения, отключение.
 * Оборачивает org.bukkit.entity.Player или com.velocitypowered.api.proxy.Player.
 */
public interface AuthPlayer extends AuthSource {

    UUID uuid();

    String name();

    /** Онлайн ли игрок сейчас. */
    boolean isOnline();

    void disconnect(Component reason);

    @Override
    AuthPlayer player();
}
