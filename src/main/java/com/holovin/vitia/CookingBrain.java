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

/** Resource-backed virtual furnace and shallow surface mining. */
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

    String describe() { return "Kitchen: "+state; }
    void reset() { interrupt(); stone=null; deferred=null; deferTicks=0; cooldown=0; state="waiting for shelter"; }
    void interrupt() { cooking=null; fuel=null; progress=0; }

    boolean tick(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork,
                 SurvivalNeeds needs,boolean shelter) {
        if(deferTicks>0 && --deferTicks==0) deferred=null;
        if(!shelter || needs.food()<=6) { interrupt(); return false; }
        if(cooldown>0) { cooldown--; return false; }
        if(!bag.has(Material.CRAFTING_TABLE)) {
            return recipe(body,nav,bag,woodwork,4,Map.of(),Material.CRAFTING_TABLE,1);
        }
        boolean pick=false;
        for(Material m:PICKS) if(bag.has(m)) { pick=true; break; }
        if(!pick) {
            if(bag.count(Material.STICK)<2)
                return recipe(body,nav,bag,woodwork,2,Map.of(),Material.STICK,4);
            return recipe(body,nav,bag,woodwork,3,Map.of(Material.STICK,2),Material.WOODEN_PICKAXE,1);
        }
        if(!bag.has(Material.FURNACE)) {
            if(bag.count(Material.COBBLESTONE)<8) return mine(body,nav,bag);
            return craft(nav,bag,Map.of(Material.COBBLESTONE,8),Material.FURNACE,1);
        }
        if(bag.has(Material.WOODEN_PICKAXE) && !bag.has(Material.STONE_PICKAXE)
                && !bag.has(Material.IRON_PICKAXE) && !bag.has(Material.DIAMOND_PICKAXE)
                && !bag.has(Material.NETHERITE_PICKAXE)) {
            if(bag.count(Material.COBBLESTONE)>=3 && bag.count(Material.STICK)>=2)
                return craft(nav,bag,Map.of(Material.COBBLESTONE,3,Material.STICK,2),Material.STONE_PICKAXE,1);
        }
        Material raw=null;
        for(Material m:new Material[]{Material.COD,Material.SALMON,Material.BEEF,Material.PORKCHOP,
                Material.CHICKEN,Material.MUTTON}) if(bag.count(m)>0) { raw=m; break; }
        if(raw==null) { interrupt(); state="furnace ready; waiting for raw food"; cooldown=15; return false; }
        Material availableFuel=null;
        for(Material p:PLANKS) if(bag.count(p)>0) { availableFuel=p; break; }
        if(availableFuel==null) {
            interrupt();
            return supplies(body,nav,bag,woodwork);
        }
        if(cooking!=raw || fuel!=availableFuel) { cooking=raw; fuel=availableFuel; progress=0; }
        state="cooking "+raw.name();
        nav.setWorkState(state);
        if(++progress<100) return true;
        Material cooked=SurvivalNeeds.cookedVersion(raw);
        boolean ok=bag.craft(Map.of(raw,1,fuel,1),new ItemStack(cooked,1));
        interrupt();
        state=ok?"cooked "+cooked.name():"cooking storage unavailable";
        nav.setWorkState(state); cooldown=15;
        return true;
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
        return craft(nav,bag,ingredients,output,count);
    }

    private boolean craft(WanderController nav,Backpack bag,Map<Material,Integer> ingredients,
                          Material output,int count) {
        boolean ok=bag.craft(ingredients,new ItemStack(output,count));
        state=ok?"crafted "+output.name():"crafting storage unavailable";
        nav.setWorkState(state); cooldown=20;
        return ok;
    }

    private boolean supplies(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork) {
        for(int i=0;i<LOGS.length;i++) if(bag.count(LOGS[i])>0)
            return craft(nav,bag,Map.of(LOGS[i],1),PLANKS[i],4);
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
                    if(!log || woodwork.isDeferred(b)) continue;
                    double d=here.distanceSquared(b.getLocation().add(.5,.5,.5));
                    if(d<distance) { best=b; distance=d; }
                }
            }
            if(best!=null) woodwork.mark(best,nav);
        }
        if(woodwork.tick(body,nav,bag)) return true;
        cooldown=20; return false;
    }

    private boolean mine(Mannequin body,WanderController nav,Backpack bag) {
        Location here=body.getLocation(); World w=here.getWorld();
        if(stone==null || !validStone(stone)) {
            stone=null; progress=0; double best=Double.POSITIVE_INFINITY;
            for(int dx=-6;dx<=6;dx++) for(int dz=-6;dz<=6;dz++) {
                int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
                if(!w.isChunkLoaded(x>>4,z>>4)) continue;
                for(int dy=0;dy<=2;dy++) {
                    int y=here.getBlockY()+dy;
                    if(y>=w.getMaxHeight()) continue;
                    Location candidate=new Location(w,x,y,z);
                    if(candidate.equals(deferred) || !validStone(candidate)) continue;
                    double d=here.distanceSquared(candidate.clone().add(.5,.5,.5));
                    if(d<best) { best=d; stone=candidate; }
                }
            }
        }
        if(stone==null) { state="searching for exposed stone"; cooldown=30; return false; }
        Location center=stone.clone().add(.5,.5,.5);
        // Keep the mined block above or at feet level and never remove our support.
        if(stone.getBlockY()<here.getBlockY()) { postpone(); return false; }
        if(!visible(body.getEyeLocation(),stone)) {
            progress=0; state="walking to stone";
            if(nav.approachWood(body,center)) { nav.setWorkState(state); return true; }
            postpone(); return false;
        }
        Vector facing=center.toVector().subtract(body.getEyeLocation().toVector());
        if(facing.lengthSquared()>.001) {
            Location look=here.clone().setDirection(facing); body.setRotation(look.getYaw(),look.getPitch());
        }
        state="mining stone"; nav.setWorkState(state);
        if(++progress<25) return true;
        for(var entity:body.getNearbyEntities(4,4,4)) {
            Location feet=entity.getLocation();
            if(entity instanceof LivingEntity && feet.getBlockX()==stone.getBlockX()
                    && feet.getBlockZ()==stone.getBlockZ() && Math.abs(feet.getY()-stone.getBlockY()-1)<.25) {
                postpone(); return false;
            }
        }
        if(!validStone(stone) || !bag.add(new ItemStack(Material.COBBLESTONE,1))) {
            postpone(); return false;
        }
        stone.getBlock().setType(Material.AIR,false);
        stone=null; progress=0; cooldown=10;
        state="collected cobblestone"; nav.setWorkState(state); return true;
    }

    private void postpone() {
        deferred=stone; deferTicks=150; stone=null; progress=0; cooldown=15;
    }

    private static boolean validStone(Location loc) {
        World w=loc.getWorld(); int x=loc.getBlockX(),y=loc.getBlockY(),z=loc.getBlockZ();
        if(!w.isChunkLoaded(x>>4,z>>4) || y<=w.getMinHeight() || y+1>=w.getMaxHeight()
                || !w.getWorldBorder().isInside(loc.clone().add(.5,.5,.5))) return false;
        Material m=loc.getBlock().getType();
        if(m!=Material.STONE && m!=Material.COBBLESTONE) return false;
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
