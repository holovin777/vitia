package com.holovin.vitia.runtime;

import java.util.Objects;

/** Server-thread transaction boundary. Counts must come from the authoritative inventory. */
public final class BreadExecution {
    private BreadExecution(){}
    public record Stock(int wheat,int bread,int tables){
        public Stock { if(wheat<0||bread<0||tables<0)throw new IllegalArgumentException("negative stock"); }
    }
    public enum Result { VERIFIED, REFUSED, UNCERTAIN }
    public interface Port {
        Stock stock();
        default Result resource(String skill){return Result.REFUSED;}
        boolean safe(String skill);
        boolean craftOne(String skill);
    }
    public static Result execute(String skill,Port port){
        Objects.requireNonNull(port);
        if(InventorySkills.EAT_BREAD.equals(skill)||InventorySkills.CRAFT_PICK.equals(skill)||InventorySkills.PLANKS.equals(skill)||InventorySkills.STICKS.equals(skill)||InventorySkills.BAMBOO_STICKS.equals(skill))return port.resource(skill);
        if(!InventorySkills.CRAFT_BREAD.equals(skill)&&!InventorySkills.PORTABLE_BREAD.equals(skill))
            return Result.REFUSED;
        if(!port.safe(skill))return Result.REFUSED;
        Stock before=port.stock();
        if(before.wheat()<3)return Result.REFUSED;
        if(InventorySkills.PORTABLE_BREAD.equals(skill)&&before.tables()<1)return Result.REFUSED;
        try{
            boolean reported=port.craftOne(skill);
            Stock after=port.stock();
            if(reported&&after.wheat()==before.wheat()-3&&after.bread()==before.bread()+1
                &&after.tables()==before.tables())return Result.VERIFIED;
            if(!reported&&before.equals(after))return Result.REFUSED;
            return Result.UNCERTAIN;
        }catch(RuntimeException e){return Result.UNCERTAIN;}
    }
}
