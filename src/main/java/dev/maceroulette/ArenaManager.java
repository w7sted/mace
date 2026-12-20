package dev.maceroulette;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class ArenaManager {

    private final MaceRoulette plugin;
    private final Map<String, Arena> arenas = new LinkedHashMap<>();
    private final File file;

    public ArenaManager(MaceRoulette plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "arenas.yml");
        load();
    }

    public Collection<Arena> all() {
        return arenas.values();
    }

    public Arena get(String name) {
        return arenas.get(name.toLowerCase());
    }

    public boolean exists(String name) {
        return arenas.containsKey(name.toLowerCase());
    }

    /** Автоген: круглая платформа + бортик вокруг точки игрока. */
    public Arena createAutogen(String name, Location at, double radius) {
        Arena arena = new Arena(name.toLowerCase());
        arena.radius = radius;
        Location base = at.clone();
        base.setY(Math.floor(base.getY()));
        int r = (int) Math.ceil(radius);

        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d > radius + 1.0) continue;
                Block floor = base.clone().add(x, -1, z).getBlock();
                if (d <= radius) {
                    floor.setType(Material.SMOOTH_STONE);
                } else {
                    // бортик по краю
                    floor.setType(Material.SMOOTH_STONE);
                    base.clone().add(x, 0, z).getBlock().setType(Material.STONE_BRICK_WALL);
                    base.clone().add(x, 1, z).getBlock().setType(Material.STONE_BRICK_WALL);
                }
                if (d <= radius) {
                    for (int y = 0; y <= 4; y++) {
                        base.clone().add(x, y, z).getBlock().setType(Material.AIR);
                    }
                }
            }
        }

        arena.center = Pos.of(base.clone().add(0.5, 0, 0.5));
        arena.spec = Pos.of(base.clone().add(0.5, radius + 6, 0.5));
        arena.lobby = Pos.of(at);

        // рычаг на бортике (север) для режима "Интересная игра"
        Location leverSpot = base.clone().add(0, 1, -r);
        leverSpot.getBlock().setType(Material.LEVER);
        arena.lever = Pos.of(leverSpot.clone().add(0.5, 0, 0.5));

        arenas.put(arena.name, arena);
        save();
        return arena;
    }

    /** Снегопад: случайно раскидывает слои снега по полу арены. */
    public void scatterSnow(Arena arena) {
        Location c = arena.center.toLoc();
        if (c == null) return;
        int r = (int) Math.ceil(arena.radius);
        int minL = plugin.cfg().getInt("snow-layers-min", 1);
        int maxL = Math.max(minL, plugin.cfg().getInt("snow-layers-max", 4));
        Random rnd = new Random();
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                if (Math.sqrt(x * x + z * z) > arena.radius) continue;
                if (rnd.nextInt(3) == 0) continue; // не сплошняком
                Block b = c.clone().add(x, 0, z).getBlock();
                if (b.getType() != Material.AIR) continue;
                int layers = 1 + rnd.nextInt(maxL - minL + 1) + minL - 1;
                layers = Math.max(1, Math.min(8, layers));
                b.setType(Material.SNOW);
                if (b.getBlockData() instanceof Levelled lv) {
                    lv.setLevel(Math.min(lv.getMaximumLevel(), layers));
                    b.setBlockData(lv);
                }
            }
        }
    }

    /** Каток: превращает пол арены в лёд. */
    public void iceFloor(Arena arena) {
        Location c = arena.center.toLoc();
        if (c == null) return;
        int r = (int) Math.ceil(arena.radius);
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                if (Math.sqrt(x * x + z * z) > arena.radius) continue;
                Block floor = c.clone().add(x, -1, z).getBlock();
                if (floor.getType() == Material.SMOOTH_STONE) {
                    floor.setType(Material.PACKED_ICE);
                }
            }
        }
    }

    /** Возвращает пол арены к обычному камню (после снегопада/катка). */
    public void resetFloor(Arena arena) {
        Location c = arena.center.toLoc();
        if (c == null) return;
        int r = (int) Math.ceil(arena.radius);
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                if (Math.sqrt(x * x + z * z) > arena.radius) continue;
                Block floor = c.clone().add(x, -1, z).getBlock();
                if (floor.getType() == Material.PACKED_ICE) floor.setType(Material.SMOOTH_STONE);
                Block air = c.clone().add(x, 0, z).getBlock();
                if (air.getType() == Material.SNOW) air.setType(Material.AIR);
            }
        }
    }

    public void delete(String name) {
        Arena a = arenas.remove(name.toLowerCase());
        if (a != null) save();
    }

    public void save() {
        YamlConfiguration yc = new YamlConfiguration();
        for (Arena a : arenas.values()) {
            ConfigurationSection s = yc.createSection(a.name);
            if (a.center != null) a.center.save(s.createSection("center"));
            if (a.lobby != null) a.lobby.save(s.createSection("lobby"));
            if (a.spec != null) a.spec.save(s.createSection("spec"));
            if (a.lever != null) a.lever.save(s.createSection("lever"));
            s.set("radius", a.radius);
        }
        try {
            plugin.getDataFolder().mkdirs();
            yc.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Не удалось сохранить arenas.yml: " + e.getMessage());
        }
    }

    public void load() {
        arenas.clear();
        if (!file.exists()) return;
        YamlConfiguration yc = YamlConfiguration.loadConfiguration(file);
        for (String key : yc.getKeys(false)) {
            ConfigurationSection s = yc.getConfigurationSection(key);
            if (s == null) continue;
            Arena a = new Arena(key);
            a.center = Pos.load(s.getConfigurationSection("center"));
            a.lobby = Pos.load(s.getConfigurationSection("lobby"));
            a.spec = Pos.load(s.getConfigurationSection("spec"));
            a.lever = Pos.load(s.getConfigurationSection("lever"));
            a.radius = s.getDouble("radius", 12);
            arenas.put(key, a);
        }
    }
}
