package com.holovin.vitia;

import org.bukkit.Material;

import java.util.Locale;

/** Experimental survival simulation. Food is simulated; health is synchronized with the mannequin. */
final class SurvivalNeeds {
    static final int FOOD_RESERVE=24;
    private double lastDrain, typicalDrain=.012;
    int dailyFoodBudget(){return (int)Math.ceil(Math.max(8,Math.min(40,typicalDrain*1200)));}
    static boolean wantsFood(int reserve){return reserve<FOOD_RESERVE;}
    private double hunger = 20.0;
    private double health = 20.0;
    private int recoverySeconds, spoiledFoodSeconds;
    boolean recovering(){return health<14.0;}
    boolean needsRecoveryFood(){return health<20.0&&hunger<19.0;}
    void eatEmergencyFlesh(){eat(4);spoiledFoodSeconds=30;}

    SurvivalNeeds(double food, double health) {
        this.hunger = Math.max(0.0, Math.min(20.0, food));
        this.health = Math.max(0.0, Math.min(20.0, health));
    }

    double food() { return hunger; }
    double health() { return health; }
    void syncHealth(double value) { health = Math.max(0.0, Math.min(20.0,value)); }

    // Called once per second. Charge actual completed movement, not a stale
    // activity string that can persist while waiting for an inaccessible target.
    void tick(double travelEffort,boolean working) {
        lastDrain=.004+Math.min(.10,Math.max(0,travelEffort))+(working?.004:0);
        typicalDrain+=(lastDrain-typicalDrain)/120.0;
        if(spoiledFoodSeconds>0){spoiledFoodSeconds--;lastDrain+=.04;}
        hunger = Math.max(0.0, hunger - lastDrain);
        if (++recoverySeconds >= 10) {
            recoverySeconds = 0;
            if (hunger <= 0.0) health = Math.max(0.0, health - 1.0);
            else if (hunger >= 18.0 && health < 20.0) {
                health = Math.min(20.0, health + 1.0);
                hunger = Math.max(0.0, hunger - 0.5);
            }
        }
    }

    boolean shouldEat() {
        return hunger <= 16.0 || needsRecoveryFood();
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
            case "CARROT", "BEEF", "PORKCHOP" -> 3;
            case "BAKED_POTATO" -> 5;
            case "COOKED_BEEF", "COOKED_PORKCHOP" -> 8;
            case "COOKED_CHICKEN", "COOKED_MUTTON", "COOKED_SALMON" -> 6;
            case "COOKED_COD", "COOKED_RABBIT" -> 5;
            case "MELON_SLICE", "SWEET_BERRIES", "GLOW_BERRIES", "COOKIE", "COD", "SALMON", "CHICKEN", "MUTTON" -> 2;
            case "BEETROOT" -> 1;
            default -> 0;
        };
    }

    static Material cookedVersion(Material raw) {
        return switch(raw) {
            case COD -> Material.COOKED_COD;
            case SALMON -> Material.COOKED_SALMON;
            case BEEF -> Material.COOKED_BEEF;
            case PORKCHOP -> Material.COOKED_PORKCHOP;
            case CHICKEN -> Material.COOKED_CHICKEN;
            case MUTTON -> Material.COOKED_MUTTON;
            default -> null;
        };
    }

    void eat(int nutrition) {
        hunger = Math.min(20.0, hunger + nutrition);
    }

    String describe() {
        return String.format(Locale.ROOT, "Health: %.1f/20 | Food: %.1f/20%s",
                health, hunger, needsRest() ? " | Hungry: prioritizing food" : "")
                +String.format(Locale.ROOT," | Hunger drain: %.3f/s",lastDrain)+" | Spoiled food penalty: "+spoiledFoodSeconds+"s | Estimated daily nutrition: "+dailyFoodBudget();
    }
}
