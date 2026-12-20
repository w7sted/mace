package dev.maceroulette;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;

public class MaceListener implements Listener {

    private final MaceRoulette plugin;

    public MaceListener(MaceRoulette plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        if (!(e.getDamager() instanceof Player attacker)) return;

        Game game = findGame(victim);
        if (game == null || game.state != Game.State.RUNNING) return;
        if (!game.alive.contains(attacker.getUniqueId()) || !game.alive.contains(victim.getUniqueId())) return;
        if (!attacker.getUniqueId().equals(game.holder)) return;

        ItemStack hand = attacker.getInventory().getItemInMainHand();
        if (hand.getType() != Material.MACE) return;

        e.setCancelled(true);
        game.eliminateByMace(victim);
    }

    /** На всякий случай гасим любой урон у игроков, пока они в раунде (например, падение, другие мобы). */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAnyDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Game game = findGame(p);
        if (game == null) return;
        if (game.alive.contains(p.getUniqueId()) && game.state != Game.State.WAITING) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onWindLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity() instanceof WindCharge wc)) return;
        ProjectileSource src = wc.getShooter();
        if (!(src instanceof Player shooter)) return;
        Game game = findGame(shooter);
        if (game == null || game.state != Game.State.RUNNING) return;
        game.onWindUsed(shooter.getUniqueId());
    }

    @EventHandler
    public void onLever(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getClickedBlock() == null || e.getClickedBlock().getType() != Material.LEVER) return;
        Player p = e.getPlayer();
        Game game = findGame(p);
        if (game == null || game.state != Game.State.LEVER) return;
        game.onLeverClick(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Game game = findGame(e.getPlayer());
        if (game != null) game.leave(e.getPlayer());
    }

    private Game findGame(Player p) {
        for (Arena a : plugin.arenas().all()) {
            if (a.game != null && a.game.all.contains(p.getUniqueId())) return a.game;
        }
        return null;
    }
}
