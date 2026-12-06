package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Gate;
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
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** One persistent, material-backed 5x5 livestock enclosure. Build from outside. */
final class PenBrain {
    private static final String[] WOODS={"OAK","SPRUCE","BIRCH","JUNGLE","ACACIA","DARK_OAK","MANGROVE","CHERRY","PALE_OAK"};
    private record Plan(UUID world,int hx,int hy,int hz,int x,int y,int z) {
        boolean matches(Location h){return h!=null&&world.equals(h.getWorld().getUID())&&hx==h.getBlockX()&&hy==h.getBlockY()&&hz==h.getBlockZ();}
        boolean gate(int a,int b){return a==0&&b==-2;}
        Location cell(World w,int a,int b){return new Location(w,x+a+.5,y,z+b+.5);}
    }
    private record Work(Block block,Location stand,boolean gate,double score){}
    private final Path file;
    private final Logger logger;
    private Plan plan;
    private boolean readable=true;
    private long retryAt,nextPlacement;
    private String state="waiting for settlement";
    private int placed;
    PenBrain(Path file,Logger logger){this.file=file;this.logger=logger;load();}

    String describe(Location home){
        if(!readable)return "Pen: saved plan unavailable; no edits";
        if(plan==null||!plan.matches(home))return "Pen: "+state;
        int n=0;boolean loaded=true;
        World w=home.getWorld();
        for(int a=-2;a<=2;a++)for(int b=-2;b<=2;b++){
            if(!edge(a,b))continue;
            Location p=plan.cell(w,a,b);
            if(!loaded(p)){loaded=false;continue;}
            if(expected(p.getBlock(),plan.gate(a,b)))n++;
        }
        return "Pen: "+state+" | Center: "+plan.x+","+plan.y+","+plan.z+
                " | Perimeter: "+(loaded?n+"/16":"not fully loaded")+" | Placed this session: "+placed;
    }

