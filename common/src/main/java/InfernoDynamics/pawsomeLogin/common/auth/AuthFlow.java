package InfernoDynamics.pawsomeLogin.common.auth;

import InfernoDynamics.pawsomeLogin.common.platform.AuthPlayer;

/**
 * Завершение авторизации: возврат игрока в мир, открытие чата,
 * восстановление инвентаря и т.п. — всё это платформа делает сама.
 */
public interface AuthFlow {
    void restorePlayer(AuthPlayer player);
}
