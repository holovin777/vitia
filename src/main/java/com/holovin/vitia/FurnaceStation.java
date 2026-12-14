package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Furnace;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * An actual vanilla furnace. The block entity, not a second NPC timer,
 * holds the inputs, output and progress. Only our marked station is used.
 */
final class FurnaceStation {
    private static final NamespacedKey OWNER=new NamespacedKey("vitia","home_furnace");
    private static final NamespacedKey JOB=new NamespacedKey("vitia","furnace_job");
    // Exterior side walls: leave the north-facing entrance and interior clear.
    private static final int[][] SLOTS={{3,0},{3,1},{-2,0},{-2,1}};
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private String state="waiting for furnace";
    private int submitted,collected;
    private static boolean empty(ItemStack s){return s==null||s.getType().isAir()||s.getAmount()==0;}
    private static boolean exact(ItemStack s,Material m){return !empty(s)&&s.getType()==m&&s.getAmount()==1&&!s.hasItemMeta();}
    private static boolean exactFuel(ItemStack item,Material type){return exact(item,type)||(type==Material.BAMBOO||type==Material.STICK)&&!empty(item)&&item.getType()==type&&!item.hasItemMeta()&&item.getAmount()<=SupplyPolicy.furnaceFuelUnits(type.name())||!empty(item)&&item.getType()==type&&type.name().startsWith("WOODEN_")&&StorageBrain.ordinaryCheapTool(item);}
    private static boolean loaded(Location p){return p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4);}
    private static Location slot(Location home,int[] offset){return home.clone().add(offset[0],0,offset[1]);}
    private static Furnace find(Location home){
        if(home==null)return null;
        for(int[] offset:SLOTS){
            Location p=slot(home,offset);
            if(!loaded(p)||p.getBlock().getType()!=Material.FURNACE)continue;
            if(p.getBlock().getState() instanceof Furnace f&&f.getPersistentDataContainer().has(OWNER,PersistentDataType.BYTE))return f;
        }
        return null;
    }
    static boolean installed(Location home){return find(home)!=null;}
    boolean pending(Location home){
        Furnace f=find(home);
        return f!=null&&f.getPersistentDataContainer().has(JOB,PersistentDataType.STRING);
    }
    String describe(Location home){
        Furnace f=find(home);
        if(f==null)return "Furnace: not installed or unloaded | "+state;
        var inv=f.getSnapshotInventory();
        return "Furnace: "+f.getX()+","+f.getY()+","+f.getZ()+" | "+(state.equals("waiting for furnace")?"registered; idle":state)
                +" | Input: "+item(inv.getSmelting())+" | Fuel: "+item(inv.getFuel())+" | Output: "+item(inv.getResult())
                +" | Cook ticks: "+f.getCookTime()+"/"+f.getCookTimeTotal()
                +" | Submitted/collected: "+submitted+"/"+collected;
    }
    private static String item(ItemStack s){return empty(s)?"none":s.getType().name()+" x"+s.getAmount();}
    private static boolean visible(Location eye,Block block){
        World w=eye.getWorld();
        if(!w.equals(block.getWorld()))return false;
        Vector delta=block.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        for(int x=Math.min(eye.getBlockX(),block.getX())>>4;x<=Math.max(eye.getBlockX(),block.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),block.getZ())>>4;z<=Math.max(eye.getBlockZ(),block.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit==null||hit.getHitBlock()!=null&&hit.getHitBlock().equals(block);
    }
    private static Location standFor(Mannequin body,WanderController nav,Block block){
        Location here=body.getLocation();World w=block.getWorld();Location best=null;
        if(!here.getWorld().equals(w))return null;
        double score=Double.POSITIVE_INFINITY;
        for(int[] d:SIDES)for(int dy=-1;dy<=1;dy++){
            Location p=new Location(w,block.getX()+d[0]+.5,block.getY()+dy,block.getZ()+d[1]+.5);
            double distance=here.distanceSquared(p);
            if(distance>=score||!nav.repairStandSafe(p,block)||nav.timberDistance(here,p)==Integer.MAX_VALUE||nav.targetDeferred(p,false)
                    ||!visible(p.clone().add(0,1.62,0),block))continue;
            best=p;score=distance;
        }
        return best;
    }
    // 0 unavailable, 1 travelling/installing, 2 at an installed station.
    int access(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(home==null||!home.getWorld().equals(body.getWorld()))return 0;
        Furnace f=find(home);
        if(f!=null){
            Location stand=standFor(body,nav,f.getBlock());
            if(stand==null){state="no reachable furnace work position";return 0;}
            if(body.getLocation().distanceSquared(stand)>.12){
                state="returning to furnace";
                if(nav.approachSupply(body,stand)){nav.setWorkState(state);return 1;}
                return 0;
            }
            if(!visible(body.getEyeLocation(),f.getBlock()))return 0;
            state="at furnace";return 2;
        }
        if(!bag.has(Material.FURNACE)){state="waiting for eight cobblestone and furnace recipe";return 0;}
        // Do not install a duplicate while an old station's chunk is unloaded.
        for(int[] offset:SLOTS)if(!loaded(slot(home,offset))){
            state="returning to unloaded furnace area";
            if(nav.approach(body,home)){nav.setWorkState(state);return 1;}
            return 0;
        }
        Block best=null;Location work=null;double score=Double.POSITIVE_INFINITY;
        for(int[] offset:SLOTS){
            Location p=slot(home,offset);Block block=p.getBlock();
            if(!block.getType().isAir()||!nav.canStand(p)||!p.getWorld().getWorldBorder().isInside(p))continue;
            Location stand=standFor(body,nav,block);
            if(stand==null)continue;
            double distance=body.getLocation().distanceSquared(stand);
            if(distance<score){score=distance;best=block;work=stand;}
        }
        if(best==null){state="no safe exterior furnace slot";return 0;}
        if(body.getLocation().distanceSquared(work)>.12){
            state="walking to install furnace";
            if(nav.approach(body,work)){nav.setWorkState(state);return 1;}
            return 0;
        }
        if(!best.getType().isAir()||!visible(body.getEyeLocation(),best))return 0;
        BoundingBox box=new BoundingBox(best.getX(),best.getY(),best.getZ(),best.getX()+1,best.getY()+1,best.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return 0;
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return 0;
        if(!bag.consumePlain(Material.FURNACE,1))return 0;
        best.setType(Material.FURNACE,false);
        if(best.getState() instanceof Furnace placed){
            placed.getPersistentDataContainer().set(OWNER,PersistentDataType.BYTE,(byte)1);
            if(!placed.update(false,false)){state="placed furnace could not be marked";return 0;}
        }else{state="placed block is not furnace";return 0;}
        body.swingMainHand();state="installed physical furnace";nav.setWorkState(state);return 1;
    }
    // Move one raw item and one fuel item into an empty marked furnace.
    // The native furnace cooks while other NPC jobs continue.
    boolean submit(Mannequin body,WanderController nav,Backpack bag,Location home,
                   Material raw,Material fuel,Material output){
        return submitExact(body,nav,bag,home,raw,new ItemStack(fuel,SupplyPolicy.furnaceFuelUnits(fuel.name())),output,false);
    }
    boolean submitRecycled(Mannequin body,WanderController nav,Backpack bag,Location home,Material raw,ItemStack fuel,Material output){
        if(!StorageBrain.ordinaryCheapTool(fuel)||!fuel.getType().name().startsWith("WOODEN_"))return false;
        return submitExact(body,nav,bag,home,raw,fuel,output,true);
    }
    private boolean submitExact(Mannequin body,WanderController nav,Backpack bag,Location home,Material raw,ItemStack fuelItem,Material output,boolean recycled){
        Material fuel=fuelItem.getType();
        if(raw==fuel||bag.count(raw)<1||bag.snapshot().stream().filter(i->i.isSimilar(fuelItem)).mapToInt(ItemStack::getAmount).sum()<fuelItem.getAmount())return false;
        Furnace existing=find(home);
        if(existing!=null){
            var inv=existing.getSnapshotInventory();
            if(existing.getPersistentDataContainer().has(JOB,PersistentDataType.STRING)
                    ||!empty(inv.getSmelting())||!empty(inv.getFuel())||!empty(inv.getResult())){
                state="waiting for existing furnace contents";return false;
            }
        }
        int access=access(body,nav,bag,home);
        if(access!=2)return access==1;
        Furnace f=find(home);
        if(f==null)return false;
        var inv=f.getSnapshotInventory();
        if(!empty(inv.getSmelting())||!empty(inv.getFuel())||!empty(inv.getResult())
                ||f.getPersistentDataContainer().has(JOB,PersistentDataType.STRING))return false;
        if(!bag.consumeWithFuel(raw,fuelItem))return false;
        inv.setSmelting(new ItemStack(raw));
        inv.setFuel(fuelItem.clone());
        f.getPersistentDataContainer().set(JOB,PersistentDataType.STRING,raw.name()+","+fuel.name()+","+output.name());
        if(!f.update(false,false)){
            // Best-effort refund on a failed block-state commit.
            if(!bag.addAll(List.of(new ItemStack(raw),fuelItem.clone())))state="furnace write and refund failed";
            else state="furnace write failed; ingredients refunded";
            return false;
        }
        submitted++;body.swingMainHand();state="loaded "+raw.name();nav.setWorkState(state);return true;
    }

    boolean collect(Mannequin body,WanderController nav,Backpack bag,Location home){return collect(body,nav,bag,home,false);}
    boolean collectIndoor(Mannequin body,WanderController nav,Backpack bag,Location home){return collect(body,nav,bag,home,true);}
    private boolean collect(Mannequin body,WanderController nav,Backpack bag,Location home,boolean indoorOnly){
        Furnace f=find(home);
        if(f==null)return false;
        String job=f.getPersistentDataContainer().get(JOB,PersistentDataType.STRING);
        if(job==null)return false;
        String[] parts=job.split(",",-1);
        if(parts.length!=3){state="invalid furnace job marker";return false;}
        Material raw,fuel,output;
        try{raw=Material.valueOf(parts[0]);fuel=Material.valueOf(parts[1]);output=Material.valueOf(parts[2]);}
        catch(IllegalArgumentException ex){state="invalid furnace job material";return false;}
        var snapshot=f.getSnapshotInventory();
        if(empty(snapshot.getSmelting())&&empty(snapshot.getFuel())&&empty(snapshot.getResult())){
            f.getPersistentDataContainer().remove(JOB);f.update(false,false);
            state="previous contents removed externally";return false;
        }
        if(!empty(snapshot.getSmelting())&&!exact(snapshot.getSmelting(),raw)
                ||!empty(snapshot.getFuel())&&!exactFuel(snapshot.getFuel(),fuel)
                ||!empty(snapshot.getResult())&&!exact(snapshot.getResult(),output)){
            state="furnace contents changed externally; leaving untouched";return false;
        }
        if(!empty(snapshot.getSmelting())||!exact(snapshot.getResult(),output)){
            state="vanilla furnace processing";return false;
        }
        if(indoorOnly){if(!visible(body.getEyeLocation(),f.getBlock()))return false;}
        else{int access=access(body,nav,bag,home);if(access!=2)return access==1;}
        f=find(home);if(f==null)return false;
        var live=f.getInventory();
        if(!empty(live.getSmelting())||!exact(live.getResult(),output)
                ||!empty(live.getFuel())&&!exactFuel(live.getFuel(),fuel))return false;
        // Transfer only this job's expected output and any unspent fuel.
        // Synchronous main-thread operations; disk/world saves are not atomic.
        List<ItemStack> items=new ArrayList<>();
        items.add(live.getResult().clone());
        if(!empty(live.getFuel()))items.add(live.getFuel().clone());
        if(!bag.addAll(items)){state="backpack full; result left in furnace";return false;}
        live.setResult(null);live.setFuel(null);
        if(f.getBlock().getState() instanceof Furnace fresh){
            fresh.getPersistentDataContainer().remove(JOB);fresh.update(false,false);
        }
        collected++;body.swingMainHand();state="collected "+output.name();nav.setWorkState(state);return true;
    }
}
