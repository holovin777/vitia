package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.EnumMap;
import java.util.Map;

/** Physical furnace jobs and shallow surface mining. */
final class CookingBrain {
    private static final Material[] LOGS = {
        Material.OAK_LOG, Material.SPRUCE_LOG, Material.BIRCH_LOG, Material.JUNGLE_LOG,
        Material.ACACIA_LOG, Material.DARK_OAK_LOG, Material.MANGROVE_LOG,
        Material.CHERRY_LOG, Material.PALE_OAK_LOG
    };
    private static final Material[] PLANKS = {
        Material.OAK_PLANKS, Material.SPRUCE_PLANKS, Material.BIRCH_PLANKS, Material.JUNGLE_PLANKS,
        Material.ACACIA_PLANKS, Material.DARK_OAK_PLANKS, Material.MANGROVE_PLANKS,
        Material.CHERRY_PLANKS, Material.PALE_OAK_PLANKS
    };
    private static final Material[] PICKS = {
        Material.WOODEN_PICKAXE, Material.STONE_PICKAXE, Material.IRON_PICKAXE,
        Material.GOLDEN_PICKAXE, Material.DIAMOND_PICKAXE, Material.NETHERITE_PICKAXE
    };
    private String state="waiting for shelter";
    private Material cooking, fuel;
    private int progress, cooldown;
    private Location stone, deferred;
    private int deferTicks;
    private boolean miningIron;
    private static final Material[] ARMOR={Material.IRON_CHESTPLATE,Material.IRON_LEGGINGS,Material.IRON_HELMET,Material.IRON_BOOTS};
    private static final int[] ARMOR_COST={8,7,5,4};

    String describe() { return "Kitchen: "+state; }
    void reset() { interrupt(); stone=null; deferred=null; deferTicks=0; cooldown=0; state="waiting for shelter"; }
    void interrupt() { cooking=null; fuel=null; progress=0; }

    boolean tick(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork,
                 SurvivalNeeds needs,boolean shelter) {
        if(deferTicks>0 && --deferTicks==0) deferred=null;
        if(!shelter || (needs.food()<=6&&!nav.furnaceAvailable(bag))) { interrupt(); return false; }
        if(nav.furnacePending()){
            state="checking physical furnace";
            return nav.collectFurnace(body,bag);
        }
        if(cooldown>0) { cooldown--; return false; }
        if(!nav.installedFurnace()&&bag.has(Material.FURNACE)){
            state="installing physical furnace";return nav.furnaceAccess(body,bag)==1;
        }
        boolean readyToCook=nav.installedFurnace()&&hasRawFood(bag);
        if(!readyToCook&&!nav.installedWorkbench()&&!bag.has(Material.CRAFTING_TABLE)) {
            return recipe(body,nav,bag,woodwork,4,Map.of(),Material.CRAFTING_TABLE,1);
        }
        boolean pick=false;
        for(Material m:PICKS) if(bag.has(m)) { pick=true; break; }
        if(!readyToCook&&!pick) {
            int recovered=nav.restoreStoredTool(body,bag,Material.WOODEN_PICKAXE,false);if(recovered!=0)return recovered>0;
            if(bag.count(Material.STICK)<2)
                return recipe(body,nav,bag,woodwork,2,Map.of(),Material.STICK,4);
            return recipe(body,nav,bag,woodwork,3,Map.of(Material.STICK,2),Material.WOODEN_PICKAXE,1);
        }
        if(!nav.installedFurnace()) {
            if(bag.count(Material.COBBLESTONE)<8) return mine(body,nav,bag,false);
            return craft(body,nav,bag,Map.of(Material.COBBLESTONE,8),Material.FURNACE,1);
        }
        // A stone-tier pickaxe is required before iron mining; never mine ore with wood.
        if(!readyToCook&&ironPick(bag)==null && needs.food()>12){
            int recovered=nav.restoreStoredTool(body,bag,Material.STONE_PICKAXE,false);if(recovered!=0)return recovered>0;
            if(bag.count(Material.STICK)<2)
                return recipe(body,nav,bag,woodwork,2,Map.of(),Material.STICK,4);
            if(bag.count(Material.COBBLESTONE)<3)return mine(body,nav,bag,false);
            return craft(body,nav,bag,Map.of(Material.COBBLESTONE,3,Material.STICK,2),Material.STONE_PICKAXE,1);
        }
        Material raw=null;
        for(Material m:new Material[]{Material.COD,Material.SALMON,Material.BEEF,Material.PORKCHOP,
                Material.CHICKEN,Material.MUTTON}) if(bag.count(m)>0) { raw=m; break; }
        if(raw==null) {
            if(needs.food()>12 && bag.foodReserve()>=4 && ironPick(bag)!=null)
                return smith(body,nav,bag,woodwork);
            interrupt(); state="furnace ready; waiting for food or supplies"; cooldown=15; return false;
        }
        Material availableFuel=null;
        for(Material p:PLANKS) if(bag.count(p)>0) { availableFuel=p; break; }
        if(availableFuel==null) {
            interrupt();
            return supplies(body,nav,bag,woodwork);
        }
        state="bringing food to physical furnace";
        return nav.smelt(body,bag,raw,availableFuel,SurvivalNeeds.cookedVersion(raw));
    }

