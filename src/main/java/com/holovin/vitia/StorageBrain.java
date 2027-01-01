package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.EnumMap;
import java.util.Map;

/** One real, marked home chest. No virtual storage or free supplies. */
final class StorageBrain {
    private static final NamespacedKey OWNER=new NamespacedKey("vitia","home_storage");
    static final int CARRY_FOOD=60;
    private static final int REFILL_FOOD=60, REFILL_BELOW=25;
    static final int PANTRY_TARGET=120;
    private long nextPantryScan;
    private int cachedPantry;
    private boolean cachedRegistered;
    private Location cachedHome;
    int foodTarget(Location home){
        if(home==null)return SurvivalNeeds.FOOD_RESERVE;
        long now=System.currentTimeMillis();
        if(cachedHome==null||!cachedHome.equals(home)||now>=nextPantryScan){
            cachedHome=home.clone();nextPantryScan=now+1000;
            Chest c=chest(home);cachedRegistered=owned(c);
            cachedPantry=cachedRegistered?readyNutrition(c.getBlockInventory()):0;
            if(estate!=null)for(Location p:estate.storageSlots(home)){Chest other=chestAt(p);if(owned(other))cachedPantry+=readyNutrition(other.getBlockInventory());}
        }
        if(!cachedRegistered||cachedPantry>=PANTRY_TARGET)return CARRY_FOOD+5;
        // A full chest must not make the travel threshold unreachable.
        return Math.max(CARRY_FOOD+10,SupplyPolicy.TRAVEL_NUTRITION-cachedPantry);
    }
    int pantryNutrition(Location home){foodTarget(home);return home==null?0:cachedPantry;}
    boolean travelStock(Location home,int carried){
        int stored=pantryNutrition(home);
        return SupplyPolicy.travelStock(home!=null&&cachedRegistered,carried,stored);
    }
    private static int readyNutrition(Inventory inv){
        int n=0;
        for(ItemStack item:inv.getStorageContents()){
            if(item==null)continue;
            for(Material m:FOODS)if(item.getType()==m){
                if(plain(item,m))n+=item.getAmount()*SurvivalNeeds.nutrition(m);
                break;
            }
        }
        return n;
    }
    private static final Material[] FOODS={Material.COOKED_BEEF,Material.COOKED_PORKCHOP,
        Material.COOKED_CHICKEN,Material.COOKED_MUTTON,Material.COOKED_SALMON,
        Material.COOKED_COD,Material.BREAD,Material.BAKED_POTATO,Material.APPLE};
    private static final Material[] PLANKS={Material.OAK_PLANKS,Material.SPRUCE_PLANKS,
        Material.BIRCH_PLANKS,Material.JUNGLE_PLANKS,Material.ACACIA_PLANKS,Material.DARK_OAK_PLANKS,
        Material.MANGROVE_PLANKS,Material.CHERRY_PLANKS,Material.PALE_OAK_PLANKS};
    private static final Material[] STOCK={Material.COBBLESTONE,Material.COBBLED_DEEPSLATE,Material.DIRT,Material.SAND,Material.GRAVEL,Material.RAW_COPPER,Material.RAW_GOLD,Material.DIAMOND,Material.REDSTONE,Material.LAPIS_LAZULI,Material.EMERALD,
        Material.STICK,Material.BAMBOO,Material.WHEAT_SEEDS,Material.WHEAT,Material.CARROT,
        Material.EGG,Material.LEATHER,Material.FEATHER,Material.WHITE_WOOL,Material.RAW_IRON,Material.IRON_INGOT,
        Material.COAL,Material.CHARCOAL,
        Material.OAK_LOG,Material.SPRUCE_LOG,Material.BIRCH_LOG,Material.JUNGLE_LOG,
        Material.ACACIA_LOG,Material.DARK_OAK_LOG,Material.MANGROVE_LOG,Material.CHERRY_LOG,Material.PALE_OAK_LOG,
        Material.OAK_PLANKS,Material.SPRUCE_PLANKS,Material.BIRCH_PLANKS,Material.JUNGLE_PLANKS,
        Material.ACACIA_PLANKS,Material.DARK_OAK_PLANKS,Material.MANGROVE_PLANKS,Material.CHERRY_PLANKS,Material.PALE_OAK_PLANKS};
    private record Transfer(Material material,int count,boolean withdraw,int priority,ItemStack exact){
        Transfer(Material material,int count,boolean withdraw,int priority){this(material,count,withdraw,priority,null);}
    }
    private long nextProbe,nextRetry,nextTransfer,nextPressureProbe;
    private final Map<String,WorkApproach> chestApproaches=new java.util.HashMap<>();
    private final Map<String,String> chestAccessReasons=new java.util.LinkedHashMap<>();
    private String projectSupplyState="no request yet";
    private String expeditionStoneState="no request yet";
    private int expeditionStoneWithdrawn,stockRoutePlans;
    // Observability only: bounded in-memory history, never consulted by AI.
    private final Map<String,String> stockStandScans=new java.util.LinkedHashMap<>();
    private final java.util.ArrayDeque<String> stockTrace=new java.util.ArrayDeque<>();
    private final Map<String,Long> stockTraceRecent=new java.util.LinkedHashMap<>();
    private void traceStock(String event){
        long now=System.currentTimeMillis();
        Long last=stockTraceRecent.get(event);
        if(last!=null&&now-last<5000)return;
        if(stockTraceRecent.size()>=128&&!stockTraceRecent.containsKey(event))
            stockTraceRecent.remove(stockTraceRecent.keySet().iterator().next());
        stockTraceRecent.put(event,now);
        if(stockTrace.size()>=64)stockTrace.removeFirst();
        stockTrace.addLast(java.time.Instant.ofEpochMilli(now)+" "+event);
    }
    private void saveStandScan(Location chest,String scan){
        String key=cellKey(chest);
        if(stockStandScans.size()>=32&&!stockStandScans.containsKey(key))
            stockStandScans.remove(stockStandScans.keySet().iterator().next());
        stockStandScans.put(key,java.time.Instant.now()+" "+scan);
    }
    private static String xyz(Location p){return p.getBlockX()+","+p.getBlockY()+","+p.getBlockZ();}
    private String stockRayDetail(Location eye,Block target){
        var d=target.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(d.lengthSquared()<.001||d.lengthSquared()>9)return "range="+String.format(java.util.Locale.ROOT,"%.2f",d.length());
        var w=target.getWorld();
        for(int x=Math.min(eye.getBlockX(),target.getX())>>4;x<=Math.max(eye.getBlockX(),target.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),target.getZ())>>4;z<=Math.max(eye.getBlockZ(),target.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return "unloaded ray chunk";
        var hit=w.rayTraceBlocks(eye,d.clone().normalize(),d.length(),FluidCollisionMode.NEVER,true);
        Block b=hit==null?null:hit.getHitBlock();
        return b==null?"clear":b.equals(target)?"chest hit":b.getType()+"@"+xyz(b.getLocation());
    }
    private Location accessChest;
    private long accessDeadline,nextAccessProbe;
    private final Map<String,Long> infrastructureRetry=new java.util.HashMap<>();
    private int infrastructureAttempts,infrastructureFailures;
    private String infrastructureState="waiting for missing expedition supplies";
    private long nextInfrastructureStockScan;
    private int infrastructureStoneStock,stockRoomDeposits;
    private String stockRoomState="not needed";
    boolean needsStockAccess(Location home,Backpack bag){
        if(home==null||MaterialEconomy.supportCount(bag)>=16)return false;
        long now=System.currentTimeMillis();
        if(now>=nextInfrastructureStockScan){
            nextInfrastructureStockScan=now+3000;infrastructureStoneStock=buildingStoneStock(home);
        }
        return accessChest!=null||infrastructureStoneStock>0;
    }
    private boolean stockNeedsRoom(Backpack bag,Location home,int free){
        if(bag.usedSlots()<27-free)return false;
        for(Material mat:MaterialEconomy.STONE)
            if(StockLogistics.fit(1,bag.count(mat),mat.getMaxStackSize(),false)>0&&stock(home,mat)>0)return false;
        return true;
    }
    // Store one complete nonessential stack in a real, reachable, owned
    // chest. Never discard inventory or reserve another expedition slot.
    private boolean makeStockRoom(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(compactBag(bag)){stockRoomState="compacted backpack";return work(nav,stockRoomState);}
        long now=System.currentTimeMillis();
        for(Location p:ownedSlots(home)){
            Chest c=chestAt(p);if(!owned(c))continue;
            Inventory inv=c.getBlockInventory();ItemStack surplus=null;
            for(ItemStack item:bag.snapshot()){
                Material m=item.getType();
                if(!StockAccessPolicy.roomMaterial(m.name())||reservedSupply(m)||exactRoom(inv,item)<item.getAmount())continue;
                surplus=item;break;
            }
            if(surplus==null)continue;
            Location stand=supplyStand(body,nav,home,p);
            if(stand==null)continue;
            if(body.getLocation().distanceSquared(stand)>.12){
                if(stockApproachAllowed(p,stand,body.getLocation(),now)&&nav.approachStock(body,stand)){
                    stockRoomState="walking to unload surplus "+surplus.getType();return work(nav,stockRoomState);
                }
                deferStand(p,stand,now);continue;
            }
            if(!visible(body,c.getBlock())){deferStand(p,stand,now);continue;}
            if(now<nextTransfer)return work(nav,"waiting for room transfer");
            if(exactRoom(inv,surplus)<surplus.getAmount())continue;
            ItemStack moved=bag.takeExact(surplus,surplus.getAmount());if(moved==null)continue;
            var leftovers=inv.addItem(moved);for(ItemStack left:leftovers.values())bag.add(left);
            stored+=surplus.getAmount()-leftovers.values().stream().mapToInt(ItemStack::getAmount).sum();
            stockRoomDeposits++;nextTransfer=now+700;nextProbe=0;nextPantryScan=0;planned=null;
            stockRoomState="stored surplus "+surplus.getType()+"; slots "+bag.usedSlots()+"/27";
            body.swingMainHand();chestReached(p);return work(nav,stockRoomState);
        }
        stockRoomState="no reachable chest for nonessential stack";
        return false;
    }
    boolean ensureStockAccess(Mannequin body,WanderController nav,Backpack bag,Location home,int target,int free){
        long now=System.currentTimeMillis();
        if(home==null||movingStock())return false;
        if(MaterialEconomy.supportCount(bag)>=target){
            accessChest=null;nav.cancelStockAccess();return false;
        }
        // Keep a committed chest across scheduler pauses; an expired work
        // window is not a failed construction before work was attempted.
        if(accessChest!=null&&!registered(accessChest)){
            accessChest=null;nav.cancelStockAccess();infrastructureFailures++;
        }
        if(accessChest!=null&&now>=accessDeadline){
            infrastructureRetry.put(cellKey(accessChest),now+90000);accessChest=null;nav.cancelStockAccess();infrastructureFailures++;
            infrastructureState="committed window expired";
        }
        if(accessChest==null&&stockNeedsRoom(bag,home,free)){
            if(makeStockRoom(body,nav,bag,home))return true;
            infrastructureState="need spare slot; trying physical chest inspection";
        }
        if(accessChest==null&&packSupport(body,nav,bag,home,target,free))return true;
        if(accessChest==null){
            if(now<nextAccessProbe)return false;
            nextAccessProbe=now+3000;infrastructureRetry.values().removeIf(t->t<=now);
            double best=Double.POSITIVE_INFINITY;
            for(Location p:ownedSlots(home)){
                Chest c=chestAt(p);if(!owned(c)||infrastructureRetry.getOrDefault(cellKey(p),0L)>now)continue;
                Inventory inv=c.getBlockInventory();
                int available=MaterialEconomy.STONE.stream().mapToInt(m->amount(inv,m)).sum();
                if(available<=0)continue;
                double score=body.getLocation().distanceSquared(p)-Math.min(available,64)*.1;
                if(score<best){best=score;accessChest=p;}
            }
            if(accessChest==null){infrastructureState="all owned stone targets unavailable or cooling";return false;}
            accessDeadline=now+120000;infrastructureAttempts++;
        }
        int result=nav.repairStockAccess(body,accessChest);
        if(result==1){infrastructureState="committed stock goal "+cellKey(accessChest);return true;}
        if(result==3){
            infrastructureState="stock goal paused: "+nav.stockAccessDescription();
            accessDeadline=now+120000;return false;
        }
        if(result==2){
            chestRouteRetry.remove(cellKey(accessChest));
            final String key=cellKey(accessChest)+"@";
            stockStandRetry.keySet().removeIf(k->k.startsWith(key));
            accessChest=null;infrastructureState="verified access; collecting stone";
            if(stockNeedsRoom(bag,home,free)&&makeStockRoom(body,nav,bag,home))return true;
            if(packSupport(body,nav,bag,home,target,free))return true;
            infrastructureState="verified physical access; transfer still blocked";
            return false;
        }
        infrastructureRetry.put(cellKey(accessChest),now+90000);accessChest=null;nav.cancelStockAccess();infrastructureFailures++;
        infrastructureState="inspected route failed: "+nav.stockAccessDescription();return false;
    }
    private final Map<String,Long> stockStandRetry=new java.util.HashMap<>();
    private final Map<String,WorkApproach> stockApproaches=new java.util.HashMap<>();
    private boolean stockApproachAllowed(Location chest,Location stand,Location here,long now){
        String key=standKey(chest,stand);
        if(stockStandRetry.getOrDefault(key,0L)>now)return false;
        if(stockApproaches.size()>=128&&!stockApproaches.containsKey(key))stockApproaches.clear();
        return stockApproaches.computeIfAbsent(key,k->new WorkApproach()).allowed(key,here.distanceSquared(stand),now);
    }
    private String standKey(Location chest,Location stand){return cellKey(chest)+"@"+cellKey(stand);}
    private void deferStand(Location chest,Location stand,long now){
        stockStandRetry.values().removeIf(t->t<=now);
        if(stockStandRetry.size()>=128)stockStandRetry.clear();
        stockStandRetry.put(standKey(chest,stand),now+90000);stockApproaches.remove(standKey(chest,stand));
        chestApproaches.remove(cellKey(chest));accessReason(chest,"stand deferred; checking alternate");
        traceStock("stand deferred chest="+xyz(chest)+" stand="+xyz(stand));
    }
    private final WorkApproach compostApproach=new WorkApproach();
    private final Map<String,Long> chestRouteRetry=new java.util.HashMap<>();
    private int chestAccessDeferrals,bagCompactions,slotsRecovered;
    private boolean routeDeferred(Location p,long now){return chestRouteRetry.getOrDefault(cellKey(p),0L)>now;}
    private void accessReason(Location p,String reason){
        if(p==null)return;
        if(chestAccessReasons.size()>=96&&!chestAccessReasons.containsKey(cellKey(p)))chestAccessReasons.remove(chestAccessReasons.keySet().iterator().next());
        String old=chestAccessReasons.put(cellKey(p),reason);
        if(!reason.equals(old))traceStock("chest "+xyz(p)+" "+reason);
    }
    private void deferChestAt(Location p,long now){
        if(p==null)return;
        String key=cellKey(p);chestRouteRetry.values().removeIf(t->t<=now);
        if(chestRouteRetry.size()>=64)chestRouteRetry.clear();
        if(!routeDeferred(p,now)){chestRouteRetry.put(key,now+90000);chestAccessDeferrals++;}
        chestApproaches.remove(key);nextProbe=0;accessReason(p,"route deferred");
    }
    private boolean chestApproachAllowed(Location p,Location stand,Location here,long now){
        if(routeDeferred(p,now))return false;
        String key=cellKey(p);
        if(chestApproaches.size()>=64&&!chestApproaches.containsKey(key))chestApproaches.clear();
        if(chestApproaches.computeIfAbsent(key,k->new WorkApproach()).allowed(key,here.distanceSquared(stand),now))return true;
        deferChestAt(p,now);return false;
    }
    private void chestReached(Location p){stockApproaches.keySet().removeIf(k->k.startsWith(cellKey(p)+"@"));chestApproaches.remove(cellKey(p));accessReason(p,"reached and visible");}
    private boolean deferChest(String reason){
        deferChestAt(selected,System.currentTimeMillis());
        state=reason;planned=null;priority=0;nextProbe=0;nextRetry=System.currentTimeMillis()+1000;return false;
    }
    boolean compactBag(Backpack bag){
        int before=bag.usedSlots();
        if(!bag.compact())return false;
        bagCompactions++;slotsRecovered+=before-bag.usedSlots();nextProbe=0;planned=null;
        return true;
    }
    boolean seedPressure(Location home,Backpack bag){
        return home!=null&&SupplyPolicy.prioritizeSeedRecycling(stock(home,Material.WHEAT_SEEDS),used(position(home)),bag.usedSlots());
    }
    private Transfer planned;
    private Location selected;
    private EstateBrain estate;
    void attachEstate(EstateBrain e){estate=e;}
    private int priority,stored,taken,spareToolsStored,pressureDeposits,projectWithdrawals,projectItems,bonesRecycled;
    private final Map<Material,Long> projectReserve=new EnumMap<>(Material.class);
    private long nextToolCleanup,toolCleanupDeadline;
    private int toolsRecovered,toolsDiscarded,woodFuelSubmitted;
    private String economyState="waiting for owned surplus";
    private record ToolRef(Location chest,int slot,ItemStack item){}
    // Only vanilla wood/stone tools with no metadata except ordinary wear.
    static boolean ordinaryCheapTool(ItemStack item){
        if(empty(item)||item.getAmount()!=1||toolFamily(item.getType())==null)return false;
        String n=item.getType().name();if(!n.startsWith("WOODEN_")&&!n.startsWith("STONE_"))return false;
        ItemStack expected=new ItemStack(item.getType());
        if(item.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable actual
                &&expected.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable meta){
            meta.setDamage(actual.getDamage());expected.setItemMeta(meta);
        }
        return item.isSimilar(expected);
    }
    private java.util.List<ToolRef> toolRefs(Location home,Backpack bag,boolean indoorOnly){
        var out=new java.util.ArrayList<ToolRef>();
        for(ItemStack item:bag.snapshot())if(toolFamily(item.getType())!=null)out.add(new ToolRef(null,-1,item));
        if(home==null)return out;
        var places=indoorOnly?java.util.List.of(position(home)):ownedSlots(home);
        for(Location p:places){
            Chest c=chestAt(p);if(!owned(c))continue;
            Inventory inv=c.getBlockInventory();
            for(int i=0;i<inv.getSize();i++){ItemStack item=inv.getItem(i);if(!empty(item)&&toolFamily(item.getType())!=null)out.add(new ToolRef(p,i,item.clone()));}
        }
        return out;
    }
    private Location toolStand(Mannequin body,WanderController nav,Location home,Location p,boolean indoorOnly){
        if(p.equals(position(home))&&nav.canStand(home)&&nav.timberDistance(body.getLocation(),home)!=Integer.MAX_VALUE)return home;
        return indoorOnly||estate==null?null:estate.workStand(p,body.getLocation(),nav,true);
    }
    // Return 1 when moving/transferring, -1 when a suitable tool exists but
    // cannot currently be reached, 0 when no suitable stored tool is known.
    int restoreTool(Mannequin body,WanderController nav,Backpack bag,Location home,Material desired,boolean indoorOnly){
        String family=toolFamily(desired);if(family==null||home==null||!home.getWorld().equals(body.getWorld())||body.getLocation().distanceSquared(home)>24*24)return 0;
        var refs=toolRefs(home,bag,indoorOnly);
        int current=0;for(ToolRef t:refs)if(t.chest()==null&&family.equals(toolFamily(t.item().getType())))current=Math.max(current,toolTier(t.item().getType()));
        int minimum=current==0?1:Math.max(current+1,toolTier(desired));
        // A spare pickaxe requested for mining durability may be the same tier.
        if(current>0&&desired==Material.STONE_PICKAXE&&MineBrain.pickLife(bag)<72)minimum=toolTier(desired);
        final int threshold=minimum;
        var choices=refs.stream().filter(t->t.chest()!=null&&family.equals(toolFamily(t.item().getType()))&&toolTier(t.item().getType())>=threshold)
                .sorted(java.util.Comparator.comparingInt((ToolRef t)->toolQuality(t.item())).reversed()).toList();
        if(choices.isEmpty())return 0;
        if(movingStock()||bag.usedSlots()>=27)return -1;
        for(ToolRef t:choices){
            Location p=t.chest(),stand=toolStand(body,nav,home,p,indoorOnly);if(stand==null)continue;
            if(body.getLocation().distanceSquared(stand)>.12){
                if(!indoorOnly&&nav.approachSupply(body,stand)){economyState="fetching stored "+t.item().getType();return work(nav,economyState)?1:0;}
                continue;
            }
            Chest c=chestAt(p);if(!owned(c)||!visible(body,c.getBlock()))continue;
            Inventory inv=c.getBlockInventory();ItemStack item=inv.getItem(t.slot());
            if(empty(item)||!item.equals(t.item()))continue;
            if(System.currentTimeMillis()<nextTransfer)return -1;
            if(!bag.add(item.clone()))return -1;
            inv.setItem(t.slot(),null);taken++;toolsRecovered++;nextProbe=0;planned=null;nextTransfer=System.currentTimeMillis()+700;
            projectReserve.put(item.getType(),System.currentTimeMillis()+90000);
            economyState="reused stored "+item.getType();body.swingMainHand();work(nav,economyState);return 1;
        }
        economyState="stored tool access deferred";return -1;
    }
    private record FuelJob(Material raw,Material output){}
    private FuelJob usefulFuelJob(Backpack bag,Location home){
        Material[] raw={Material.RAW_IRON,Material.RAW_GOLD,Material.RAW_COPPER};
        Material[] output={Material.IRON_INGOT,Material.GOLD_INGOT,Material.COPPER_INGOT};
        for(int i=0;i<raw.length;i++)if(bag.count(raw[i])>0)return new FuelJob(raw[i],output[i]);
        for(Material m:new Material[]{Material.COD,Material.SALMON,Material.BEEF,Material.PORKCHOP,Material.CHICKEN,Material.MUTTON})
            if(bag.count(m)>0)return new FuelJob(m,SurvivalNeeds.cookedVersion(m));
        if(bag.count(Material.CHARCOAL)<8)for(Material m:Material.values())
            if(m.name().endsWith("_LOG")&&bag.count(m)>0)return new FuelJob(m,Material.CHARCOAL);
        for(int i=0;i<raw.length;i++)if(stock(home,raw[i])>0)return new FuelJob(raw[i],output[i]);
        if(bag.count(Material.CHARCOAL)<8)for(Material m:Material.values())
            if(m.name().endsWith("_LOG")&&stock(home,m)>0)return new FuelJob(m,Material.CHARCOAL);
        return null;
    }
    boolean recycleTools(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(home==null||estate==null||!home.getWorld().equals(body.getWorld())||body.getLocation().distanceSquared(home)>18*18||movingStock())return false;
        long now=System.currentTimeMillis();if(now<nextToolCleanup)return false;
        if(toolCleanupDeadline!=0&&now>=toolCleanupDeadline){toolCleanupDeadline=0;nextToolCleanup=now+60000;economyState="cleanup route deferred";return false;}
        nextToolCleanup=now+500;
        var refs=toolRefs(home,bag,false);
        var surplus=new java.util.ArrayList<ToolRef>();
        for(String family:new String[]{"_PICKAXE","_AXE","_SWORD","_SHOVEL","_HOE"}){
            var group=refs.stream().filter(t->family.equals(toolFamily(t.item().getType())))
                    .sorted(java.util.Comparator.comparingInt((ToolRef t)->toolQuality(t.item())).reversed()).toList();
            // The best working tool and a reserve are not disposable. Every
            // custom or high-tier tool remains protected even beyond that.
            for(int i=2;i<group.size();i++)if(ordinaryCheapTool(group.get(i).item()))surplus.add(group.get(i));
        }
        if(surplus.isEmpty()){toolCleanupDeadline=0;nextToolCleanup=now+15000;economyState="no surplus ordinary tools";return false;}
        surplus.sort(java.util.Comparator.comparingInt((ToolRef t)->toolQuality(t.item())));
        int cap=estate.capacity(home);boolean pressure=cap>0&&estate.totalUsed(home)*100>=cap*70;
        boolean furnaceBusy=nav.furnacePending();
        FuelJob job=!furnaceBusy&&nav.installedFurnace()?usefulFuelJob(bag,home):null;
        for(ToolRef t:surplus){
            ItemStack item=t.item();boolean wood=item.getType().name().startsWith("WOODEN_");
            boolean burn=wood&&job!=null&&job.output()!=null;
            // Do not discard usable fuel while a real furnace job is pending.
            if(wood&&!burn&&(!pressure||furnaceBusy))continue;
            if(toolCleanupDeadline==0)toolCleanupDeadline=now+25000;
            if(burn&&bag.count(job.raw())==0){
                if(takeSupply(body,nav,bag,home,job.raw(),1)){nextToolCleanup=now+100;economyState="fetching material for surplus tool fuel";return true;}
                continue;
            }
            if(t.chest()==null){
                // Keep at least one carried tool of every family.
                long carried=refs.stream().filter(x->x.chest()==null&&toolFamily(item.getType()).equals(toolFamily(x.item().getType()))).count();
                if(carried<=1)continue;
                if(burn){
                    long rev=bag.revision();
                    if(nav.smeltRecycled(body,bag,job.raw(),item,job.output())){
                        if(bag.revision()!=rev){woodFuelSubmitted++;toolCleanupDeadline=0;}
                        nextToolCleanup=now+100;economyState="using surplus wooden tool as furnace fuel";return true;
                    }
                    continue;
                }
                if(bag.takeExact(item,1)==null)continue;
            }else{
                Location stand=toolStand(body,nav,home,t.chest(),false);if(stand==null)continue;
                if(body.getLocation().distanceSquared(stand)>.12){
                    if(nav.approachSupply(body,stand)){nextToolCleanup=now+100;return work(nav,"walking to surplus tool chest");}
                    continue;
                }
                Chest c=chestAt(t.chest());if(!owned(c)||!visible(body,c.getBlock()))continue;
                Inventory inv=c.getBlockInventory();ItemStack live=inv.getItem(t.slot());
                if(empty(live)||!live.equals(item)||!ordinaryCheapTool(live))continue;
                if(burn){
                    // Don't take an inferior fuel tool if it would become the
                    // only carried tool of that family; retrieve a useful one first.
                    boolean hasWorking=refs.stream().anyMatch(x->x.chest()==null&&toolFamily(item.getType()).equals(toolFamily(x.item().getType())));
                    if(hasWorking&&bag.add(live.clone())){
                        inv.setItem(t.slot(),null);nextProbe=0;planned=null;projectReserve.put(item.getType(),now+90000);
                        toolCleanupDeadline=0;nextToolCleanup=now+100;body.swingMainHand();return work(nav,"collected surplus wooden tool for fuel");
                    }
                    // If the backpack cannot carry it safely, leave usable fuel.
                    continue;
                }
                inv.setItem(t.slot(),null);
            }
            toolsDiscarded++;toolCleanupDeadline=0;nextProbe=0;planned=null;nextPantryScan=0;
            economyState="discarded surplus "+item.getType();
            org.bukkit.Bukkit.getLogger().info("[Vitia] "+economyState+" (two better or equal tools retained)");
            body.swingMainHand();return work(nav,economyState);
        }
        toolCleanupDeadline=0;nextToolCleanup=now+15000;economyState="surplus awaiting safe access or fuel input";return false;
    }
    String economyDescription(){return " | Economy: "+economyState+" | Tools recovered: "+toolsRecovered+" | Surplus tools discarded: "+toolsDiscarded+" | Wooden tools submitted as fuel: "+woodFuelSubmitted;}
    private boolean reservedSupply(Material m){return m==Material.FISHING_ROD||MarineTravel.isBoat(m)||m.name().endsWith("_BED")||projectReserve.getOrDefault(m,0L)>System.currentTimeMillis();}
    // Positive evidence only: unloaded or unregistered storage is not proof of absence.
    // Read-only: publish only a currently usable owned chest interaction stand.
    Location shadowStorageStand(Location home,Mannequin body,WanderController nav){
        if(home==null||body==null||!body.isValid()||body.isDead()||!body.getWorld().equals(home.getWorld()))return null;
        Location here=body.getLocation();int checked=0;
        for(Location p:ownedSlots(home)){
            if(checked++>=16)break;
            if(!p.getWorld().equals(here.getWorld())||!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)||here.distanceSquared(p)>9)continue;
            Chest c=chestAt(p);
            if(owned(c)&&coreStorageReach(body,nav,p))return here;
        }
        return null;
    }

