package InfernoDynamics.pawsomeLoginVelocity.captcha;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLogin.common.auth.CaptchaGate;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLogin.common.auth.ReminderService;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLoginVelocity.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.scheduler.ScheduledTask;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Капча для авторизации.
 * <p>
 * Виртуальный лимбо (LimboAPI): карта с кодом в руке (captcha-type: map)
 * или золотые блоки с подсвеченным (captcha-type: blocks).
 * Обычный лимбо-сервер: блоки ставит PawsomeLoginLimbo, при его отсутствии — код в чате.
 */
public class CaptchaManager implements CaptchaGate {
    public static final MinecraftChannelIdentifier CHANNEL =
            MinecraftChannelIdentifier.from("pawsomelogin:auth");

    private static final char[] ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final int CODE_LENGTH = 5;
    private static final int MAX_ATTEMPTS = 3;

    private final PawsomeLogin plugin;
    private final PluginSettings settings;
    private final MessageService messages;
    private final PlayerStateStore states;
    private final LimboManager limbo;
    private final ReminderService reminders;
    private final SecureRandom random = new SecureRandom();

    private final Map<UUID, String> codes = new ConcurrentHashMap<>();
    private final Set<UUID> mapCodes = ConcurrentHashMap.newKeySet();
    private final Map<UUID, AtomicInteger> attempts = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> captchaPassed = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> pendingCreation = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> codeReminders = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> creationTries = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastInputAt = new ConcurrentHashMap<>();

    public CaptchaManager(PawsomeLogin plugin, PluginSettings settings, MessageService messages,
                          PlayerStateStore states, LimboManager limbo, ReminderService reminders) {
        this.plugin = plugin;
        this.settings = settings;
        this.messages = messages;
        this.states = states;
        this.limbo = limbo;
        this.reminders = reminders;
    }

    public boolean isPassed(UUID uuid) {
        return captchaPassed.getOrDefault(uuid, false);
    }

    public void setPassed(UUID uuid, boolean passed) {
        captchaPassed.put(uuid, passed);
    }

    public boolean hasPending(UUID uuid) {
        return codes.containsKey(uuid);
    }

    public void reset(UUID uuid) {
        codes.remove(uuid);
        mapCodes.remove(uuid);
        lastInputAt.remove(uuid);
        attempts.remove(uuid);
        captchaPassed.remove(uuid);
        creationTries.remove(uuid);
        cancelCreation(uuid);
        cancelCodeReminder(uuid);
    }

    /**
     * Запускает капчу: в виртуальном лимбо — блоки, в обычном — PawsomeLoginLimbo,
     * а если его нет — резервная капча кодом в чате.
     */
    public void startCaptcha(Player player) {
        UUID uuid = player.getUniqueId();
        if (!settings.isCaptchaEnabled()) {
            captchaPassed.put(uuid, true);
            reminders.start(uuid);
            return;
        }
        if (limbo.spawnCaptcha(player)) {
            return;
        }
        scheduleCreation(player);
    }

    /**
     * Игрок встал на нужный блок или ввёл код — капча пройдена.
     */
    public void pass(Player player) {
        UUID uuid = player.getUniqueId();
        if (isPassed(uuid)) {
            return;
        }
        cancelCreation(uuid);
        cancelCodeReminder(uuid);
        codes.remove(uuid);
        mapCodes.remove(uuid);
        lastInputAt.remove(uuid);
        attempts.remove(uuid);
        captchaPassed.put(uuid, true);

        boolean registered = states.isRegistered(uuid);
        if (registered) {
            player.sendMessage(messages.msg("success.captcha-passed-login"));
        } else {
            player.sendMessage(messages.msg("success.captcha-passed-register"));
        }
        plugin.getLogger().info("Капча пройдена игроком {}", player.getUsername());

        // Крупная подсказка прямо в центре экрана: что вводить дальше.
        player.showTitle(net.kyori.adventure.title.Title.title(
                messages.msg(registered ? "captcha.title-login" : "captcha.title-register"),
                messages.msg("captcha.title-subtitle"),
                net.kyori.adventure.title.Title.Times.times(
                        java.time.Duration.ofMillis(200),
                        java.time.Duration.ofSeconds(6),
                        java.time.Duration.ofMillis(500))));

        reminders.start(uuid);
    }

    /**
     * Игрок пишет в чат, пока не прошёл капчу.
     */
    public void blockedChat(Player player) {
        if (states.isAuthenticated(player.getUniqueId())) {
            return;
        }
        player.sendMessage(messages.msg("captcha.enter-block"));
    }

    /**
     * Показывает код в чате — резерв, если карта почему-то не отправилась.
     */
    public void showCodeInChat(Player player) {
        String code = codes.get(player.getUniqueId());
        if (code != null) {
            player.sendMessage(messages.msg("captcha.enter-code", "%code%", code));
        }
    }

