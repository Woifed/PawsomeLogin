package InfernoDynamics.pawsomeLogin.limbo;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

public record LimboState(String world, double x, double y, double z, float yaw, float pitch, byte[] inventory) {
    public Location toLocation() {
        if (world == null) {
            return null;
        }
        World target = Bukkit.getWorld(world);
        if (target == null) {
            return null;
        }
        return new Location(target, x, y, z, yaw, pitch);
    }
}
