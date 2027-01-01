package com.holovin.vitia.runtime;

import java.util.List;
import java.util.Optional;

/** A real currently permitted recipe or a concrete missing ingredient. */
public final class CraftOpportunity {
    private CraftOpportunity(){}
    public static Optional<String> next(BridgeContract.Snapshot snapshot,long now){
        if(!CoreAffordances.fresh(snapshot,now))return Optional.empty();
        var world=snapshot.world();
        for(String skill:List.of(InventorySkills.RENEW_PICK,InventorySkills.CRAFT_PICK,InventorySkills.CRAFT_BREAD,
                InventorySkills.PORTABLE_BREAD,InventorySkills.TAKE_IRON,InventorySkills.TAKE_STICKS,
                InventorySkills.STICKS,InventorySkills.BAMBOO_STICKS,InventorySkills.TAKE_BAMBOO,InventorySkills.PLANKS)){
            if(!snapshot.permitted().contains(skill))continue;
            if(skill.equals(InventorySkills.CRAFT_PICK)&&world.truth("inventory.iron_pickaxe",now)==WorldModel.Truth.PRESENT)continue;
            if(world.truth("inventory.pick.ready",now)==WorldModel.Truth.PRESENT
                    &&List.of(InventorySkills.TAKE_IRON,InventorySkills.TAKE_STICKS,InventorySkills.TAKE_BAMBOO).contains(skill))continue;
            if(skill.equals(InventorySkills.TAKE_BAMBOO)&&world.truth("inventory.bamboo4",now)!=WorldModel.Truth.ABSENT)continue;
            String missing=switch(skill){
                case InventorySkills.TAKE_IRON -> "inventory.iron3";
                case InventorySkills.TAKE_STICKS,InventorySkills.STICKS,InventorySkills.BAMBOO_STICKS,InventorySkills.TAKE_BAMBOO -> "inventory.stick2";
                case InventorySkills.PLANKS -> "inventory.oak_planks2";
                default -> null;
            };
            if(missing!=null&&world.truth(missing,now)!=WorldModel.Truth.ABSENT)continue;
            var action=InventorySkills.catalog().stream().filter(a->a.id().equals(skill)).findFirst().orElseThrow();
            if(action.requires().stream().allMatch(f->world.truth(f,now)==WorldModel.Truth.PRESENT))return Optional.of(skill);
        }
        return Optional.empty();
    }
}

