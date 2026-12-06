package com.holovin.vitia;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.EnumMap;
import java.util.Map;

/** Small goal-driven recipe planner. No external crafting table or world edits. */
final class CraftingBrain {
    private static final Material[] WOODS = {
        Material.OAK_LOG, Material.SPRUCE_LOG, Material.BIRCH_LOG,
        Material.JUNGLE_LOG, Material.ACACIA_LOG, Material.DARK_OAK_LOG,
        Material.MANGROVE_LOG, Material.CHERRY_LOG, Material.PALE_OAK_LOG
    };
    private static final Material[] PLANKS = {
        Material.OAK_PLANKS, Material.SPRUCE_PLANKS, Material.BIRCH_PLANKS,
        Material.JUNGLE_PLANKS, Material.ACACIA_PLANKS, Material.DARK_OAK_PLANKS,
        Material.MANGROVE_PLANKS, Material.CHERRY_PLANKS, Material.PALE_OAK_PLANKS
    };
    private static final Material[] AXES = {
        Material.WOODEN_AXE, Material.STONE_AXE, Material.IRON_AXE,
        Material.GOLDEN_AXE, Material.DIAMOND_AXE, Material.NETHERITE_AXE
    };

    private boolean enabled = true;
    private String lastAction = "none";

    void setEnabled(boolean enabled) { this.enabled = enabled; }

    String describe() {
        return "Auto-crafting: " + (enabled ? "on" : "off") + " | Last craft: " + lastAction;
    }

    void tick(Backpack bag) {
        if (!enabled) return;
        // Only craft towards a missing tool, preserving remaining wood.
        for (Material axe : AXES) if (bag.has(axe)) return;
        if (!bag.has(Material.CRAFTING_TABLE)) {
            makeWithPlanks(bag, 4, Map.of(), Material.CRAFTING_TABLE, 1);
            return;
        }
        if (bag.count(Material.STICK) < 2) {
            makeWithPlanks(bag, 2, Map.of(), Material.STICK, 4);
            return;
        }
        makeWithPlanks(bag, 3, Map.of(Material.STICK, 2), Material.WOODEN_AXE, 1);
    }

    private void makeWithPlanks(Backpack bag, int number, Map<Material, Integer> extras,
                                Material output, int amount) {
        Map<Material, Integer> recipe = new EnumMap<>(Material.class);
        recipe.putAll(extras);
        int missing = number;
        for (Material plank : PLANKS) {
            int used = Math.min(missing, bag.count(plank));
            if (used > 0) recipe.put(plank, used);
            missing -= used;
            if (missing == 0) break;
        }
        if (missing == 0) {
            make(bag, recipe, output, amount);
            return;
        }
        for (int i = 0; i < WOODS.length; i++) {
            if (bag.count(WOODS[i]) > 0) {
                make(bag, Map.of(WOODS[i], 1), PLANKS[i], 4);
                return;
            }
        }
    }

    private void make(Backpack bag, Map<Material, Integer> recipe, Material output, int amount) {
        if (bag.craft(recipe, new ItemStack(output, amount))) {
            lastAction = output.name() + " x" + amount;
        }
    }
}
