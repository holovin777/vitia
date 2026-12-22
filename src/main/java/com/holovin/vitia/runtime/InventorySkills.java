package com.holovin.vitia.runtime;
import java.util.*;

/** Recipe model only: never authorizes or performs inventory mutation. */
public final class InventorySkills {
    private InventorySkills(){}
    public static final String CRAFT_PICK="craft.iron_pickaxe";
    public static List<ActionPlanner.Action> catalog(){
        return List.of(new ActionPlanner.Action(CRAFT_PICK,
            Set.of("inventory.iron3","inventory.stick2","inventory.pick_room","workbench.access"),
            Set.of("inventory.iron_pickaxe","work.crafting.completed"),
            Set.of("inventory.iron3","inventory.stick2","inventory.pick_room"),3));
    }
    public static Set<String> observable(){
        return Set.of("inventory.iron3","inventory.stick2","inventory.pick_room","inventory.iron_pickaxe","workbench.access");
    }
}
