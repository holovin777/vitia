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
    static boolean spawnThreat(double distanceSquared){return distanceSquared<36;}
    static <T> T chooseSaferSpawn(List<T> candidates,java.util.function.ToDoubleFunction<T> distance,Predicate<T> safe){
        for(T candidate:candidates)if(!spawnThreat(distance.applyAsDouble(candidate))&&safe.test(candidate))return candidate;
        return null;
    }
    static org.bukkit.Location saferSpawn(org.bukkit.Location home,org.bukkit.Location hostile,Predicate<org.bukkit.Location> safe){
        var candidates=new java.util.ArrayList<org.bukkit.Location>();
        for(int r:new int[]{2,4,6,8})for(int dy:new int[]{0,1,-1})for(int[] dir:new int[][]{{1,0},{-1,0},{0,1},{0,-1},{1,1},{-1,-1},{1,-1},{-1,1}}){
            int x=home.getBlockX()+dir[0]*r,z=home.getBlockZ()+dir[1]*r;
            if((x-home.getBlockX())*(x-home.getBlockX())+(z-home.getBlockZ())*(z-home.getBlockZ())>64)continue;
            candidates.add(new org.bukkit.Location(home.getWorld(),x+.5,home.getBlockY()+dy,z+.5,home.getYaw(),0));
        }
        return chooseSaferSpawn(candidates,q->q.distanceSquared(hostile),safe);
    }
    // A surprise attack from behind is not an automatic block.
    // Once an actual hit is recorded, react to that same nearby attacker.
    static boolean canGuard(double facing,boolean confirmed){
        return Double.isFinite(facing)&&(facing>=.4||confirmed);
    }
    // Reject invalid negative/NaN needs before allowing pursuit. The actual
    // engagement and retreat thresholds remain enforced by the gear controller.
    static boolean hasNonNegativeNeeds(double health,double food){
        return health>=0&&food>=0;
    }
    // Avoid starting or resuming a pursuit while already wounded.
    // A healthy close defense may continue down to the normal retreat threshold.
    static boolean canEngage(boolean active,boolean pursuit,double health,double food){
        return health>=(active?10:pursuit?14:12)&&food>=(active?7:pursuit?10:8);
    }
}
