package InfernoDynamics.pawsomeLogin.common.premium;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PremiumProvider {

    private final Logger logger;
    private final ConcurrentHashMap<String, PremiumUser> cache = new ConcurrentHashMap<>();
    private static final long CACHE_TTL = 10 * 60 * 1000;
    private final ConcurrentHashMap<String, Long> cacheTimestamps = new ConcurrentHashMap<>();

    public record PremiumUser(UUID uuid, String name, boolean reliable) {}

    public PremiumProvider(Logger logger) {
        this.logger = logger;
    }

    public PremiumUser getUserForName(String name) {
        String lowerName = name.toLowerCase(java.util.Locale.ROOT);

        Long timestamp = cacheTimestamps.get(lowerName);
        if (timestamp != null && System.currentTimeMillis() - timestamp < CACHE_TTL) {
            return cache.get(lowerName);
        }

        PremiumUser result = fetchFromMojang(lowerName);
        if (result == null) {
            result = fetchFromPlayerDB(lowerName);
        }
        if (result == null) {
            result = fetchFromMinetools(lowerName);
        }

        if (result != null) {
            cache.put(lowerName, result);
            cacheTimestamps.put(lowerName, System.currentTimeMillis());
        }

        return result;
    }

    private PremiumUser fetchFromMojang(String name) {
        try {
            HttpURLConnection connection = (HttpURLConnection)
                    new URL("https://api.mojang.com/users/profiles/minecraft/" + name).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);

            switch (connection.getResponseCode()) {
                case 200 -> {
                    JsonObject data = JsonParser.parseReader(
                            new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))
                            .getAsJsonObject();

                    if (data.has("demo") && data.get("demo").getAsBoolean()) {
                        return null;
                    }

                    String id = data.get("id").getAsString();
                    String returnedName = data.get("name").getAsString();
                    return new PremiumUser(fromUnDashedUUID(id), returnedName, true);
                }
                case 204, 404 -> {
                    return null;
                }
                case 429 -> {
                    logger.warn("API Mojang превысил лимит запросов для игрока: {}", name);
                    return null;
                }
                default -> {
                    logger.warn("API Mojang вернул статус {} для игрока: {}", connection.getResponseCode(), name);
                    return null;
                }
            }
        } catch (SocketTimeoutException e) {
            logger.warn("Превышено время ожидания ответа API Mojang для игрока: {}", name);
            return null;
        } catch (IOException e) {
            logger.warn("Не удалось выполнить запрос к API Mojang для игрока {}: {}", name, e.getMessage());
            return null;
        } catch (Exception e) {
            logger.warn("Ошибка разбора ответа API Mojang для игрока {}: {}", name, e.getMessage());
            return null;
        }
    }

    private PremiumUser fetchFromPlayerDB(String name) {
        try {
            HttpURLConnection connection = (HttpURLConnection)
                    new URL("https://playerdb.co/api/player/minecraft/" + name).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);

            if (connection.getResponseCode() != 200) {
                return null;
            }

            JsonObject data = JsonParser.parseReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))
                    .getAsJsonObject();

            JsonObject player = data.get("data").getAsJsonObject()
                    .get("player").getAsJsonObject();

            String id = player.get("id").getAsString();
            String username = player.get("username").getAsString();

            return new PremiumUser(UUID.fromString(id), username, username.equalsIgnoreCase(name));
        } catch (Exception e) {
            logger.warn("Не удалось выполнить запрос к PlayerDB для игрока {}: {}", name, e.getMessage());
            return null;
        }
    }

    private PremiumUser fetchFromMinetools(String name) {
        try {
            HttpURLConnection connection = (HttpURLConnection)
                    new URL("https://api.minetools.eu/uuid/" + name).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);

            if (connection.getResponseCode() != 200) {
                return null;
            }

            JsonObject data = JsonParser.parseReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))
                    .getAsJsonObject();

            if (data.has("error")) {
                return null;
            }

            String rawId = data.get("id").getAsString();
            String username = data.get("name").getAsString();

            return new PremiumUser(fromUnDashedUUID(rawId), username, username.equalsIgnoreCase(name));
        } catch (SocketTimeoutException e) {
            logger.warn("Превышено время ожидания ответа API Minetools для игрока: {}", name);
            return null;
        } catch (Exception e) {
            logger.warn("Не удалось выполнить запрос к Minetools для игрока {}: {}", name, e.getMessage());
            return null;
        }
    }

    public static UUID fromUnDashedUUID(String undashed) {
        String dashed = undashed.replaceFirst(
                "(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{12})",
                "$1-$2-$3-$4-$5"
        );
        return UUID.fromString(dashed);
    }
}
