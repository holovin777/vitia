package com.holovin.vitia;

import org.bukkit.Material;

import java.util.Locale;

/** Experimental survival simulation. Values are independent of vanilla entity health. */
final class SurvivalNeeds {
    private double hunger = 20.0;
    private double health = 20.0;
    private int recoverySeconds;

    SurvivalNeeds(double food, double health) {
        this.hunger = Math.max(0.0, Math.min(20.0, food));
        this.health = Math.max(1.0, Math.min(20.0, health));
    }

    double food() { return hunger; }
    double health() { return health; }

    void tick(boolean moving) {
        hunger = Math.max(0.0, hunger - (moving ? 0.05 : 1.0 / 60.0));
        if (++recoverySeconds >= 10) {
            recoverySeconds = 0;
            if (hunger <= 0.0) health = Math.max(1.0, health - 1.0);
            else if (hunger >= 18.0 && health < 20.0) {
                health = Math.min(20.0, health + 1.0);
                hunger = Math.max(0.0, hunger - 0.5);
            }
        }
    }

    boolean shouldEat() {
        return hunger <= 14.0;
    }

    boolean needsRest() {
        return hunger <= 6.0;
    }

    boolean isFull() {
        return hunger >= 19.99;
    }

    static int nutrition(Material material) {
        return switch (material.name()) {
            case "BREAD" -> 5;
            case "APPLE" -> 4;
            case "CARROT" -> 3;
            case "BAKED_POTATO" -> 5;
            case "COOKED_BEEF", "COOKED_PORKCHOP" -> 8;
            case "COOKED_CHICKEN", "COOKED_MUTTON", "COOKED_SALMON" -> 6;
            case "COOKED_COD", "COOKED_RABBIT" -> 5;
            case "MELON_SLICE", "SWEET_BERRIES", "GLOW_BERRIES", "COOKIE", "COD", "SALMON" -> 2;
            case "BEETROOT" -> 1;
            default -> 0;
        };
    }

    void eat(int nutrition) {
        hunger = Math.min(20.0, hunger + nutrition);
    }

    String describe() {
        return String.format(Locale.ROOT, "Health: %.1f/20 | Food: %.1f/20%s",
                health, hunger, needsRest() ? " | Hungry: prioritizing food" : "");
    }
}
