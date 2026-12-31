package com.holovin.vitia.runtime;

/** Scoped equipment preparation, not a permit to mine or explore on a low reserve. */
public final class PreparationAccess {
    private PreparationAccess(){}
    public static final String WINDOW="equipment.preparation.window";
    public static String fact(String world,String from,String to){return "private.route.preparation."+world+"."+from+"."+to;}
    public static boolean window(WorldModel world,long now){
        return world.truth(WINDOW,now)==WorldModel.Truth.PRESENT
            &&world.truth("body.health.ready",now)==WorldModel.Truth.PRESENT
            &&world.truth("body.food.ready",now)==WorldModel.Truth.PRESENT
            &&world.truth("world.daylight",now)==WorldModel.Truth.PRESENT
            &&NavigationPermission.weatherClear(world,now);
    }
    public static boolean edgeAllowed(WorldModel world,String w,String from,String to,long now){
        return window(world,now)&&world.truth(fact(w,from,to),now)==WorldModel.Truth.PRESENT
            &&world.truth("private.route.craft."+w+"."+from+"."+to,now)==WorldModel.Truth.PRESENT
            &&world.truth(ExpeditionSafety.POLICY,now)==WorldModel.Truth.PRESENT
            &&world.truth(ExpeditionSafety.fact(w,from,to),now)==WorldModel.Truth.PRESENT;
    }
    public static boolean missingIngredient(String skill,boolean worn,int iron,int sticks,int bamboo){
        if(!worn)return false;
        return switch(skill){
            case InventorySkills.TAKE_IRON -> iron<3;
            case InventorySkills.TAKE_STICKS -> sticks<2;
            case InventorySkills.TAKE_BAMBOO -> sticks<2&&bamboo<4;
            default -> false;
        };
    }
}
