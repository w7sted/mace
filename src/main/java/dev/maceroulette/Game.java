package dev.maceroulette;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.*;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.*;

public class Game {

    public enum State { WAITING, COUNTDOWN, SPIN, LEVER, RUNNING, BETWEEN, ENDING }

    public final MaceRoulette plugin;
    public final Arena arena;

    public State state = State.WAITING;
    public final Set<UUID> alive = new LinkedHashSet<>();
    public final Set<UUID> all = new LinkedHashSet<>();
    public final Map<UUID, Location> returnLoc = new HashMap<>();
    public UUID holder;
    public Modifier mode = Modifier.NORMAL;

    private Item spinItem;
    private BukkitTask mainTask;   // единый "тикающий" таймер текущей фазы
    private BukkitTask extraTask;  // доп. задачи (рулетка, респаун частиц и т.п.)
    private int phaseLeft;         // сколько секунд осталось в текущей фазе

    private final Map<UUID, Integer> cookieClicks = new HashMap<>();
    private final Map<UUID, Location> personalLevers = new HashMap<>();
    private final Set<UUID> usedWindThisRound = new HashSet<>();
    private boolean landedHitThisRound;

    public Game(MaceRoulette plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
    }

    // ================= Join / Leave =================

    public boolean join(Player p) {
        if (state != State.WAITING) return false;
        if (all.size() >= plugin.cfg().getInt("max-players", 16)) return false;
        all.add(p.getUniqueId());
        alive.add(p.getUniqueId());
        returnLoc.put(p.getUniqueId(), p.getLocation());
        if (arena.center.toLoc() != null) p.teleport(ringSpot(all.size() - 1));
        p.setGameMode(GameMode.ADVENTURE);
        p.getInventory().clear();
        p.removePotionEffect(PotionEffectType.BLINDNESS);
        broadcast(ChatColor.YELLOW + p.getName() + ChatColor.GRAY + " присоединился (" + all.size() + "/" + plugin.cfg().getInt("min-players", 2) + "+)");
        if (all.size() >= plugin.cfg().getInt("min-players", 2) && state == State.WAITING) {
            startWaiting();
        }
        return true;
    }

    public void leave(Player p) {
        UUID id = p.getUniqueId();
        boolean was = all.remove(id);
        alive.remove(id);
        if (was) {
            restore(p);
            if (state == State.WAITING || state == State.COUNTDOWN) {
                broadcast(ChatColor.GRAY + p.getName() + " вышел.");
                if (all.size() < plugin.cfg().getInt("min-players", 2) && state == State.COUNTDOWN) {
                    cancelWaiting();
                }
            } else if (state != State.ENDING) {
                checkWin();
            }
        }
    }

    private Location ringSpot(int index) {
        Location c = arena.center.toLoc();
        double r = arena.radius * plugin.cfg().getDouble("spawn-ring-factor", 0.6);
        int total = Math.max(1, plugin.cfg().getInt("max-players", 16));
        double ang = (2 * Math.PI / total) * index;
        double x = c.getX() + r * Math.cos(ang);
        double z = c.getZ() + r * Math.sin(ang);
        Location l = new Location(c.getWorld(), x, c.getY() + 1, z);
        l.setDirection(c.toVector().subtract(l.toVector()).setY(0));
        return l;
    }

    // ================= Фаза 1: ожидание игроков (30 сек, заморозка) =================

