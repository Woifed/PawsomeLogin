package InfernoDynamics.pawsomeLogin.common.message;

import InfernoDynamics.pawsomeLogin.common.config.YamlConfig;
import InfernoDynamics.pawsomeLogin.common.platform.Platform;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;

/**
 * Сообщения из messages.yml. Работает одинаково и на Paper, и на Velocity.
 */
public class MessageService {
    private final Platform platform;
    private YamlConfig messagesConfig;

    public MessageService(Platform platform) {
        this.platform = platform;
    }

    public void load() {
        platform.ensureResource("messages.yml");
        messagesConfig = YamlConfig.load(
                platform.dataFolder().resolve("messages.yml"),
                platform.resource("messages.yml"));
    }

    public Component msg(String key, String... args) {
        Object raw = messagesConfig == null ? null : messagesConfig.get(key);
        String template = raw == null ? "<red>" + key + "</red>" : String.valueOf(raw);
        for (int i = 0; i < args.length; i += 2) {
            if (i + 1 < args.length) {
                template = template.replace(args[i], args[i + 1]);
            }
        }
        return MiniMessage.miniMessage().deserialize(template);
    }
}
