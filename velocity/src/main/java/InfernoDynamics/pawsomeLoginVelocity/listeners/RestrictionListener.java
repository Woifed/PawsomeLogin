package InfernoDynamics.pawsomeLoginVelocity.listeners;

import InfernoDynamics.pawsomeLoginVelocity.PawsomeLogin;
import InfernoDynamics.pawsomeLogin.common.auth.PlayerStateStore;
import InfernoDynamics.pawsomeLoginVelocity.captcha.CaptchaManager;
import InfernoDynamics.pawsomeLogin.common.config.PluginSettings;
import InfernoDynamics.pawsomeLoginVelocity.limbo.LimboManager;
import InfernoDynamics.pawsomeLogin.common.message.MessageService;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class RestrictionListener {
    private static final Set<String> ALLOWED_COMMANDS = Set.of(
            "register", "reg", "login", "l", "resetpassword", "changepassword", "premium");

    /**
     * Команды, которые можно выполнять до авторизации.
     */
    public static boolean isAllowedBeforeAuth(String commandName) {
        return ALLOWED_COMMANDS.contains(commandName);
    }

    private final MessageService messages;
    private final PlayerStateStore states;
    private final LimboManager limbo;
    private final CaptchaManager captcha;
    private final PluginSettings settings;

    public RestrictionListener(MessageService messages, PlayerStateStore states,
                               LimboManager limbo, CaptchaManager captcha, PluginSettings settings) {
        this.messages = messages;
        this.states = states;
        this.limbo = limbo;
        this.captcha = captcha;
        this.settings = settings;
    }

    @Subscribe(order = PostOrder.FIRST)
    public void onPlayerChat(PlayerChatEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (states.isAuthenticated(uuid)) {
            return;
        }

        // Игрок ещё не дошёл до нашей авторизации — например, вводит капчу LimboFilter.
        // Её ответ приходит обычным сообщением в чат, мешать нельзя.
        if (states.get(uuid) == null) {
            return;
        }

        event.setResult(PlayerChatEvent.ChatResult.denied());

        if (settings.isCaptchaEnabled() && !captcha.isPassed(uuid) && captcha.hasPending(uuid)) {
            captcha.handleChatInput(player, event.getMessage());
            return;
        }

        if (states.isRegistered(uuid)) {
            player.sendMessage(messages.msg("info.use-login-cmd"));
        } else {
            player.sendMessage(messages.msg("info.use-register-cmd"));
        }
    }

    @Subscribe(order = PostOrder.FIRST)
    public void onPlayerCommand(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player player)) {
            return;
        }

        UUID uuid = player.getUniqueId();
        if (states.isAuthenticated(uuid)) {
            return;
        }

        String command = event.getCommand() == null ? "" : event.getCommand().trim();
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        String name = command.split("\\s+")[0].toLowerCase(Locale.ROOT);

        if (ALLOWED_COMMANDS.contains(name)) {
            return;
        }

        event.setResult(CommandExecuteEvent.CommandResult.denied());

        // Ещё не дошли до нашей авторизации (лимбо-фильтр) — просто молча блокируем.
        if (states.get(uuid) == null) {
            return;
        }

        if (states.isRegistered(uuid)) {
            player.sendMessage(messages.msg("info.use-login-cmd"));
        } else {
            player.sendMessage(messages.msg("info.use-register-cmd"));
        }
    }

    @Subscribe
    public void onChooseInitialServer(PlayerChooseInitialServerEvent event) {
        Player player = event.getPlayer();
        if (states.isAuthenticated(player.getUniqueId())) {
            limbo.getSavedServer(player).ifPresent(event::setInitialServer);
            return;
        }
        if (limbo.isInLimbo(player)) {
            return;
        }
        if (limbo.isVirtualActive()) {
            // Виртуальное лимбо уже держит игрока на прокси — сервер выбирать не нужно.
            return;
        }
        limbo.getLimboServer().ifPresent(event::setInitialServer);
    }

    @Subscribe
    public void onServerPreConnect(ServerPreConnectEvent event) {
        Player player = event.getPlayer();
        if (states.isAuthenticated(player.getUniqueId())) {
            return;
        }
        if (!limbo.isVirtualActive() && limbo.isLimboServer(event.getOriginalServer())) {
            return;
        }
        event.setResult(ServerPreConnectEvent.ServerResult.denied());
        if (states.isRegistered(player.getUniqueId())) {
            player.sendMessage(messages.msg("info.use-login-cmd"));
        } else {
            player.sendMessage(messages.msg("info.use-register-cmd"));
        }
    }
}
