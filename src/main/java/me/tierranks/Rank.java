package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

public enum Rank {
    NONE(NamedTextColor.GRAY,
            "None", "No abilities",
            "None", "No active ability"),
    F(NamedTextColor.GRAY,
            "Pull", "Shift+F: pull the player you're looking at towards you for 7s (1m25s cooldown)",
            "Blind", "Make the player you're looking at go fully blind for 4s (60s cooldown)"),
    D(NamedTextColor.GREEN,
            "Shove", "Shift+F: shove the player you're looking at away from you for 1 heart of damage that ignores armor and Protection (15s cooldown)",
            "Dash", "Launch yourself a long way forward (30s cooldown)"),
    C(NamedTextColor.YELLOW,
            "Featherfall", "Never take fall damage",
            "Shrink", "Shrink to half size for 10s with Speed I - harder to hit (30s cooldown)"),
    B(NamedTextColor.AQUA,
            "Lava Chicken", "Shift+F: Lava Chicken plays for 15s and enemies within 6 blocks take 0.5 hearts of damage every second (1m35s cooldown)",
            "Shockwave", "Blast nearby enemies away for 2.5 hearts of damage (25s cooldown)"),
    A(NamedTextColor.LIGHT_PURPLE,
            "Crit Frenzy", "12 hearts (2 extra). After 10 crits, every hit is a crit for 7s",
            "Blink", "Teleport up to 5 blocks where you look (30s cooldown)"),
    S(NamedTextColor.GOLD,
            "Combo Rush", "5-hit combo = Strength III for 7s (20s recharge). 6 axe shield stuns on one target = frozen for 5s (black screen + beeping, 30s cooldown; frozen players can still eat gapples and drink/throw health pots). Plus /control invis for unlimited invisibility",
            "Laser Cannon", "Fire a strong red laser (40 blocks) that does 1 or 2.5 hearts of true damage, ignores armor and Protection (15s cooldown)");

    private final NamedTextColor color;
    private final String abilityName;
    private final String description;
    private final String activeName;
    private final String activeDescription;

    Rank(NamedTextColor color, String abilityName, String description,
         String activeName, String activeDescription) {
        this.color = color;
        this.abilityName = abilityName;
        this.description = description;
        this.activeName = activeName;
        this.activeDescription = activeDescription;
    }

    /** Name shown in tags/messages: "?" for the no-rank tier, otherwise F/D/C/B/A/S. */
    public String display() { return this == NONE ? "?" : name(); }

    public NamedTextColor color() { return color; }
    public String abilityName() { return abilityName; }
    public String description() { return description; }
    public String activeName() { return activeName; }
    public String activeDescription() { return activeDescription; }

    /** e.g. a bold coloured "[S]" tag */
    public Component tag() {
        return Component.text("[" + display() + "]", color, TextDecoration.BOLD);
    }

    public static Rank fromString(String s) {
        if (s == null) return null;
        if (s.equals("?") || s.equalsIgnoreCase("none") || s.equalsIgnoreCase("unranked")) return NONE;
        try {
            return valueOf(s.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
