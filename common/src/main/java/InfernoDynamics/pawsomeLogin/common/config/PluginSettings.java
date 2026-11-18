package InfernoDynamics.pawsomeLogin.common.config;

public class PluginSettings {
    private boolean captchaEnabled = true;
    private boolean hideInventoryEnabled = true;
    private boolean premiumEnabled = false;
    private boolean premiumVerifyIp = false;
    private boolean chatCaptchaFallback = false;
    private boolean postAuthReconnect = true;
    private String limboMode = "server";
    private String captchaType = "map";
    private double virtualX = 8.5;
    private double virtualY = 65.0;
    private double virtualZ = 8.5;
    private String limboServer = "limbo";
    private String postAuthServer = "";
    private int authTimeoutSeconds = 120;

    public void load(YamlConfig config) {
        captchaEnabled = config.getBoolean("captcha-enabled", true);
        hideInventoryEnabled = config.getBoolean("hide-inventory", true);
        premiumEnabled = config.getBoolean("premium-auto-login",
                config.getBoolean("online-mode-premium", false));
        premiumVerifyIp = config.getBoolean("premium-verify-ip", false);
        chatCaptchaFallback = config.getBoolean("captcha-chat-fallback", false);
        postAuthReconnect = config.getBoolean("post-auth-reconnect", true);
        limboMode = config.getString("limbo-mode", "server");
        captchaType = config.getString("captcha-type", "map");
        parseVirtualSpawn(config.getString("virtual-spawn", "8.5,65,8.5"));
        limboServer = config.getString("limbo-server", "limbo");
        postAuthServer = config.getString("post-auth-server", "");
        authTimeoutSeconds = config.getInt("auth-timeout-seconds", 120);
    }

    private void parseVirtualSpawn(String raw) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        String[] parts = raw.split(",");
        try {
            if (parts.length >= 3) {
                virtualX = Double.parseDouble(parts[0].trim());
                virtualY = Double.parseDouble(parts[1].trim());
                virtualZ = Double.parseDouble(parts[2].trim());
            }
        } catch (NumberFormatException ignored) {
            // оставляем значения по умолчанию
        }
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

    public boolean isChatCaptchaFallback() {
        return chatCaptchaFallback;
    }

    public String getPostAuthServer() {
        return postAuthServer;
    }

    public boolean isPostAuthReconnect() {
        return postAuthReconnect;
    }

    public boolean isVirtualLimbo() {
        return "virtual".equalsIgnoreCase(limboMode);
    }

    public boolean isBlocksCaptcha() {
        return "blocks".equalsIgnoreCase(captchaType);
    }

    public double getVirtualX() {
        return virtualX;
    }

    public double getVirtualY() {
        return virtualY;
    }

    public double getVirtualZ() {
        return virtualZ;
    }

    public String getLimboServer() {
        return limboServer;
    }

    public int getAuthTimeoutSeconds() {
        return authTimeoutSeconds;
    }
}
