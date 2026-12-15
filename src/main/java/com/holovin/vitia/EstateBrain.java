package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.FluidCollisionMode;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** Demand-driven detached warehouse with actual chests. */
final class EstateBrain {
    private static final int TOTAL=38;
    private static final int[][] SITES={{8,0},{-8,0},{0,-8},{8,5},{-8,5},{8,-5},{-8,-5},{5,-8},{-5,-8}};
    private record Plot(UUID world,int hx,int hy,int hz,int x,int y,int z){
        boolean matches(Location h){return h!=null&&h.getWorld().getUID().equals(world)&&hx==h.getBlockX()&&hy==h.getBlockY()&&hz==h.getBlockZ();}
        Location cell(World w,int a,int b){return new Location(w,x+a+.5,y,z+b+.5);}
    }
    private final Path file;private final Logger logger;
    private Plot plot,compost;
    private final List<Plot> caches=new ArrayList<>(),completedWarehouses=new ArrayList<>();
    private static final int MAX_WAREHOUSES=16;
    private int cachesInstalled;
    private String cacheState="waiting for storage pressure";
    private boolean readable=true;
    private long nextRetry,nextInspect,nextEdit;
    private int built,chests,foundationFills;
    private String state="waiting for storage demand";
    EstateBrain(Path file,Logger logger){this.file=file;this.logger=logger;load();}
    boolean reserved(Location p,Location home){
        if(compost!=null&&compost.matches(home)&&compost.world.equals(p.getWorld().getUID())&&compost.x==p.getBlockX()&&compost.z==p.getBlockZ())return true;
        for(Plot c:caches)if(c.matches(home)&&c.world.equals(p.getWorld().getUID())&&c.x==p.getBlockX()&&c.z==p.getBlockZ())return true;
        for(Plot old:completedWarehouses)if(reservedPlot(old,p,home))return true;
        return reservedPlot(plot,p,home);
    }
    private static boolean reservedPlot(Plot plot,Location p,Location home){
        return plot!=null&&plot.matches(home)&&plot.world.equals(p.getWorld().getUID())
                &&p.getBlockX()>=plot.x-1&&p.getBlockX()<=plot.x+2&&p.getBlockZ()>=plot.z-1&&p.getBlockZ()<=plot.z+2;
    }
    private static boolean loaded(Location p){
        World w=p.getWorld();return p.getBlockY()>w.getMinHeight()&&p.getBlockY()+3<w.getMaxHeight()
                &&w.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)&&w.getWorldBorder().isInside(p);
    }
    private static boolean floor(Block b){
        return switch(b.getType()){
            case GRASS_BLOCK,DIRT,COARSE_DIRT,ROOTED_DIRT,PODZOL,MOSS_BLOCK,STONE,ANDESITE,DIORITE,GRANITE,COBBLESTONE,DEEPSLATE,COBBLED_DEEPSLATE,TUFF,SANDSTONE,RED_SANDSTONE->true;
            default->false;
        };
    }
    private static boolean stableFloor(Block b){
        return floor(b)||(b.getType()==Material.SAND||b.getType()==Material.RED_SAND||b.getType()==Material.GRAVEL)&&supported(b);
    }
    private static boolean plank(Material m){return m.name().endsWith("_PLANKS");}
    private static boolean shell(int a,int b,int h){return h==2||(a==-1||a==2||b==-1||b==2)&&!(a==0&&b==-1);}
    private static boolean slot(int a,int b,int h){return h==0&&((a==1&&b==0)||(a==0&&b==1)||(a==1&&b==1));}
    private List<Block> inspect(Plot p,World w,boolean fresh,WanderController nav){
        List<Block> missing=new ArrayList<>();
        for(int a=-1;a<=2;a++)for(int b=-1;b<=2;b++){
            Location pos=p.cell(w,a,b);if(!loaded(pos)||!stableFloor(pos.clone().add(0,-1,0).getBlock()))return null;
            if(fresh&&(!nav.gardenEditAllowed(pos)||!nav.gardenEditAllowed(pos.clone().add(0,-1,0))))return null;
            for(int h=0;h<=2;h++){
                Block block=pos.clone().add(0,h,0).getBlock();Material m=block.getType();
                if(fresh&&!m.isAir())return null;
                if(shell(a,b,h)){if(m.isAir())missing.add(block);else if(!IslandBuilder.shellMaterial(m))return null;}
                else if(!m.isAir()&&!(slot(a,b,h)&&m==Material.CHEST))return null;
            }
        }
        missing.sort(java.util.Comparator.comparingInt(Block::getY).reversed().thenComparingInt(Block::getX).thenComparingInt(Block::getZ));
        return missing;
    }
    // Only fill one-block dry hollows over sound ground. Never clear a crop,
    // tree, player block, water column or unsupported void to force a site.
    private List<Block> foundationHoles(Plot p,World w,WanderController nav,boolean fresh){
        List<Block> holes=new ArrayList<>();
        for(int a=-1;a<=2;a++)for(int b=-1;b<=2;b++){
            Location pos=p.cell(w,a,b);if(!loaded(pos))return null;
            Block ground=pos.clone().add(0,-1,0).getBlock();
            if(fresh&&(!nav.gardenEditAllowed(pos)||!nav.gardenEditAllowed(ground.getLocation())))return null;
            for(int h=0;h<=2;h++)if(!pos.clone().add(0,h,0).getBlock().getType().isAir())return null;
            if(stableFloor(ground))continue;
            if(!ground.getType().isAir()||!stableFloor(ground.getRelative(0,-1,0)))return null;
            holes.add(ground);if(holes.size()>4)return null;
        }
        return holes;
    }
    private boolean choose(Location home,Mannequin body,WanderController nav,boolean expansion){
        World w=home.getWorld();double best=Double.POSITIVE_INFINITY;Plot candidate=null;
        List<int[]> sites=new ArrayList<>(java.util.Arrays.asList(SITES));
        for(int dx=-14;dx<=14;dx+=3)for(int dz=-14;dz<=14;dz+=3)
            if(Math.max(Math.abs(dx),Math.abs(dz))>=7)sites.add(new int[]{dx,dz});
        for(int[] d:sites)for(int dy=-1;dy<=1;dy++){
            Plot p=new Plot(w.getUID(),home.getBlockX(),home.getBlockY(),home.getBlockZ(),home.getBlockX()+d[0],home.getBlockY()+dy,home.getBlockZ()+d[1]);
            Location entry=p.cell(w,0,-2);
            if(!nav.canStand(entry))continue;
            List<Block> holes=foundationHoles(p,w,nav,true);
            if(holes==null)continue;
            double n=body.getLocation().distanceSquared(p.cell(w,0,0))+holes.size()*35;
            if(n>=best||nav.timberDistance(body.getLocation(),entry)==Integer.MAX_VALUE)continue;
            best=n;candidate=p;
        }
        if(candidate==null)return false;
        Plot old=plot;
        if(expansion&&old!=null)completedWarehouses.add(old);
        plot=candidate;
        if(!save()){plot=old;if(expansion&&old!=null)completedWarehouses.removeLast();return false;}
        built=0;chests=0;nextInspect=0;return true;
    }
    private boolean prepareFoundation(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,Location home){
        List<Block> holes=foundationHoles(plot,home.getWorld(),nav,false);
        if(holes==null||holes.isEmpty())return fail("warehouse site obstructed or unloaded");
        Material material=null;
        for(Material m:new Material[]{Material.DIRT,Material.COBBLESTONE,Material.COBBLED_DEEPSLATE,Material.SANDSTONE})
            if(bag.count(m)>0){material=m;break;}
        if(material==null){
            if(island.gatherGardenSoil(body,nav,bag))return work(nav,"collecting warehouse foundation soil");
            return fail("need foundation material");
        }
        for(Block b:holes){
            Location target=b.getLocation().add(.5,0,.5);
            Location stand=workStand(target,body.getLocation(),nav,false);
            if(stand==null)continue;
            if(body.getLocation().distanceSquared(stand)>.12){
                if(nav.approachSupply(body,stand))return work(nav,"walking to warehouse foundation");
                continue;
            }
            if(System.currentTimeMillis()<nextEdit)return work(nav,"preparing warehouse foundation");
            if(!b.getType().isAir()||!stableFloor(b.getRelative(0,-1,0))||!clear(body,b)||!view(stand,b,false))continue;
            if(!bag.consumePlain(material,1))return fail("need foundation material");
            b.setType(material,false);nav.groundsEdited(b);body.swingMainHand();foundationFills++;nextInspect=0;nextEdit=System.currentTimeMillis()+700;
            return work(nav,"filled dry warehouse foundation cell");
        }
        return fail("warehouse foundation stand unavailable");
    }
    private void refresh(Location home,WanderController nav){
        if(home==null||plot==null||!plot.matches(home)){built=0;chests=0;return;}
        long now=System.currentTimeMillis();if(now<nextInspect)return;nextInspect=now+2000;
        List<Block> missing=inspect(plot,home.getWorld(),false,nav);
        if(missing==null){built=0;chests=0;return;}
        built=TOTAL-missing.size();chests=0;
        for(Location p:slots(home))if(StorageBrain.registered(p))chests++;
    }
    List<Location> slots(Location home){
        if(home==null||plot==null||!plot.matches(home))return List.of();
        World w=home.getWorld();return List.of(plot.cell(w,1,0),plot.cell(w,0,1));
    }
    List<Location> knownStorageSlots(Location home){
        if(home==null)return List.of();
        var out=new java.util.LinkedHashSet<Location>();
        for(Plot c:caches)if(c.matches(home))out.add(c.cell(home.getWorld(),0,0));
        for(Plot old:completedWarehouses)if(old.matches(home))
            out.addAll(List.of(old.cell(home.getWorld(),1,0),old.cell(home.getWorld(),0,1),old.cell(home.getWorld(),1,1)));
        out.addAll(slots(home));
        Location reserve=reserveSlot(home);if(reserve!=null)out.add(reserve);
        return new ArrayList<>(out);
    }
    List<Location> storageSlots(Location home){return knownStorageSlots(home).stream().filter(StorageBrain::registered).toList();}
    List<Location> outdoorStorage(Location home){return caches.stream().filter(c->c.matches(home)).map(c->c.cell(home.getWorld(),0,0)).filter(StorageBrain::registered).toList();}
    void forgetCache(Location home,Location p){caches.removeIf(c->c.matches(home)&&c.cell(home.getWorld(),0,0).getBlock().equals(p.getBlock()));save();}
    Location storageStand(Location home){return plot!=null&&plot.matches(home)?plot.cell(home.getWorld(),0,0):null;}
    int capacity(Location home){return (StorageBrain.registered(home.clone().add(1,0,1))?27:0)+27*storageSlots(home).size();}
    int totalUsed(Location home){int n=StorageBrain.used(home.clone().add(1,0,1));for(Location p:storageSlots(home))n+=StorageBrain.used(p);return n;}
    private Location reserveSlot(Location home){return home!=null&&plot!=null&&plot.matches(home)?plot.cell(home.getWorld(),1,1):null;}
    private boolean reserveAvailable(Location home){
        Location p=reserveSlot(home);return p!=null&&loaded(p)&&p.getBlock().getType().isAir();
    }
    private boolean warehousesLoaded(Location home){
        if(home==null||!loaded(home))return false;
        List<Plot> plots=new ArrayList<>(completedWarehouses);if(plot!=null)plots.add(plot);
        for(Plot q:plots)if(q.matches(home))for(Location p:List.of(q.cell(home.getWorld(),1,0),q.cell(home.getWorld(),0,1),q.cell(home.getWorld(),1,1)))
            if(!loaded(p))return false;
        for(Plot c:caches)if(c.matches(home)&&!loaded(c.cell(home.getWorld(),0,0)))return false;
        return true;
    }
    boolean needsReserve(Location home){
        if(!readable||home==null||plot==null||!plot.matches(home)||built<TOTAL||chests<2||!warehousesLoaded(home))return false;
        return SupplyPolicy.settlementStoragePressure(totalUsed(home),capacity(home),StorageBrain.used(home.clone().add(1,0,1)))
                &&(reserveAvailable(home)||completedWarehouses.size()+1<MAX_WAREHOUSES);
    }
    boolean needsCache(Location home,Backpack bag){
        if(!readable||home==null)return false;
        int capacity=capacity(home);
        return needsReserve(home)||plot!=null&&plot.matches(home)&&(chests<2||built<TOTAL)
                ||capacity>0&&(plot==null||!plot.matches(home))&&(capacity-totalUsed(home)<=12||!outdoorStorage(home).isEmpty()||StorageBrain.used(home.clone().add(1,0,1))>=20);
    }
    private static boolean supported(Block b){
        for(int n=0;n<12;n++){
            Block q=b.getRelative(0,-n,0);
            if(q.getY()<=q.getWorld().getMinHeight()||!q.getType().isOccluding())return false;
            if(!q.getType().hasGravity())return floor(q);
        }
        return false;
    }
    static boolean view(Location stand,Block b,boolean existing){
        Location eye=stand.clone().add(0,1.62,0);
        var d=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(d.lengthSquared()<.001||d.lengthSquared()>9)return false;
        World w=b.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,d.clone().normalize(),d.length(),FluidCollisionMode.NEVER,true);
        return hit==null||existing&&b.equals(hit.getHitBlock());
    }
    Location workStand(Location target,Location here,WanderController nav,boolean existing){
        if(target==null||!loaded(target)||!here.getWorld().equals(target.getWorld()))return null;
        Location best=null;int length=Integer.MAX_VALUE;
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}})for(int dy=-1;dy<=1;dy++){
            Location q=new Location(target.getWorld(),target.getBlockX()+d[0]+.5,target.getBlockY()+dy,target.getBlockZ()+d[1]+.5);
            if(!nav.repairStandSafe(q,target.getBlock())||!view(q,target.getBlock(),existing))continue;
            int n=nav.timberDistance(here,q);
            if(n<length){length=n;best=q;}
        }
        return best;
    }
    private boolean cacheSite(Location p,WanderController nav){
        if(!loaded(p)||!nav.gardenEditAllowed(p)||!p.getBlock().getType().isAir()
                ||!p.clone().add(0,1,0).getBlock().getType().isAir()
                ||!p.clone().add(0,2,0).getBlock().getType().isAir()
                ||!supported(p.clone().add(0,-1,0).getBlock())||!nav.canStand(p))return false;
        int exits=0;
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            Location q=p.clone().add(d[0],0,d[1]);if(!loaded(q))return false;
            if(q.getBlock().getType()==Material.CHEST||q.getBlock().isLiquid()||q.getBlock().getType()==Material.TRAPPED_CHEST)return false;
            if(nav.canStand(q))exits++;
        }
        return exits>=3;
    }
    boolean installCache(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,Woodwork woodwork,SurvivalNeeds needs){
        // No more scattered exterior storage; build the covered warehouse.
        cacheState="prioritizing enclosed warehouse over outdoor caches";
        return tick(body,nav,bag,island,woodwork,needs);
    }
    int priority(Location home,Backpack bag,SurvivalNeeds needs,WanderController nav){
        if(!readable||home==null||needs.food()<14||needs.health()<14||bag.foodReserve()<15||System.currentTimeMillis()<nextRetry)return 0;
        refresh(home,nav);
        int homeUsed=StorageBrain.used(home.clone().add(1,0,1));
        int urgency=capacity(home)-totalUsed(home)<=12?170:98;
        if(plot!=null&&plot.matches(home))return needsReserve(home)?180:built<TOTAL||chests<2?urgency:0;
        return StorageBrain.registered(home.clone().add(1,0,1))&&(homeUsed>=14||bag.usedSlots()>=22||!outdoorStorage(home).isEmpty())?Math.max(104,urgency):0;
    }
    private boolean fail(String reason){state=reason;nextRetry=System.currentTimeMillis()+3000;return false;}
    private boolean work(WanderController nav,String s){state=s;nav.setWorkState(s);return true;}
    private static boolean clear(Mannequin body,Block b){
        BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:b.getWorld().getNearbyEntities(b.getLocation().add(.5,.5,.5),1,2,1))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return false;
        return true;
    }
    private static Material shellBlock(Backpack bag){
        for(Material m:Woodwork.BOARD_TYPES)if(bag.count(m)>0)return m;
        return MaterialEconomy.support(bag,8);
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,Woodwork woodwork,SurvivalNeeds needs){
        Location home=island.site();if(priority(home,bag,needs,nav)==0)return false;
        if(plot==null||!plot.matches(home)){
            if(!choose(home,body,nav,false))return fail("no clear warehouse plot");
            nextInspect=0;
        }
        World w=home.getWorld();Location stand=plot.cell(w,0,0);
        List<Block> missing=inspect(plot,w,false,nav);if(missing==null)return prepareFoundation(body,nav,bag,island,home);
        built=TOTAL-missing.size();
        if(!missing.isEmpty()){
            Material m=shellBlock(bag);
            if(m==null){
                if(nav.fetchBoards(body,bag,Math.min(16,missing.size())))return work(nav,"fetching stored warehouse timber");
                if(nav.fetchBuildingStone(body,bag,Math.min(32,missing.size()+8)))return work(nav,"fetching stored warehouse masonry");
                if(island.gather(body.getLocation(),nav,bag,woodwork))return true;
                return fail("warehouse needs accessible timber or masonry");
            }
            if(!nav.canStand(stand))return fail("warehouse work cell unavailable");
            // Prefer a visible nearby work position, including all interior cells.
            for(Block b:missing){
                List<Location> stands=new ArrayList<>();
                for(int a=0;a<=1;a++)for(int k=0;k<=1;k++)stands.add(plot.cell(w,a,k));
                stands.addAll(nav.gardenReachable(body.getLocation()).stream().filter(q->q.distanceSquared(b.getLocation())<=10).toList());
                stands.sort(java.util.Comparator.comparingDouble(body.getLocation()::distanceSquared));
                for(Location p:stands){
                    if(!nav.canStand(p))continue;
                    var eye=p.clone().add(0,1.62,0);var d=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
                    if(d.lengthSquared()>9||d.lengthSquared()<.001||w.rayTraceBlocks(eye,d.clone().normalize(),d.length(),FluidCollisionMode.NEVER,true)!=null)continue;
                    if(body.getLocation().distanceSquared(p)>.12){if(nav.approachSupply(body,p))return work(nav,"walking to warehouse construction");continue;}
                    if(System.currentTimeMillis()<nextEdit)return work(nav,"building warehouse");
                    if(!clear(body,b)||!bag.consumePlain(m,1))continue;
                    b.setType(m,false);body.swingMainHand();nav.penTerrainChanged();nextInspect=0;nextEdit=System.currentTimeMillis()+700;
                    return work(nav,"building warehouse shell");
                }
            }
            return fail("warehouse block not reachable");
        }
        for(Location p:slots(home)){
            if(StorageBrain.registered(p))continue;
            if(!loaded(p)||!p.getBlock().getType().isAir())return fail("warehouse chest slot occupied");
            if(!bag.has(Material.CHEST)){
                if(nav.storedSupply(Material.CHEST)>0&&nav.fetchSupply(body,bag,Material.CHEST,1))return work(nav,"fetching stored warehouse chest");
                if(IslandBuilder.plankCount(bag)<8){
                    if(nav.fetchBoards(body,bag,8))return work(nav,"fetching stored chest materials");
                    if(island.gather(body.getLocation(),nav,bag,woodwork))return true;return fail("gathering wood for warehouse chest");
                }
                int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
                Map<Material,Integer> recipe=new EnumMap<>(Material.class);int left=8;
                for(Material m:Material.values())if(plank(m)){int n=Math.min(left,bag.count(m));if(n>0)recipe.put(m,n);left-=n;if(left==0)break;}
                if(left!=0||!bag.craft(recipe,new ItemStack(Material.CHEST)))return fail("warehouse chest recipe unavailable");
                return work(nav,"crafted warehouse chest");
            }
            Location access=workStand(p,body.getLocation(),nav,false);if(access==null)return fail("warehouse chest work position unavailable");
            if(body.getLocation().distanceSquared(access)>.12)return nav.approachSupply(body,access)&&work(nav,"returning to warehouse");
            if(!clear(body,p.getBlock())||!bag.consumePlain(Material.CHEST,1))return fail("warehouse chest placement blocked");
            p.getBlock().setType(Material.CHEST,false);StorageBrain.markNew(p.getBlock());body.swingMainHand();nextInspect=0;return work(nav,"installed warehouse chest");
        }
        if(needsReserve(home)){
            if(reserveAvailable(home))return installIndoorReserve(body,nav,bag,home);
            if(!choose(home,body,nav,true))return fail("storage pressure; no safe additional warehouse plot");
            cacheState="additional covered warehouse planned";return work(nav,"expanding warehouse capacity");
        }
        state="warehouse complete";cacheState=StorageBrain.registered(reserveSlot(home))?"indoor reserve installed":"waiting for storage pressure";return false;
    }
    private boolean installIndoorReserve(Mannequin body,WanderController nav,Backpack bag,Location home){
        Location p=reserveSlot(home),access=storageStand(home);
        if(p==null||access==null||!loaded(p)||!loaded(access)||!nav.repairStandSafe(access,p.getBlock())||!view(access,p.getBlock(),false))return fail("indoor reserve stand unavailable");
        if(!bag.has(Material.CHEST)){
            if(nav.storedSupply(Material.CHEST)>0&&nav.fetchSupply(body,bag,Material.CHEST,1))return work(nav,"fetching stored reserve chest");
            if(IslandBuilder.plankCount(bag)<8){if(nav.fetchBoards(body,bag,8))return work(nav,"fetching reserve chest boards");return fail("need reserve chest materials");}
            int ready=nav.workshopAccess(body,bag);if(ready!=2)return ready==1;
            Map<Material,Integer> recipe=new EnumMap<>(Material.class);int left=8;
            for(Material m:Material.values())if(plank(m)){int n=Math.min(left,bag.count(m));if(n>0)recipe.put(m,n);left-=n;if(left==0)break;}
            if(left!=0||!bag.craft(recipe,new ItemStack(Material.CHEST)))return fail("reserve chest recipe unavailable");
            return work(nav,"crafted indoor reserve chest");
        }
        if(body.getLocation().distanceSquared(access)>.12){if(nav.approachSupply(body,access))return work(nav,"walking to indoor reserve chest slot");return fail("reserve route unavailable");}
        Block b=p.getBlock();if(!b.getType().isAir()||!clear(body,b)||!view(access,b,false))return fail("reserve chest placement blocked");
        // Choose a different facing from adjacent chests to keep all inventories single.
        java.util.Set<org.bukkit.block.BlockFace> used=new java.util.HashSet<>();
        for(Location slot:slots(home))if(slot.getBlock().getBlockData() instanceof org.bukkit.block.data.type.Chest c)used.add(c.getFacing());
        var data=(org.bukkit.block.data.type.Chest)Material.CHEST.createBlockData();
        for(var face:new org.bukkit.block.BlockFace[]{org.bukkit.block.BlockFace.NORTH,org.bukkit.block.BlockFace.EAST,org.bukkit.block.BlockFace.SOUTH,org.bukkit.block.BlockFace.WEST})if(!used.contains(face)){data.setFacing(face);break;}
        data.setType(org.bukkit.block.data.type.Chest.Type.SINGLE);
        if(!bag.consumePlain(Material.CHEST,1))return fail("missing reserve chest");
        b.setBlockData(data,false);StorageBrain.markNew(b);body.swingMainHand();cachesInstalled++;nextInspect=0;cacheState="indoor reserve installed";return work(nav,"installed covered reserve chest");
    }
    String describe(Location home){return "Estate: "+state+" | Warehouse: "+(plot==null||!plot.matches(home)?"not chosen":plot.x+","+plot.y+","+plot.z)+" | Foundation fills: "+foundationFills+" | Shell: "+built+"/"+TOTAL+" | Chests: "+chests+"/2"+" | Reserve chest state: "+cacheState+" | Reserve chests installed: "+cachesInstalled+" | Warehouse modules: "+(completedWarehouses.size()+(plot==null?0:1))+" | Capacity expansion needed: "+needsReserve(home)+(readable?"":" | Journal unavailable");}
    private Plot warehouseForChest(Location home,Location chest,boolean completedOnly){
        if(home==null||chest==null||!StorageBrain.registered(chest))return null;
        var plots=new ArrayList<>(completedWarehouses);
        if(!completedOnly&&plot!=null)plots.add(plot);
        for(Plot q:plots)if(q.matches(home)&&q.world.equals(chest.getWorld().getUID())&&chest.getBlockY()==q.y
                &&slot(chest.getBlockX()-q.x,chest.getBlockZ()-q.z,0))return q;
        return null;
    }
    Location stockEntrance(Location home,Location chest){
        Plot q=warehouseForChest(home,chest,false);
        return q==null?null:q.cell(home.getWorld(),0,-1);
    }
    List<Location> stockServicePanels(Location home,Location chest){
        Plot q=warehouseForChest(home,chest,true);
        if(!readable||q==null)return List.of();
        List<Location> result=new ArrayList<>();
        int cx=chest.getBlockX()-q.x,cz=chest.getBlockZ()-q.z;
        for(int x=-1;x<=2;x++)for(int z=-1;z<=2;z++){
            if(!StockAccessPolicy.servicePanel(x,z,cx,cz))continue;
            Location panel=q.cell(home.getWorld(),x,z);
            if(loaded(panel))result.add(panel);
        }
        return result;
    }
    Location stockSideOpening(Location home,Location chest){
        // Only a recorded former warehouse module: active construction
        // must not rebuild the intentionally removed wall.
        Plot q=warehouseForChest(home,chest,true);
        return q==null?null:q.cell(home.getWorld(),1,-1);
    }
    boolean moveComposterFromEntrance(Mannequin body,WanderController nav,Backpack bag,Location home,Location chest){
        Location old=composter(home),entry=stockEntrance(home,chest);
        if(!readable||old==null||entry==null||!loaded(old)||old.getBlock().getType()!=Material.COMPOSTER)return false;
        int dx=old.getBlockX()-entry.getBlockX(),dz=old.getBlockZ()-entry.getBlockZ();
        // Do not move merely because it is nearby. It must occupy the
        // entrance lane or the immediately adjacent alternative lane.
        if(old.getBlockY()!=entry.getBlockY()||!StockAccessPolicy.entranceLane(dx,dz))return false;
        Block block=old.getBlock();
        if(!(block.getBlockData() instanceof org.bukkit.block.data.Levelled level)||level.getLevel()!=0)return false;
        if(!nav.stockComposterBlocksApproach(body.getLocation(),old,entry,chest))return false;
        Location here=body.getLocation(),stand=nav.stockVisibleWorkStand(here,block,null);
        if(stand==null)return false;
        Location best=null;double score=Double.POSITIVE_INFINITY;
        for(int x=-8;x<=8;x++)for(int z=-8;z<=8;z++){
            if(Math.max(Math.abs(x),Math.abs(z))<5)continue;
            Location q=home.clone().add(x,0,z);
            if(q.distanceSquared(entry)<16||reserved(q,home)||!cacheSite(q,nav)
                    ||q.clone().add(0,-1,0).getBlock().getType()==Material.FARMLAND)continue;
            boolean anotherEntrance=false;
            var plots=new ArrayList<>(completedWarehouses);if(plot!=null)plots.add(plot);
            for(Plot qplot:plots)if(qplot.matches(home)&&q.distanceSquared(qplot.cell(home.getWorld(),0,-1))<9){anotherEntrance=true;break;}
            if(anotherEntrance||workStand(q,here,nav,false)==null)continue;
            double n=q.distanceSquared(home)+q.distanceSquared(here);if(n<score){score=n;best=q;}
        }
        if(best==null)return false;
        if(here.distanceSquared(stand)>.12)return nav.approachStock(body,stand)&&work(nav,"walking to reclaim obstructing owned composter");
        if(!view(here,block,true)||!clear(body,block)||!nav.mineBudgetAvailable()
                ||block.getType()!=Material.COMPOSTER||!(block.getBlockData() instanceof org.bukkit.block.data.Levelled now)||now.getLevel()!=0)return false;
        if(!bag.add(new ItemStack(Material.COMPOSTER)))return false;
        Plot previous=compost;
        compost=new Plot(home.getWorld().getUID(),home.getBlockX(),home.getBlockY(),home.getBlockZ(),best.getBlockX(),best.getBlockY(),best.getBlockZ());
        if(!save()){compost=previous;bag.consumePlain(Material.COMPOSTER,1);return false;}
        block.setType(Material.AIR,true);nav.countMineEdit();nav.groundsEdited(block);body.swingMainHand();
        return work(nav,"reclaimed owned empty composter; new placement reserved away from warehouse entry");
    }
    Location composter(Location home){
        return compost!=null&&compost.matches(home)?compost.cell(home.getWorld(),0,0):null;
    }
    boolean installComposter(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(!readable||home==null)return false;
        Location p=composter(home);
        if(p!=null&&loaded(p)&&p.getBlock().getType()==Material.COMPOSTER)return false;
        if(!bag.has(Material.COMPOSTER)){
            if(IslandBuilder.plankCount(bag)<3&&nav.fetchBoards(body,bag,3))return work(nav,"fetching composter materials");
            int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
            Map<Material,Integer> slabs=new EnumMap<>(Material.class);int left=7;
            for(Material m:Material.values())if(m.name().endsWith("_SLAB")&&Material.matchMaterial(m.name().replace("_SLAB","_PLANKS"))!=null){
                int n=Math.min(left,bag.count(m));if(n>0)slabs.put(m,n);left-=n;if(left==0)break;
            }
            if(left==0&&bag.craft(slabs,new ItemStack(Material.COMPOSTER)))return work(nav,"crafted seed composter");
            for(Material m:Material.values())if(plank(m)&&bag.count(m)>=3){
                Material slab=Material.matchMaterial(m.name().replace("_PLANKS","_SLAB"));
                if(slab!=null&&bag.craft(Map.of(m,3),new ItemStack(slab,6)))return work(nav,"crafting wooden slabs for composter");
            }
            return false;
        }
        Location here=body.getLocation(),best=null,stand=null;double score=Double.POSITIVE_INFINITY;
        if(p!=null&&loaded(p)&&p.getBlock().getType().isAir()){
            stand=workStand(p,here,nav,false);if(stand!=null)best=p;
        }
        if(best==null)for(int dx=-8;dx<=8;dx++)for(int dz=-8;dz<=8;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))<5||Math.floorMod(dx,2)!=0)continue;
            for(int dy=-1;dy<=1;dy++){
                Location q=home.clone().add(dx,dy,dz);
                if(!cacheSite(q,nav)||q.clone().add(0,-1,0).getBlock().getType()==Material.FARMLAND)continue;
                double n=q.distanceSquared(home)+q.distanceSquared(here);if(n>=score)continue;
                Location access=workStand(q,here,nav,false);if(access==null)continue;best=q;stand=access;score=n;
            }
        }
        if(best==null||stand==null)return false;
        if(here.distanceSquared(stand)>.12)return nav.approachSupply(body,stand)&&work(nav,"walking to composter site");
        Block b=best.getBlock();if(!b.getType().isAir()||!view(here,b,false)||!clear(body,b))return false;
        Plot old=compost;compost=new Plot(home.getWorld().getUID(),home.getBlockX(),home.getBlockY(),home.getBlockZ(),b.getX(),b.getY(),b.getZ());
        if(!save()){compost=old;return false;}
        if(!bag.consumePlain(Material.COMPOSTER,1)){compost=old;save();return false;}
        b.setType(Material.COMPOSTER,false);nav.groundsEdited(b);body.swingMainHand();return work(nav,"installed composter");
    }
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());if(y.getInt("format",-1)!=1)throw new IllegalArgumentException("estate format");
            for(String cache:y.getStringList("reserve-chests")){if(caches.size()>=24)break;caches.add(parse(cache,2));}
            for(String previous:y.getStringList("completed-warehouses")){
                if(completedWarehouses.size()>=MAX_WAREHOUSES-1)throw new IllegalArgumentException("too many warehouse records");
                Plot old=parse(previous,1);if(!completedWarehouses.contains(old))completedWarehouses.add(old);
            }
            String comp=y.getString("composter");if(comp!=null)compost=parse(comp,2);
            String row=y.getString("warehouse");if(row==null)return;
            plot=parse(row,1);
        }catch(Exception e){plot=null;caches.clear();completedWarehouses.clear();readable=false;logger.warning("Cannot load estate memory; original preserved: "+e);}
    }
    private Plot parse(String row,int height){
            String[] a=row.split(",",-1);if(a.length!=7)throw new IllegalArgumentException("warehouse record");
            int[] p=new int[6];for(int i=0;i<6;i++)p[i]=Integer.parseInt(a[i+1]);
            if(Math.abs((long)p[0])>30_000_000||Math.abs((long)p[2])>30_000_000||Math.abs((long)p[3])>30_000_000||Math.abs((long)p[5])>30_000_000||Math.abs((long)p[1])>4096||Math.abs((long)p[4])>4096||Math.max(Math.abs((long)p[3]-p[0]),Math.abs((long)p[5]-p[2]))>(height==1?14:10)||Math.abs((long)p[4]-p[1])>height)throw new IllegalArgumentException("warehouse bounds");
            return new Plot(UUID.fromString(a[0]),p[0],p[1],p[2],p[3],p[4],p[5]);
    }
    private String encode(Plot p){return p.world+","+p.hx+","+p.hy+","+p.hz+","+p.x+","+p.y+","+p.z;}
    private boolean save(){
        Path temp=null;try{
            YamlConfiguration y=new YamlConfiguration();y.set("format",1);if(plot!=null)y.set("warehouse",encode(plot));y.set("reserve-chests",caches.stream().map(this::encode).toList());y.set("completed-warehouses",completedWarehouses.stream().map(this::encode).toList());if(compost!=null)y.set("composter",encode(compost));
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"estate-",".tmp");
            Files.writeString(temp,y.saveToString());Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return true;
        }catch(Exception e){logger.warning("Cannot save estate: "+e);return false;}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
}
