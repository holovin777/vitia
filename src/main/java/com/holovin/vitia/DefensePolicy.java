package com.holovin.vitia;

import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import java.util.List;
import java.util.function.Predicate;

/** Survival combat decisions using owned equipment and normal server damage rules. */
final class DefensePolicy {
    private DefensePolicy(){}
    static final double SHIELD_DAMAGE_FACTOR=.25;
    private static final List<String> TIERS=List.of("NETHERITE","DIAMOND","IRON","CHAINMAIL","GOLDEN","LEATHER");
    private static String suffix(EquipmentSlot slot){
        return switch(slot){
            case HEAD -> "HELMET";
            case CHEST -> "CHESTPLATE";
            case LEGS -> "LEGGINGS";
            case FEET -> "BOOTS";
            default -> null;
        };
    }
    static boolean isArmor(EquipmentSlot slot,Material material){
        String part=suffix(slot);
        if(part==null||material==null)return false;
        for(String tier:TIERS)if(material.name().equals(tier+"_"+part))return true;
        return false;
    }
    static Material bestArmor(EquipmentSlot slot,Predicate<Material> owns){
        String part=suffix(slot);
        if(part==null)return null;
        for(String tier:TIERS){
            Material type=Material.valueOf(tier+"_"+part);
            if(owns.test(type))return type;
        }
        return null;
    }
    static boolean hasIronOrBetter(Material iron,Predicate<Material> owns){
        String part=iron.name().substring("IRON_".length());
        return owns.test(iron)||owns.test(Material.valueOf("DIAMOND_"+part))
                ||owns.test(Material.valueOf("NETHERITE_"+part));
    }
    // A surprise attack from behind is not an automatic block.
    // Once an actual hit is recorded, react to that same nearby attacker.
    static boolean canGuard(double facing,boolean confirmed){
        return Double.isFinite(facing)&&(facing>=.4||confirmed);
    }
    // Avoid starting or resuming a pursuit while already wounded.
    // A healthy close defense may continue down to the normal retreat threshold.
    static boolean canEngage(boolean active,boolean pursuit,double health,double food){
        return health>=(active?10:pursuit?14:12)&&food>=(active?7:pursuit?10:8);
    }
}