    private boolean recipe(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork,
                           int amount,Map<Material,Integer> extras,Material output,int count) {
        Map<Material,Integer> ingredients=new EnumMap<>(Material.class);
        ingredients.putAll(extras);
        for(Material p:PLANKS) {
            int n=Math.min(amount,bag.count(p));
            if(n>0) ingredients.put(p,n);
            amount-=n;
            if(amount==0) break;
        }
        if(amount>0) return supplies(body,nav,bag,woodwork);
        return craft(body,nav,bag,ingredients,output,count);
    }

    private boolean craft(Mannequin body,WanderController nav,Backpack bag,Map<Material,Integer> ingredients,
                          Material output,int count) {
        if(CraftingBrain.needsTable(output)){
            int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
        }
        boolean ok=bag.craft(ingredients,new ItemStack(output,count));
        state=ok?"crafted "+output.name():"crafting storage unavailable";
        nav.setWorkState(state); cooldown=20;
        return ok;
    }

    // Share existing resource gathering with the workshop rather than
    // introducing a separate inventory or a second mining controller.
    boolean gatherWorkshopWood(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork){
        if(cooldown>0){cooldown--;return false;}
        return supplies(body,nav,bag,woodwork);
    }
    boolean gatherWorkshopStone(Mannequin body,WanderController nav,Backpack bag){
        if(deferTicks>0&&--deferTicks==0)deferred=null;
        if(cooldown>0){cooldown--;return false;}
        return mine(body,nav,bag,false);
    }

    private boolean supplies(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork) {
        for(int i=0;i<LOGS.length;i++) if(bag.count(LOGS[i])>0)
            return craft(body,nav,bag,Map.of(LOGS[i],1),PLANKS[i],4);
        state="collecting wood for tools or fuel";
        if(woodwork.count()==0) {
            Location here=body.getLocation(); World w=here.getWorld();
            Block best=null; double distance=Double.POSITIVE_INFINITY;
            for(int dx=-6;dx<=6;dx++) for(int dz=-6;dz<=6;dz++) {
                int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
                if(!w.isChunkLoaded(x>>4,z>>4)) continue;
                for(int dy=0;dy<=3;dy++) {
                    int y=here.getBlockY()+dy;
                    if(y>=w.getMaxHeight()) continue;
                    Block b=w.getBlockAt(x,y,z);
                    boolean log=false; for(Material m:LOGS) if(b.getType()==m) { log=true; break; }
                    if(!log || woodwork.isDeferred(b) || nav.targetDeferred(b.getLocation(),true)) continue;
                    double d=here.distanceSquared(b.getLocation().add(.5,.5,.5));
                    if(d<distance) { best=b; distance=d; }
                }
            }
            if(best!=null) woodwork.mark(best,nav);
            else nav.queueRememberedWood(here,woodwork);
        }
        if(woodwork.tick(body,nav,bag)) return true;
        cooldown=20; return false;
    }

