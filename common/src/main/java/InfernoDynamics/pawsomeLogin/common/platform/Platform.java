package InfernoDynamics.pawsomeLogin.common.platform;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Связь общего ядра с конкретной платформой (Paper или Velocity).
 * Платформа реализует этот интерфейс и отвечает за планировщик,
 * логгер, каталог данных и поиск игроков.
 */
public interface Platform {

    /** Каталог данных плагина (plugins/PawsomeLogin или plugins/pawsomelogin-velocity). */
    Path dataFolder();

    /** Логгер плагина (SLF4J есть и на Paper, и на Velocity). */
    org.slf4j.Logger logger();

    /** Поток с ресурсом из jar плагина (config.yml, messages.yml). */
    InputStream resource(String name);

    /** Копирует ресурс из jar в каталог данных, если его там ещё нет. */
    void ensureResource(String name);

    /** Фоновая задача (Argon2, запросы к Mojang, запросы к БД). */
    void runAsync(Runnable task);

    /** Задача в основном потоке сервера/прокси. */
    void runSync(Runnable task);

    /** Повторяющаяся задача; возвращает управляемый таймер. */
    Task scheduleRepeating(Runnable task, long initialDelay, long period, TimeUnit unit);

    /** Игрок по UUID или null, если он не в сети. */
    AuthPlayer player(UUID uuid);
}
