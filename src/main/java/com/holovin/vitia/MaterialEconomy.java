package com.holovin.vitia;

import org.bukkit.Material;
import java.util.List;

/** Solid, non-falling stone substitutes; never sand, valuables or furniture. */
final class MaterialEconomy {
    static final List<Material> STONE=List.of(Material.COBBLED_DEEPSLATE,Material.COBBLESTONE,
            Material.STONE,Material.ANDESITE,Material.DIORITE,Material.GRANITE,
            Material.DEEPSLATE,Material.TUFF,Material.SANDSTONE,Material.RED_SANDSTONE,
            Material.STONE_BRICKS,Material.BRICKS);
    static boolean stone(Material m){return STONE.contains(m);}
    static int supportCount(Backpack bag){return STONE.stream().mapToInt(bag::count).sum();}
    static Material support(Backpack bag,int reserve){
        if(supportCount(bag)<=reserve)return null;
        return STONE.stream().filter(m->bag.count(m)>0).findFirst().orElse(null);
    }
    static boolean canSpend(int total,int spend,int reserve){return spend>0&&total-spend>=reserve;}
}
