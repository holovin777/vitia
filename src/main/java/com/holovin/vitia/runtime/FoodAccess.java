package com.holovin.vitia.runtime;

/** A food prerequisite may open an owned door in daylight, not authorize a blocked edge. */
public final class FoodAccess {
    private FoodAccess(){}
    public static final String CONSTRAINED="food.route.constrained", DOOR="food.door.reachable";
    public static boolean window(boolean daylight,boolean clearWeather,boolean need,boolean breadRoom,boolean ingredientRoom){
        return daylight&&clearWeather&&need&&breadRoom&&ingredientRoom;
    }
    public static boolean doorNeeded(boolean ingredients,boolean inside,boolean observedFood,boolean installedWorkshop){
        return ingredients?!inside&&installedWorkshop:inside&&observedFood;
    }
    public static boolean allowUndirectedSearch(WorldModel world,long now){
        return world.truth(CONSTRAINED,now)!=WorldModel.Truth.PRESENT
            &&world.truth("body.sheltered",now)!=WorldModel.Truth.PRESENT
            &&world.truth("inventory.wheat3",now)!=WorldModel.Truth.PRESENT;
    }
}