    private static boolean hasRawFood(Backpack bag){
        for(Material m:new Material[]{Material.COD,Material.SALMON,Material.BEEF,Material.PORKCHOP,Material.CHICKEN,Material.MUTTON})
            if(bag.count(m)>0)return true;
        return false;
    }

    private static Material ironPick(Backpack bag){
        for(Material m:new Material[]{Material.NETHERITE_PICKAXE,Material.DIAMOND_PICKAXE,Material.IRON_PICKAXE,Material.STONE_PICKAXE})
            if(bag.has(m))return m;
        return null;
    }
    private static Material anyPick(Backpack bag){
        Material pick=ironPick(bag);
        if(pick!=null)return pick;
        for(Material m:PICKS)if(bag.has(m))return m;
        return null;
    }

    private boolean smith(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork){
        // Make a stone sword first, then iron tools and armor.
        if(!bag.has(Material.IRON_SWORD)&&!bag.has(Material.STONE_SWORD)){
            if(bag.count(Material.STICK)<1)return recipe(body,nav,bag,woodwork,2,Map.of(),Material.STICK,4);
            if(bag.count(Material.COBBLESTONE)<2)return mine(body,nav,bag,false);
            return craft(body,nav,bag,Map.of(Material.COBBLESTONE,2,Material.STICK,1),Material.STONE_SWORD,1);
        }
        Material wanted=null;int cost=0,sticks=0;
        if(!bag.has(Material.IRON_PICKAXE)&&!bag.has(Material.DIAMOND_PICKAXE)&&!bag.has(Material.NETHERITE_PICKAXE)){
            wanted=Material.IRON_PICKAXE;cost=3;sticks=2;
        }else if(!bag.has(Material.IRON_SWORD)){
            wanted=Material.IRON_SWORD;cost=2;sticks=1;
        }else if(!bag.has(Material.BUCKET)&&!bag.has(Material.WATER_BUCKET)
                &&(bag.count(Material.WHEAT_SEEDS)>0||bag.count(Material.CARROT)>0)){
            wanted=Material.BUCKET;cost=3;
        }else if(!bag.has(Material.SHEARS)){
            wanted=Material.SHEARS;cost=2;
        }else{
            for(int j=0;j<ARMOR.length;j++)if(!bag.has(ARMOR[j])){wanted=ARMOR[j];cost=ARMOR_COST[j];break;}
        }
        if(wanted==null){interrupt();state="iron equipment ready";cooldown=40;return false;}
        if(bag.count(Material.IRON_INGOT)>=cost){
            if(bag.count(Material.STICK)<sticks)return recipe(body,nav,bag,woodwork,2,Map.of(),Material.STICK,4);
            return craft(body,nav,bag,sticks==0?Map.of(Material.IRON_INGOT,cost):Map.of(Material.IRON_INGOT,cost,Material.STICK,sticks),wanted,1);
        }
        if(bag.count(Material.RAW_IRON)==0){
            if(cooking!=null)interrupt();
            return mine(body,nav,bag,true);
        }
        Material plank=null;
        for(Material p:PLANKS)if(bag.count(p)>0){plank=p;break;}
        if(plank==null){interrupt();return supplies(body,nav,bag,woodwork);}
        state="bringing iron ore to physical furnace";
        return nav.smelt(body,bag,Material.RAW_IRON,plank,Material.IRON_INGOT);
    }

