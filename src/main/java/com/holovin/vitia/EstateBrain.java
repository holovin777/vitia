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
    private Plot plot;
    private boolean readable=true;
    private long nextRetry,nextInspect,nextEdit;
    private int built,chests;
    private String state="waiting for storage demand";
    EstateBrain(Path file,Logger logger){this.file=file;this.logger=logger;load();}
    boolean reserved(Location p,Location home){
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
    private static boolean plank(Material m){return m.name().endsWith("_PLANKS");}
    private static boolean shell(int a,int b,int h){return h==2||(a==-1||a==2||b==-1||b==2)&&!(a==0&&b==-1);}
    private static boolean slot(int a,int b,int h){return h==0&&((a==1&&b==0)||(a==0&&b==1));}
    private List<Block> inspect(Plot p,World w,boolean fresh,WanderController nav){
        List<Block> missing=new ArrayList<>();
        for(int a=-1;a<=2;a++)for(int b=-1;b<=2;b++){
            Location pos=p.cell(w,a,b);if(!loaded(pos)||!floor(pos.clone().add(0,-1,0).getBlock()))return null;
            if(fresh&&!nav.irrigationAllowed(pos))return null;
            for(int h=0;h<=2;h++){
                Block block=pos.clone().add(0,h,0).getBlock();Material m=block.getType();
                if(fresh&&!m.isAir())return null;
                if(shell(a,b,h)){if(m.isAir())missing.add(block);else if(!plank(m))return null;}
                else if(!m.isAir()&&!(slot(a,b,h)&&m==Material.CHEST))return null;
            }
        }
        missing.sort(java.util.Comparator.comparingInt(Block::getY).thenComparingInt(Block::getX).thenComparingInt(Block::getZ));
        return missing;
    }
    private boolean choose(Location home,Mannequin body,WanderController nav){
        World w=home.getWorld();double best=Double.POSITIVE_INFINITY;Plot candidate=null;
        for(int[] d:SITES)for(int dy=-1;dy<=1;dy++){
            Plot p=new Plot(w.getUID(),home.getBlockX(),home.getBlockY(),home.getBlockZ(),home.getBlockX()+d[0],home.getBlockY()+dy,home.getBlockZ()+d[1]);
            if(inspect(p,w,true,nav)==null||!nav.canStand(p.cell(w,0,-2)))continue;
            double n=body.getLocation().distanceSquared(p.cell(w,0,0));if(n<best){best=n;candidate=p;}
        }
        if(candidate==null)return false;
        Plot old=plot;plot=candidate;if(!save()){plot=old;return false;}return true;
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
    List<Location> storageSlots(Location home){
        return built==TOTAL?slots(home).stream().filter(StorageBrain::registered).toList():List.of();
    }
    Location storageStand(Location home){return plot!=null&&plot.matches(home)?plot.cell(home.getWorld(),0,0):null;}
    int priority(Location home,Backpack bag,SurvivalNeeds needs,WanderController nav){
        if(!readable||home==null||needs.food()<14||needs.health()<14||SurvivalNeeds.wantsFood(bag.foodReserve())||System.currentTimeMillis()<nextRetry)return 0;
        refresh(home,nav);
        int homeUsed=StorageBrain.used(home.clone().add(1,0,1));
        int urgency=homeUsed>=20?170:98;
        if(plot!=null&&plot.matches(home))return built<TOTAL||chests<2?urgency:0;
        return StorageBrain.registered(home.clone().add(1,0,1))&&(homeUsed>=14||bag.usedSlots()>=22)?Math.max(104,urgency):0;
    }
    private boolean fail(String reason){state=reason;nextRetry=System.currentTimeMillis()+3000;return false;}
    private boolean work(WanderController nav,String s){state=s;nav.setWorkState(s);return true;}
    private static boolean clear(Mannequin body,Block b){
        BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:b.getWorld().getNearbyEntities(b.getLocation().add(.5,.5,.5),1,2,1))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return false;
        return true;
    }
    private static Material board(Backpack bag){
        for(Material m:Material.values())if(plank(m)&&bag.count(m)>0)return m;return null;
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,Woodwork woodwork,SurvivalNeeds needs){
        Location home=island.site();if(priority(home,bag,needs,nav)==0)return false;
        if(plot==null||!plot.matches(home)){
            if(!choose(home,body,nav))return fail("no clear warehouse plot");
            nextInspect=0;
        }
        World w=home.getWorld();Location stand=plot.cell(w,0,0);
        List<Block> missing=inspect(plot,w,false,nav);if(missing==null)return fail("warehouse site obstructed or unloaded");
        built=TOTAL-missing.size();
        if(!missing.isEmpty()){
            Material m=board(bag);
            if(m==null){if(island.gather(body.getLocation(),nav,bag,woodwork))return true;return fail("gathering warehouse timber");}
            if(!nav.canStand(stand))return fail("warehouse work cell unavailable");
            // Prefer a visible nearby work position, including all interior cells.
            for(Block b:missing){
                List<Location> stands=new ArrayList<>();
                for(int a=0;a<=1;a++)for(int k=0;k<=1;k++)stands.add(plot.cell(w,a,k));
                stands.sort(java.util.Comparator.comparingDouble(body.getLocation()::distanceSquared));
                for(Location p:stands){
                    if(!nav.canStand(p))continue;
                    var eye=p.clone().add(0,1.62,0);var d=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
                    if(d.lengthSquared()>9||d.lengthSquared()<.001||w.rayTraceBlocks(eye,d.clone().normalize(),d.length(),FluidCollisionMode.NEVER,true)!=null)continue;
                    if(body.getLocation().distanceSquared(p)>.12){if(nav.approach(body,p))return work(nav,"walking to warehouse construction");continue;}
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
                if(IslandBuilder.plankCount(bag)<8){
                    if(island.gather(body.getLocation(),nav,bag,woodwork))return true;return fail("gathering wood for warehouse chest");
                }
                int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
                Map<Material,Integer> recipe=new EnumMap<>(Material.class);int left=8;
                for(Material m:Material.values())if(plank(m)){int n=Math.min(left,bag.count(m));if(n>0)recipe.put(m,n);left-=n;if(left==0)break;}
                if(left!=0||!bag.craft(recipe,new ItemStack(Material.CHEST)))return fail("warehouse chest recipe unavailable");
                return work(nav,"crafted warehouse chest");
            }
            if(body.getLocation().distanceSquared(stand)>.12)return nav.approach(body,stand)&&work(nav,"returning to warehouse");
            if(!clear(body,p.getBlock())||!bag.consumePlain(Material.CHEST,1))return fail("warehouse chest placement blocked");
            p.getBlock().setType(Material.CHEST,false);StorageBrain.markNew(p.getBlock());body.swingMainHand();nextInspect=0;return work(nav,"installed warehouse chest");
        }
        state="warehouse complete";return false;
    }
    String describe(Location home){return "Estate: "+state+" | Warehouse: "+(plot==null||!plot.matches(home)?"not chosen":plot.x+","+plot.y+","+plot.z)+" | Shell: "+built+"/"+TOTAL+" | Chests: "+chests+"/2"+(readable?"":" | Journal unavailable");}
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());if(y.getInt("format",-1)!=1)throw new IllegalArgumentException("estate format");
            String row=y.getString("warehouse");if(row==null)return;
            String[] a=row.split(",",-1);if(a.length!=7)throw new IllegalArgumentException("warehouse record");
            int[] p=new int[6];for(int i=0;i<6;i++)p[i]=Integer.parseInt(a[i+1]);
            if(Math.abs((long)p[0])>30_000_000||Math.abs((long)p[2])>30_000_000||Math.abs((long)p[3])>30_000_000||Math.abs((long)p[5])>30_000_000||Math.abs((long)p[1])>4096||Math.abs((long)p[4])>4096||Math.max(Math.abs((long)p[3]-p[0]),Math.abs((long)p[5]-p[2]))>10||Math.abs((long)p[4]-p[1])>1)throw new IllegalArgumentException("warehouse bounds");
            plot=new Plot(UUID.fromString(a[0]),p[0],p[1],p[2],p[3],p[4],p[5]);
        }catch(Exception e){plot=null;readable=false;logger.warning("Cannot load estate memory; original preserved: "+e);}
    }
    private boolean save(){
        Path temp=null;try{
            YamlConfiguration y=new YamlConfiguration();y.set("format",1);y.set("warehouse",plot.world+","+plot.hx+","+plot.hy+","+plot.hz+","+plot.x+","+plot.y+","+plot.z);
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"estate-",".tmp");
            Files.writeString(temp,y.saveToString());Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return true;
        }catch(Exception e){logger.warning("Cannot save estate: "+e);return false;}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
}
