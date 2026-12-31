package com.holovin.vitia.runtime;
import java.util.*;

/** Recipe model only: never authorizes or performs inventory mutation. */
public final class InventorySkills {
    private InventorySkills(){}
    public static final String HOME_LIGHT="survival.home_light", HOME_DOOR="survival.home_door", RENEW_PICK="craft.renew_iron_pickaxe";
    public static final String DEFEND="survival.defend_melee";
    public static final String REST="survival.rest_refuge";
    public static final String REFUGE_OPEN="build.open_refuge";
    public static final String REFUGE_SEAL="build.seal_refuge";
    public static final String REFUGE_CUT="build.excavate_refuge";
    public static final String REFUGE_SITE="build.register_refuge";
    public static final String PLACE="build.place_recorded";
    public static final String PLANT="farm.plant_wheat";
    public static final String HARVEST="farm.harvest_wheat";
    public static final String EAT_BREAD="survival.eat_bread";
    public static final String CRAFT_PICK="craft.iron_pickaxe";
    public static final String TAKE_WHEAT="storage.take_wheat_recipe";
    public static final String TAKE_IRON="storage.take_iron3", TAKE_STICKS="storage.take_stick2", TAKE_BAMBOO="storage.take_bamboo4";
    public static final String PORTABLE_BREAD="craft.bread.portable";
    public static final String CRAFT_BREAD="craft.bread";
    public static final String STOW="storage.stow_surplus";
    public static final String MINE="resource.mine", PLANKS="craft.oak_planks", STICKS="craft.sticks", BAMBOO_STICKS="craft.bamboo_sticks";
    public static final String EXCAVATE="mining.excavate";
    public static final String TIMBER="resource.timber";
    public static long executionWindow(String skill){return executableTaskSkills().contains(skill)?300000:3000;}
    public static Set<String> executableSkills(){var all=new HashSet<>(executableCraftSkills());all.addAll(executableTaskSkills());return Set.copyOf(all);}
    public static Set<String> executableTaskSkills(){return Set.of(TIMBER,MINE,EXCAVATE,HARVEST,PLANT,PLACE,REFUGE_SITE,REFUGE_CUT,REFUGE_SEAL,REFUGE_OPEN,REST,DEFEND,HOME_LIGHT,HOME_DOOR,RENEW_PICK);}
    public static Set<String> executableCraftSkills(){return Set.of(EAT_BREAD,CRAFT_PICK,CRAFT_BREAD,PORTABLE_BREAD,STOW,PLANKS,STICKS,BAMBOO_STICKS,TAKE_IRON,TAKE_STICKS,TAKE_BAMBOO,TAKE_WHEAT);}
    public static Set<String> shadowSkills(){return Set.of(DEFEND,REST,REFUGE_OPEN,REFUGE_SEAL,REFUGE_CUT,REFUGE_SITE,PLACE,PLANT,HARVEST,EAT_BREAD,CRAFT_PICK,TAKE_IRON,TAKE_STICKS,TAKE_BAMBOO,TAKE_WHEAT,STOW,CRAFT_BREAD,PORTABLE_BREAD,MINE,PLANKS,STICKS,BAMBOO_STICKS,TIMBER,EXCAVATE);}
    public static List<ActionPlanner.Action> catalog(){
        return List.of(
            new ActionPlanner.Action(HOME_LIGHT,Set.of("home.light.reachable"),Set.of("home.light.placed"),Set.of("home.light.reachable"),1),
            new ActionPlanner.Action(HOME_DOOR,Set.of("home.door.reachable"),Set.of("home.door.changed"),Set.of("home.door.reachable"),1),
            new ActionPlanner.Action(RENEW_PICK,Set.of("inventory.pick.worn","inventory.iron3","inventory.stick2","workbench.access"),Set.of("inventory.pick.ready","work.crafting.completed"),Set.of("inventory.pick.worn","inventory.iron3","inventory.stick2"),3),
            new ActionPlanner.Action(DEFEND,Set.of("defense.melee.reachable"),Set.of("defense.strike.completed"),Set.of("defense.melee.reachable"),1),
            new ActionPlanner.Action(REST,Set.of("refuge.rest.reachable"),Set.of("body.rest.interval"),Set.of(),1),
            new ActionPlanner.Action(REFUGE_OPEN,Set.of("refuge.open.reachable"),Set.of("refuge.exit.progress"),Set.of("refuge.open.reachable"),1),
            new ActionPlanner.Action(REFUGE_SEAL,Set.of("refuge.seal.reachable"),Set.of("work.build.completed"),Set.of("refuge.seal.reachable"),1),
            new ActionPlanner.Action(REFUGE_CUT,Set.of("refuge.cut.reachable"),Set.of("work.build.completed"),Set.of("refuge.cut.reachable"),1),
            new ActionPlanner.Action(REFUGE_SITE,Set.of("refuge.site.reachable"),Set.of("work.build.completed","refuge.site.registered"),Set.of("refuge.site.reachable"),4),
            new ActionPlanner.Action(PLACE,Set.of("build.placement.reachable"),Set.of("work.build.completed"),Set.of("build.placement.reachable"),2),
            new ActionPlanner.Action(PLANT,Set.of("farm.plant.reachable"),Set.of("work.maintenance.completed"),Set.of("farm.plant.reachable"),3),
            new ActionPlanner.Action(HARVEST,Set.of("farm.wheat.reachable"),Set.of("work.maintenance.completed"),Set.of("farm.wheat.reachable"),2),
            new ActionPlanner.Action(EAT_BREAD,Set.of("body.alive","inventory.bread"),Set.of("body.food.improved"),Set.of(),1),
            new ActionPlanner.Action(TIMBER,Set.of("timber.target.reachable"),Set.of("work.timber.gained"),Set.of("timber.target.reachable"),4),
            new ActionPlanner.Action(EXCAVATE,Set.of("inventory.iron_pickaxe","mining.wall.access"),Set.of("work.excavation.completed"),Set.of("mining.wall.access"),5),
            new ActionPlanner.Action(MINE,Set.of("inventory.iron_pickaxe","mining.target.access"),Set.of("work.mining.gained"),Set.of("mining.target.access"),4),
            new ActionPlanner.Action(PLANKS,Set.of("inventory.oak_log","inventory.oak_planks_room"),Set.of("inventory.oak_planks2"),Set.of("inventory.oak_log","inventory.oak_planks_room"),1),
            new ActionPlanner.Action(BAMBOO_STICKS,Set.of("inventory.bamboo4","inventory.sticks_room2"),Set.of("inventory.stick2"),Set.of("inventory.bamboo4","inventory.sticks_room2"),1),
            new ActionPlanner.Action(TAKE_BAMBOO,Set.of("storage.bamboo4.near","inventory.bamboo_room4"),Set.of("inventory.bamboo4"),Set.of("storage.bamboo4.near","inventory.bamboo_room4"),2),
            new ActionPlanner.Action(STICKS,Set.of("inventory.oak_planks2","inventory.sticks_room"),Set.of("inventory.stick2"),Set.of("inventory.oak_planks2","inventory.sticks_room"),1),
            new ActionPlanner.Action(PORTABLE_BREAD,
            Set.of("inventory.wheat3","inventory.bread_room","workbench.portable_site"),
            Set.of("inventory.bread","work.crafting.completed"),
            Set.of("inventory.wheat3","inventory.bread_room","workbench.portable_site"),2),
            new ActionPlanner.Action(CRAFT_BREAD,
            Set.of("inventory.wheat3","inventory.bread_room","workbench.access"),
            Set.of("inventory.bread","work.crafting.completed"),
            Set.of("inventory.wheat3","inventory.bread_room"),1),
            new ActionPlanner.Action(CRAFT_PICK,
            Set.of("inventory.iron3","inventory.stick2","inventory.pick_room","workbench.access"),
            Set.of("inventory.iron_pickaxe","work.crafting.completed"),
            Set.of("inventory.iron3","inventory.stick2","inventory.pick_room"),3),
            new ActionPlanner.Action(TAKE_WHEAT,Set.of("storage.wheat_recipe.near","inventory.wheat_recipe_room","inventory.bread_room"),
                Set.of("inventory.wheat3"),Set.of("storage.wheat_recipe.near","inventory.wheat_recipe_room"),2),
            new ActionPlanner.Action(TAKE_IRON,Set.of("storage.iron3.near","inventory.recipe_room3"),
                Set.of("inventory.iron3"),Set.of("storage.iron3.near","storage.iron3"),2),
            new ActionPlanner.Action(TAKE_STICKS,Set.of("storage.stick2.near","inventory.recipe_room3"),
                Set.of("inventory.stick2"),Set.of("storage.stick2.near","storage.stick2"),2),
            new ActionPlanner.Action(STOW,Set.of("storage.room_recipe_one_stack"),Set.of("inventory.recipe_room3","inventory.pick_room","work.storage.transferred"),Set.of("storage.room_recipe_one_stack"),2));
    }
    public static Set<String> observable(){
        return Set.of("refuge.rest.reachable","refuge.open.reachable","refuge.seal.reachable","refuge.cut.reachable","refuge.site.reachable","build.placement.reachable","farm.plant.reachable","farm.wheat.reachable","mining.wall.access","timber.target.reachable","mining.target.access","inventory.oak_log","inventory.oak_planks_room","inventory.oak_planks2","inventory.sticks_room","inventory.bamboo4","inventory.bamboo_room4","inventory.sticks_room2","storage.bamboo4.near","workbench.portable_site","inventory.wheat3","inventory.bread_room","inventory.bread","inventory.iron3","inventory.stick2","inventory.pick_room","inventory.iron_pickaxe","workbench.access","storage.iron3.near","storage.stick2.near","storage.wheat_recipe.near","inventory.wheat_recipe_room","inventory.recipe_room3","storage.room_recipe_one_stack");
    }
}
