package dev.maceroulette;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

public class MaceCommand implements CommandExecutor, TabCompleter {

    private final MaceRoulette plugin;

    public MaceCommand(MaceRoulette plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            help(sender);
            return true;
        }
        String sub = args[0].toLowerCase();
        switch (sub) {
            case "create": {
                if (!sender.hasPermission("maceroulette.admin")) { sender.sendMessage(ChatColor.RED + "Нет прав."); return true; }
                if (!(sender instanceof Player p)) { sender.sendMessage("Только в игре."); return true; }
                if (args.length < 2) { sender.sendMessage(ChatColor.RED + "/mace create <имя> [радиус]"); return true; }
                if (plugin.arenas().exists(args[1])) { sender.sendMessage(ChatColor.RED + "Арена с таким именем уже есть."); return true; }
                double radius = plugin.cfg().getDouble("default-radius", 12);
                if (args.length >= 3) {
                    try { radius = Double.parseDouble(args[2]); } catch (NumberFormatException ignored) {}
                }
                plugin.arenas().createAutogen(args[1], p.getLocation(), radius);
                sender.sendMessage(ChatColor.GREEN + "Арена '" + args[1] + "' создана автогеном (радиус " + radius + ").");
                return true;
            }
            case "delete": {
                if (!sender.hasPermission("maceroulette.admin")) { sender.sendMessage(ChatColor.RED + "Нет прав."); return true; }
                if (args.length < 2) { sender.sendMessage(ChatColor.RED + "/mace delete <имя>"); return true; }
                if (!plugin.arenas().exists(args[1])) { sender.sendMessage(ChatColor.RED + "Нет такой арены."); return true; }
                plugin.arenas().delete(args[1]);
                sender.sendMessage(ChatColor.GREEN + "Арена удалена.");
                return true;
            }
            case "list": {
                StringBuilder sb = new StringBuilder(ChatColor.YELLOW + "Арены: ");
                for (Arena a : plugin.arenas().all()) sb.append(a.name).append(" ");
                sender.sendMessage(sb.toString());
                return true;
            }
            case "join": {
                if (!(sender instanceof Player p)) { sender.sendMessage("Только в игре."); return true; }
                if (args.length < 2) { sender.sendMessage(ChatColor.RED + "/mace join <арена>"); return true; }
                Arena a = plugin.arenas().get(args[1]);
                if (a == null) { sender.sendMessage(ChatColor.RED + "Нет такой арены."); return true; }
                if (!a.ready()) { sender.sendMessage(ChatColor.RED + "Арена не настроена (мир выгружен?)."); return true; }
                if (a.game == null) a.game = new Game(plugin, a);
                if (a.game.isActive() && a.game.state != Game.State.WAITING) {
                    sender.sendMessage(ChatColor.RED + "Игра на этой арене уже идёт.");
                    return true;
                }
                if (a.game.join(p)) {
                    sender.sendMessage(ChatColor.GREEN + "Ты вошёл в рулетку на арене '" + a.name + "'.");
                } else {
                    sender.sendMessage(ChatColor.RED + "Не удалось присоединиться (арена полна?).");
                }
                return true;
            }
            case "leave": {
                if (!(sender instanceof Player p)) { sender.sendMessage("Только в игре."); return true; }
                for (Arena a : plugin.arenas().all()) {
                    if (a.game != null && a.game.all.contains(p.getUniqueId())) {
                        a.game.leave(p);
                        sender.sendMessage(ChatColor.YELLOW + "Ты вышел из игры.");
                        return true;
                    }
                }
                sender.sendMessage(ChatColor.RED + "Ты не в игре.");
                return true;
            }
            default:
                help(sender);
                return true;
        }
    }

    private void help(CommandSender s) {
        s.sendMessage(ChatColor.GOLD + "=== MaceRoulette ===");
        s.sendMessage(ChatColor.YELLOW + "/mace create <имя> [радиус] " + ChatColor.GRAY + "- создать арену автогеном (на месте игрока)");
        s.sendMessage(ChatColor.YELLOW + "/mace delete <имя>");
        s.sendMessage(ChatColor.YELLOW + "/mace list");
        s.sendMessage(ChatColor.YELLOW + "/mace join <имя>");
        s.sendMessage(ChatColor.YELLOW + "/mace leave");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : new String[]{"create", "delete", "list", "join", "leave"}) {
                if (s.startsWith(args[0].toLowerCase())) out.add(s);
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("join") || args[0].equalsIgnoreCase("delete"))) {
            for (Arena a : plugin.arenas().all()) {
                if (a.name.startsWith(args[1].toLowerCase())) out.add(a.name);
            }
        }
        return out;
    }
}