    private boolean mine(Mannequin body,WanderController nav,Backpack bag,boolean iron) {
        Location here=body.getLocation(); World w=here.getWorld();
        if(miningIron!=iron){stone=null;progress=0;miningIron=iron;}
        Material pick=iron?ironPick(bag):anyPick(bag);
        if(pick==null)return false;
        if(stone==null || !validStone(stone,iron)) {
            stone=null; progress=0; double best=Double.POSITIVE_INFINITY;
            for(int dx=-6;dx<=6;dx++) for(int dz=-6;dz<=6;dz++) {
                int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
                if(!w.isChunkLoaded(x>>4,z>>4)) continue;
                for(int dy=0;dy<=2;dy++) {
                    int y=here.getBlockY()+dy;
                    if(y>=w.getMaxHeight()) continue;
                    Location candidate=new Location(w,x,y,z);
                    if(candidate.equals(deferred) || !validStone(candidate,iron)) continue;
                    double d=here.distanceSquared(candidate.clone().add(.5,.5,.5));
                    if(d<best) { best=d; stone=candidate; }
                }
            }
        }
        if(stone==null) { state=iron?"searching for exposed iron ore":"searching for exposed stone"; cooldown=30; return false; }
        Location center=stone.clone().add(.5,.5,.5);
        // Keep the mined block above or at feet level and never remove our support.
        if(stone.getBlockY()<here.getBlockY()) { postpone(); return false; }
        if(!visible(body.getEyeLocation(),stone)) {
            progress=0; state=iron?"walking to iron ore":"walking to stone";
            if(nav.approachWood(body,center)) { nav.setWorkState(state); return true; }
            postpone(); return false;
        }
        Vector facing=center.toVector().subtract(body.getEyeLocation().toVector());
        if(facing.lengthSquared()>.001) {
            Location look=here.clone().setDirection(facing); body.setRotation(look.getYaw(),look.getPitch());
        }
        state=iron?"mining iron ore":"mining stone"; nav.setWorkState(state);
        if(progress%8==0)body.swingMainHand();
        int duration=pick==Material.WOODEN_PICKAXE?40:pick==Material.STONE_PICKAXE?25:18;
        if(++progress<(iron?duration+10:duration)) return true;
        for(var entity:body.getNearbyEntities(4,4,4)) {
            Location feet=entity.getLocation();
            if(entity instanceof LivingEntity && feet.getBlockX()==stone.getBlockX()
                    && feet.getBlockZ()==stone.getBlockZ() && Math.abs(feet.getY()-stone.getBlockY()-1)<.25) {
                postpone(); return false;
            }
        }
        if(!validStone(stone,iron)){postpone();return false;}
        var drops=stone.getBlock().getDrops(bag.tool(pick));
        if(drops.size()!=1 || !bag.useTool(pick,drops.iterator().next())) {
            postpone(); return false;
        }
        stone.getBlock().setType(Material.AIR,false);body.swingMainHand();
        stone=null; progress=0; cooldown=10;
        state=iron?"collected raw iron":"collected cobblestone"; nav.setWorkState(state); return true;
    }

    private void postpone() {
        deferred=stone; deferTicks=150; stone=null; progress=0; cooldown=15;
    }

    private static boolean validStone(Location loc,boolean iron) {
        World w=loc.getWorld(); int x=loc.getBlockX(),y=loc.getBlockY(),z=loc.getBlockZ();
        if(!w.isChunkLoaded(x>>4,z>>4) || y<=w.getMinHeight() || y+1>=w.getMaxHeight()
                || !w.getWorldBorder().isInside(loc.clone().add(.5,.5,.5))) return false;
        Material m=loc.getBlock().getType();
        if(iron ? (m!=Material.IRON_ORE && m!=Material.DEEPSLATE_IRON_ORE) : m!=Material.STONE) return false;
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
            int a=x+d[0],b=z+d[1];
            if(w.isChunkLoaded(a>>4,b>>4) && w.getBlockAt(a,y,b).getType().isAir()) return true;
        }
        return false;
    }

    private static boolean visible(Location eye,Location point) {
        World w=eye.getWorld();
        Vector delta=point.clone().add(.5,.5,.5).toVector().subtract(eye.toVector());
        double distance=delta.length();
        if(distance<.01 || distance>2.65) return false;
        for(int x=Math.min(eye.getBlockX(),point.getBlockX())>>4;x<=Math.max(eye.getBlockX(),point.getBlockX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),point.getBlockZ())>>4;z<=Math.max(eye.getBlockZ(),point.getBlockZ())>>4;z++)
                if(!w.isChunkLoaded(x,z)) return false;
        var hit=w.rayTraceBlocks(eye,delta.normalize(),distance,FluidCollisionMode.NEVER,true);
        return hit!=null && hit.getHitBlock()!=null && hit.getHitBlock().getLocation().equals(point);
    }
}
