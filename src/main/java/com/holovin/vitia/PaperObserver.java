package com.holovin.vitia;

import com.holovin.vitia.runtime.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Mannequin;
import java.util.*;

/** Shadow-mode adapter. Call on the Paper thread; publish immutable snapshots off-thread. */
final class PaperObserver {
    private static final long VALID_MS=3000;
    private final String character;
    private final UUID session=UUID.randomUUID();
    private long revision;
    PaperObserver(String character) {
        if(character==null||character.isBlank())throw new IllegalArgumentException("character");
        this.character=character;
    }
    BridgeContract.Snapshot sample(Mannequin body,Backpack bag,SurvivalNeeds needs,WorldModel.Truth workbench,Set<String> stock,Set<String> obstacles) {
        if(!Bukkit.isPrimaryThread())throw new IllegalStateException("Paper thread required");
        long now=System.currentTimeMillis();
        var facts=new HashMap<String,WorldModel.Observation>();
        boolean alive=body!=null&&body.isValid()&&!body.isDead();
        put(facts,"body.alive",alive,now);
        if(alive){
            var world=body.getWorld();
            long time=world.getTime();
            put(facts,"world.daylight",time<12000||time>=23000,now);
            // Keep the legacy precipitation fact for older Core versions.
            put(facts,"world.storm",world.hasStorm(),now);
            put(facts,"world.thunder",world.isThundering(),now);
            put(facts,"body.health.ready",needs.health()>=16,now);
            put(facts,"body.food.ready",needs.food()>=16,now);
            put(facts,"inventory.food.reserve30",bag.foodReserve()>=30,now);
            put(facts,"inventory.food.reserve55",bag.foodReserve()>=55,now);
            put(facts,"inventory.torch6",bag.count(Material.TORCH)>5,now);
            put(facts,"inventory.free6",bag.usedSlots()<=21,now);
            put(facts,"inventory.wheat3",bag.count(Material.WHEAT)>=3,now);
            int missing=WheatWithdrawal.missing(bag.count(Material.WHEAT));
            put(facts,"inventory.wheat_recipe_room",missing>0&&bag.plainCapacity(Material.WHEAT)>=missing,now);
            put(facts,"inventory.bread_room",bag.plainCapacity(Material.BREAD)>0,now);
            put(facts,"inventory.bread",bag.count(Material.BREAD)>0,now);
            put(facts,"inventory.iron",bag.count(Material.IRON_INGOT)>0,now);
            put(facts,"inventory.stick",bag.count(Material.STICK)>0,now);
            put(facts,"inventory.iron3",bag.count(Material.IRON_INGOT)>=3,now);
            put(facts,"inventory.oak_log",bag.count(Material.OAK_LOG)>=1,now);
            put(facts,"inventory.oak_planks2",bag.count(Material.OAK_PLANKS)>=2,now);
            put(facts,"inventory.oak_planks_room",bag.plainCapacity(Material.OAK_PLANKS)>=4,now);
            put(facts,"inventory.sticks_room",bag.plainCapacity(Material.STICK)>=4,now);
            put(facts,"inventory.sticks_room2",bag.plainCapacity(Material.STICK)>=2,now);
            put(facts,"inventory.bamboo4",bag.count(Material.BAMBOO)>=4,now);
            put(facts,"inventory.bamboo_room4",bag.plainCapacity(Material.BAMBOO)>=4,now);
            put(facts,"inventory.stick2",bag.count(Material.STICK)>=2,now);
            put(facts,"inventory.recipe_room3",bag.usedSlots()<=24,now);
            put(facts,"inventory.pick_room",bag.plainCapacity(Material.IRON_PICKAXE)>0,now);
            put(facts,"inventory.iron_pickaxe",bag.has(Material.IRON_PICKAXE),now);
            int durability=WanderController.corePickDurability(bag);
            put(facts,"inventory.pick.worn",bag.count(Material.IRON_PICKAXE)==1&&durability>0&&durability<72,now);
            put(facts,"inventory.pick.ready",durability>=72,now);
            facts.put("workbench.access",new WorldModel.Observation(workbench,now,VALID_MS));
            for(String key:List.of("storage.wheat_recipe.near","storage.iron3","storage.stick2","storage.iron3.near","storage.stick2.near","storage.bamboo4.near","storage.room_recipe_one_stack"))facts.put(key,new WorldModel.Observation(stock.contains(key)?WorldModel.Truth.PRESENT:WorldModel.Truth.UNKNOWN,now,VALID_MS));
            for(String obstacle:obstacles)put(facts,obstacle,true,now);
            put(facts,"inventory.crafting_table",bag.count(Material.CRAFTING_TABLE)>0,now);
        }
        var model=new WorldModel(character,++revision,facts);
        // No physical command is authorized by this experimental observer.
        return new BridgeContract.Snapshot(BridgeContract.VERSION,session,model,Set.of(),now);
    }
    private static void put(Map<String,WorldModel.Observation> facts,String key,boolean value,long now){
        facts.put(key,new WorldModel.Observation(value?WorldModel.Truth.PRESENT:WorldModel.Truth.ABSENT,now,VALID_MS));
    }
}