    /**
     * Создаёт капчу-карту: запоминает код и возвращает картинку для выдачи в руку.
     */
    public BufferedImage newMapCaptcha(Player player) {
        UUID uuid = player.getUniqueId();
        String code = generateCode();
        codes.put(uuid, code);
        mapCodes.add(uuid);
        attempts.put(uuid, new AtomicInteger());
        captchaPassed.put(uuid, false);

        player.sendMessage(messages.msg("captcha.enter-map"));
        return renderCaptchaImage(code);
    }

    private BufferedImage renderCaptchaImage(String code) {
        int size = 128;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(new Color(0xFFDEF0));
            graphics.fillRect(0, 0, size, size);

            // Шум: линии и точки, чтобы капчу было сложнее распознать боту.
            for (int i = 0; i < 90; i++) {
                graphics.setColor(new Color(
                        200 + random.nextInt(56),
                        140 + random.nextInt(80),
                        180 + random.nextInt(70),
                        120 + random.nextInt(100)));
                int x1 = random.nextInt(size);
                int y1 = random.nextInt(size);
                int x2 = x1 + random.nextInt(30) - 15;
                int y2 = y1 + random.nextInt(30) - 15;
                graphics.drawLine(x1, y1, x2, y2);
            }

            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 34));
            int step = size / (code.length() + 1);
            for (int i = 0; i < code.length(); i++) {
                double angle = Math.toRadians(random.nextInt(50) - 25);
                int x = step / 2 + i * step;
                int y = 78 + random.nextInt(24) - 12;
                graphics.rotate(angle, x + 12, y - 12);
                graphics.setColor(i % 2 == 0
                        ? new Color(0x8B4A6B)
                        : new Color(0xC94F9B));
                graphics.drawString(String.valueOf(code.charAt(i)), x, y);
                graphics.rotate(-angle, x + 12, y - 12);
            }

            graphics.setColor(new Color(0xACACAC));
            graphics.drawRect(0, 0, size - 1, size - 1);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    /**
     * Просит лимбо-сервер показать капчу на блоках. Если тот не ответил,
     * через несколько секунд включается резервная капча в чате.
     */
    public void scheduleCreation(Player player) {
        UUID uuid = player.getUniqueId();
        cancelCreation(uuid);
        ScheduledTask task = plugin.getServer().getScheduler()
                .buildTask(plugin, () -> {
                    pendingCreation.remove(uuid);
                    if (!player.isActive()) {
                        return;
                    }
                    startBackendCaptcha(player);
                })
                .delay(2, TimeUnit.SECONDS)
                .schedule();
        pendingCreation.put(uuid, task);
    }

    private void startBackendCaptcha(Player player) {
        UUID uuid = player.getUniqueId();
        if (states.isAuthenticated(uuid) || isPassed(uuid)) {
            return;
        }
        if (!limbo.isInLimbo(player)) {
            // Игрок ещё не доехал до лимбо — попробуем позже.
            int tries = creationTries.merge(uuid, 1, Integer::sum);
            if (tries <= 10) {
                scheduleCreation(player);
            }
            return;
        }
        creationTries.remove(uuid);

        player.getCurrentServer().ifPresent(connection ->
                connection.sendPluginMessage(CHANNEL, ("CAPTCHA " + uuid).getBytes(StandardCharsets.UTF_8)));

        ScheduledTask fallback = plugin.getServer().getScheduler()
                .buildTask(plugin, () -> {
                    pendingCreation.remove(uuid);
                    if (!player.isActive() || isPassed(uuid) || hasPending(uuid) || !limbo.isInLimbo(player)) {
                        return;
                    }
                    if (!settings.isChatCaptchaFallback()) {
                        plugin.getLogger().warn("Лимбо-плагин не запустил капчу для {}, "
                                + "а резервная капча в чате отключена", player.getUsername());
                        return;
                    }
                    plugin.getLogger().warn("Лимбо-плагин не запустил капчу для {}, "
                            + "включаю резервную капчу в чате", player.getUsername());
                    createChatCode(player);
                })
                .delay(6, TimeUnit.SECONDS)
                .schedule();
        pendingCreation.put(uuid, fallback);
    }

    /**
     * Убирает капчу с лимбо-сервера после успешного входа.
     */
    public void releaseBackend(Player player) {
        if (!limbo.isInLimbo(player)) {
            return;
        }
        player.getCurrentServer().ifPresent(connection ->
                connection.sendPluginMessage(CHANNEL,
                        ("RELEASE " + player.getUniqueId()).getBytes(StandardCharsets.UTF_8)));
    }

    public void cleanupOnQuit(UUID uuid) {
        reset(uuid);
    }

    public void cleanupOnRestore(UUID uuid) {
        reset(uuid);
        captchaPassed.put(uuid, true);
    }

    public void shutdown() {
        pendingCreation.values().forEach(ScheduledTask::cancel);
        pendingCreation.clear();
        codeReminders.values().forEach(ScheduledTask::cancel);
        codeReminders.clear();
        creationTries.clear();
        codes.clear();
        mapCodes.clear();
        lastInputAt.clear();
        attempts.clear();
        captchaPassed.clear();
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier())) {
            return;
        }
        if (!(event.getSource() instanceof ServerConnection)) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());

        if (!(event.getTarget() instanceof Player player)) {
            return;
        }

        String text = new String(event.getData(), StandardCharsets.UTF_8).trim();
        String[] parts = text.split("\\s+");
        if (parts.length < 2 || !player.getUniqueId().toString().equalsIgnoreCase(parts[1])) {
            return;
        }

        UUID uuid = player.getUniqueId();
        switch (parts[0].toUpperCase(Locale.ROOT)) {
            case "ACK" -> cancelCreation(uuid);
            case "PASSED" -> {
                if (!player.isActive()) {
                    return;
                }
                cancelCreation(uuid);
                cancelCodeReminder(uuid);
                codes.remove(uuid);
                attempts.remove(uuid);
                captchaPassed.put(uuid, true);

                if (states.isRegistered(uuid)) {
                    player.sendMessage(messages.msg("success.captcha-passed-login"));
                } else {
                    player.sendMessage(messages.msg("success.captcha-passed-register"));
                }
                reminders.start(uuid);
            }
            default -> {
                // неизвестное сообщение — игнорируем
            }
        }
    }

    /**
     * Резервный режим: код в чате, если лимбо-плагин не установлен.
     *
     * @return true, если код верный
     */
    public boolean handleChatInput(Player player, String input) {
        UUID uuid = player.getUniqueId();
        String expected = codes.get(uuid);
        if (expected == null) {
            return false;
        }

        // Одно сообщение может прийти и в лимбо-хендлер, и в PlayerChatEvent прокси.
        long now = System.currentTimeMillis();
        Long previous = lastInputAt.put(uuid, now);
        if (previous != null && now - previous < 300L) {
            return false;
        }

        boolean mapCaptcha = mapCodes.contains(uuid);
        String answer = input == null ? "" : input.trim().toUpperCase(Locale.ROOT);

        if (!mapCaptcha && answer.length() > CODE_LENGTH + 5) {
            // Похоже на обычное сообщение в чат, а не на попытку ввести код.
            player.sendMessage(messages.msg("captcha.enter-code", "%code%", expected));
            return false;
        }

        if (answer.equals(expected)) {
            pass(player);
            return true;
        }

        int failed = attempts.computeIfAbsent(uuid, key -> new AtomicInteger()).incrementAndGet();
        if (failed >= MAX_ATTEMPTS) {
            codes.remove(uuid);
            mapCodes.remove(uuid);
            lastInputAt.remove(uuid);
            attempts.remove(uuid);
            cancelCodeReminder(uuid);
            player.disconnect(messages.msg("kick.captcha-failed"));
            return false;
        }

        player.sendMessage(messages.msg(mapCaptcha ? "captcha.wrong-code-map" : "captcha.wrong-code",
                "%attempts%", String.valueOf(MAX_ATTEMPTS - failed)));
        if (!mapCaptcha) {
            player.sendMessage(messages.msg("captcha.enter-code", "%code%", expected));
        }
        return false;
    }

    private void createChatCode(Player player) {
        UUID uuid = player.getUniqueId();
        if (!settings.isCaptchaEnabled() || states.isAuthenticated(uuid) || isPassed(uuid)) {
            return;
        }
        String code = generateCode();
        codes.put(uuid, code);
        attempts.put(uuid, new AtomicInteger());
        captchaPassed.put(uuid, false);

        player.sendMessage(messages.msg("captcha.enter-code", "%code%", code));
        startCodeReminder(player, code);
    }

    /**
     * Пока код не введён, раз в 15 секунд повторяем его в чате.
     */
    private void startCodeReminder(Player player, String code) {
        UUID uuid = player.getUniqueId();
        cancelCodeReminder(uuid);
        ScheduledTask task = plugin.getServer().getScheduler()
                .buildTask(plugin, () -> {
                    if (!player.isActive() || isPassed(uuid) || !code.equals(codes.get(uuid))) {
                        cancelCodeReminder(uuid);
                        return;
                    }
                    player.sendMessage(messages.msg("captcha.enter-code", "%code%", code));
                })
                .delay(15, TimeUnit.SECONDS)
                .repeat(15, TimeUnit.SECONDS)
                .schedule();
        codeReminders.put(uuid, task);
    }

    private String generateCode() {
        StringBuilder builder = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            builder.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        return builder.toString();
    }

    private void cancelCreation(UUID uuid) {
        ScheduledTask task = pendingCreation.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    private void cancelCodeReminder(UUID uuid) {
        ScheduledTask task = codeReminders.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }
}
