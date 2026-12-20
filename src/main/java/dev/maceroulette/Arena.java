package dev.maceroulette;

import org.bukkit.Location;

public final class Arena {
    public final String name;
    public Pos center;      // центр арены (там, где стоят ноги; пол = center.y - 1)
    public Pos lobby;       // куда вернуть игроков после игры (если нет - туда, где были)
    public Pos spec;        // где ждут выбывшие
    public Pos lever;       // рычаг для режима "Интересная игра"
    public double radius = 12;
    public Game game;       // активная игра (runtime)

    public Arena(String name) {
        this.name = name;
    }

    public boolean ready() {
        return center != null && center.toLoc() != null;
    }

    public Location specLoc() {
        if (spec != null && spec.toLoc() != null) return spec.toLoc();
        Location c = center.toLoc();
        return c == null ? null : c.add(0, 8, 0);
    }
}
