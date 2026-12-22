package com.holovin.vitia;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/** A small, persistent inventory. Mutated only on the server thread. */
final class Backpack {
    private static final int CAPACITY = 27;
    private final Path file;
    private final Logger logger;
    private List<ItemStack> items = new ArrayList<>();
    private boolean available = true;
    private long revision;

    long revision() { return revision; }
    int usedSlots() { return items.size(); }
    // Merge only exactly similar stacks (including metadata). One atomic
    // inventory save, and no write when no slot is actually reclaimed.
    boolean compact(){
        if(!available||items.size()<2)return false;
        List<ItemStack> next=new ArrayList<>();
        for(ItemStack item:items)if(!insert(next,item))return false;
        return next.size()<items.size()&&commit(next);
    }

    Backpack(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
        if (!Files.exists(file)) return;
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(file.toFile());
            List<?> stored = yaml.getList("items");
            if (stored == null || stored.size() > CAPACITY) throw new IOException("Invalid inventory size");
            for (Object value : stored) {
                if (!(value instanceof ItemStack stack) || stack.getType().isAir()
                        || stack.getAmount() < 1 || stack.getAmount() > stack.getMaxStackSize()) {
                    throw new IOException("Invalid inventory entry");
                }
                items.add(stack.clone());
            }
        } catch (Exception ex) {
            available = false;
            items.clear();
            logger.severe("Cannot load Vitia inventory; existing file preserved: " + ex);
        }
    }

    private List<ItemStack> copy() {
        List<ItemStack> result = new ArrayList<>();
        for (ItemStack stack : items) result.add(stack.clone());
        return result;
    }

    private boolean commit(List<ItemStack> next) {
        if (!available) return false;
        Path temp = null;
        try {
            Files.createDirectories(file.getParent());
            temp = Files.createTempFile(file.getParent(), "inventory-", ".tmp");
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("items", next);
            Files.writeString(temp, yaml.saveToString(), StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            items = next;
            revision++;
            return true;
        } catch (Exception ex) {
            logger.warning("Cannot save Vitia inventory: " + ex);
            return false;
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (IOException ignored) { }
            }
        }
    }

    // Exact capacity for a plain stack; a full bag may still fit an existing
    // partial food stack. This is a read-only probe, not a reservation.
    int plainCapacity(Material material){
        if(!available)return 0;
        ItemStack sample=new ItemStack(material);
        int room=(CAPACITY-items.size())*sample.getMaxStackSize();
        for(ItemStack stack:items)if(stack.isSimilar(sample))
            room+=Math.max(0,stack.getMaxStackSize()-stack.getAmount());
        return room;
    }

    boolean add(ItemStack offered) {
        if (!available || offered.getType().isAir() || offered.getAmount() <= 0) return false;
        List<ItemStack> next = copy();
        return insert(next, offered) && commit(next);
    }

    boolean addAll(List<ItemStack> offered) {
        if (!available) return false;
        List<ItemStack> next = copy();
        for (ItemStack stack : offered) {
            if (stack.getType().isAir() || stack.getAmount()<=0 || !insert(next,stack)) return false;
        }
        return commit(next);
    }

    private boolean insert(List<ItemStack> next, ItemStack offered) {
        int remaining = offered.getAmount();
        for (ItemStack stack : next) {
            if (!stack.isSimilar(offered)) continue;
            int amount = Math.min(remaining, Math.max(0, stack.getMaxStackSize() - stack.getAmount()));
            stack.setAmount(stack.getAmount() + amount);
            remaining -= amount;
            if (remaining == 0) break;
        }
        while (remaining > 0 && next.size() < CAPACITY) {
            ItemStack stack = offered.clone();
            int amount = Math.min(remaining, stack.getMaxStackSize());
            stack.setAmount(amount);
            next.add(stack);
            remaining -= amount;
        }
        return remaining == 0;
    }

    int count(Material material) {
        int count = 0;
        for (ItemStack stack : items)
            if (stack.getType() == material && !stack.hasItemMeta()) count += stack.getAmount();
        return count;
    }

    boolean has(Material material) {
        return items.stream().anyMatch(stack -> stack.getType() == material);
    }

    ItemStack tool(Material type) {
        for(ItemStack item:items)if(item.getType()==type)return item.clone();
        return null;
    }

    // Damage one tool and credit the resource in one inventory commit.
    boolean useTool(Material type,ItemStack output) {
        return useToolAll(type,output==null?List.of():List.of(output));
    }

    // One inventory transaction: wear the tool and insert every real drop,
    // or change neither if any drop cannot fit.
    boolean useToolAll(Material type,List<ItemStack> outputs) {
        return useToolAll(type,outputs,null);
    }

    // Consume a replacement support, wear the pick and credit real drops
    // in the same inventory commit. Failed capacity checks change nothing.
    boolean useToolAll(Material type,List<ItemStack> outputs,Material replacement) {
        if(!available)return false;
        List<ItemStack> next=copy();
        if(replacement!=null){
            boolean consumed=false;
            for(var it=next.iterator();it.hasNext();){
                ItemStack stack=it.next();
                if(stack.getType()!=replacement||stack.hasItemMeta())continue;
                if(stack.getAmount()==1)it.remove();else stack.setAmount(stack.getAmount()-1);
                consumed=true;break;
            }
            if(!consumed)return false;
        }
        for(int j=0;j<next.size();j++){
            ItemStack tool=next.get(j);
            if(tool.getType()!=type||!(tool.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable meta))continue;
            int damage=meta.getDamage()+1;
            if(damage>=type.getMaxDurability())next.remove(j);
            else {meta.setDamage(damage);tool.setItemMeta(meta);}
            for(ItemStack output:outputs)if(!insert(next,output))return false;
            return commit(next);
        }
        return false;
    }

    boolean craft(Map<Material, Integer> ingredients, ItemStack output) {
        return craftAll(ingredients,List.of(output));
    }

    boolean craftAll(Map<Material, Integer> ingredients, List<ItemStack> outputs) {
        if(outputs.isEmpty())return false;
        return exchange(ingredients,outputs);
    }

    boolean consumeWithFuel(Material raw,ItemStack fuel){
        if(!available||raw==fuel.getType()||fuel.getAmount()!=SupplyPolicy.furnaceFuelUnits(fuel.getType().name()))return false;
        List<ItemStack> next=copy();boolean gotRaw=false;int fuelLeft=fuel.getAmount();
        for(var it=next.iterator();it.hasNext();){
            ItemStack item=it.next();
            if(!gotRaw&&item.getType()==raw&&!item.hasItemMeta()){
                if(item.getAmount()==1)it.remove();else item.setAmount(item.getAmount()-1);gotRaw=true;
            }else if(fuelLeft>0&&item.isSimilar(fuel)){
                int used=Math.min(fuelLeft,item.getAmount());fuelLeft-=used;
                if(item.getAmount()==used)it.remove();else item.setAmount(item.getAmount()-used);
            }
        }
        return gotRaw&&fuelLeft==0&&commit(next);
    }
    boolean consumeMaterials(Map<Material,Integer> ingredients){
        return exchange(ingredients,List.of());
    }

    private boolean exchange(Map<Material,Integer> ingredients,List<ItemStack> outputs){
        if(!available||ingredients.isEmpty())return false;
        for(ItemStack item:outputs)if(item.getAmount()<=0)return false;
        List<ItemStack> next = copy();
        for (var ingredient : ingredients.entrySet()) {
            int remaining = ingredient.getValue();
            if (remaining <= 0) return false;
            var iterator = next.iterator();
            while (iterator.hasNext() && remaining > 0) {
                ItemStack stack = iterator.next();
                if (stack.getType() != ingredient.getKey() || stack.hasItemMeta()) continue;
                int used = Math.min(remaining, stack.getAmount());
                remaining -= used;
                if (used == stack.getAmount()) iterator.remove();
                else stack.setAmount(stack.getAmount() - used);
            }
            if (remaining != 0) return false;
        }
        // Inputs and outputs are committed in the same inventory file replacement.
        for(ItemStack output:outputs)if(!insert(next,output))return false;
        return commit(next);
    }

    // Atomic renewal: retire only a nearly exhausted tool, pay the actual
    // recipe and insert the replacement without needing a spare slot.
    boolean replaceWornTool(Material old,Map<Material,Integer> recipe,Material replacement,int remainingLimit){
        if(!available)return false;
        List<ItemStack> next=copy();boolean removed=false;
        for(var it=next.iterator();it.hasNext();){
            ItemStack item=it.next();
            if(item.getType()==old&&item.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable d
                    &&old.getMaxDurability()-d.getDamage()<=remainingLimit){it.remove();removed=true;break;}
        }
        if(!removed)return false;
        for(var e:recipe.entrySet()){
            int need=e.getValue();
            for(var it=next.iterator();it.hasNext()&&need>0;){
                ItemStack item=it.next();if(item.getType()!=e.getKey()||item.hasItemMeta())continue;
                int used=Math.min(need,item.getAmount());need-=used;
                if(used==item.getAmount())it.remove();else item.setAmount(item.getAmount()-used);
            }
            if(need>0)return false;
        }
        if(next.size()>=27)return false;
        next.add(new ItemStack(replacement,1));return commit(next);
    }
    boolean consumePlain(Material material, int amount) {
        if (!available || amount <= 0) return false;
        List<ItemStack> next = copy();
        var iterator = next.iterator();
        while (iterator.hasNext() && amount > 0) {
            ItemStack stack = iterator.next();
            if (stack.getType() != material || stack.hasItemMeta()) continue;
            int used = Math.min(amount, stack.getAmount());
            amount -= used;
            if (used == stack.getAmount()) iterator.remove();
            else stack.setAmount(stack.getAmount() - used);
        }
        return amount == 0 && commit(next);
    }

    int foodReserve() {
        int total = 0;
        for (ItemStack stack : items)
            if (!stack.hasItemMeta()) total += SurvivalNeeds.nutrition(stack.getType()) * stack.getAmount();
        return total;
    }

    int eatOne(boolean preserveSeed, boolean preserveRawFood) {
        if (!available) return 0;
        List<ItemStack> next = copy();
        for (int i = 0; i < next.size(); i++) {
            ItemStack stack = next.get(i);
            int nutrition = SurvivalNeeds.nutrition(stack.getType());
            if (nutrition <= 0 || stack.hasItemMeta()) continue;
            if (preserveRawFood && SurvivalNeeds.cookedVersion(stack.getType()) != null) continue;
            if (preserveSeed && (stack.getType() == Material.CARROT || stack.getType() == Material.SWEET_BERRIES)
                    && count(stack.getType()) <= 1) continue;
            if (stack.getAmount() == 1) next.remove(i);
            else stack.setAmount(stack.getAmount() - 1);
            return commit(next) ? nutrition : 0;
        }
        return 0;
    }

    // Preserve all item metadata, including enchantments, names and damage.
    List<ItemStack> snapshot(){return copy();}
    ItemStack take(Material material,int maxAmount){
        if(!available||maxAmount<=0)return null;
        List<ItemStack> next=copy();
        for(int i=0;i<next.size();i++){
            ItemStack stack=next.get(i);
            if(stack.getType()!=material)continue;
            return takeAt(next,i,maxAmount);
        }
        return null;
    }
    boolean takeWholeStack(ItemStack expected){
        if(!available||expected==null||expected.getAmount()<=0)return false;
        List<ItemStack> next=copy();
        for(int i=0;i<next.size();i++){
            ItemStack stack=next.get(i);
            if(stack.getAmount()!=expected.getAmount()||!stack.isSimilar(expected))continue;
            next.remove(i);return commit(next);
        }
        return false;
    }
    ItemStack takeExact(ItemStack expected,int maxAmount){
        if(!available||maxAmount<=0)return null;
        List<ItemStack> next=copy();
        for(int i=0;i<next.size();i++){
            ItemStack stack=next.get(i);
            if(stack.isSimilar(expected))return takeAt(next,i,maxAmount);
        }
        return null;
    }
    private ItemStack takeAt(List<ItemStack> next,int i,int maxAmount){
        ItemStack stack=next.get(i),result=stack.clone();
        int n=Math.min(stack.getAmount(),maxAmount);result.setAmount(n);
        if(n==stack.getAmount())next.remove(i);else stack.setAmount(stack.getAmount()-n);
        return commit(next)?result:null;
    }
    ItemStack takeFirst() {
        if (!available || items.isEmpty()) return null;
        List<ItemStack> next = copy();
        ItemStack first = next.removeFirst();
        return commit(next) ? first : null;
    }

    String describe() {
        if (!available) return "Backpack unavailable: check server logs.";
        if (items.isEmpty()) return "Backpack: empty (0/27 slots)";
        StringBuilder text = new StringBuilder("Backpack: ").append(items.size()).append("/27 slots");
        for (ItemStack stack : items) {
            text.append("\n").append(stack.getType().name()).append(" x").append(stack.getAmount());
        }
        return text.toString();
    }
}