    /** Transfer one complete verified surplus stack, never a partial slot. */
    com.holovin.vitia.runtime.StorageExecution.Result executeCoreStorage(Location home, Mannequin body,
            WanderController nav, Backpack bag, Map<String,Integer> reserve) {
        var refused=com.holovin.vitia.runtime.StorageExecution.Result.REFUSED;
        if(!org.bukkit.Bukkit.isPrimaryThread()||home==null||body==null||movingStock())return refused;
        for(Location p:ownedSlots(home).stream().limit(16).toList()){
            if(!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))continue;
            Chest c=chestAt(p);
            if(!owned(c)||!coreStorageReach(body,nav,p))continue;
            Inventory inv=c.getBlockInventory();
            ItemStack item=coreSurplusStack(bag,c);
            if(item==null)continue;
            // Keep the existing explicit reserve for ordinary material deposits.
            if(StockAccessPolicy.roomMaterial(item.getType().name())&&
                    bag.count(item.getType())-item.getAmount()<reserve.getOrDefault(item.getType().name(),0))continue;
            int slots=bag.usedSlots(),carried=coreExactAmount(bag.snapshot(),item);
            int storedBefore=coreExactAmount(java.util.Arrays.asList(inv.getStorageContents()),item);
            if(!owned(chestAt(p))||!coreStorageReach(body,nav,p))return refused;
            try{
                if(!storeExpeditionStack(bag,inv,item))return refused;
                boolean verified=bag.usedSlots()==slots-1
                    &&coreExactAmount(bag.snapshot(),item)==carried-item.getAmount()
                    &&coreExactAmount(java.util.Arrays.asList(inv.getStorageContents()),item)==storedBefore+item.getAmount();
                return verified?com.holovin.vitia.runtime.StorageExecution.Result.VERIFIED:
                    com.holovin.vitia.runtime.StorageExecution.Result.UNCERTAIN;
            }catch(RuntimeException failure){return com.holovin.vitia.runtime.StorageExecution.Result.UNCERTAIN;}
        }
        return refused;
    }
    private static int coreExactAmount(java.util.List<ItemStack> items,ItemStack expected){
        return items.stream().filter(i->!empty(i)&&i.isSimilar(expected)).mapToInt(ItemStack::getAmount).sum();
    }
    com.holovin.vitia.runtime.BreadExecution.Result executeCoreTake(Location home, Mannequin body,
            WanderController nav, Backpack bag, Material material, int count) {
        var refused=com.holovin.vitia.runtime.BreadExecution.Result.REFUSED;
        if(!org.bukkit.Bukkit.isPrimaryThread()||home==null||body==null||movingStock()
                ||!((material==Material.IRON_INGOT&&count==3)||(material==Material.STICK&&count==2)||(material==Material.BAMBOO&&count==4))
                ||bag.plainCapacity(material)<count)return refused;
        for(Location p:ownedSlots(home)) {
            Chest c=chestAt(p);
            if(!owned(c)||!coreStorageReach(body,nav,p))continue;
            Inventory inv=c.getBlockInventory();
            ItemStack[] before=inv.getStorageContents();
            int stock=corePlainStock(java.util.Arrays.asList(before)).getOrDefault(material.name(),0);
            if(stock<count)continue;
            int carried=bag.count(material);
            int remaining=count;
            for(int i=0;i<before.length&&remaining>0;i++){
                ItemStack slot=before[i];
                if(!plain(slot,material))continue;
                int take=Math.min(remaining,slot.getAmount());
                if(take==slot.getAmount())before[i]=null;
                else {before[i]=slot.clone();before[i].setAmount(slot.getAmount()-take);}
                remaining-=take;
            }
            if(remaining!=0)return refused;
            if(!bag.add(new ItemStack(material,count)))return refused;
            inv.setStorageContents(before);
            nextProbe=0;nextPantryScan=0;
            return bag.count(material)==carried+count&&corePlainStock(java.util.Arrays.asList(inv.getStorageContents())).getOrDefault(material.name(),0)==stock-count
                ?com.holovin.vitia.runtime.BreadExecution.Result.VERIFIED:com.holovin.vitia.runtime.BreadExecution.Result.UNCERTAIN;
        }
        return refused;
    }
    // Only loaded, registered, marked single chests in the local work area.
    java.util.List<Location> coreWheatStockTargets(Location home,WanderController nav,Backpack bag){
        int count=com.holovin.vitia.runtime.WheatWithdrawal.missing(bag.count(Material.WHEAT));
        if(count==0||bag.plainCapacity(Material.WHEAT)<count||movingStock())return java.util.List.of();
        var result=new java.util.ArrayList<Location>();
        int checked=0;
        for(var p:ownedSlots(home)){
            if(checked++>=16)break;
            if(!nav.localWorkCell(p))continue;
            Chest c=chestAt(p);
            if(owned(c)&&amount(c.getBlockInventory(),Material.WHEAT)>=count)result.add(p.clone());
        }
        return java.util.List.copyOf(result);
    }
    boolean coreWheatStockReach(WanderController nav,Backpack bag,Location p,Location stand,Location eye){
        if(!stand.getWorld().equals(p.getWorld())||stand.distanceSquared(p)>16||!nav.localWorkCell(stand)||!nav.localWorkCell(p))return false;
        int count=com.holovin.vitia.runtime.WheatWithdrawal.missing(bag.count(Material.WHEAT));
        Chest c=chestAt(p);
        if(!owned(c)||count==0||bag.plainCapacity(Material.WHEAT)<count
                ||amount(c.getBlockInventory(),Material.WHEAT)<count||!nav.repairStandSafe(stand,c.getBlock()))return false;
        var delta=c.getBlock().getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        var hit=p.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit!=null&&c.getBlock().equals(hit.getHitBlock());
    }
    com.holovin.vitia.runtime.BreadExecution.Result executeCoreWheat(Location home,Mannequin body,WanderController nav,Backpack bag){
        var refused=com.holovin.vitia.runtime.BreadExecution.Result.REFUSED;
        if(!org.bukkit.Bukkit.isPrimaryThread()||body==null||!body.isValid()||body.isDead()||movingStock())return refused;
        for(var p:coreWheatStockTargets(home,nav,bag)){
            if(!coreWheatStockReach(nav,bag,p,body.getLocation(),body.getEyeLocation()))continue;
            Chest c=chestAt(p);
            if(!owned(c))continue;
            Inventory inv=c.getBlockInventory();
            var result=com.holovin.vitia.runtime.WheatWithdrawal.execute(new com.holovin.vitia.runtime.WheatWithdrawal.Port(){
                public boolean safe(){return !movingStock()&&body.isValid()&&!body.isDead()
                    &&coreWheatStockReach(nav,bag,p,body.getLocation(),body.getEyeLocation());}
                public com.holovin.vitia.runtime.WheatWithdrawal.Stock stock(){
                    return new com.holovin.vitia.runtime.WheatWithdrawal.Stock(bag.count(Material.WHEAT),amount(inv,Material.WHEAT));}
                public int capacity(){return bag.plainCapacity(Material.WHEAT);}
                public boolean transfer(int count){
                    if(!safe()||count!=com.holovin.vitia.runtime.WheatWithdrawal.missing(bag.count(Material.WHEAT)))return false;
                    var before=inv.getStorageContents();
                    var after=before.clone();
                    int remaining=count;
                    for(int i=0;i<after.length&&remaining>0;i++){
                        var slot=after[i];
                        if(!plain(slot,Material.WHEAT))continue;
                        int take=Math.min(remaining,slot.getAmount());
                        if(take==slot.getAmount())after[i]=null;
                        else {after[i]=slot.clone();after[i].setAmount(slot.getAmount()-take);}
                        remaining-=take;
                    }
                    if(remaining!=0)return false;
                    // Debit the real chest first. Restore exact contents if the durable
                    // backpack insertion refuses. An exception is UNCERTAIN, never replayed.
                    inv.setStorageContents(after);
                    if(!bag.add(new ItemStack(Material.WHEAT,count))){
                        inv.setStorageContents(before);return false;
                    }
                    return true;
                }
            });
            if(result!=refused){nextProbe=0;nextPantryScan=0;return result;}
        }
        return refused;
    }
    private static Map<String,Integer> corePlainStock(java.util.List<ItemStack> items){
        var result=new java.util.HashMap<String,Integer>();
        for(ItemStack item:items)if(!empty(item)&&!item.hasItemMeta())result.merge(item.getType().name(),item.getAmount(),Integer::sum);
        return result;
    }
    private static boolean coreStorageReach(Mannequin body,WanderController nav,Location p){
        if(!body.isValid()||body.isDead()||!body.getWorld().equals(p.getWorld())||body.getLocation().distanceSquared(p)>16)return false;
        Block block=p.getBlock();
        if(!nav.repairStandSafe(body.getLocation(),block))return false;
        var eye=body.getEyeLocation();var delta=block.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        var hit=body.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit!=null&&block.equals(hit.getHitBlock());
    }

    private static int corePlainPickLife(ItemStack item){
        if(item==null||item.getType()!=Material.IRON_PICKAXE||item.getAmount()!=1
                ||!(item.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable damage))return 0;
        var plain=new ItemStack(Material.IRON_PICKAXE);
        var meta=(org.bukkit.inventory.meta.Damageable)plain.getItemMeta();meta.setDamage(damage.getDamage());plain.setItemMeta(meta);
        return item.isSimilar(plain)?Material.IRON_PICKAXE.getMaxDurability()-damage.getDamage():0;
    }
    private ItemStack coreSurplusStack(Backpack bag,Chest chest){
        if(bag.usedSlots()<20||movingStock()||!owned(chest))return null;
        var items=bag.snapshot();var inv=chest.getBlockInventory();
        long plainPicks=items.stream().filter(i->corePlainPickLife(i)>0).count();
        ItemStack best=null;int rank=Integer.MAX_VALUE;
        for(ItemStack item:items){
            if(empty(item)||reservedSupply(item.getType())||exactRoom(inv,item)<item.getAmount())continue;
            Material m=item.getType();int candidate=Integer.MAX_VALUE;
            if(bag.usedSlots()>21&&corePlainPickLife(item)>0&&plainPicks>1
                    &&com.holovin.vitia.runtime.CapacityPreparation.sparePick(corePlainPickLife(item),
                        items.stream().filter(other->other!=item).mapToInt(StorageBrain::corePlainPickLife).max().orElse(0))){
                // Equal-quality spares are surplus too. At least one ready pick remains.
                candidate=0;
            }else if(!item.hasItemMeta()&&bag.usedSlots()>21&&m==Material.WHEAT_SEEDS
                    &&com.holovin.vitia.runtime.CapacityPreparation.seedSurplus(bag.count(m),item.getAmount()))candidate=1;
            else if(!item.hasItemMeta()&&StockAccessPolicy.roomMaterial(m.name()))candidate=2;
            if(candidate<rank){rank=candidate;best=item;}
        }
        return best;
    }
    private boolean coreSurplusRoom(Backpack bag,Chest chest){return coreSurplusStack(bag,chest)!=null;}
    java.util.List<Location> coreSurplusTargets(Location home,Backpack bag){
        if(home==null||bag.usedSlots()<20||movingStock())return java.util.List.of();
        return ownedSlots(home).stream().limit(16).filter(p->
            p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)&&coreSurplusRoom(bag,chestAt(p))).toList();
    }
    boolean coreSurplusReach(WanderController nav,Backpack bag,Location p,Location stand,Location eye){
        if(!stand.getWorld().equals(p.getWorld())||stand.distanceSquared(p)>16
                ||!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))return false;
        Chest c=chestAt(p);
        if(!coreSurplusRoom(bag,c)||!nav.repairStandSafe(stand,c.getBlock()))return false;
        var delta=c.getBlock().getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        var hit=p.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit!=null&&c.getBlock().equals(hit.getHitBlock());
    }

    java.util.List<Location> coreRecipeTargets(Location home,Backpack bag,Material material,int count){
        if(home==null||movingStock()||bag.plainCapacity(material)<count)return java.util.List.of();
        return ownedSlots(home).stream().limit(16).filter(p->{
            if(!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))return false;
            Chest c=chestAt(p);
            return owned(c)&&amount(c.getBlockInventory(),material)>=count;
        }).toList();
    }
    boolean coreRecipeReach(WanderController nav,Backpack bag,Location p,Location stand,Location eye,Material material,int count){
        if(!stand.getWorld().equals(p.getWorld())||stand.distanceSquared(p)>16
                ||!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)||bag.plainCapacity(material)<count||movingStock())return false;
        Chest c=chestAt(p);
        if(!owned(c)||amount(c.getBlockInventory(),material)<count||!nav.repairStandSafe(stand,c.getBlock()))return false;
        var delta=c.getBlock().getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        var hit=p.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit!=null&&c.getBlock().equals(hit.getHitBlock());
    }

    java.util.Set<String> shadowRecipeStock(Location home,Mannequin body,WanderController nav,Backpack bag){
        if(home==null)return java.util.Set.of();
        int iron=0,sticks=0,checked=0,nearIron=0,nearSticks=0,nearBamboo=0;
        boolean room=false;
        for(Location p:ownedSlots(home)){
            if(checked++>=16)break;
            Chest c=chestAt(p);if(!owned(c))continue;
            iron+=amount(c.getBlockInventory(),Material.IRON_INGOT);
            sticks+=amount(c.getBlockInventory(),Material.STICK);
            if(body!=null&&body.isValid()&&!body.isDead()&&body.getWorld().equals(p.getWorld())
                    &&body.getLocation().distanceSquared(p)<=16&&nav.repairStandSafe(body.getLocation(),c.getBlock())){
                var eye=body.getEyeLocation();
                var delta=c.getBlock().getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
                if(delta.lengthSquared()>=.001&&delta.lengthSquared()<=9){
                    var hit=body.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
                    if(hit!=null&&c.getBlock().equals(hit.getHitBlock())){
                        nearIron=Math.max(nearIron,corePlainStock(java.util.Arrays.asList(c.getBlockInventory().getStorageContents())).getOrDefault("IRON_INGOT",0));
                        nearSticks=Math.max(nearSticks,corePlainStock(java.util.Arrays.asList(c.getBlockInventory().getStorageContents())).getOrDefault("STICK",0));
                        nearBamboo=Math.max(nearBamboo,corePlainStock(java.util.Arrays.asList(c.getBlockInventory().getStorageContents())).getOrDefault("BAMBOO",0));
                        if(coreSurplusRoom(bag,c))room=true;
                    }
                }
            }
        }
        var facts=new java.util.HashSet<String>();
        if(iron>=3)facts.add("storage.iron3");
        if(sticks>=2)facts.add("storage.stick2");
        if(nearIron>=3)facts.add("storage.iron3.near");
        if(nearSticks>=2)facts.add("storage.stick2.near");
        if(nearBamboo>=4)facts.add("storage.bamboo4.near");
        if(room)facts.add("storage.room_recipe_one_stack");
        return java.util.Set.copyOf(facts);
    }
    int stock(Location home,Material m){
        if(home==null)return 0;
        int n=0;for(Location p:ownedSlots(home)){Chest c=chestAt(p);if(owned(c))n+=amount(c.getBlockInventory(),m);}
        return n;
    }
    // A project requests only its missing ingredients, from marked owned chests.
    // The real chest slot is changed only after successful backpack insertion.
    private record SupplyAccess(Location chest,Location stand,int distance){}
    private Location supplyStand(Mannequin body,WanderController nav,Location home,Location p){
        Chest c=chestAt(p);if(!owned(c))return null;
        Location here=body.getLocation();
        if(nav.repairStandSafe(here,c.getBlock())&&visible(body,c.getBlock())){
            saveStandScan(p,"actual body stand="+xyz(here)+"; visible; no grid scan needed");return here;
        }
        // A chest can be reached from two blocks away or from another level.
        // Match the exact interaction ray and the actual reversible route.
        Location best=null;int distance=Integer.MAX_VALUE;long now=System.currentTimeMillis();
        int deferred=0,unsafe=0,hidden=0,unreachable=0,reachable=0;
        var examples=new java.util.ArrayList<String>();
        char[][][] grid=new char[4][5][5];
        for(char[][] layer:grid)for(char[] row:layer)java.util.Arrays.fill(row,'C');
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-1;dy<=2;dy++){
            if(dx==0&&dz==0)continue;
            Location q=new Location(p.getWorld(),p.getBlockX()+dx+.5,p.getBlockY()+dy,p.getBlockZ()+dz+.5);
            char code;
            if(stockStandRetry.getOrDefault(standKey(p,q),0L)>now){deferred++;code='D';}
            else if(!nav.canStand(q)){unsafe++;code='X';
                if(examples.size()<12)examples.add(xyz(q)+" footing/headroom: "+nav.stockStandDetail(q));}
            else if(!EstateBrain.view(q,c.getBlock(),true)){hidden++;code='V';
                if(examples.size()<12)examples.add(xyz(q)+" ray: "+stockRayDetail(q.clone().add(0,1.62,0),c.getBlock()));}
            else {
                int d=nav.stockDistance(here,q);
                if(d==Integer.MAX_VALUE){unreachable++;code='R';
                    if(examples.size()<12)examples.add(xyz(q)+" visible but no bounded reversible route");}
                else {reachable++;code='O';}
                if(d<distance){best=q;distance=d;}
            }
            grid[dy+1][dz+2][dx+2]=code;
        }
        if(best!=null)stockRoutePlans++;
        var map=new StringBuilder();
        for(int i=0;i<grid.length;i++){
            map.append(" y=").append(p.getBlockY()+i-1).append(':');
            for(char[] row:grid[i])map.append(' ').append(row);
        }
        saveStandScan(p,"origin="+xyz(here)+" best="+(best==null?"none":xyz(best)+" steps="+distance)
                +" | reachable="+reachable+" deferred="+deferred+" unsafe="+unsafe+" hidden="+hidden+" noRoute="+unreachable
                +" |"+map+" | examples="+examples);
        return best;
    }
    boolean takeSupply(Mannequin body,WanderController nav,Backpack bag,Location home,Material m,int target){
        if(home==null||!home.getWorld().equals(body.getWorld())||body.getLocation().distanceSquared(home)>24*24
                ||target<=bag.count(m)||movingStock()||estate==null)return false;
        long now=System.currentTimeMillis();int total=stock(home,m);
        projectSupplyState=m.name()+" carried="+bag.count(m)+" target="+target+" stored="+total;
        if(total<=0){projectSupplyState+="; no plain owned stock";return false;}
        var options=new java.util.ArrayList<SupplyAccess>();
        for(Location p:ownedSlots(home)){
            Chest c=chestAt(p);if(!owned(c)||amount(c.getBlockInventory(),m)==0)continue;
            if(routeDeferred(p,now)){accessReason(p,"temporarily deferred");continue;}
            Location stand=supplyStand(body,nav,home,p);
            if(stand==null){deferChestAt(p,now);accessReason(p,"no verified visible work stand");continue;}
            int d=body.getLocation().distanceSquared(stand)<=.12?0:nav.stockDistance(body.getLocation(),stand);
            if(d==Integer.MAX_VALUE){deferChestAt(p,now);accessReason(p,"work stand route unavailable");continue;}
            options.add(new SupplyAccess(p,stand,d));
        }
        options.sort(java.util.Comparator.comparingInt(SupplyAccess::distance));
        for(SupplyAccess option:options){
            Location p=option.chest(),stand=option.stand();Chest c=chestAt(p);if(!owned(c))continue;
            if(body.getLocation().distanceSquared(stand)>.12){
                if(stockApproachAllowed(p,stand,body.getLocation(),now)&&nav.approachStock(body,stand)){
                    projectReserve.put(m,now+90000);projectSupplyState+="; approaching "+cellKey(p);
                    return work(nav,"fetching project supply "+m.name());
                }
                deferStand(p,stand,now);continue;
            }
            if(!visible(body,c.getBlock())){deferStand(p,stand,now);continue;}
            chestReached(p);
            if(now<nextTransfer)return work(nav,"opening owned supply chest");
            Inventory inv=c.getBlockInventory();
            for(int j=0;j<inv.getSize();j++){
                ItemStack old=inv.getItem(j);if(!plain(old,m))continue;
                int n=Math.min(old.getAmount(),target-bag.count(m));if(n<=0)return false;
                ItemStack item=old.clone();item.setAmount(n);
                if(!bag.add(item)){projectSupplyState+="; backpack cannot fit "+n;accessReason(p,"backpack capacity");continue;}
                if(n==old.getAmount())inv.setItem(j,null);else{ItemStack left=old.clone();left.setAmount(old.getAmount()-n);inv.setItem(j,left);}
                traceStock("project withdrawal chest="+xyz(p)+" slot="+(j+1)+" "+m+" x"+n+" carried="+bag.count(m));
                projectReserve.put(m,now+90000);projectWithdrawals++;projectItems+=n;taken+=n;
                nextTransfer=now+700;nextProbe=0;nextPantryScan=0;planned=null;body.swingMainHand();
                projectSupplyState+="; withdrew "+n+" from "+cellKey(p);
                return work(nav,"withdrew project supply "+m.name()+" x"+n);
            }
        }
        projectSupplyState+="; no usable transfer now";return false;
    }
    boolean mergeHomeStacks(Mannequin body,WanderController nav,Location home){
        if(home==null||body.getLocation().distanceSquared(home)>.12||movingStock()||System.currentTimeMillis()<nextTransfer)return false;
        Chest c=chest(home);if(!owned(c)||!visible(body,c.getBlock()))return false;
        Inventory inv=c.getBlockInventory();
        for(int a=0;a<inv.getSize();a++){
            ItemStack first=inv.getItem(a);if(empty(first)||first.hasItemMeta()||first.getAmount()>=first.getMaxStackSize())continue;
            for(int b=a+1;b<inv.getSize();b++){
                ItemStack second=inv.getItem(b);if(empty(second)||!first.isSimilar(second))continue;
                int n=Math.min(first.getMaxStackSize()-first.getAmount(),second.getAmount());if(n<=0)continue;
                ItemStack merged=first.clone();merged.setAmount(first.getAmount()+n);inv.setItem(a,merged);
                if(n==second.getAmount())inv.setItem(b,null);else{ItemStack left=second.clone();left.setAmount(second.getAmount()-n);inv.setItem(b,left);}
                sortedStacks++;nextTransfer=System.currentTimeMillis()+700;nextProbe=0;nextPantryScan=0;planned=null;body.swingMainHand();return work(nav,"merged equivalent owned chest stacks");
            }
        }
        return false;
    }
    boolean takeBoards(Mannequin body,WanderController nav,Backpack bag,Location home,int target){
        int need=target-IslandBuilder.plankCount(bag);if(need<=0)return false;
        int carriedLogs=0;for(Material m:Woodwork.LOG_TYPES)carriedLogs+=bag.count(m);
        for(Material m:Material.values())if(m.name().endsWith("_LOG")&&bag.count(m)>0&&!SupplyPolicy.reserveLogsForFuel(carriedLogs,bag.count(Material.TORCH),bag.count(Material.COAL)+bag.count(Material.CHARCOAL))){
            String name=m.name().replace("STRIPPED_","").replace("_LOG","_PLANKS");
            Material boards=Material.matchMaterial(name);
            if(boards!=null&&bag.craft(Map.of(m,1),new ItemStack(boards,4)))return work(nav,"crafted carried logs into project boards");
        }
        for(Material m:Woodwork.BOARD_TYPES)if(stock(home,m)>0&&takeSupply(body,nav,bag,home,m,bag.count(m)+need))return true;
        for(Material m:Material.values())if(m.name().endsWith("_LOG")&&stock(home,m)>0&&takeSupply(body,nav,bag,home,m,bag.count(m)+Math.max(1,(need+3)/4)))return true;
        return false;
    }
    // Rank actual accessible chest/stack pairs rather than picking a material
    // first. A reserved expedition slot may be used only if free slots remain.
    private record StoneAccess(Location chest,Location stand,Material material,int distance,int quantity,int score){}
    boolean packSupport(Mannequin body,WanderController nav,Backpack bag,Location home,int target,int free){
        int need=target-MaterialEconomy.supportCount(bag);
        if(need<=0||home==null||!home.getWorld().equals(body.getWorld())||body.getLocation().distanceSquared(home)>24*24||movingStock())return false;
        long now=System.currentTimeMillis();
        expeditionStoneState="need "+need+"; owned stock="+buildingStoneStock(home);
        traceStock("expedition request need="+need+" target="+target+" slots="+bag.usedSlots()+" reservedFree="+free+" origin="+xyz(body.getLocation()));
        var candidates=new java.util.ArrayList<StoneAccess>();
        for(Location p:ownedSlots(home)){
            Chest c=chestAt(p);if(!owned(c))continue;
            Inventory inv=c.getBlockInventory();
            boolean eligible=MaterialEconomy.STONE.stream().anyMatch(mat->amount(inv,mat)>0&&(bag.count(mat)>0||bag.usedSlots()<27-free));
            if(!eligible){traceStock("expedition skip chest="+xyz(p)+" no fitting plain stone or reserved slot limit");continue;}
            if(routeDeferred(p,now)){accessReason(p,"temporarily deferred");continue;}
            Location stand=supplyStand(body,nav,home,p);
            if(stand==null){deferChestAt(p,now);accessReason(p,"no reversible visible stock stand");continue;}
            int d=nav.stockDistance(body.getLocation(),stand);
            if(d==Integer.MAX_VALUE)continue;
            for(Material mat:MaterialEconomy.STONE){
                int qty=Math.min(need,amount(inv,mat));
                if(qty<=0||bag.count(mat)==0&&bag.usedSlots()>=27-free)continue;
                int score=StockLogistics.score(d,bag.count(mat)>0,qty);
                candidates.add(new StoneAccess(p,stand,mat,d,qty,score));
            }
        }
        candidates.sort(java.util.Comparator.comparingInt(StoneAccess::score).reversed());
        for(StoneAccess option:candidates){
            Location p=option.chest(),stand=option.stand();Chest c=chestAt(p);
            if(!owned(c)||routeDeferred(p,now)||stockStandRetry.getOrDefault(standKey(p,stand),0L)>now)continue;
            if(body.getLocation().distanceSquared(stand)>.12){
                if(stockApproachAllowed(p,stand,body.getLocation(),now)&&nav.approachStock(body,stand)){
                    expeditionStoneState="walking to owned "+option.material()+" via "+option.distance()+" reversible steps";
                    return work(nav,expeditionStoneState);
                }
                deferStand(p,stand,now);continue;
            }
            if(!visible(body,c.getBlock())){deferStand(p,stand,now);continue;}
            chestReached(p);
            if(now<nextTransfer)return work(nav,"opening expedition stone chest");
            Inventory inv=c.getBlockInventory();
            for(int j=0;j<inv.getSize();j++){
                ItemStack old=inv.getItem(j);if(!plain(old,option.material()))continue;
                int n=Math.min(need,old.getAmount());
                // Existing stacks may be merged even at the slot limit.
                n=StockLogistics.fit(n,bag.count(option.material()),option.material().getMaxStackSize(),bag.usedSlots()<27-free);
                if(n<=0){traceStock("expedition fit rejected chest="+xyz(p)+" material="+option.material()+" slots="+bag.usedSlots());continue;}
                ItemStack item=old.clone();item.setAmount(n);
                if(!bag.add(item)){traceStock("expedition bag insertion rejected chest="+xyz(p)+" "+option.material()+" x"+n);continue;}
                if(n==old.getAmount())inv.setItem(j,null);else{ItemStack left=old.clone();left.setAmount(old.getAmount()-n);inv.setItem(j,left);}
                traceStock("withdrawal chest="+xyz(p)+" slot="+(j+1)+" "+option.material()+" x"+n+" chest stack "+old.getAmount()+"->"+(old.getAmount()-n)+" carriedSupport="+MaterialEconomy.supportCount(bag));
                taken+=n;expeditionStoneWithdrawn+=n;projectReserve.put(option.material(),now+90000);
                nextTransfer=now+700;nextProbe=0;nextPantryScan=0;planned=null;
                expeditionStoneState="withdrew "+n+" "+option.material()+"; carried "+MaterialEconomy.supportCount(bag)+"/"+target;
                body.swingMainHand();return work(nav,expeditionStoneState);
            }
        }
        expeditionStoneState+="; no reachable fitting stack";
        return false;
    }
    boolean takeBuildingStone(Mannequin body,WanderController nav,Backpack bag,Location home,int target){
        int need=target-MaterialEconomy.supportCount(bag);if(need<=0)return false;
        var materials=new java.util.ArrayList<>(MaterialEconomy.STONE);
        materials.sort(java.util.Comparator.<Material>comparingInt(m->bag.count(m)>0?0:1)
                .thenComparing(java.util.Comparator.comparingInt((Material m)->stock(home,m)).reversed()));
        for(Material m:materials)if(stock(home,m)>0&&takeSupply(body,nav,bag,home,m,bag.count(m)+need))return true;
        return false;
    }
    int buildingStoneStock(Location home){return MaterialEconomy.STONE.stream().mapToInt(m->stock(home,m)).sum();}
    boolean recycleBones(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(bag.count(Material.BONE_MEAL)>=12)return false;
        if(bag.count(Material.BONE)>0&&bag.craft(Map.of(Material.BONE,1),new ItemStack(Material.BONE_MEAL,3))){
            bonesRecycled++;mealMade+=3;return work(nav,"crafted bone meal from mob loot");
        }
        if(stock(home,Material.BONE_MEAL)>0&&takeSupply(body,nav,bag,home,Material.BONE_MEAL,12))return true;
        return stock(home,Material.BONE)>0&&takeSupply(body,nav,bag,home,Material.BONE,4);
    }
    private long nextRecycle,nextOrganize,relocationDeadline,compostReserveUntil;
    private boolean compostBatchAdvanced;
    private Location compostStand;
    private long compostRetry;
    boolean carriedCompostReady(Backpack bag,long now){return bag.count(Material.WHEAT_SEEDS)>24&&now>=compostRetry;}
    private boolean deferCompost(long now,String reason){
        if(compostStand!=null){compostDeferred.put(cellKey(compostStand),now+180000);compostAccessStalls++;}
        compostStand=null;compostApproach.reset();compostRetry=now+60000;compostReserveUntil=0;state=reason;return false;
    }
    private int compostAccessStalls;
    private final Map<String,Long> compostDeferred=new java.util.HashMap<>();
    private static String cellKey(Location p){return p.getWorld().getUID()+":"+p.getBlockX()+","+p.getBlockY()+","+p.getBlockZ();}
    private Location compostWorkStand(Mannequin body,WanderController nav,Block block,long now){
        Location here=body.getLocation();Location best=null;int length=Integer.MAX_VALUE;
        compostDeferred.values().removeIf(t->t<=now);
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-1;dy<=1;dy++){
            if(dx==0&&dz==0)continue;
            Location p=block.getLocation().add(dx+.5,dy,dz+.5);
            if(compostDeferred.containsKey(cellKey(p))||!nav.repairStandSafe(p,block))continue;
            var eye=p.clone().add(0,1.62,0);var delta=block.getLocation().add(.5,.8,.5).toVector().subtract(eye.toVector());
            if(delta.lengthSquared()>9||delta.lengthSquared()<.001)continue;
            var hit=p.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
            if(hit!=null&&!block.equals(hit.getHitBlock()))continue;
            int n=nav.timberDistance(here,p);if(n<length){length=n;best=p;}
        }
        return best;
    }
    private int composted,mealMade,sortedStacks,relocatedChests;
    private ItemStack relocationItem;private Location relocationTarget;
    private String state="waiting for home";
    private boolean reserveExpedition;
    void reserveExpedition(boolean active){if(active!=reserveExpedition){reserveExpedition=active;nextProbe=0;planned=null;}}
    private static Location position(Location home){return home.clone().add(1,0,1);}
    private static Chest chest(Location home){
        if(home==null)return null;
        return chestAt(position(home));
    }
    private static Chest chestAt(Location p){
        if(p==null||!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4))return null;
        Block block=p.getBlock();
        if(block.getType()!=Material.CHEST||
                !(block.getBlockData() instanceof org.bukkit.block.data.type.Chest data)||
                data.getType()!=org.bukkit.block.data.type.Chest.Type.SINGLE)return null;
        return block.getState() instanceof Chest c?c:null;
    }
    private static boolean owned(Chest c){
        return c!=null&&c.getPersistentDataContainer().has(OWNER,PersistentDataType.BYTE);
    }
    static boolean registered(Location p){return owned(chestAt(p));}
    static int used(Location p){Chest c=chestAt(p);if(!owned(c))return 0;int n=0;for(ItemStack s:c.getBlockInventory().getStorageContents())if(!empty(s))n++;return n;}
    static void markNew(Block block){
        if(block.getState() instanceof Chest c){
            c.getPersistentDataContainer().set(OWNER,PersistentDataType.BYTE,(byte)1);
            c.update(false,false);
        }
    }
    private static boolean plain(ItemStack s,Material m){return s!=null&&s.getType()==m&&!s.hasItemMeta()&&s.getAmount()>0;}
    private static boolean empty(ItemStack s){return s==null||s.getType().isAir();}
    private static int amount(Inventory inv,Material m){
        int n=0;for(ItemStack s:inv.getStorageContents())if(plain(s,m))n+=s.getAmount();return n;
    }
    private static int room(Inventory inv,Material m){
        int n=0;int max=new ItemStack(m).getMaxStackSize();
        for(ItemStack s:inv.getStorageContents()){
            if(empty(s))n+=max;else if(plain(s,m))n+=Math.max(0,max-s.getAmount());
        }return n;
    }
    private static int low(Material m){
        return switch(m){case WHEAT_SEEDS->10;case STICK->4;case DIRT->8;
            case COBBLESTONE->24;case COAL,CHARCOAL->4;case WHEAT,CARROT,RAW_IRON,IRON_INGOT->6;
            case WHITE_WOOL->3;case EGG,FEATHER,LEATHER->0;default->4;};
    }
    private static int high(Material m){
        return switch(m){case WHEAT_SEEDS->24;case STICK,COAL,CHARCOAL->16;
            case DIRT,COBBLESTONE,COBBLED_DEEPSLATE->48;case RAW_COPPER,RAW_GOLD,DIAMOND,REDSTONE,LAPIS_LAZULI,EMERALD->8;case WHEAT,CARROT->12;case EGG,FEATHER,LEATHER->0;
            case WHITE_WOOL->6;case RAW_IRON,IRON_INGOT->16;default->32;};
    }
    private static String toolFamily(Material m){
        String n=m.name();
        for(String suffix:new String[]{"_PICKAXE","_AXE","_SHOVEL","_HOE","_SWORD"})
            if(n.endsWith(suffix))return suffix;
        return null;
    }
    private static int toolTier(Material m){
        String n=m.name();
        if(n.startsWith("NETHERITE_"))return 6;
        if(n.startsWith("DIAMOND_"))return 5;
        if(n.startsWith("IRON_"))return 4;
        if(n.startsWith("STONE_"))return 3;
        if(n.startsWith("GOLDEN_"))return 2;
        return 1;
    }
    private static int toolQuality(ItemStack stack){
        int left=stack.getType().getMaxDurability();
        if(stack.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable d)left-=d.getDamage();
        return toolTier(stack.getType())*10000+Math.max(0,left);
    }
    private static int exactRoom(Inventory inv,ItemStack item){
        if(inv==null)return 0;
        int n=0;for(ItemStack s:inv.getStorageContents()){
            if(empty(s))n+=item.getMaxStackSize();
            else if(s.isSimilar(item))n+=Math.max(0,s.getMaxStackSize()-s.getAmount());
        }
        return n;
    }
    private Transfer unload(Backpack bag,Inventory inv){
        if(inv==null)return null;
        var items=bag.snapshot();
        var best=new java.util.HashMap<String,Integer>();
        for(int i=0;i<items.size();i++){
            ItemStack a=items.get(i);String family=toolFamily(a.getType());
            if(family==null)continue;
            Integer old=best.get(family);
            if(old==null||toolQuality(a)>toolQuality(items.get(old)))best.put(family,i);
        }
        for(int i=0;i<items.size();i++){
            ItemStack a=items.get(i);String family=toolFamily(a.getType());
            if(family!=null&&best.get(family)!=i&&!reservedSupply(a.getType())&&exactRoom(inv,a)>0)
                return new Transfer(a.getType(),1,false,bag.usedSlots()>=23?230:155,a);
        }
        if(bag.usedSlots()<22)return null;
        // Move optional materials as full stacks to actually free slots.
        // Never dispose of items or move the last tool, food, seeds or torches.
        for(Material m:new Material[]{Material.POPPY,Material.OAK_FENCE_GATE,Material.BAMBOO,Material.SAND,
                Material.GRAVEL,Material.RAW_COPPER,Material.RAW_GOLD,Material.REDSTONE,Material.LAPIS_LAZULI,
                Material.EMERALD,Material.DIAMOND,Material.FEATHER,Material.EGG,Material.LEATHER,Material.WHITE_WOOL,Material.LEAD,Material.RAW_IRON,Material.COPPER_INGOT}){
            for(ItemStack a:items)if(a.getType()==m&&!reservedSupply(m)&&(!MaterialEconomy.stone(m)||MaterialEconomy.canSpend(MaterialEconomy.supportCount(bag),a.getAmount(),16))&&exactRoom(inv,a)>=a.getAmount())
                return new Transfer(m,a.getAmount(),false,225,a);
        }
        // Free room for timber and other gathering jobs using the same
        // nonessential stack allowlist as expedition packing.
        for(ItemStack a:items)if(!(a.getType().name().endsWith("_SAPLING")&&bag.count(a.getType())<=2)
                &&SupplyPolicy.expeditionStowRank(a.getType().name(),bag.usedSlots(),5,
                a.getAmount(),exactRoom(inv,a),reservedSupply(a.getType()))==4)
            return new Transfer(a.getType(),a.getAmount(),false,225,a);
        // Preserve planting and compost reserves, but free complete surplus seed stacks.
        if(System.currentTimeMillis()>=compostReserveUntil&&!reservedSupply(Material.WHEAT_SEEDS)){
            int seeds=bag.count(Material.WHEAT_SEEDS);
            for(ItemStack a:items)if(a.getType()==Material.WHEAT_SEEDS
                    &&seeds-a.getAmount()>=24&&exactRoom(inv,a)>=a.getAmount())
                return new Transfer(Material.WHEAT_SEEDS,a.getAmount(),false,225,a);
        }
        // Bundles are stored intact, including their contents; never discarded.
        for(ItemStack a:items)if(a.getType().name().endsWith("BUNDLE")&&!reservedSupply(a.getType())&&exactRoom(inv,a)>=a.getAmount())
            return new Transfer(a.getType(),a.getAmount(),false,225,a);
        return null;
    }
    private Transfer choose(Backpack bag,Inventory inv,double food,boolean needSeeds){
        int reserve=bag.foodReserve();
        // A stored meal beats a speculative search. Only durable ready-to-eat
        // foods are stored; raw food and planting carrots/berries stay in bag.
        if(inv!=null&&(reserve<REFILL_BELOW||food<=12&&reserve<REFILL_FOOD)&&bag.usedSlots()<27){
            for(Material m:FOODS){
                int n=Math.min(amount(inv,m),Math.max(1,(REFILL_FOOD-reserve+SurvivalNeeds.nutrition(m)-1)/SurvivalNeeds.nutrition(m)));
                if(n>0)return new Transfer(m,n,true,food<=12?250:210);
            }
        }
        if(relocationItem!=null&&System.currentTimeMillis()<relocationDeadline)return null;
        // Dedicated expedition packing owns non-emergency transfers until ready.
        if(reserveExpedition){
            if(inv==null||food<14)return null;
            Transfer pressure=unload(bag,inv);
            if(pressure!=null&&bag.usedSlots()>=22)return pressure;
            // Keep the preferred travel ration and transfer genuine surplus to the pantry.
            if(reserve>CARRY_FOOD+5&&cachedPantry<PANTRY_TARGET&&readyNutrition(inv)<PANTRY_TARGET)for(Material m:FOODS){
                int nutrition=SurvivalNeeds.nutrition(m);if(nutrition<=0)continue;
                int n=Math.min(Math.min(bag.count(m),(reserve-CARRY_FOOD-5)/nutrition),room(inv,m));
                if(n>0)return new Transfer(m,Math.min(n,16),false,185);
            }
            // Do not unload reserved food, pickaxes, torches, support stone or fuel.
            // Store only surplus non-loadout materials, retaining planting stock.
            for(Material m:new Material[]{Material.WHEAT_SEEDS,Material.TUFF,Material.SAND,Material.SANDSTONE,Material.DIORITE,Material.ANDESITE,Material.GRANITE,Material.RAW_COPPER,Material.RAW_GOLD,Material.REDSTONE,Material.LAPIS_LAZULI,Material.DIAMOND,Material.EMERALD}){
                if(reservedSupply(m)||m==Material.WHEAT_SEEDS&&System.currentTimeMillis()<compostReserveUntil)continue;
                int keep=m==Material.WHEAT_SEEDS?24:m==Material.SAND?8:0;
                int n=Math.min(bag.count(m)-keep,room(inv,m));
                if(MaterialEconomy.stone(m))n=Math.min(n,Math.max(0,MaterialEconomy.supportCount(bag)-MineProspecting.PREFERRED));
                if(n>0)return new Transfer(m,Math.min(n,32),false,85);
            }
            return null;
        }
        Transfer surplus=unload(bag,inv);
        if(surplus!=null&&(food>=14||bag.usedSlots()>=25&&food>8))return surplus;
        if(food<14)return null;
        if(inv!=null&&cachedPantry<PANTRY_TARGET&&readyNutrition(inv)<PANTRY_TARGET&&reserve>CARRY_FOOD+5)for(Material m:FOODS){
            int excess=Math.min(bag.count(m),(reserve-CARRY_FOOD-5)/SurvivalNeeds.nutrition(m));
            if(inv!=null)excess=Math.min(excess,room(inv,m));
            if(excess>0)return new Transfer(m,Math.min(16,excess),false,185);
        }
        for(Material m:STOCK){
            if(reservedSupply(m)||m==Material.WHEAT_SEEDS&&System.currentTimeMillis()<compostReserveUntil)continue;
            int limit=bag.usedSlots()>=26?Math.min(high(m),low(m)):bag.usedSlots()>=22?Math.min(high(m),low(m)+4):high(m);
            int excess=bag.count(m)-limit;
            if(MaterialEconomy.stone(m))excess=Math.min(excess,Math.max(0,MaterialEconomy.supportCount(bag)-16));
            int nutrition=SurvivalNeeds.nutrition(m);
            if(nutrition>0)excess=Math.min(excess,Math.max(0,(reserve-CARRY_FOOD-5)/nutrition));
            if(inv!=null)excess=Math.min(excess,room(inv,m));
            if(excess>0)return new Transfer(m,Math.min(32,excess),false,80);
        }
        if(inv!=null&&reserve>=CARRY_FOOD&&bag.usedSlots()<18)for(Material m:STOCK){
            if(m==Material.DIAMOND||m==Material.WHEAT_SEEDS&&!needSeeds)continue;
            int n=Math.min(amount(inv,m),low(m)-bag.count(m));
            if(n>0)return new Transfer(m,n,true,82);
        }
        return null;
    }
    private static int category(Material m){
        if(SurvivalNeeds.nutrition(m)>0||m==Material.WHEAT)return 0;
        String n=m.name();
        if(n.endsWith("_SEEDS")||n.endsWith("_HOE")||n.endsWith("_FENCE")||m==Material.BONE_MEAL||m==Material.EGG)return 1;
        if(m.isBlock()||n.endsWith("_LOG")||n.endsWith("_PLANKS"))return 2;
        return 3;
    }
    private int depositPreference(Location p,Location home,Material m){
        if(p.equals(position(home)))return category(m)==0?4:0;
        if(estate!=null){int i=estate.slots(home).indexOf(p);if(i==0)return category(m)==1||category(m)==3?5:1;if(i==1)return category(m)==2?5:1;}
        return -1;
    }
    private java.util.List<Location> ownedSlots(Location home){
        if(home==null)return java.util.List.of();
        var out=new java.util.LinkedHashSet<Location>();if(registered(position(home)))out.add(position(home));
        if(estate!=null)out.addAll(estate.storageSlots(home));return new java.util.ArrayList<>(out);
    }
    boolean recycleCooling(long now){return compostBatchAdvanced&&now<nextRecycle&&now<compostReserveUntil;}
    boolean recycle(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(estate==null||home==null||body.getLocation().distanceSquared(home)>18*18)return false;
        long now=System.currentTimeMillis();if(now<compostRetry)return false;
        if(now<nextRecycle){
            // Only a successful batch may reserve the stand through its cooldown.
            // A throttled unsuccessful probe must not claim productive work.
            return SupplyPolicy.holdCompostCooldown(compostBatchAdvanced,
                    compostStand!=null&&body.getLocation().distanceSquared(compostStand)<=.12,
                    bag.count(Material.WHEAT_SEEDS))
                    &&work(nav,"waiting for next compost batch");
        }
        compostBatchAdvanced=false;
        nextRecycle=now+500;
        var places=ownedSlots(home);int total=0;
        for(Location p:places){Chest c=chestAt(p);if(owned(c))total+=amount(c.getBlockInventory(),Material.WHEAT_SEEDS);}
        Location comp=estate.composter(home);
        if(comp==null||!comp.getWorld().isChunkLoaded(comp.getBlockX()>>4,comp.getBlockZ()>>4)||comp.getBlock().getType()!=Material.COMPOSTER){
            if(total<=64&&bag.count(Material.WHEAT_SEEDS)<=24)return false;
            return estate.installComposter(body,nav,bag,home);
        }
        Block block=comp.getBlock();
        if(!(block.getBlockData() instanceof org.bukkit.block.data.Levelled level))return false;
        if(bag.count(Material.WHEAT_SEEDS)<=24&&level.getLevel()<7){
            if(total<=64||bag.usedSlots()>=24||!SupplyPolicy.compostFits(reserveExpedition,bag.usedSlots()))return false;
            for(Location p:places){
                Chest c=chestAt(p);if(!owned(c)||routeDeferred(p,now))continue;
                Inventory inv=c.getBlockInventory();int n=Math.min(32,Math.min(total-64,amount(inv,Material.WHEAT_SEEDS)));if(n<=0)continue;
                Location stand=p.equals(position(home))&&nav.canStand(home)&&nav.timberDistance(body.getLocation(),home)!=Integer.MAX_VALUE?home:estate.workStand(p,body.getLocation(),nav,true);if(stand==null)continue;
                if(body.getLocation().distanceSquared(stand)>.12){
                    if(chestApproachAllowed(p,stand,body.getLocation(),now)&&nav.approachSupply(body,stand))return work(nav,"collecting surplus seeds for compost");
                    deferChestAt(p,now);continue;
                }
                if(!visible(body,c.getBlock())){deferChestAt(p,now);continue;}
                chestReached(p);
                for(int i=0;i<inv.getSize();i++){ItemStack old=inv.getItem(i);if(!plain(old,Material.WHEAT_SEEDS))continue;
                    int count=Math.min(n,old.getAmount());if(!bag.add(new ItemStack(Material.WHEAT_SEEDS,count)))return false;
                    if(count==old.getAmount())inv.setItem(i,null);else{old=old.clone();old.setAmount(old.getAmount()-count);inv.setItem(i,old);}
                    nextProbe=0;compostReserveUntil=now+45000;nextRecycle=now+1000;return work(nav,"withdrawn surplus seeds for compost");
                }
            }
            return false;
        }
        Location here=body.getLocation();
        if(compostStand!=null&&!nav.canStand(compostStand))return deferCompost(now,"composter stand obstructed");
        if(compostStand==null)compostStand=compostWorkStand(body,nav,block,now);
        Location stand=compostStand;
        if(stand==null){compostRetry=now+60000;compostReserveUntil=0;state="composter access deferred; other settlement work";return false;}
        if(here.distanceSquared(stand)>.12){
            if(!compostApproach.allowed(cellKey(stand),here.distanceSquared(stand),now))
                return deferCompost(now,"composter approach without progress; try another stand later");
            if(nav.approachProject(body,stand)){nextRecycle=now;return work(nav,"walking to composter");}
            return deferCompost(now,"composter route unavailable");
        }
        var eye=body.getEyeLocation();var delta=block.getLocation().add(.5,.8,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()>9||delta.lengthSquared()<.001)return deferCompost(now,"composter out of reach");
        var hit=body.getWorld().rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        if(hit!=null&&!block.equals(hit.getHitBlock()))return deferCompost(now,"composter not visible");
        compostApproach.reset();
        if(level.getLevel()==7){level.setLevel(Math.min(8,level.getMaximumLevel()));block.setBlockData(level,false);compostBatchAdvanced=true;nextRecycle=now+1000;return work(nav,"compost maturing");}
        if(level.getLevel()>=8){
            if(!SupplyPolicy.compostFits(reserveExpedition,bag.usedSlots())){compostRetry=now+30000;compostReserveUntil=0;state="composter deferred for expedition packing";return false;}
            if(!bag.add(new ItemStack(Material.BONE_MEAL,1))){compostRetry=now+30000;compostReserveUntil=0;state="composter output needs backpack space";return false;}
            level.setLevel(0);block.setBlockData(level,false);mealMade++;body.swingMainHand();return work(nav,"collected bone meal");
        }
        int available=Math.min(8,bag.count(Material.WHEAT_SEEDS)-24);
        if(available<=0)return false;
        // Same per-seed compost roll, but one atomic inventory commit for the
        // bounded batch. Stop at level seven; do not consume excess seeds.
        int height=level.getLevel(),consumed=0;
        while(consumed<available&&height<7){
            consumed++;
            if(height==0||java.util.concurrent.ThreadLocalRandom.current().nextDouble()<.3)height++;
        }
        if(consumed==0||!bag.consumePlain(Material.WHEAT_SEEDS,consumed)){compostRetry=now+30000;compostReserveUntil=0;state="compost inventory commit deferred";return false;}
        composted+=consumed;compostReserveUntil=now+45000;compostBatchAdvanced=true;
        level.setLevel(height);block.setBlockData(level,false);
        body.swingMainHand();nextRecycle=now+400;return work(nav,"composting surplus wheat seeds");
    }
    private boolean work(WanderController nav,String message){state=message;nav.setWorkState(message);return true;}
    boolean movingStock(){return relocationItem!=null&&System.currentTimeMillis()<relocationDeadline;}
    boolean organize(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(estate==null||home==null||body.getLocation().distanceSquared(home)>18*18)return false;
        long now=System.currentTimeMillis();if(now<nextOrganize)return false;nextOrganize=now+1000;
        if(relocationItem!=null&&now>=relocationDeadline){relocationItem=null;relocationTarget=null;nextProbe=0;}
        if(relocationItem!=null){
            Chest c=chestAt(relocationTarget);
            if(!owned(c)||exactRoom(c.getBlockInventory(),relocationItem)<relocationItem.getAmount()){relocationItem=null;relocationTarget=null;return false;}
            Location stand=estate.workStand(relocationTarget,body.getLocation(),nav,true);
            if(stand==null){relocationItem=null;relocationTarget=null;return false;}
            if(body.getLocation().distanceSquared(stand)>.12){nextOrganize=now+100;return nav.approachSupply(body,stand)&&work(nav,"carrying sorted stock to warehouse");}
            if(!visible(body,c.getBlock()))return false;
            Inventory inv=c.getBlockInventory();
            ItemStack moved=bag.takeExact(relocationItem,relocationItem.getAmount());
            if(moved==null){relocationItem=null;relocationTarget=null;return false;}
            var remainder=inv.addItem(moved);if(!remainder.isEmpty())for(ItemStack rest:remainder.values())bag.add(rest);
            relocationItem=null;relocationTarget=null;sortedStacks++;nextProbe=0;return work(nav,"stored sorted warehouse stock");
        }
        var destinations=estate.slots(home).stream().filter(StorageBrain::registered).toList();
        if(destinations.isEmpty())return false;
        // Transfer one real stack via the backpack, never remotely teleport
        // contents. Preserve the home pantry and never touch player chests.
        var sources=new java.util.ArrayList<Location>(estate.outdoorStorage(home));
        if(registered(position(home)))sources.add(position(home));
        for(Location source:sources){
            Chest c=chestAt(source);if(!owned(c))continue;
            Inventory inv=c.getBlockInventory();
            if(inv.isEmpty()&&!source.equals(position(home))){
                Location stand=estate.workStand(source,body.getLocation(),nav,true);if(stand==null)continue;
                if(body.getLocation().distanceSquared(stand)>.12){nextOrganize=now+100;return nav.approachSupply(body,stand)&&work(nav,"returning to empty outdoor chest");}
                if(!visible(body,c.getBlock())||!bag.add(new ItemStack(Material.CHEST)))return false;
                c.getBlock().setType(Material.AIR,false);estate.forgetCache(home,source);nav.groundsEdited(c.getBlock());relocatedChests++;return work(nav,"reclaimed empty outdoor chest");
            }
            for(int i=0;i<inv.getSize();i++){
                ItemStack old=inv.getItem(i);if(empty(old)||source.equals(position(home))&&(category(old.getType())==0||old.getType()==Material.WHEAT_SEEDS))continue;
                Location target=null;int best=-2;
                for(Location p:destinations){Chest d=chestAt(p);if(!owned(d)||exactRoom(d.getBlockInventory(),old)<old.getAmount())continue;int pref=depositPreference(p,home,old.getType());if(pref>best){best=pref;target=p;}}
                if(target==null)continue;
                Location stand=estate.workStand(source,body.getLocation(),nav,true);if(stand==null)continue;
                if(body.getLocation().distanceSquared(stand)>.12){nextOrganize=now+100;return nav.approachSupply(body,stand)&&work(nav,"collecting stock to sort");}
                if(!visible(body,c.getBlock())||!bag.add(old.clone()))return false;
                relocationItem=old.clone();relocationTarget=target;relocationDeadline=now+45000;inv.setItem(i,null);nextProbe=0;return work(nav,"collected stock for indoor warehouse");
            }
        }
        return false;
    }
    int priority(Location home,Backpack bag,double food,boolean needSeeds){
        long now=System.currentTimeMillis();
        if(home==null||now<nextRetry)return 0;
        if(now<nextProbe)return priority;
        nextProbe=now+1000;
        Chest c=chest(home);
        if(c!=null&&!owned(c)&&!c.getBlockInventory().isEmpty()){
            state="unmarked nonempty chest; leaving untouched";planned=null;return priority=0;
        }
        // Never install a second chest beside an existing invalid/double chest.
        Location p=position(home);
        if(!p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)){planned=null;return priority=0;}
        if(c==null&&!p.getBlock().getType().isAir()){state="storage slot obstructed";planned=null;return priority=0;}
        selected=position(home);
        planned=routeDeferred(selected,now)?null:choose(bag,owned(c)?c.getBlockInventory():null,food,needSeeds);
        if(c==null){
            if(!bag.has(Material.CHEST)&&IslandBuilder.plankCount(bag)<8){
                state="need eight planks for chest";planned=null;return priority=0;
            }
            // Install a chest before there is anything to deposit. Food emergencies still win.
            state="preparing home storage";
            return priority=food>14?110:0;
        }
        if(!owned(c)){state="registering empty home chest";return priority=food>14?100:0;}
        if(estate!=null)for(Location extra:estate.storageSlots(home)){
            Chest other=chestAt(extra);if(!owned(other)||routeDeferred(extra,now))continue;
            Transfer t=choose(bag,other.getBlockInventory(),food,needSeeds);
            if(t!=null&&(planned==null||t.priority()>planned.priority()||t.priority()==planned.priority()&&!t.withdraw()&&(depositPreference(extra,home,t.material())>depositPreference(selected,home,t.material())||depositPreference(extra,home,t.material())==depositPreference(selected,home,t.material())&&used(extra)<used(selected)))){planned=t;selected=extra;}
        }
        if(planned==null){state="no useful storage transfer";return priority=0;}
        return priority=planned.priority();
    }
    private boolean fail(String reason){
        state=reason;planned=null;priority=0;nextRetry=System.currentTimeMillis()+5000;return false;
    }
    private boolean visible(Mannequin body,Block block){
        var eye=body.getEyeLocation();var d=block.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(d.lengthSquared()<.001||d.lengthSquared()>9){
            traceStock("actual chest ray rejected "+xyz(block.getLocation())+" from="+xyz(body.getLocation())+" distance="+Math.sqrt(d.lengthSquared()));return false;
        }
        var hit=body.getWorld().rayTraceBlocks(eye,d.clone().normalize(),d.length(),FluidCollisionMode.NEVER,true);
        boolean ok=hit==null||hit.getHitBlock()!=null&&hit.getHitBlock().equals(block);
        if(!ok){Block obstacle=hit.getHitBlock();traceStock("actual chest ray blocked chest="+xyz(block.getLocation())+" from="+xyz(body.getLocation())+" hit="+(obstacle==null?"unknown":obstacle.getType()+"@"+xyz(obstacle.getLocation())));}
        return ok;
    }
    // Food-specific probe: unlike general upkeep, never select an unrelated
    // deposit or use hunger as a precondition for taking owned ready food.
    record ReserveFood(Location chest,Location stand){
        boolean recovery(){return stand==null;}
    }
    private long nextReserveAccess;
    private String reserveAccessState="idle";
    String reserveAccessState(){return reserveAccessState;}

    private Transfer reserveTransfer(Backpack bag,Inventory inv){
        if(bag.foodReserve()>=CARRY_FOOD)return null;
        for(Material m:FOODS){
            int value=SurvivalNeeds.nutrition(m);
            if(value<=0)continue;
            int n=Math.min(bag.plainCapacity(m),Math.min(amount(inv,m),(CARRY_FOOD-bag.foodReserve()+value-1)/value));
            if(n>0)return new Transfer(m,n,true,0);
        }
        return null;
    }
    ReserveFood probeReserveFood(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(movingStock()){reserveAccessState="stock in transit";return null;}
        long now=System.currentTimeMillis();
        Location recovery=null;double best=Double.POSITIVE_INFINITY;
        reserveAccessState="no owned food that fits";
        int checked=0;
        for(Location p:ownedSlots(home)){
            if(!nav.localWorkCell(p))continue;
            Chest c=chestAt(p);
            if(!owned(c)||reserveTransfer(bag,c.getBlockInventory())==null)continue;
            if(++checked>4)break;
            Location stand=supplyStand(body,nav,home,p);
            if(stand!=null&&nav.localWorkCell(stand)){
                reserveAccessState="verified pantry stand";return new ReserveFood(p,stand);
            }
            reserveAccessState="owned food; no verified route";
            double d=body.getLocation().distanceSquared(p);
            if(now>=nextReserveAccess&&nav.reserveAccessWindow(body.getLocation(),p)&&d<best){
                recovery=p;best=d;
            }
        }
        if(recovery!=null){
            // Inspection/repair is a bounded attempt, not a proven access or gain.
            reserveAccessState="owned food; access inspection offered";
            return new ReserveFood(recovery,null);
        }
        return null;
    }
    boolean refillReserve(Mannequin body,WanderController nav,Backpack bag,ReserveFood job){
        Chest c=chestAt(job.chest());
        if(movingStock()||!owned(c)||!nav.localWorkCell(job.chest()))return false;
        Inventory inv=c.getBlockInventory();
        Transfer t=reserveTransfer(bag,inv);
        if(t==null)return false;
        Location here=body.getLocation();
        if(job.recovery()){
            if(!nav.reserveAccessWindow(here,job.chest()))return false;
            if(!nav.repairStandSafe(here,c.getBlock())||!visible(body,c.getBlock())){
                int result=nav.repairStockAccess(body,job.chest());
                reserveAccessState="pantry access: "+(result==1?"working":result==2?"verified":"unavailable");
                if(result==1)return true;
                if(result!=2){
                    nextReserveAccess=System.currentTimeMillis()+30000;
                    nav.cancelStockAccess();return false;
                }
                if(!nav.repairStandSafe(body.getLocation(),c.getBlock())||!visible(body,c.getBlock()))return false;
            }
        }else{
            if(!nav.localWorkCell(job.stand())||!nav.canStand(job.stand()))return false;
            if(here.distanceSquared(job.stand())>.12)return nav.approachStock(body,job.stand());
            if(!visible(body,c.getBlock()))return false;
        }
        if(System.currentTimeMillis()<nextTransfer)return work(nav,"waiting for pantry transfer");
        boolean moved=transfer(body,nav,bag,inv,t);
        if(moved){reserveAccessState="withdrew ready food";chestReached(job.chest());}
        return moved;
    }
    record Upkeep(Location chest,Location stand){}
    int transferred(){return stored+taken;}
    private Transfer upkeepTransfer(Backpack bag,Inventory inv){
        if(bag.usedSlots()>=22){
            Transfer surplus=unload(bag,inv);
            if(surplus!=null)return surplus;
        }
        if(bag.foodReserve()>=CARRY_FOOD||bag.usedSlots()>=27)return null;
        for(Material m:FOODS){
            int value=SurvivalNeeds.nutrition(m);
            if(value<=0)continue;
            int n=Math.min(amount(inv,m),(CARRY_FOOD-bag.foodReserve()+value-1)/value);
            if(n>0)return new Transfer(m,n,true,0);
        }
        return null;
    }
    private int upkeepProbeCursor;
    Upkeep probeUpkeep(Mannequin body,WanderController nav,Backpack bag,Location home){
        long now=System.currentTimeMillis();
        if(movingStock()||now<nextTransfer||bag.usedSlots()<22&&bag.foodReserve()>=CARRY_FOOD)return null;
        var slots=new java.util.ArrayList<>(ownedSlots(home));
        if(slots.isEmpty())return null;
        int checked=0;
        int start=Math.floorMod(upkeepProbeCursor,slots.size());
        for(int i=0;i<slots.size();i++){
            int index=(start+i)%slots.size();
            Location p=slots.get(index);
            upkeepProbeCursor=(index+1)%slots.size();
            if(routeDeferred(p,now)||!nav.localWorkCell(p))continue;
            Chest c=chestAt(p);
            if(!owned(c)||upkeepTransfer(bag,c.getBlockInventory())==null)continue;
            checked++;
            Location stand=supplyStand(body,nav,home,p);
            if(stand!=null&&nav.localWorkCell(stand))return new Upkeep(p,stand);
            if(checked>=4)break;
        }
        return null;
    }
    boolean upkeep(Mannequin body,WanderController nav,Backpack bag,Upkeep job){
        Chest c=chestAt(job.chest());
        if(movingStock()||!owned(c)||!nav.localWorkCell(job.chest())||!nav.canStand(job.stand()))return false;
        Inventory inv=c.getBlockInventory();
        Transfer t=upkeepTransfer(bag,inv);
        if(t==null)return false;
        if(body.getLocation().distanceSquared(job.stand())>.12)return nav.approachStock(body,job.stand());
        return visible(body,c.getBlock())&&transfer(body,nav,bag,inv,t);
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,SurvivalNeeds needs,boolean needSeeds){
        Location home=island==null?null:island.site();
        if(home==null||!body.getWorld().equals(home.getWorld())||priority(home,bag,needs.food(),needSeeds)==0)return false;
        boolean extra=selected!=null&&!selected.equals(position(home));
        Chest c=extra?chestAt(selected):chest(home);
        if(extra&&!owned(c))return fail("warehouse chest unavailable");
        if(c==null&&!bag.has(Material.CHEST)){
            int access=nav.workshopAccess(body,bag);
            if(access!=2)return access==1;
            Map<Material,Integer> recipe=new EnumMap<>(Material.class);int left=8;
            for(Material p:PLANKS){int n=Math.min(left,bag.count(p));if(n>0)recipe.put(p,n);left-=n;if(left==0)break;}
            if(left!=0||!bag.craft(recipe,new ItemStack(Material.CHEST)))return fail("chest recipe unavailable");
            state="crafted storage chest";nav.setWorkState(state);nextProbe=0;return true;
        }
        Location stand=extra?estate.workStand(selected,body.getLocation(),nav,true):home;
        if(!extra&&owned(c)&&estate!=null&&nav.timberDistance(body.getLocation(),home)==Integer.MAX_VALUE){
            Location alternative=estate.workStand(position(home),body.getLocation(),nav,true);if(alternative!=null)stand=alternative;
        }
        if(stand==null||!nav.canStand(stand))return deferChest("storage work position unavailable; try another chest");
        if(body.getLocation().distanceSquared(stand)>.12){
            state=extra?"returning to warehouse storage":"returning to home storage";
            if(!chestApproachAllowed(selected,stand,body.getLocation(),System.currentTimeMillis()))return deferChest("storage approach stalled; try another chest");
            return nav.approachProject(body,stand)?work(nav):deferChest("storage route unavailable; try another chest");
        }
        if(c==null){
            boolean ok=island.installStorage(body,nav,bag);
            if(ok){nextProbe=0;state="installed storage chest";return true;}
            return fail("storage placement unavailable");
        }
        if(!visible(body,c.getBlock()))return deferChest("chest not visible; try another chest");
        chestReached(selected);
        if(!owned(c)){
            // Migration only for the empty chest at the old exact furniture slot.
            if(!c.getBlockInventory().isEmpty())return fail("unmarked nonempty chest");
            markNew(c.getBlock());nextProbe=0;state="registered empty home chest";return true;
        }
        Inventory inv=c.getBlockInventory();
        Transfer t=choose(bag,inv,needs.food(),needSeeds);
        if(t==null){nextProbe=0;return false;}
        return transfer(body,nav,bag,inv,t);
    }
    private boolean transfer(Mannequin body,WanderController nav,Backpack bag,Inventory inv,Transfer t){
        long now=System.currentTimeMillis();
        if(now<nextTransfer)return false;
        // Transfer one stack portion at a time; update bag first and then
        // the exact live chest slot on the server thread. Never overwrite.
        Material m=t.material();
        if(t.exact()!=null){
            ItemStack expected=t.exact();
            for(int j=0;j<inv.getSize();j++){
                ItemStack old=inv.getItem(j);
                if(!empty(old)&&!old.isSimilar(expected))continue;
                int existing=empty(old)?0:old.getAmount();
                int n=Math.min(t.count(),expected.getMaxStackSize()-existing);
                if(n<=0)continue;
                ItemStack moved=bag.takeExact(expected,n);
                if(moved==null)return fail("surplus item changed");
                int movedCount=moved.getAmount();moved.setAmount(existing+movedCount);inv.setItem(j,moved);
                stored+=movedCount;if(toolFamily(m)!=null)spareToolsStored++;else pressureDeposits++;
                state="stored surplus "+m.name()+" x"+movedCount;
                nextTransfer=now+1000;nextProbe=0;nextPantryScan=0;body.swingMainHand();return work(nav);
            }
            return fail("no room for surplus item");
        }
        for(int j=0;j<inv.getSize();j++){
            ItemStack s=inv.getItem(j);
            if(t.withdraw()){
                if(!plain(s,m))continue;
                int n=Math.min(s.getAmount(),t.count());ItemStack item=s.clone();item.setAmount(n);
                if(!bag.add(item))return fail("backpack full");
                if(n==s.getAmount())inv.setItem(j,null);
                else{ItemStack remaining=s.clone();remaining.setAmount(s.getAmount()-n);inv.setItem(j,remaining);}
                taken+=n;state="withdrew "+m.name()+" x"+n;
            }else{
                if(!empty(s)&&!plain(s,m))continue;
                int existing=empty(s)?0:s.getAmount();
                int n=Math.min(t.count(),new ItemStack(m).getMaxStackSize()-existing);
                if(n<=0)continue;
                if(!bag.consumePlain(m,n))return fail("deposit materials changed");
                inv.setItem(j,new ItemStack(m,existing+n));stored+=n;state="stored "+m.name()+" x"+n;
            }
            nextTransfer=now+1000;nextProbe=0;nextPantryScan=0;body.swingMainHand();return work(nav);
        }
        return fail("no suitable chest slot");
    }
    boolean takeGroundDirt(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(home==null||!home.getWorld().equals(body.getWorld())||bag.count(Material.DIRT)>6||bag.usedSlots()>=26)return false;
        int surplus=Math.max(0,stock(home,Material.DIRT)-8);
        if(surplus==0)return false;
        return takeSupply(body,nav,bag,home,Material.DIRT,bag.count(Material.DIRT)+Math.min(32,surplus));
    }
    private int expeditionSlotsFreed;
    private String lastExpeditionDeposit="none";
    private ItemStack farmLoad(Backpack bag,Inventory inv,int free){
        ItemStack best=null;int rank=Integer.MAX_VALUE;
        for(ItemStack item:bag.snapshot()){
            Material type=item.getType();
            int score=SupplyPolicy.expeditionStowRank(type.name(),bag.usedSlots(),free,
                    item.getAmount(),exactRoom(inv,item),reservedSupply(type));
            if(score<rank){rank=score;best=item;}
        }
        return best;
    }
    // Allocate the entire stack before touching the bag. Fill partial matching
    // stacks first, then empty slots. Keep damage and custom metadata intact.
    private boolean storeExpeditionStack(Backpack bag,Inventory inv,ItemStack item){
        int left=item.getAmount();
        var changes=new java.util.LinkedHashMap<Integer,ItemStack>();
        int limit=Math.min(inv.getMaxStackSize(),item.getMaxStackSize());
        for(int pass=0;pass<2&&left>0;pass++)for(int j=0;j<inv.getSize()&&left>0;j++){
            ItemStack old=inv.getItem(j);
            if(empty(old)!=(pass==1)||!empty(old)&&!old.isSimilar(item))continue;
            int existing=empty(old)?0:old.getAmount();
            int n=Math.min(left,limit-existing);if(n<=0)continue;
            ItemStack stack=item.clone();stack.setAmount(existing+n);
            changes.put(j,stack);left-=n;
        }
        if(left!=0)return false;
        int before=bag.usedSlots();
        if(!bag.takeWholeStack(item))return false;
        changes.forEach(inv::setItem);
        stored+=item.getAmount();expeditionSlotsFreed+=before-bag.usedSlots();
        lastExpeditionDeposit=item.getType().name();
        planned=null;nextTransfer=System.currentTimeMillis()+1000;nextProbe=0;nextPantryScan=0;
        return true;
    }
    boolean packMine(Mannequin body,WanderController nav,Backpack bag,Location home,int food,int torches,int free,int durability,boolean indoorOnly){
        if(home==null||!home.getWorld().equals(body.getWorld())||movingStock())return false;
        if(!indoorOnly&&bag.usedSlots()<=27-free&&MaterialEconomy.supportCount(bag)<MineProspecting.RESERVE
                &&packSupport(body,nav,bag,home,MineProspecting.PREFERRED,free))return true;
        if(bag.usedSlots()>27-free&&compactBag(bag)){state="compacted expedition backpack";return work(nav);}
        java.util.List<Location> locations=new java.util.ArrayList<>();locations.add(position(home));
        if(!indoorOnly&&estate!=null)locations.addAll(estate.storageSlots(home));
        long now=System.currentTimeMillis();
        for(Location location:locations){
            Chest c=chestAt(location);if(!owned(c)||routeDeferred(location,now))continue;
            Inventory inv=c.getBlockInventory();
            ItemStack deposit=null;int withdraw=-1,qty=0;
            int packingFree=SupplyPolicy.packingFreeSlots(free,bag.count(Material.TORCH),torches,
                    bag.count(Material.COAL)+bag.count(Material.CHARCOAL),
                    bag.snapshot().stream().anyMatch(i->Woodwork.LOG_TYPES.contains(i.getType())));
            if(bag.usedSlots()>27-packingFree){
                // Keep travel supplies and a prepared underground chest.
                for(Material m:new Material[]{Material.SAND,Material.SANDSTONE,Material.DIORITE,Material.ANDESITE,Material.GRANITE,Material.MOSS_BLOCK,Material.RAW_COPPER,Material.COPPER_INGOT,Material.RAW_GOLD,Material.GRAVEL,Material.BAMBOO,Material.RAW_IRON,Material.REDSTONE,Material.LAPIS_LAZULI,Material.DIAMOND,Material.EMERALD,Material.DIRT,Material.COBBLESTONE,Material.COBBLED_DEEPSLATE}){
                    for(ItemStack item:bag.snapshot()){
                        if(item.getType()!=m||reservedSupply(m)||exactRoom(inv,item)<item.getAmount())continue;
                        if(m==Material.DIRT&&bag.count(m)-item.getAmount()<8)continue;
                        if(MaterialEconomy.stone(m)&&!MaterialEconomy.canSpend(MaterialEconomy.supportCount(bag),item.getAmount(),32))continue;
                        deposit=item;break;
                    }
                    if(deposit!=null)break;
                }
                if(deposit==null){
                    for(ItemStack item:bag.snapshot()){
                        Material m=item.getType();String name=m.name();
                        boolean spare=name.endsWith("_FENCE")||name.endsWith("_FENCE_GATE")||name.endsWith("_SLAB")
                                ||m==Material.CLAY_BALL||m==Material.BONE_MEAL
                                ||m==Material.GOLD_INGOT||m==Material.IRON_INGOT||m==Material.LEAD||name.endsWith("BUNDLE")
                                ||m==Material.WHEAT_SEEDS&&bag.count(m)-item.getAmount()>=24;
                        if(spare&&!reservedSupply(m)&&exactRoom(inv,item)>=item.getAmount()){deposit=item;break;}
                    }
                }
                if(deposit==null){
                    for(ItemStack item:bag.snapshot()){
                        String family=toolFamily(item.getType());
                        if(family==null||reservedSupply(item.getType())||exactRoom(inv,item)<item.getAmount())continue;
                        boolean better=false;int count=0;
                        for(ItemStack other:bag.snapshot())if(family.equals(toolFamily(other.getType()))){count++;if(toolQuality(other)>toolQuality(item))better=true;}
                        if(count>1&&better&&(family.equals(toolFamily(Material.STONE_PICKAXE))?MineBrain.pickLife(bag)-item.getType().getMaxDurability()>=durability:true)){deposit=item;break;}
                    }
                }
                if(deposit==null&&free>=6)deposit=farmLoad(bag,inv,packingFree);
            }
            if(deposit==null&&bag.foodReserve()<food){
                int available=amount(inv,Material.BREAD);
                // Keep two emergency loaves in the home chest if the
                // expedition can already leave with its safe minimum.
                int take=SupplyPolicy.breadToPack(available,location.equals(position(home)),bag.foodReserve(),food);
                if(take>0)for(int j=0;j<inv.getSize();j++){ItemStack item=inv.getItem(j);if(!plain(item,Material.BREAD))continue;withdraw=j;qty=Math.min(item.getAmount(),take);break;}
            }
            if(deposit==null&&withdraw<0&&bag.count(Material.TORCH)<torches){
                for(int j=0;j<inv.getSize();j++){ItemStack item=inv.getItem(j);if(!plain(item,Material.TORCH))continue;withdraw=j;qty=Math.min(item.getAmount(),torches-bag.count(Material.TORCH));break;}
            }
            if(deposit==null&&withdraw<0&&bag.count(Material.TORCH)<torches){
                for(int j=0;j<inv.getSize();j++){ItemStack item=inv.getItem(j);if(!plain(item,Material.COAL)&&!plain(item,Material.CHARCOAL))continue;
                    if(bag.count(Material.COAL)+bag.count(Material.CHARCOAL)>=(torches-bag.count(Material.TORCH)+3)/4)break;
                    withdraw=j;qty=Math.min(item.getAmount(),(torches-bag.count(Material.TORCH)+3)/4-bag.count(Material.COAL)-bag.count(Material.CHARCOAL));break;}
            }
            if(deposit==null&&withdraw<0&&bag.usedSlots()<27-free&&bag.count(Material.TORCH)<torches&&bag.count(Material.COAL)+bag.count(Material.CHARCOAL)==0){
                boolean hasLog=bag.snapshot().stream().anyMatch(i->i.getType().name().endsWith("_LOG")&&!i.getType().name().startsWith("STRIPPED_"));
                if(!hasLog)for(int j=0;j<inv.getSize();j++){ItemStack item=inv.getItem(j);if(empty(item)||item.hasItemMeta()||!item.getType().name().endsWith("_LOG")||item.getType().name().startsWith("STRIPPED_"))continue;
                    withdraw=j;qty=Math.min(item.getAmount(),2);break;}
            }
            if(deposit==null&&withdraw<0&&MineBrain.pickLife(bag)<durability){
                int best=0;
                for(int j=0;j<inv.getSize();j++){ItemStack item=inv.getItem(j);if(empty(item))continue;Material t=item.getType();
                    if(t!=Material.STONE_PICKAXE&&t!=Material.IRON_PICKAXE&&t!=Material.DIAMOND_PICKAXE&&t!=Material.NETHERITE_PICKAXE)continue;
                    int score=toolQuality(item);if(score>best){best=score;withdraw=j;qty=1;}
                }
            }
            if(indoorOnly&&deposit==null&&withdraw<0&&MaterialEconomy.supportCount(bag)<MineProspecting.RESERVE){
                for(int j=0;j<inv.getSize();j++){
                    ItemStack item=inv.getItem(j);if(empty(item)||item.hasItemMeta()||!MaterialEconomy.stone(item.getType()))continue;
                    if(bag.usedSlots()>=27-free&&bag.count(item.getType())==0)continue;
                    int needed=Math.min(item.getAmount(),MineProspecting.PREFERRED-MaterialEconomy.supportCount(bag));
                    qty=StockLogistics.fit(needed,bag.count(item.getType()),item.getMaxStackSize(),bag.usedSlots()<27-free);
                    if(qty<=0)continue;
                    withdraw=j;break;
                }
            }
            if(deposit==null&&withdraw<0)continue;
            Location stand=indoorOnly?home:supplyStand(body,nav,home,location);
            if(stand==null||!nav.canStand(stand)){deferChestAt(location,now);continue;}
            if(body.getLocation().distanceSquared(stand)>.12){
                if(!indoorOnly&&stockApproachAllowed(location,stand,body.getLocation(),now)&&nav.approachStock(body,stand)){state="walking to expedition storage";return work(nav);}
                if(!indoorOnly)deferStand(location,stand,now);continue;
            }
            if(!visible(body,c.getBlock())){deferChestAt(location,now);continue;}
            chestReached(location);
            if(now<nextTransfer){state="expedition transfer cooldown";return false;}
            if(deposit!=null){
                if(!storeExpeditionStack(bag,inv,deposit))continue;
                body.swingMainHand();return work(nav,"unloaded expedition surplus "+deposit.getType());
            }else{
                ItemStack old=inv.getItem(withdraw);if(empty(old)||qty<=0)continue;
                int n=Math.min(qty,old.getAmount());ItemStack item=old.clone();item.setAmount(n);if(!bag.add(item))continue;
                if(n==old.getAmount())inv.setItem(withdraw,null);else{ItemStack left=old.clone();left.setAmount(old.getAmount()-n);inv.setItem(withdraw,left);}
                taken+=n;if(MaterialEconomy.stone(item.getType()))projectReserve.put(item.getType(),now+90000);
                state="packed expedition "+item.getType()+" x"+n;nextTransfer=now+1000;nextProbe=0;nextPantryScan=0;body.swingMainHand();return work(nav);
            }
        }
        return false;
    }
    boolean hasNightHomeWork(Location home,Backpack bag,SurvivalNeeds needs){
        Chest c=chest(home);
        return owned(c)&&choose(bag,c.getBlockInventory(),needs.food(),false)!=null;
    }
    boolean nightHomeWork(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,SurvivalNeeds needs){
        Location home=island.site();
        if(home==null||body.getLocation().distanceSquared(home)>.12||!hasNightHomeWork(home,bag,needs))return false;
        if(priority(home,bag,needs.food(),false)==0||selected==null||!selected.equals(position(home)))return false;
        return tick(body,nav,bag,island,needs,false);
    }
    boolean takeHomeMeal(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs){
        if(home==null||!home.getWorld().equals(body.getWorld())||body.getLocation().distanceSquared(home)>.12
                ||needs.food()>16||bag.foodReserve()>=REFILL_BELOW||System.currentTimeMillis()<nextTransfer)return false;
        Chest c=chest(home);if(!owned(c)||!visible(body,c.getBlock()))return false;
        Inventory inv=c.getBlockInventory();
        for(Material m:FOODS)for(int j=0;j<inv.getSize();j++){
            ItemStack s=inv.getItem(j);if(!plain(s,m))continue;
            int n=Math.min(s.getAmount(),Math.max(1,(REFILL_FOOD-bag.foodReserve()+SurvivalNeeds.nutrition(m)-1)/SurvivalNeeds.nutrition(m)));
            ItemStack item=s.clone();item.setAmount(n);if(!bag.add(item))return false;
            if(n==s.getAmount())inv.setItem(j,null);else{ItemStack left=s.clone();left.setAmount(s.getAmount()-n);inv.setItem(j,left);}
            taken+=n;nextTransfer=System.currentTimeMillis()+1000;nextProbe=0;nextPantryScan=0;
            state="withdrew night meal "+m.name()+" x"+n;body.swingMainHand();return work(nav);
        }
        return false;
    }
    private boolean work(WanderController nav){nav.setWorkState(state);return true;}
    private static String slotDescription(ItemStack item){
        String detail=item.getType().name()+" x"+item.getAmount();
        if(item.hasItemMeta()){
            var meta=item.getItemMeta();
            detail+=" [metadata";
            if(meta instanceof org.bukkit.inventory.meta.Damageable d&&item.getType().getMaxDurability()>0)
                detail+="; durability="+Math.max(0,item.getType().getMaxDurability()-d.getDamage())+"/"+item.getType().getMaxDurability();
            if(meta instanceof org.bukkit.inventory.meta.BundleMeta bundle)
                detail+="; bundle="+bundle.getItems().stream().map(q->q.getType().name()+" x"+q.getAmount()).toList();
            detail+="]";
        }
        return detail;
    }
    String inventoryReport(Location home,Backpack bag){
        if(home==null)return "OWNED STORAGE DETAILS: no home";
        var out=new StringBuilder("OWNED STORAGE DETAILS (loaded, marked single chests only)\n");
        var locations=new java.util.LinkedHashSet<Location>();locations.add(position(home));
        if(estate!=null)locations.addAll(estate.knownStorageSlots(home));
        var all=new java.util.TreeMap<String,Integer>();var plainTotals=new java.util.TreeMap<String,Integer>();
        int registered=0,unloaded=0,missing=0;long now=System.currentTimeMillis();
        for(Location loc:locations){
            String key=cellKey(loc);out.append("Storage location ").append(key).append(loc.equals(position(home))?" [home]":" [estate]");
            if(!loc.getWorld().isChunkLoaded(loc.getBlockX()>>4,loc.getBlockZ()>>4)){out.append(" | unloaded; unknown contents\n");unloaded++;continue;}
            Chest c=chestAt(loc);
            if(!owned(c)){out.append(" | no marked single chest; block=").append(loc.getBlock().getType()).append("; not inspected\n");missing++;continue;}
            registered++;Inventory inv=c.getBlockInventory();out.append(" | slots ").append(used(loc)).append("/").append(inv.getSize())
                .append(" | route retry ms=").append(Math.max(0,chestRouteRetry.getOrDefault(key,0L)-now))
                .append(" | last access=").append(chestAccessReasons.getOrDefault(key,"not evaluated")).append('\n');
            int stone=MaterialEconomy.STONE.stream().mapToInt(m->amount(inv,m)).sum();
            if(stone>0||!loc.equals(position(home))){
                var wet=new java.util.ArrayList<String>();int unknown=0;
                for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)for(int dy=-1;dy<=2;dy++){
                    int x=loc.getBlockX()+dx,y=loc.getBlockY()+dy,z=loc.getBlockZ()+dz;
                    var world=loc.getWorld();
                    if(y<world.getMinHeight()||y>=world.getMaxHeight()||!world.isChunkLoaded(x>>4,z>>4)){unknown++;continue;}
                    Block nearby=world.getBlockAt(x,y,z);
                    if(nearby.getType()==Material.WATER||nearby.getBlockData() instanceof org.bukkit.block.data.Waterlogged data&&data.isWaterlogged()){
                        if(wet.size()<24)wet.add(x+","+y+","+z+"="+nearby.getBlockData().getAsString());
                    }
                }
                out.append("  Stock surroundings (diagnostic, not agent perception): stone=").append(stone)
                    .append(" | water cells (max 24)=").append(wet).append(" | unloaded=").append(unknown).append('\n');
            }
            ItemStack[] slots=inv.getStorageContents();
            for(int j=0;j<slots.length;j++){
                ItemStack item=slots[j];if(empty(item))continue;
                all.merge(item.getType().name(),item.getAmount(),Integer::sum);
                if(!item.hasItemMeta())plainTotals.merge(item.getType().name(),item.getAmount(),Integer::sum);
                out.append("  slot ").append(j+1).append(": ").append(slotDescription(item)).append('\n');
            }
        }
        out.append("Storage census: loaded registered=").append(registered).append(" | unloaded planned locations=").append(unloaded).append(" | missing/unmarked/planned=").append(missing).append('\n');
        out.append("All stored item totals (outer stacks): ").append(all).append('\n');
        out.append("Plain usable stock totals: ").append(plainTotals).append('\n');
        out.append("Last project supply request: ").append(projectSupplyState).append('\n');
        out.append("Stock room: ").append(stockRoomState).append(" | Surplus transfers: ").append(stockRoomDeposits).append('\n');
        out.append("Stock infrastructure: ").append(infrastructureState).append(" | attempts/failures: ").append(infrastructureAttempts).append('/').append(infrastructureFailures).append('\n');
        out.append("Expedition slots freed: ").append(expeditionSlotsFreed).append(" | Last expedition deposit: ").append(lastExpeditionDeposit).append('\n');
        out.append("Expedition stone logistics: ").append(expeditionStoneState).append(" | Withdrawn: ").append(expeditionStoneWithdrawn)
                .append(" | Stock stand plans: ").append(stockRoutePlans).append('\n');
        out.append("Construction supplies: stone carried/stored=").append(MaterialEconomy.supportCount(bag)).append('/').append(buildingStoneStock(home))
            .append(" | planks carried/stored=").append(IslandBuilder.plankCount(bag)).append('/').append(Woodwork.BOARD_TYPES.stream().mapToInt(q->stock(home,q)).sum())
            .append(" | logs stored=").append(Woodwork.LOG_TYPES.stream().mapToInt(q->stock(home,q)).sum())
            .append(" | dirt carried/stored=").append(bag.count(Material.DIRT)).append('/').append(stock(home,Material.DIRT))
            .append(" | chests carried/stored=").append(bag.count(Material.CHEST)).append('/').append(stock(home,Material.CHEST));
        out.append("\nCarried item details: ").append(bag.snapshot().stream().map(StorageBrain::slotDescription).toList());
        out.append("\nSTOCK ACCESS DIAGNOSTICS (last evaluated scans, session only; no new planning)\n");
        out.append("Grid: each layer 5x5, rows z=-2..+2, columns x=-2..+2 relative to chest; C=excluded chest column, O=reachable visible, X=unsafe footing/headroom, V=ray rejected, R=no bounded route, D=cooldown\n");
        stockStandScans.forEach((key,value)->out.append("  ").append(key).append(" | ").append(value).append('\n'));
        out.append("RECENT STOCK EVENTS (max 64, repeated identical events suppressed for 5s)\n");
        for(String event:stockTrace)out.append("  ").append(event).append('\n');
        return out.toString();
    }
    String describe(Location home){
        Chest c=chest(home);
        if(!owned(c))return "Storage: "+state+" | Registered chest: false"+economyDescription();
        Inventory inv=c.getBlockInventory();int used=0,food=0;
        for(ItemStack s:inv.getStorageContents())if(!empty(s)){
            used++;if(!s.hasItemMeta())food+=SurvivalNeeds.nutrition(s.getType())*s.getAmount();
        }
        return "Storage: "+state+" | Chest: "+c.getX()+","+c.getY()+","+c.getZ()+
                " | Slots: "+used+"/"+inv.getSize()+" | Stored nutrition: "+food+" | Ready pantry: "+readyNutrition(inv)+"/"+PANTRY_TARGET+
                " | Warehouse chests: "+(estate==null?0:estate.storageSlots(home).size())+" | Total storage: "+(estate==null?used:estate.totalUsed(home))+"/"+(estate==null?27:estate.capacity(home))+(estate==null?"":" | "+estate.describe(home))+" | Deposited/withdrawn: "+stored+"/"+taken+" | Stored diamonds: "+stock(home,Material.DIAMOND)+" | Stored iron: "+stock(home,Material.IRON_INGOT)+" | Project withdrawals/items: "+projectWithdrawals+"/"+projectItems+" | Bones recycled: "+bonesRecycled+" | Composter retry ms: "+Math.max(0,compostRetry-System.currentTimeMillis())+" | Composter access stalls: "+compostAccessStalls+" | Seeds composted: "+composted+" | Bone meal produced: "+mealMade+" | Sorted stacks: "+sortedStacks+" | Outdoor chests reclaimed: "+relocatedChests+" | Spare tools stored: "+spareToolsStored+" | Pressure deposits: "+pressureDeposits+" | Backpack compactions/slots recovered: "+bagCompactions+"/"+slotsRecovered+" | Chest access deferrals: "+chestAccessDeferrals+economyDescription()+" | Chest contents: "+java.util.Arrays.stream(inv.getStorageContents()).filter(item->!empty(item)).map(item->item.getType().name()+" x"+item.getAmount()).toList();
    }
}

