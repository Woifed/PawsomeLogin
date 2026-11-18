package InfernoDynamics.pawsomeLogin.common.auth;

import java.util.UUID;

/**
 * Проверка капчи, которую платформа выполняет по-своему
 * (выбор блока, карта в руке, резервная капча в чате).
 */
public interface CaptchaGate {
    boolean isPassed(UUID uuid);
}