    private void startWaiting() {
        state = State.COUNTDOWN;
        phaseLeft = plugin.cfg().getInt("waiting-seconds", plugin.cfg().getInt("countdown-seconds", 30));
        broadcast(ChatColor.GREEN + "Игра начнётся через " + phaseLeft + " сек!");
        mainTask = new BukkitRunnable() {
            @Override public void run() {
                actionBar(ChatColor.YELLOW + "Ожидание игроков: " + ChatColor.WHITE + phaseLeft + ChatColor.YELLOW + " сек.");
                phaseLeft--;
                if (phaseLeft < 0) {
                    cancel();
                    startSpin();
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    private void cancelWaiting() {
        if (mainTask != null) mainTask.cancel();
        state = State.WAITING;
        broadcast(ChatColor.GRAY + "Недостаточно игроков, ожидание...");
    }

    // ================= Фаза 2: прокрутка булавы (5 сек, заморозка, парящий предмет) =================

    private void startSpin() {
        state = State.SPIN;
        if (alive.isEmpty()) { end(null); return; }

        mode = pickMode();
        broadcast(ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "Режим: " + mode.title + ChatColor.RESET + ChatColor.GRAY + " - " + mode.description);

        spawnSpinItem();
        phaseLeft = plugin.cfg().getInt("spin-seconds", 5);
        mainTask = new BukkitRunnable() {
            @Override public void run() {
                actionBar(ChatColor.AQUA + "Прокрутка булавы: " + ChatColor.WHITE + phaseLeft + ChatColor.AQUA + " сек.");
                sprinkleParticles();
                phaseLeft--;
                if (phaseLeft < 0) {
                    cancel();
                    removeSpinItem();
                    resolveSpin();
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    private void resolveSpin() {
        switch (mode) {
            case SNOWFALL -> { plugin.arenas().scatterSnow(arena); startNormalFlow(); }
            case ICE_RINK -> { plugin.arenas().iceFloor(arena); startNormalFlow(); }
            case RUSSIAN -> startRussian();
            case COOKIE -> startCookiePhase();
            default -> startNormalFlow();
        }
    }

    private Modifier pickMode() {
        var section = plugin.cfg().getConfigurationSection("modifiers");
        List<Modifier> pool = new ArrayList<>();
        if (section != null) {
            for (Modifier m : Modifier.values()) {
                int weight = section.getInt(m.key, 0);
                for (int i = 0; i < weight; i++) pool.add(m);
            }
        }
        if (pool.isEmpty()) return Modifier.NORMAL;
        return pool.get(new Random().nextInt(pool.size()));
    }

    private void spawnSpinItem() {
        Location c = arena.center.toLoc();
        if (c == null) return;
        Location at = c.clone().add(0, 1.3, 0);
        spinItem = at.getWorld().spawn(at, Item.class, it -> {
            it.setItemStack(glintMace());
            it.setGravity(false);
            it.setPickupDelay(Integer.MAX_VALUE);
            it.setUnlimitedLifetime(true);
            it.setVelocity(new Vector(0, 0, 0));
            it.setInvulnerable(true);
            it.setWillAge(false);
        });
    }

    private void sprinkleParticles() {
        if (spinItem == null || spinItem.isDead()) return;
        Location at = spinItem.getLocation();
        at.getWorld().spawnParticle(Particle.ENCHANT, at, 12, 0.4, 0.4, 0.4, 1);
    }

    private void removeSpinItem() {
        if (spinItem != null) {
            spinItem.remove();
            spinItem = null;
        }
    }

    // ================= Обычный / Ассасин / Снегопад / Каток / Слепота / Один шанс =================

    private void startNormalFlow() {
        List<UUID> list = new ArrayList<>(alive);
        holder = list.get(new Random().nextInt(list.size()));
        giveMace(holder);
        announceHolder();
        runRound();
    }

    private void announceHolder() {
        Player hp = Bukkit.getPlayer(holder);
        broadcast(ChatColor.RED + "" + ChatColor.BOLD + (hp == null ? "???" : hp.getName()) + ChatColor.RED + " держит булаву! Бегите!");
    }

    private void giveMace(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p == null) return;
        p.getInventory().clear();
        p.getInventory().addItem(glintMace());
        int charges = plugin.cfg().getInt("wind-charges." + mode.key, plugin.cfg().getInt("wind-charges.normal", 1));
        if (charges > 0) p.getInventory().addItem(new ItemStack(Material.WIND_CHARGE, charges));
        p.setGameMode(GameMode.ADVENTURE);
    }

    private ItemStack glintMace() {
        ItemStack it = new ItemStack(Material.MACE);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName(ChatColor.RED + "Булава Рулетки");
        m.addEnchant(Enchantment.UNBREAKING, 1, true);
        m.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        it.setItemMeta(m);
        return it;
    }

    private void runRound() {
        state = State.RUNNING;
        phaseLeft = plugin.cfg().getInt("round-seconds", 30);
        usedWindThisRound.clear();
        landedHitThisRound = false;
        if (mode == Modifier.BLINDNESS) applyBlindness();
        mainTask = new BukkitRunnable() {
            @Override public void run() {
                if (state != State.RUNNING) { cancel(); return; }
                actionBar(ChatColor.GOLD + "Конец раунда: " + ChatColor.WHITE + phaseLeft + ChatColor.GOLD + " сек.");
                phaseLeft--;
                if (phaseLeft < 0) {
                    cancel();
                    onRoundTimeout();
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    private void applyBlindness() {
        int secs = plugin.cfg().getInt("round-seconds", 30) + 2;
        for (UUID id : alive) {
            if (id.equals(holder)) continue;
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 20 * secs, 0, false, false));
        }
    }

    private void onRoundTimeout() {
        if (mode == Modifier.ONE_CHANCE && holder != null && usedWindThisRound.contains(holder) && !landedHitThisRound) {
            Player hp = Bukkit.getPlayer(holder);
            broadcast(ChatColor.RED + (hp == null ? "Держатель" : hp.getName()) + ChatColor.GRAY + " использовал ветер и промазал мейсом - выбывает!");
            if (hp != null) eliminate(hp, false, "промазал и поплатился");
            if (state != State.ENDING) startBetween();
            return;
        }
        broadcast(ChatColor.GRAY + "Время вышло, булава переходит дальше...");
        startBetween();
    }

    /** Короткая пауза между раундами перед передачей булавы. */
    private void startBetween() {
        if (alive.size() <= 1) { checkWin(); return; }
        for (UUID id : alive) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.removePotionEffect(PotionEffectType.BLINDNESS);
        }
        state = State.BETWEEN;
        phaseLeft = Math.max(1, plugin.cfg().getInt("between-rounds-seconds", 3));
        mainTask = new BukkitRunnable() {
            @Override public void run() {
                actionBar(ChatColor.GRAY + "Следующий раунд: " + ChatColor.WHITE + phaseLeft + ChatColor.GRAY + " сек.");
                phaseLeft--;
                if (phaseLeft < 0) {
                    cancel();
                    reroll();
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    private void reroll() {
        if (alive.size() <= 1) { checkWin(); return; }
        List<UUID> list = new ArrayList<>(alive);
        list.remove(holder);
        if (list.isEmpty()) list = new ArrayList<>(alive);
        holder = list.get(new Random().nextInt(list.size()));
        giveMace(holder);
        announceHolder();
        runRound();
    }

    public void onWindUsed(UUID shooter) {
        if (shooter.equals(holder)) usedWindThisRound.add(shooter);
    }

    /** Вызывается слушателем при попадании булавой (засчитывается в "один шанс"). */
    public void eliminateByMace(Player victim) {
        landedHitThisRound = true;
        eliminate(victim, true, "выбит мейсом");
    }

    /** Вызывается слушателем, если игрок упал за пределы арены. */
    public void eliminateFallen(Player victim) {
        eliminate(victim, false, "упал с арены");
    }

    // ================= Интересная игра (личный рычаг у каждого) =================

    private void startCookiePhase() {
        state = State.LEVER;
        cookieClicks.clear();
        personalLevers.clear();
        int secs = plugin.cfg().getInt("cookie-click-seconds", 10);
        broadcast(ChatColor.AQUA + "Кликайте по своему рычагу! У кого больше кликов за " + secs + " сек - получает булаву!");

        for (UUID id : alive) {
            cookieClicks.put(id, 0);
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            Location spot = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
            spot.getBlock().setType(Material.LEVER);
            personalLevers.put(id, spot.getBlock().getLocation());
        }

        phaseLeft = secs;
        mainTask = new BukkitRunnable() {
            @Override public void run() {
                actionBar(ChatColor.AQUA + "Кликай рычаг! " + ChatColor.WHITE + phaseLeft + ChatColor.AQUA + " сек.");
                phaseLeft--;
                if (phaseLeft < 0) {
                    cancel();
                    resolveCookie();
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    /** true, если клик пришёлся по собственному рычагу игрока (иначе игнорируем). */
    public boolean isOwnLever(Player p, Location clicked) {
        Location mine = personalLevers.get(p.getUniqueId());
        return mine != null && mine.getBlockX() == clicked.getBlockX()
                && mine.getBlockY() == clicked.getBlockY()
                && mine.getBlockZ() == clicked.getBlockZ();
    }

    public void onLeverClick(Player p) {
        if (state != State.LEVER || !alive.contains(p.getUniqueId())) return;
        cookieClicks.merge(p.getUniqueId(), 1, Integer::sum);
        Location from = personalLevers.get(p.getUniqueId());
        if (from != null) {
            Vector dir = new Vector(Math.random() - 0.5, 0.3, Math.random() - 0.5);
            from.getWorld().spawn(from.clone().add(0, 0.6, 0), org.bukkit.entity.Snowball.class, sb -> {
                sb.setShooter(p);
                sb.setVelocity(dir.multiply(0.6));
            });
        }
    }

    private void resolveCookie() {
        state = State.SPIN;
        for (Location loc : personalLevers.values()) {
            if (loc.getBlock().getType() == Material.LEVER) loc.getBlock().setType(Material.AIR);
        }
        personalLevers.clear();

        UUID best = null;
        int bestScore = -1;
        List<UUID> shuffled = new ArrayList<>(alive);
        Collections.shuffle(shuffled);
        for (UUID id : shuffled) {
            int score = cookieClicks.getOrDefault(id, 0);
            if (score > bestScore) { bestScore = score; best = id; }
        }
        if (best == null) best = shuffled.isEmpty() ? null : shuffled.get(0);
        if (best == null) { end(null); return; }
        holder = best;
        Player hp = Bukkit.getPlayer(holder);
        broadcast(ChatColor.GOLD + (hp == null ? "???" : hp.getName()) + ChatColor.YELLOW + " накликал больше всех (" + bestScore + ") и получает булаву!");
        giveMace(holder);
        runRound();
    }

    // ================= Русская рулетка =================

    private void startRussian() {
        state = State.RUNNING;
        broadcast(ChatColor.DARK_RED + "Крутим барабан...");
        russianStep();
    }

    private void russianStep() {
        if (state != State.RUNNING) return;
        if (alive.size() <= 1) { checkWin(); return; }
        List<UUID> list = new ArrayList<>(alive);
        UUID candidate = list.get(new Random().nextInt(list.size()));
        Player cp = Bukkit.getPlayer(candidate);
        if (cp != null) {
            cp.getWorld().playSound(cp.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 1f, 0.7f);
        }
        broadcast(ChatColor.GRAY + "Барабан останавливается на " + ChatColor.WHITE + (cp == null ? "???" : cp.getName()) + ChatColor.GRAY + "...");
        extraTask = new BukkitRunnable() {
            @Override public void run() {
                if (state != State.RUNNING) return;
                boolean dead = Math.random() < plugin.cfg().getDouble("russian-kill-chance", 0.5);
                Player victim = Bukkit.getPlayer(candidate);
                if (dead && victim != null && alive.contains(candidate)) {
                    broadcast(ChatColor.DARK_RED + "" + ChatColor.BOLD + "БАХ! " + victim.getName() + " выбывает!");
                    eliminate(victim, false, "не повезло в рулетке");
                } else {
                    broadcast(ChatColor.GREEN + "Щёлк... пронесло!");
                    new BukkitRunnable() {
                        @Override public void run() { russianStep(); }
                    }.runTaskLater(plugin, 30L);
                }
            }
        }.runTaskLater(plugin, 25L);
    }

    // ================= Выбывание / победа / конец =================

    private void eliminate(Player victim, boolean byMace, String reason) {
        if (!alive.contains(victim.getUniqueId())) return;
        alive.remove(victim.getUniqueId());
        Location loc = victim.getLocation();
        loc.getWorld().strikeLightningEffect(loc);
        victim.getWorld().playSound(loc, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1f, 1f);
        victim.removePotionEffect(PotionEffectType.BLINDNESS);
        victim.setGameMode(GameMode.SPECTATOR);
        Location spec = arena.specLoc();
        if (spec != null) victim.teleport(spec);
        victim.sendMessage(ChatColor.RED + "Ты выбыл (" + reason + ")! Ты в спектаторе.");
        broadcast(ChatColor.GRAY + victim.getName() + " выбыл: " + reason + ".");
        checkWin();
    }

    private void checkWin() {
        if (state == State.ENDING) return;
        if (alive.size() <= 1) {
            UUID winner = alive.isEmpty() ? null : alive.iterator().next();
            end(winner);
        }
    }

    private void end(UUID winner) {
        state = State.ENDING;
        if (mainTask != null) mainTask.cancel();
        if (extraTask != null) extraTask.cancel();
        removeSpinItem();
        for (Location loc : personalLevers.values()) {
            if (loc.getBlock().getType() == Material.LEVER) loc.getBlock().setType(Material.AIR);
        }
        personalLevers.clear();
        Player wp = winner == null ? null : Bukkit.getPlayer(winner);
        if (wp != null) {
            broadcast(ChatColor.GOLD + "" + ChatColor.BOLD + wp.getName() + " ПОБЕДИЛ в мейс-рулетке!");
            for (String cmd : plugin.cfg().getStringList("win-commands")) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%player%", wp.getName()));
            }
        } else {
            broadcast(ChatColor.GRAY + "Игра окончена без победителя.");
        }
        plugin.arenas().resetFloor(arena);
        for (UUID id : new ArrayList<>(all)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) restore(p);
        }
        all.clear();
        alive.clear();
        returnLoc.clear();
        cookieClicks.clear();
        usedWindThisRound.clear();
        holder = null;
        mode = Modifier.NORMAL;
        state = State.WAITING;
        arena.game = null;
    }

    private void restore(Player p) {
        p.setGameMode(GameMode.SURVIVAL);
        p.getInventory().clear();
        p.removePotionEffect(PotionEffectType.BLINDNESS);
        Location back = returnLoc.remove(p.getUniqueId());
        if (back != null) p.teleport(back);
    }

    private void broadcast(String msg) {
        for (UUID id : all) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.sendMessage(ChatColor.DARK_GRAY + "[MaceRoulette] " + ChatColor.RESET + msg);
        }
    }

    private void actionBar(String legacyText) {
        Component c = LegacyComponentSerializer.legacySection().deserialize(legacyText);
        for (UUID id : all) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.sendActionBar(c);
        }
    }

    public boolean isActive() {
        return state != State.WAITING;
    }

    /** Порог Y, ниже которого считаем, что игрок упал с арены. */
    public double fallThresholdY() {
        Location c = arena.center.toLoc();
        return c == null ? Double.NEGATIVE_INFINITY : c.getY() - 4;
    }

    public boolean freezesMovement() {
        return state == State.COUNTDOWN || state == State.SPIN;
    }
}
