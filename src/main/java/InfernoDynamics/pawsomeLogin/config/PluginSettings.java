package InfernoDynamics.pawsomeLogin.config;

import org.bukkit.configuration.file.FileConfiguration;

public class PluginSettings {
    private boolean captchaEnabled = true;
    private boolean hideInventoryEnabled = true;
    private boolean premiumEnabled = false;
    private boolean premiumVerifyIp = false;

    public void load(FileConfiguration config) {
        captchaEnabled = config.getBoolean("captcha-enabled", true);
        hideInventoryEnabled = config.getBoolean("hide-inventory", true);
        premiumEnabled = config.getBoolean("premium-auto-login",
                config.getBoolean("online-mode-premium", false));
    }

    public boolean isCaptchaEnabled() {
        return captchaEnabled;
    }

    public boolean isHideInventoryEnabled() {
        return hideInventoryEnabled;
    }

    public boolean isPremiumEnabled() {
        return premiumEnabled;
    }

    public void setPremiumEnabled(boolean premiumEnabled) {
        this.premiumEnabled = premiumEnabled;
    }

    public boolean isPremiumVerifyIp() {
        return premiumVerifyIp;
    }

    public void setPremiumVerifyIp(boolean premiumVerifyIp) {
        this.premiumVerifyIp = premiumVerifyIp;
    }
}
