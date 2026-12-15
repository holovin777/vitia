package com.holovin.vitia;

/** Conservative, deterministic preferences for freely dropped items. */
final class SocialPickupPolicy {
    static int limit(String name,int nutrition,int reserve,boolean alreadyOwned){
        if(nutrition>0)return reserve>=85?0:Math.min(16,(85-reserve+nutrition-1)/nutrition);
        if(name.endsWith("_PICKAXE")||name.endsWith("_SWORD")||name.endsWith("_AXE")
                ||name.endsWith("_SHOVEL")||name.endsWith("_HOE")||name.endsWith("_HELMET")
                ||name.endsWith("_CHESTPLATE")||name.endsWith("_LEGGINGS")||name.endsWith("_BOOTS")
                ||name.equals("SHIELD")||name.equals("BUCKET")||name.equals("FISHING_ROD")
                ||name.equals("CRAFTING_TABLE")||name.equals("FURNACE")||name.equals("CHEST"))
            return alreadyOwned?0:1;
        if(name.equals("DIAMOND")||name.equals("EMERALD")||name.equals("NETHERITE_INGOT"))return 64;
        if(name.equals("TORCH")||name.equals("COAL")||name.equals("CHARCOAL")||name.equals("IRON_INGOT")
                ||name.equals("RAW_IRON")||name.equals("COBBLESTONE")||name.equals("COBBLED_DEEPSLATE")
                ||name.endsWith("_LOG")||name.endsWith("_PLANKS"))return 64;
        if(name.equals("STICK")||name.equals("BAMBOO")||name.equals("STRING")||name.equals("DIRT")
                ||name.equals("WHEAT_SEEDS")||name.equals("WHEAT"))return 32;
        return 0;
    }
    static int desired(String name,int nutrition,int reserve,int carried,boolean owned,int offered,int slots){
        if(offered<=0)return 0;
        int target=limit(name,nutrition,reserve,owned);
        int n=nutrition>0?target:Math.max(0,target-carried);
        if(slots>=25&&!owned&&nutrition<=0&&!name.equals("DIAMOND")&&!name.equals("NETHERITE_INGOT"))return 0;
        return Math.min(offered,n);
    }
    static boolean discard(String name,int carried,int stack,int slots){
        return slots>=25&&stack>0&&switch(name){
            case "DIRT","WHEAT_SEEDS","BAMBOO" -> carried-stack>=32;
            default -> false;
        };
    }
}
