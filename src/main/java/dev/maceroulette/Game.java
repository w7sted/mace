package dev.maceroulette;

import org.bukkit.*;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

public class Game {

    public enum State { WAITING, COUNTDOWN, SPIN, LEVER, RUNNING, ENDING }

    public final MaceRoulette plugin;
    public final Arena arena;

    public State state = State.WAITING;
    public final Set<UUID> alive = new LinkedHashSet<>();
    public final Set<UUID> all = new LinkedHashSet<>();
    public final Map<UUID, Location> returnLoc = new HashMap<>();
    public UUID holder;
    public Modifier mode = Modifier.NORMAL;

    private ArmorStand spinStand;
    private BukkitTask tickTask;
    private BukkitTask timerTask;
    private BukkitTask extraTask;
    private int countdown;
    private int roundLeft;

    private final Map<UUID, Integer> cookieClicks = new HashMap<>();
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
            startCountdown();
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
                    cancelCountdown();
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

    // ================= Countdown + spin visual =================

    private void startCountdown() {
        state = State.COUNTDOWN;
        countdown = plugin.cfg().getInt("countdown-seconds", 20);
        broadcast(ChatColor.GREEN + "Игра начнётся через " + countdown + " сек!");
        spawnSpinStand();
        tickTask = new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                t++;
                spinTick();
                if (t % 20 == 0) {
                    countdown--;
                    if (countdown <= 0) {
                        beginRound();
                        cancel();
                        return;
                    }
                    if (countdown <= 5 || countdown % 5 == 0) {
                        broadcast(ChatColor.YELLOW + "" + countdown + "...");
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void cancelCountdown() {
        if (tickTask != null) tickTask.cancel();
        removeSpinStand();
        state = State.WAITING;
        broadcast(ChatColor.GRAY + "Недостаточно игроков, ожидание...");
    }

    private void spawnSpinStand() {
        Location c = arena.center.toLoc();
        if (c == null) return;
        Location at = c.clone().add(0, 1.2, 0);
        spinStand = at.getWorld().spawn(at, ArmorStand.class, as -> {
            as.setInvisible(true);
            as.setMarker(false);
            as.setSmall(true);
            as.setGravity(false);
            as.setBasePlate(false);
            as.setCustomNameVisible(false);
            as.getEquipment().setItemInMainHand(maceItem());
            as.setArms(true);
        });
    }

    private void spinTick() {
        if (spinStand == null || spinStand.isDead()) return;
        Location l = spinStand.getLocation();
        l.setYaw(l.getYaw() + 18f);
        spinStand.teleport(l);
    }

    private void removeSpinStand() {
        if (spinStand != null) {
            spinStand.remove();
            spinStand = null;
        }
    }

    // ================= Mode selection =================

    private void beginRound() {
        state = State.SPIN;
        removeSpinStand();
        if (alive.isEmpty()) { end(null); return; }

        mode = pickMode();
        broadcast(ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "Режим: " + mode.title + ChatColor.RESET + ChatColor.GRAY + " - " + mode.description);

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

    // ================= Normal / Assassin / Snowfall / Ice / Blindness / One-chance =================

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
        p.getInventory().addItem(maceItem());
        int charges = plugin.cfg().getInt("wind-charges." + mode.key, plugin.cfg().getInt("wind-charges.normal", 1));
        if (charges > 0) p.getInventory().addItem(new ItemStack(Material.WIND_CHARGE, charges));
        p.setGameMode(GameMode.ADVENTURE);
    }

    private ItemStack maceItem() {
        ItemStack it = new ItemStack(Material.MACE);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName(ChatColor.RED + "Булава Рулетки");
        it.setItemMeta(m);
        return it;
    }

    private void runRound() {
        state = State.RUNNING;
        roundLeft = plugin.cfg().getInt("round-seconds", 30);
        usedWindThisRound.clear();
        landedHitThisRound = false;
        if (mode == Modifier.BLINDNESS) applyBlindness();
        timerTask = new BukkitRunnable() {
            @Override public void run() {
                if (state != State.RUNNING) { cancel(); return; }
                roundLeft--;
                if (roundLeft <= 0) {
                    onRoundTimeout();
                }
            }
        }.runTaskTimer(plugin, 20L, 20L);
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
            if (hp != null) eliminate(hp, false);
            return;
        }
        broadcast(ChatColor.GRAY + "Время вышло, булава переходит дальше...");
        reroll();
    }

    private void reroll() {
        if (alive.size() <= 1) { checkWin(); return; }
        for (UUID id : alive) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.removePotionEffect(PotionEffectType.BLINDNESS);
        }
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
        eliminate(victim, true);
    }

    // ================= Интересная игра (рычаг) =================

    private void startCookiePhase() {
        state = State.LEVER;
        cookieClicks.clear();
        for (UUID id : alive) cookieClicks.put(id, 0);
        int secs = plugin.cfg().getInt("cookie-click-seconds", 10);
        broadcast(ChatColor.AQUA + "Кликайте по рычагу! У кого больше кликов за " + secs + " сек - получает булаву!");
        extraTask = new BukkitRunnable() {
            int t = secs;
            @Override public void run() {
                t--;
                if (t <= 0) {
                    resolveCookie();
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 20L, 20L);
    }

    public void onLeverClick(Player p) {
        if (state != State.LEVER || !alive.contains(p.getUniqueId())) return;
        cookieClicks.merge(p.getUniqueId(), 1, Integer::sum);
        Location from = arena.lever != null ? arena.lever.toLoc() : p.getLocation();
        if (from != null) {
            org.bukkit.util.Vector dir = new org.bukkit.util.Vector(Math.random() - 0.5, 0.3, Math.random() - 0.5);
            from.getWorld().spawn(from.clone().add(0, 0.6, 0), org.bukkit.entity.Snowball.class, sb -> {
                sb.setShooter(p);
                sb.setVelocity(dir.multiply(0.6));
            });
        }
    }

    private void resolveCookie() {
        state = State.SPIN;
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
                    eliminate(victim, false);
                } else {
                    broadcast(ChatColor.GREEN + "Щёлк... пронесло!");
                    new BukkitRunnable() {
                        @Override public void run() { russianStep(); }
                    }.runTaskLater(plugin, 30L);
                }
            }
        }.runTaskLater(plugin, 25L);
    }

    // ================= Elimination / win / end =================

    private void eliminate(Player victim, boolean byMace) {
        if (!alive.contains(victim.getUniqueId())) return;
        alive.remove(victim.getUniqueId());
        Location loc = victim.getLocation();
        loc.getWorld().strikeLightningEffect(loc);
        victim.getWorld().playSound(loc, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1f, 1f);
        victim.removePotionEffect(PotionEffectType.BLINDNESS);
        victim.setGameMode(GameMode.SPECTATOR);
        Location spec = arena.specLoc();
        if (spec != null) victim.teleport(spec);
        victim.sendMessage(ChatColor.RED + "Ты выбыл! Ты в спектаторе.");
        if (byMace) broadcast(ChatColor.GRAY + victim.getName() + " выбит мейсом.");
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
        if (timerTask != null) timerTask.cancel();
        if (tickTask != null) tickTask.cancel();
        if (extraTask != null) extraTask.cancel();
        removeSpinStand();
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

    public boolean isActive() {
        return state != State.WAITING;
    }
}
