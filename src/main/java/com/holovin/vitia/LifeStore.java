package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.logging.Logger;

/** Durable identity and lifecycle, independent of the transient mannequin entity. */
final class LifeStore {
    record Point(UUID world, double x, double y, double z, float yaw, float pitch) {
        static Point of(Location location) {
            return new Point(location.getWorld().getUID(), location.getX(), location.getY(),
                    location.getZ(), location.getYaw(), location.getPitch());
        }

        Location resolve(Server server) {
            World loaded = server.getWorld(world);
            return loaded == null ? null : new Location(loaded, x, y, z, yaw, pitch);
        }
    }

    record State(Point home, Point last, double food, double health, boolean paused, boolean island, Point site, boolean respawning) {
        State(Point home, Point last, double food, double health, boolean paused, boolean island, Point site) {
            this(home,last,food,health,paused,island,site,false);
        }
    }

    private final Path file;
    private final Logger logger;
    private boolean readable = true;

    LifeStore(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    State load() {
        if (!Files.exists(file)) return null;
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(file.toFile());
            if (!yaml.isBoolean("enabled")) throw new IOException("Missing enabled flag");
            if (!yaml.getBoolean("enabled")) return null;
            Point home = readPoint(yaml, "home");
            Point last = readPoint(yaml, "last");
            double food = number(yaml, "food");
            double health = number(yaml, "health");
            if (!home.world().equals(last.world()) || food < 0 || food > 20
                    || health <= 0 || health > 20) throw new IOException("Invalid life state");
            // Migrate legacy normal-mode saves to independent settlement mode.
            boolean island = true;
            Point site = yaml.contains("site") ? readPoint(yaml, "site") : null;
            if (site != null && !home.world().equals(site.world()))
                throw new IOException("Invalid island site");
            boolean respawning = yaml.getBoolean("respawning",false);
            return new State(home, respawning ? home : last, food, health, yaml.getBoolean("paused"), island, site, respawning);
        } catch (Exception ex) {
            readable = false;
            logger.severe("Cannot load Vitia life state; file preserved: " + ex);
            return null;
        }
    }

    private static double number(YamlConfiguration yaml, String key) throws IOException {
        Object raw = yaml.get(key);
        if (!(raw instanceof Number n) || !Double.isFinite(n.doubleValue()))
            throw new IOException("Invalid number: " + key);
        return n.doubleValue();
    }

    private static Point readPoint(YamlConfiguration yaml, String key) throws IOException {
        UUID world = UUID.fromString(yaml.getString(key + ".world", ""));
        double x = number(yaml, key + ".x"), y = number(yaml, key + ".y");
        double z = number(yaml, key + ".z");
        float yaw = (float) number(yaml, key + ".yaw"), pitch = (float) number(yaml, key + ".pitch");
        if (Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000
                || Math.abs(y) > 4096 || !Float.isFinite(yaw) || !Float.isFinite(pitch))
            throw new IOException("Invalid position: " + key);
        return new Point(world, x, y, z, yaw, pitch);
    }

    private static void writePoint(YamlConfiguration yaml, String key, Point point) {
        yaml.set(key + ".world", point.world().toString());
        yaml.set(key + ".x", point.x());
        yaml.set(key + ".y", point.y());
        yaml.set(key + ".z", point.z());
        yaml.set(key + ".yaw", (double) point.yaw());
        yaml.set(key + ".pitch", (double) point.pitch());
    }

    boolean save(State state) {
        if (!readable) return false;
        Path temp = null;
        try {
            Files.createDirectories(file.getParent());
            temp = Files.createTempFile(file.getParent(), "life-", ".tmp");
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("enabled", state != null);
            if (state != null) {
                writePoint(yaml, "home", state.home());
                writePoint(yaml, "last", state.last());
                yaml.set("food", state.food());
                yaml.set("health", state.health());
                yaml.set("paused", state.paused());
                yaml.set("respawning", state.respawning());
                yaml.set("island", state.island());
                if (state.site() != null) writePoint(yaml, "site", state.site());
            }
            Files.writeString(temp, yaml.saveToString(), StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Exception ex) {
            logger.warning("Cannot save Vitia life state: " + ex);
            return false;
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (IOException ignored) { }
            }
        }
    }
}
