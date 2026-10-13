package InfernoDynamics.pawsomeLogin.message;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public class MessageService {
    private final JavaPlugin plugin;
    private FileConfiguration messagesConfig;

    public MessageService(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        File messagesFile = new File(plugin.getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);
        InputStream bundled = plugin.getResource("messages.yml");
        if (bundled != null) {
            messagesConfig.setDefaults(YamlConfiguration.loadConfiguration(
                    new InputStreamReader(bundled, StandardCharsets.UTF_8)));
        }
    }

    public Component msg(String key, String... args) {
        String template = messagesConfig.getString(key);
        if (template == null) template = "<red>" + key + "</red>";
        for (int i = 0; i < args.length; i += 2) {
            if (i + 1 < args.length) {
                template = template.replace(args[i], args[i + 1]);
            }
        }
        return MiniMessage.miniMessage().deserialize(template);
    }
}
