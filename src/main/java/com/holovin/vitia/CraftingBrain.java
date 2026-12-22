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
    private int toolsMade,stoneMade,ironMade,diamondMade,armorMade;
    private static final Material[] ARMOR={Material.IRON_CHESTPLATE,Material.IRON_LEGGINGS,Material.IRON_HELMET,Material.IRON_BOOTS};
    private static final int[] ARMOR_COST={8,7,5,4};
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
    private int directedProducts;
    int directedProducts(){return directedProducts;}
    boolean directedOpportunity(WanderController nav,Backpack bag){
        if(!enabled||!nav.installedWorkbench())return false;
        int iron=bag.count(Material.IRON_INGOT)+nav.storedSupply(Material.IRON_INGOT);
        int stone=bag.count(Material.COBBLESTONE)+nav.storedSupply(Material.COBBLESTONE);
        Material shovel=bestTool(bag,"SHOVEL");ItemStack worn=shovel==null?null:bag.tool(shovel);
        if(stone>0&&worn!=null&&worn.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable d&&shovel.getMaxDurability()-d.getDamage()<=10)return true;
        if(!bag.has(Material.SHIELD)&&iron>0)return true;
        if(level(bestTool(bag,"PICKAXE"))>=3&&level(bestTool(bag,"SWORD"))>=3)
            for(int i=0;i<ARMOR.length;i++)if(!DefensePolicy.hasIronOrBetter(ARMOR[i],bag::has)&&iron>=ARMOR_COST[i])return true;
        return wants(bag)&&(iron>=2||stone>=1||IslandBuilder.plankCount(bag)>=2);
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
        return out+" | Crafted tools: "+toolsMade+" (stone "+stoneMade+", iron "+ironMade+", diamond "+diamondMade+") | Armor crafted: "+armorMade+" | "+progressState;
    }

    // Spend diamonds first on a durable mining pick, then on a sword if
    // sufficient diamonds remain. Never collect valuables without a recipe.
    boolean protectionProject(Mannequin body,WanderController nav,Backpack bag,boolean indoorOnly){
        if(!enabled||indoorOnly&&!nav.installedWorkbench())return false;
        int iron=bag.count(Material.IRON_INGOT)+(indoorOnly?0:nav.storedSupply(Material.IRON_INGOT));
        if(!bag.has(Material.SHIELD)&&iron>=1){
            if(bag.count(Material.IRON_INGOT)<1)return !indoorOnly&&nav.fetchSupply(body,bag,Material.IRON_INGOT,1);
            if(IslandBuilder.plankCount(bag)<6){
                if(makePlanks(nav,bag))return true;
                return !indoorOnly&&nav.fetchBoards(body,bag,6);
            }
            int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
            if(withPlanks(nav,bag,6,Map.of(Material.IRON_INGOT,1),Material.SHIELD,1)){progressState="crafted shield from owned supplies";body.swingMainHand();return true;}
        }
        // Missing armor is useful now; do not reserve three extra ingots
        // when a durable pick and sword are already owned.
        if(level(bestTool(bag,"PICKAXE"))<3||level(bestTool(bag,"SWORD"))<3)return false;
        for(int i=0;i<ARMOR.length;i++){
            if(DefensePolicy.hasIronOrBetter(ARMOR[i],bag::has)||iron<ARMOR_COST[i])continue;
            if(bag.count(Material.IRON_INGOT)<ARMOR_COST[i])return !indoorOnly&&nav.fetchSupply(body,bag,Material.IRON_INGOT,ARMOR_COST[i]);
            int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
            if(make(nav,bag,Map.of(Material.IRON_INGOT,ARMOR_COST[i]),ARMOR[i],1)){armorMade++;progressState="crafted protective armor";body.swingMainHand();return true;}
        }
        return false;
    }
    boolean renewShovel(Mannequin body,WanderController nav,Backpack bag){
        if(!enabled)return false;
        Material old=bestTool(bag,"SHOVEL");ItemStack worn=old==null?null:bag.tool(old);
        if(worn==null||!(worn.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable damage)||old.getMaxDurability()-damage.getDamage()>10)return false;
        if(bag.count(Material.COBBLESTONE)<1){if(nav.storedSupply(Material.COBBLESTONE)>0)return nav.fetchSupply(body,bag,Material.COBBLESTONE,1);return false;}
        if(bag.count(Material.STICK)<2){if(nav.fetchSupply(body,bag,Material.STICK,2))return true;return withPlanks(nav,bag,2,Map.of(),Material.STICK,4);}
        int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
        if(!bag.replaceWornTool(old,Map.of(Material.COBBLESTONE,1,Material.STICK,2),Material.STONE_SHOVEL,10))return false;
        directedProducts++;toolsMade++;stoneMade++;progressState="renewed worn shovel from real materials";nav.setWorkState(progressState);body.swingMainHand();return true;
    }
    boolean equipmentProject(Mannequin body,WanderController nav,Backpack bag){
        if(!enabled)return false;
        if(protectionProject(body,nav,bag,false))return true;
        int diamonds=bag.count(Material.DIAMOND)+nav.storedSupply(Material.DIAMOND);
        Material output=null,input=null;int cost=0,sticks=0;
        int pick=level(bestTool(bag,"PICKAXE")),sword=level(bestTool(bag,"SWORD"));
        if(pick<4&&diamonds>=3){output=Material.DIAMOND_PICKAXE;input=Material.DIAMOND;cost=3;sticks=2;}
        else if(pick>=4&&sword<4&&diamonds>=2){output=Material.DIAMOND_SWORD;input=Material.DIAMOND;cost=2;sticks=1;}
        int iron=bag.count(Material.IRON_INGOT)+nav.storedSupply(Material.IRON_INGOT);
        if(output==null&&pick<3&&iron>=3){output=Material.IRON_PICKAXE;input=Material.IRON_INGOT;cost=3;sticks=2;}
        if(output==null&&sword<3&&iron>=2){output=Material.IRON_SWORD;input=Material.IRON_INGOT;cost=2;sticks=1;}
        if(output==null&&pick>=3&&sword>=3){
            for(int i=0;i<ARMOR.length;i++){
                if(DefensePolicy.hasIronOrBetter(ARMOR[i],bag::has)||iron<ARMOR_COST[i]+3)continue;
                output=ARMOR[i];input=Material.IRON_INGOT;cost=ARMOR_COST[i];break;
            }
        }
        if(output==null)return false;
        if(output.name().endsWith("_PICKAXE")||output.name().endsWith("_SWORD")){
            int recovered=nav.restoreStoredTool(body,bag,output,false);if(recovered!=0)return recovered>0;
        }
        if(bag.count(Material.STICK)<sticks){
            if(nav.fetchSupply(body,bag,Material.STICK,sticks))return true;
            if(IslandBuilder.plankCount(bag)<2&&nav.fetchBoards(body,bag,2))return true;
            return withPlanks(nav,bag,2,Map.of(),Material.STICK,4);
        }
        if(bag.count(input)<cost)return nav.fetchSupply(body,bag,input,cost);
        int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
        Map<Material,Integer> recipe=new EnumMap<>(Material.class);recipe.put(input,cost);
        if(sticks>0)recipe.put(Material.STICK,sticks);
        if(!make(nav,bag,recipe,output,1))return false;
        if(output.name().endsWith("_PICKAXE")||output.name().endsWith("_SWORD")){
            toolsMade++;if(input==Material.DIAMOND)diamondMade++;else ironMade++;
        }else armorMade++;
        progressState="made "+output.name()+" from owned stock";body.swingMainHand();return true;
    }

    boolean tick(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork,CookingBrain cooking){
        if(!enabled)return false;
        if(equipmentProject(body,nav,bag))return true;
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
            // Missing tools remain essential; replacing a working tool with
            // a higher tier must not consume the last light/rescue sticks.
            if(nav.installedWorkbench()&&bestTool(bag,TOOLS[i])!=null&&!nav.optionalFuelWork(bag))continue;
            int recovered=nav.restoreStoredTool(body,bag,output,false);
            if(recovered>0){progressState="reusing stored "+TOOLS[i];return true;}
            if(recovered<0)continue;
            int cost=COST[i],sticks=TOOLS[i].equals("SWORD")?1:2;
            if(bag.count(Material.STICK)<sticks){
                if(nav.fetchSupply(body,bag,Material.STICK,sticks))return true;
                if(IslandBuilder.plankCount(bag)<2&&nav.fetchBoards(body,bag,2))return true;
                progressState="preparing sticks for "+output.name();
                if(bag.count(Material.BAMBOO)>=4)return make(nav,bag,Map.of(Material.BAMBOO,4),Material.STICK,2);
                if(withPlanks(nav,bag,2,Map.of(),Material.STICK,4))return true;
                return cooking.gatherWorkshopWood(body,nav,bag,woodwork);
            }
            boolean wooden=output.name().startsWith("WOODEN_");
            if(wooden&&IslandBuilder.plankCount(bag)<cost){
                if(nav.fetchBoards(body,bag,cost))return true;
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
            int recovered=nav.restoreStoredTool(body,bag,Material.valueOf("STONE_"+TOOLS[i]),false);
            if(recovered>0)return true;if(recovered<0)continue;
            progressState="gathering stone for "+TOOLS[i];
            if(nav.fetchSupply(body,bag,Material.COBBLESTONE,COST[i]))return true;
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
        directedProducts+=amount;lastAction=output.name()+" x"+amount;nav.setWorkState("crafted "+output.name());return true;
    }
    static boolean needsTable(Material output){
        String n=output.name();
        return !n.endsWith("_PLANKS")&&output!=Material.STICK&&output!=Material.CRAFTING_TABLE;
    }
}