    private static boolean edge(int a,int b){return Math.max(Math.abs(a),Math.abs(b))==2;}
    private static boolean loaded(Location p){World w=p.getWorld();return p.getBlockY()>w.getMinHeight()&&p.getBlockY()+2<w.getMaxHeight()
            &&w.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)&&w.getWorldBorder().isInside(p);}
    private static boolean fence(Material m){for(String wood:WOODS)if(m==Material.valueOf(wood+"_FENCE"))return true;return false;}
    private static boolean gate(Material m){for(String wood:WOODS)if(m==Material.valueOf(wood+"_FENCE_GATE"))return true;return false;}
    private static boolean expected(Block b,boolean gate){
        return gate?gate(b.getType())&&b.getBlockData() instanceof Gate g&&
                (g.getFacing()==BlockFace.NORTH||g.getFacing()==BlockFace.SOUTH):fence(b.getType());
    }
    boolean protects(Location p,Location home){
        return plan!=null&&plan.matches(home)&&plan.world.equals(p.getWorld().getUID())
                &&Math.abs(p.getBlockX()-plan.x)<=3&&Math.abs(p.getBlockZ()-plan.z)<=3;
    }
    boolean managedGate(Block b,Location home){
        if(plan==null||!plan.matches(home)||!plan.world.equals(b.getWorld().getUID())
                ||b.getX()!=plan.x||b.getY()!=plan.y||b.getZ()!=plan.z-2||!expected(b,true))return false;
        Location l=plan.cell(b.getWorld(),-1,-2),r=plan.cell(b.getWorld(),1,-2);
        return loaded(l)&&loaded(r)&&fence(l.getBlock().getType())&&fence(r.getBlock().getType());
    }
    private static boolean safeFloor(Block b){
        return switch(b.getType()){
            case GRASS_BLOCK,DIRT,COARSE_DIRT,ROOTED_DIRT,PODZOL,MOSS_BLOCK,STONE,ANDESITE,DIORITE,GRANITE,SAND,RED_SAND,SANDSTONE,RED_SANDSTONE -> true;
            default -> false;
        };
    }
    private boolean suitable(Plan p,Location home,WanderController nav,boolean existing){
        World w=home.getWorld();
        for(int a=-3;a<=3;a++)for(int b=-3;b<=3;b++){
            Location pos=p.cell(w,a,b);
            if(!loaded(pos)||!safeFloor(pos.clone().add(0,-1,0).getBlock())
                    ||!pos.clone().add(0,1,0).getBlock().getType().isAir()
                    ||!pos.clone().add(0,2,0).getBlock().getType().isAir())return false;
            Block block=pos.getBlock();
            if(edge(a,b)&&existing&&expected(block,p.gate(a,b)))continue;
            if(!block.getType().isAir()||!nav.canStand(pos))return false;
        }
        return true;
    }
    private Plan select(Location home,Location here,WanderController nav){
        Plan best=null;double score=Double.POSITIVE_INFINITY;
        for(int[] d:new int[][]{{13,0},{-13,0},{0,13},{0,-13},{13,5},{-13,5},{5,13},{5,-13}})
            for(int dy=-1;dy<=1;dy++){
                Plan p=new Plan(home.getWorld().getUID(),home.getBlockX(),home.getBlockY(),home.getBlockZ(),
                        home.getBlockX()+d[0],home.getBlockY()+dy,home.getBlockZ()+d[1]);
                if(!suitable(p,home,nav,false))continue;
                double n=here.distanceSquared(p.cell(home.getWorld(),0,0));
                if(n<score){score=n;best=p;}
            }
        return best;
    }
    private List<Work> candidates(Mannequin body,WanderController nav,Location home,boolean gateOnly){
        List<Work> jobs=new ArrayList<>();World w=home.getWorld();
        for(int a=-2;a<=2;a++)for(int b=-2;b<=2;b++){
            if(!edge(a,b)||plan.gate(a,b)!=gateOnly)continue;
            Location p=plan.cell(w,a,b);
            Block block=p.getBlock();
            if(!block.getType().isAir())continue;
            List<Location> stands=new ArrayList<>();
            if(Math.abs(a)==2)stands.add(plan.cell(w,a+Integer.signum(a),b));
            if(Math.abs(b)==2)stands.add(plan.cell(w,a,b+Integer.signum(b)));
            for(Location stand:stands){
                if(!loaded(stand)||!nav.canStand(stand)||nav.targetDeferred(stand,false))continue;
                double score=body.getLocation().distanceSquared(stand);
                jobs.add(new Work(block,stand,gateOnly,score));
            }
        }
        jobs.sort(java.util.Comparator.comparingDouble(Work::score));return jobs;
    }
    private static Material available(Backpack bag,boolean gate){
        for(String wood:WOODS){Material m=Material.valueOf(wood+(gate?"_FENCE_GATE":"_FENCE"));if(bag.count(m)>0)return m;}
        return null;
    }
    private boolean prepare(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,Woodwork woodwork,boolean gate){
        int sticks=gate?4:2,boards=gate?2:4;
        if(bag.count(Material.STICK)<sticks){
            for(String wood:WOODS){
                Material p=Material.valueOf(wood+"_PLANKS");
                if(bag.count(p)>=6&&bag.craft(Map.of(p,2),new ItemStack(Material.STICK,4))){
                    state="crafted sticks for pen";nav.setWorkState(state);return true;
                }
            }
        }else{
            for(String wood:WOODS){
                Material p=Material.valueOf(wood+"_PLANKS");
                if(bag.count(p)<boards+4)continue;
                int access=nav.workshopAccess(body,bag);
                if(access!=2)return access==1;
                Material output=Material.valueOf(wood+(gate?"_FENCE_GATE":"_FENCE"));
                if(bag.craft(Map.of(p,boards,Material.STICK,sticks),new ItemStack(output,gate?1:3))){
                    state="crafted "+output.name()+" for pen";nav.setWorkState(state);return true;
                }
                return false;
            }
        }
        state="gathering wood for pen";
        if(island.gather(body.getLocation(),nav,bag,woodwork))return true;
        retryAt=System.currentTimeMillis()+2000;return false;
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,Woodwork woodwork,SurvivalNeeds needs,Location home){
        long now=System.currentTimeMillis();
        if(!readable||home==null||island==null||!body.getWorld().equals(home.getWorld())
                ||needs.food()<15||needs.health()<14||SurvivalNeeds.wantsFood(bag.foodReserve())
                ||now<retryAt)return false;
        World w=home.getWorld();
        if(w.getTime()>=13000&&w.getTime()<23000)return false;
        if(plan==null||!plan.matches(home)){
            if(body.getLocation().distanceSquared(home)>24*24)return false;
            Plan p=select(home,body.getLocation(),nav);
            if(p==null){state="no loaded flat 7x7 site outside garden";retryAt=now+10000;return false;}
            if(!save(p)){readable=false;return false;}
            plan=p;
        }
        if(!suitable(plan,home,nav,true)){
            state="site obstructed, unsafe or unloaded; no changes";retryAt=now+5000;return false;
        }
        int missing=0;
        for(int a=-2;a<=2;a++)for(int b=-2;b<=2;b++)
            if(edge(a,b)&&!plan.gate(a,b)&&!fence(plan.cell(w,a,b).getBlock().getType()))missing++;
        boolean gateOnly=missing==0;
        if(gateOnly&&expected(plan.cell(w,0,-2).getBlock(),true)){
            state="enclosure built; ready for future herding";retryAt=now+10000;return false;
        }
        Material item=available(bag,gateOnly);
        if(item==null)return prepare(body,nav,bag,island,woodwork,gateOnly);
        for(Work job:candidates(body,nav,home,gateOnly)){
            if(body.getLocation().distanceSquared(job.stand())>.12){
                if(nav.approach(body,job.stand())){state="walking to pen";nav.setWorkState(state);return true;}
                continue;
            }
            if(now<nextPlacement)return true;
            Block block=job.block();
            if(!loaded(block.getLocation())||!block.getType().isAir()||!safeFloor(block.getRelative(0,-1,0)))continue;
            Location eye=body.getEyeLocation();
            var delta=block.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
            if(delta.lengthSquared()<.001||delta.lengthSquared()>9||
                    w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true)!=null)continue;
            BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+2,block.getZ()+1);
            if(body.getBoundingBox().overlaps(box))continue;
            boolean occupied=false;
            for(var e:w.getNearbyEntities(block.getLocation().add(.5,1,.5),1,2,1))
                if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){occupied=true;break;}
            if(occupied||!bag.consumePlain(item,1))continue;
            if(job.gate()){
                Gate g=(Gate)item.createBlockData();g.setFacing(BlockFace.NORTH);g.setOpen(false);g.setPowered(false);
                block.setBlockData(g,true);
            }else block.setType(item,true);
            body.swingMainHand();placed++;nextPlacement=now+700;
            state="building livestock pen: "+item.name();nav.setWorkState(state);return true;
        }
        state="no accessible pen work position";retryAt=now+3000;return false;
    }
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            if(y.getInt("format",-1)!=1)throw new IllegalArgumentException("bad pen format");
            for(String k:new String[]{"hx","hy","hz","x","y","z"})if(!y.isInt(k))throw new IllegalArgumentException("missing "+k);
            Plan p=new Plan(UUID.fromString(y.getString("world")),y.getInt("hx"),y.getInt("hy"),y.getInt("hz"),y.getInt("x"),y.getInt("y"),y.getInt("z"));
            int dx=p.x-p.hx,dz=p.z-p.hz;
            if(Math.max(Math.abs(dx),Math.abs(dz))!=13||Math.min(Math.abs(dx),Math.abs(dz))>5||Math.abs(p.y-p.hy)>1)
                throw new IllegalArgumentException("invalid pen coordinates");
            plan=p;
        }catch(Exception e){readable=false;logger.warning("Cannot load pen; original preserved: "+e);}
    }
    private boolean save(Plan p){
        Path temp=null;
        try{
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"pen-",".tmp");
            YamlConfiguration y=new YamlConfiguration();y.set("format",1);y.set("world",p.world.toString());
            y.set("hx",p.hx);y.set("hy",p.hy);y.set("hz",p.hz);y.set("x",p.x);y.set("y",p.y);y.set("z",p.z);
            y.save(temp.toFile());Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return true;
        }catch(Exception e){logger.warning("Cannot save pen: "+e);return false;}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
}
