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
    private static final String[] TOOLS={"PICKAXE","AXE","SWORD","SHOVEL","HOE"};
    private static final String[] TIERS={"NETHERITE","DIAMOND","IRON","STONE","GOLDEN","WOODEN"};
    private static final int[] COST={3,3,2,1,2};
    private int toolsMade,stoneMade,ironMade;
    private String progressState="waiting for materials";
    private boolean enabled=true;
    private String lastAction="none";

    void setEnabled(boolean enabled){this.enabled=enabled;}
    String describe(){return "Auto-crafting: "+(enabled?"on":"off")+" | Last craft: "+lastAction;}
    boolean enabled(){return enabled;}
    static Material bestTool(Backpack bag,String tool){
        for(String tier:TIERS){
            Material m=Material.valueOf(tier+"_"+tool);
            if(bag.has(m))return m;
        }
        return null;
    }
    private static int level(Material m){
        if(m==null)return 0;
        String n=m.name();
        if(n.startsWith("NETHERITE_"))return 5;
        if(n.startsWith("DIAMOND_"))return 4;
        if(n.startsWith("IRON_"))return 3;
        if(n.startsWith("STONE_"))return 2;
        return 1;
    }
    private Material desired(Backpack bag,int index){
        String tool=TOOLS[index];
        int current=level(bestTool(bag,tool)),cost=COST[index];
        // Reserve the first iron upgrade for the pickaxe; other tools can
        // use iron once an iron-tier pick already exists.
        if(current<3&&bag.count(Material.IRON_INGOT)>=cost&&
                (index==0||level(bestTool(bag,"PICKAXE"))>=3))return Material.valueOf("IRON_"+tool);
        if(current<2&&bag.count(Material.COBBLESTONE)>=cost)return Material.valueOf("STONE_"+tool);
        if(current==0)return Material.valueOf("WOODEN_"+tool);
        return null;
    }
    boolean wants(Backpack bag){
        if(!enabled)return false;
        for(int i=0;i<TOOLS.length;i++)
            if(desired(bag,i)!=null||level(bestTool(bag,TOOLS[i]))<2)return true;
        return false;
    }
    String equipmentDescription(Backpack bag){
        StringBuilder out=new StringBuilder("Tools: ");
        for(String tool:TOOLS){
            Material m=bestTool(bag,tool);
            if(m==null)out.append(tool).append("=none ");
            else{
                ItemStack stack=bag.tool(m);
                out.append(m.name());
                if(stack!=null&&stack.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable damage)
                    out.append("(").append(Math.max(0,m.getMaxDurability()-damage.getDamage())).append("/").append(m.getMaxDurability()).append(")");
                out.append(" ");
            }
        }
        return out+" | Crafted tools: "+toolsMade+" (stone "+stoneMade+", iron "+ironMade+") | "+progressState;
    }

    boolean tick(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork,CookingBrain cooking){
        if(!enabled)return false;
        if(!nav.installedWorkbench()){
            int access=nav.workshopAccess(body,bag);
            if(access!=2){
                if(access==1)return true;
                if(!bag.has(Material.CRAFTING_TABLE)&&IslandBuilder.plankCount(bag)<4){
                    progressState="gathering wood for workbench";
                    return cooking.gatherWorkshopWood(body,nav,bag,woodwork);
                }
                progressState="workbench unavailable";return false;
            }
        }
        for(int i=0;i<TOOLS.length;i++){
            Material output=desired(bag,i);
            if(output==null)continue;
            int cost=COST[i],sticks=TOOLS[i].equals("SWORD")?1:2;
            if(bag.count(Material.STICK)<sticks){
                progressState="preparing sticks for "+output.name();
                if(bag.count(Material.BAMBOO)>=4)return make(nav,bag,Map.of(Material.BAMBOO,4),Material.STICK,2);
                if(withPlanks(nav,bag,2,Map.of(),Material.STICK,4))return true;
                return cooking.gatherWorkshopWood(body,nav,bag,woodwork);
            }
            boolean wooden=output.name().startsWith("WOODEN_");
            if(wooden&&IslandBuilder.plankCount(bag)<cost){
                progressState="gathering wood for "+output.name();
                if(makePlanks(nav,bag))return true;
                return cooking.gatherWorkshopWood(body,nav,bag,woodwork);
            }
            int access=nav.workshopAccess(body,bag);
            if(access!=2){progressState="returning to table for "+output.name();return access==1;}
            boolean ok=wooden?withPlanks(nav,bag,cost,Map.of(Material.STICK,sticks),output,1):
                make(nav,bag,Map.of(output.name().startsWith("IRON_")?Material.IRON_INGOT:Material.COBBLESTONE,cost,Material.STICK,sticks),output,1);
            if(ok){toolsMade++;if(level(output)==2)stoneMade++;if(level(output)==3)ironMade++;progressState="made "+output.name();body.swingMainHand();}
            else progressState="recipe or backpack unavailable";
            return ok;
        }
        // Once the wooden kit exists, obtain real stone for the next
        // missing upgrade rather than treating a wooden tool as finished.
        for(int i=0;i<TOOLS.length;i++)if(level(bestTool(bag,TOOLS[i]))<2){
            progressState="gathering stone for "+TOOLS[i];
            return cooking.gatherWorkshopStone(body,nav,bag);
        }
        progressState="stone kit ready; waiting for iron";return false;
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
