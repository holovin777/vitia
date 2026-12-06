package com.holovin.vitia;

import org.bukkit.Material;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;

import java.util.EnumMap;
import java.util.Map;

/** Builds a permanent workbench and crafts useful tools from real supplies. */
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
    private static final String[] TOOLS={"PICKAXE","AXE","SHOVEL","HOE"};
    private static final String[] TIERS={"WOODEN","STONE","IRON","GOLDEN","DIAMOND","NETHERITE"};
    private static final int[] COST={3,3,1,2};
    private boolean enabled=true;
    private String lastAction="none";

    void setEnabled(boolean enabled){this.enabled=enabled;}
    String describe(){return "Auto-crafting: "+(enabled?"on":"off")+" | Last craft: "+lastAction;}
    boolean enabled(){return enabled;}
    private static boolean hasTool(Backpack bag,String tool){
        for(String tier:TIERS)if(bag.has(Material.valueOf(tier+"_"+tool)))return true;
        return false;
    }
    boolean wants(Backpack bag){
        if(!enabled)return false;
        for(String tool:TOOLS)if(!hasTool(bag,tool))return true;
        return false;
    }

    boolean tick(Mannequin body,WanderController nav,Backpack bag){
        if(!enabled)return false;
        if(!nav.installedWorkbench()){
            int access=nav.workshopAccess(body,bag);
            if(access!=2)return access==1;
        }
        for(int i=0;i<TOOLS.length;i++){
            if(hasTool(bag,TOOLS[i]))continue;
            int cost=COST[i];
            if(bag.count(Material.STICK)<2){
                if(bag.count(Material.BAMBOO)>=4)return make(nav,bag,Map.of(Material.BAMBOO,4),Material.STICK,2);
                return withPlanks(nav,bag,2,Map.of(),Material.STICK,4);
            }
            boolean stone=bag.count(Material.COBBLESTONE)>=cost;
            Material output=Material.valueOf((stone?"STONE_":"WOODEN_")+TOOLS[i]);
            if(!stone&&IslandBuilder.plankCount(bag)<cost)return makePlanks(nav,bag);
            int access=nav.workshopAccess(body,bag);
            if(access!=2)return access==1;
            return stone?make(nav,bag,Map.of(Material.COBBLESTONE,cost,Material.STICK,2),output,1)
                    :withPlanks(nav,bag,cost,Map.of(Material.STICK,2),output,1);
        }
        return false;
    }

    // Two-by-two inventory recipes do not need a placed workbench.
    static boolean prepareTable(Backpack bag){
        Map<Material,Integer> recipe=new EnumMap<>(Material.class);
        int missing=4;
        for(Material p:PLANKS){
            int used=Math.min(missing,bag.count(p));
            if(used>0)recipe.put(p,used);
            missing-=used;if(missing==0)break;
        }
        if(missing==0)return bag.craft(recipe,new ItemStack(Material.CRAFTING_TABLE));
        for(int i=0;i<WOODS.length;i++)if(bag.count(WOODS[i])>0)
            return bag.craft(Map.of(WOODS[i],1),new ItemStack(PLANKS[i],4));
        return false;
    }
    private boolean makePlanks(WanderController nav,Backpack bag){
        for(int i=0;i<WOODS.length;i++)if(bag.count(WOODS[i])>0)
            return make(nav,bag,Map.of(WOODS[i],1),PLANKS[i],4);
        return false;
    }
    private boolean withPlanks(WanderController nav,Backpack bag,int count,Map<Material,Integer> extras,Material output,int amount){
        Map<Material,Integer> recipe=new EnumMap<>(Material.class);recipe.putAll(extras);
        for(Material p:PLANKS){
            int used=Math.min(count,bag.count(p));
            if(used>0)recipe.put(p,used);
            count-=used;if(count==0)break;
        }
        return count==0?make(nav,bag,recipe,output,amount):makePlanks(nav,bag);
    }
    private boolean make(WanderController nav,Backpack bag,Map<Material,Integer> recipe,Material output,int amount){
        if(!bag.craft(recipe,new ItemStack(output,amount)))return false;
        lastAction=output.name()+" x"+amount;nav.setWorkState("crafted "+output.name());return true;
    }
    static boolean needsTable(Material output){
        String n=output.name();
        return !n.endsWith("_PLANKS")&&output!=Material.STICK&&output!=Material.CRAFTING_TABLE;
    }
}
