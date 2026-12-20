package dev.maceroulette;

public enum Modifier {
    NORMAL("normal", "Обычный", "Булава крутится, кому выпала - тот охотится"),
    ASSASSIN("assassin", "Ассасин", "Мейсер может выбить сразу нескольких, у него 2 заряда ветра"),
    SNOWFALL("snowfall", "Снегопад", "Арену засыпало сугробами"),
    ONE_CHANCE("one-chance", "Один шанс", "Использовал ветер и промахнулся булавой - выбываешь в конце раунда"),
    BLINDNESS("blindness", "Слепота", "Все, кроме мейсера, ослеплены"),
    COOKIE("cookie", "Интересная игра", "Кто больше накликает по рычагу - получает булаву"),
    RUSSIAN("russian", "Русская рулетка", "Булава крутится, 50/50 - убьёт выпавшего"),
    ICE_RINK("ice-rink", "Каток", "Вся арена покрыта льдом");

    public final String key;
    public final String title;
    public final String description;

    Modifier(String key, String title, String description) {
        this.key = key;
        this.title = title;
        this.description = description;
    }

    public static Modifier byKey(String s) {
        for (Modifier m : values()) {
            if (m.key.equalsIgnoreCase(s) || m.name().equalsIgnoreCase(s)) return m;
        }
        return null;
    }
}
