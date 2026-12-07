package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.FluidCollisionMode;
import org.bukkit.configuration.file.YamlConfiguration;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

/** Persistent, bounded projects based on observed movement difficulties. */
final class EngineeringBrain {
    private static final int LIMIT=64;
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private record Point(UUID world,int x,int y,int z){
        static Point of(Location p){return new Point(p.getWorld().getUID(),p.getBlockX(),p.getBlockY(),p.getBlockZ());}
        Location at(World w){return new Location(w,x+.5,y,z+.5);}
        Point step(int dx,int dz,int n){return new Point(world,x+dx*n,y,z+dz*n);}
        String encode(){return world+","+x+","+y+","+z;}
        static Point read(String s){
            String[] a=s.split(",");
            if(a.length!=4)throw new IllegalArgumentException("point");
            Point p=new Point(UUID.fromString(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]));
            if(Math.abs((long)p.x)>30000000||Math.abs((long)p.z)>30000000||Math.abs((long)p.y)>4096)throw new IllegalArgumentException("bounds");
            return p;
        }
    }
    private record Project(Point bank,int dx,int dz,int length){}
    private final LinkedHashMap<Point,Integer> trouble=new LinkedHashMap<>();
    private final Map<Point,Long> retry=new HashMap<>();
    private final Path file;
    private final Logger logger;
    private boolean dirty,readable=true;
    private Project project;
    private long nextProbe,nextEdit,approachUntil;
    private double bestDistance=Double.POSITIVE_INFINITY;
    private int completed,placed,failed;
    private String state="watching routes";

    EngineeringBrain(Path file,Logger logger){this.file=file;this.logger=logger;load();}
    void record(Location bank){
        Point p=Point.of(bank);
        trouble.merge(p,1,(a,b)->Math.min(100,a+b));
        while(trouble.size()>LIMIT){Point old=trouble.keySet().iterator().next();trouble.remove(old);retry.remove(old);}
        dirty=true;
    }
    String describe(){return "Engineering: "+state+" | Problem banks: "+trouble.size()+" | Projects completed: "+completed+
        " | Blocks placed: "+placed+" | Deferred projects: "+failed+(project==null?"":" | Project bank: "+project.bank.x+","+project.bank.y+","+project.bank.z+" | Gap length: "+project.length)+(readable?"":" | journal unavailable");}
    private static boolean loaded(World w,Point p){
        return p.world.equals(w.getUID())&&p.y-1>w.getMinHeight()&&p.y+1<w.getMaxHeight()
            &&w.isChunkLoaded(p.x>>4,p.z>>4)&&w.getWorldBorder().isInside(p.at(w));
    }
    private static boolean solid(Block b){return b.getType().isOccluding()&&!b.getType().hasGravity()&&!b.isLiquid()&&b.getType()!=Material.MAGMA_BLOCK;}
    private static boolean dry(World w,Point p,WanderController nav){
        return loaded(w,p)&&nav.canStand(p.at(w))&&solid(w.getBlockAt(p.x,p.y-1,p.z));
    }
    private static boolean safeGap(World w,Point p,WanderController nav){
        if(!loaded(w,p)||!nav.engineeringAllowed(p.at(w))||!nav.engineeringAllowed(p.at(w).add(0,-1,0)))return false;
        Block floor=w.getBlockAt(p.x,p.y-1,p.z);
        if(!floor.getType().isAir()&&floor.getType()!=Material.WATER)return false;
        if(!w.getBlockAt(p.x,p.y,p.z).getType().isAir()||!w.getBlockAt(p.x,p.y+1,p.z).getType().isAir())return false;
        // Never remove a water source that may be irrigating an existing crop.
        int radius=floor.getType()==Material.WATER?4:1;
        for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
            int x=p.x+dx,z=p.z+dz;
            if(!w.isChunkLoaded(x>>4,z>>4))return false;
            for(int dy=-2;dy<=0;dy++){
                if(w.getBlockAt(x,p.y+dy,z).getType()==Material.FARMLAND)return false;
            }
        }
        for(int[] d:SIDES){
            int x=p.x+d[0],z=p.z+d[1];
            if(!w.isChunkLoaded(x>>4,z>>4))return false;
            Block neighbor=w.getBlockAt(x,p.y-1,z);
            if(neighbor.getType()==Material.LAVA||neighbor.getType()==Material.MAGMA_BLOCK||
                neighbor.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return false;
        }
        return true;
    }
    private Project find(World w,Location home,Location here,WanderController nav){
        Project best=null;double score=Double.NEGATIVE_INFINITY;
        for(var e:trouble.entrySet()){
            Point bank=e.getKey();
            if(e.getValue()<2||!dry(w,bank,nav)||bank.at(w).distanceSquared(home)>18*18
                    ||bank.at(w).distanceSquared(here)>18*18||retry.getOrDefault(bank,0L)>System.currentTimeMillis())continue;
            for(int[] d:SIDES){
                for(int n=1;n<=3;n++){
                    Point gap=bank.step(d[0],d[1],n);
                    if(!safeGap(w,gap,nav))break;
                    Point end=bank.step(d[0],d[1],n+1);
                    if(!dry(w,end,nav)||end.at(w).distanceSquared(home)>20*20)continue;
                    double s=e.getValue()*3-n*4-bank.at(w).distanceSquared(here)*.05;
                    if(s>score){score=s;best=new Project(bank,d[0],d[1],n);}
                    break;
                }
            }
        }
        return best;
    }
    private void defer(String why){
        if(project!=null){retry.put(project.bank,System.currentTimeMillis()+120000);project=null;dirty=true;failed++;}
        state=why;bestDistance=Double.POSITIVE_INFINITY;approachUntil=0;
    }
    private static Material material(Backpack bag){
        for(Material m:new Material[]{Material.SANDSTONE,Material.COBBLESTONE,Material.COBBLED_DEEPSLATE,Material.DIRT})
            if(bag.count(m)>(m==Material.DIRT?2:0))return m;
        return null;
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(!readable||home==null||!home.getWorld().equals(body.getWorld()))return false;
        long now=System.currentTimeMillis();Location here=body.getLocation();World w=here.getWorld();
        if(!nav.canStand(here)||here.distanceSquared(home)>20*20)return false;
        retry.values().removeIf(t->t<=now);
        if(project==null){
            if(now<nextProbe)return false;
            nextProbe=now+5000;project=find(w,home,here,nav);
            if(project==null){state="no observed safe bridge site";return false;}
            dirty=true;bestDistance=Double.POSITIVE_INFINITY;approachUntil=0;
        }
        Point bank=project.bank,end=bank.step(project.dx,project.dz,project.length+1);
        if(!dry(w,bank,nav)||!dry(w,end,nav)||bank.at(w).distanceSquared(home)>18*18){
            defer("banks changed or outside settlement");return false;
        }
        int n=1;
        while(n<=project.length&&dry(w,bank.step(project.dx,project.dz,n),nav))n++;
        if(n>project.length){
            trouble.remove(bank);project=null;dirty=true;completed++;state="bridge complete";return false;
        }
        for(int i=n;i<=project.length;i++)if(!safeGap(w,bank.step(project.dx,project.dz,i),nav)){
            defer("project geometry changed");return false;
        }
        Point stand=bank.step(project.dx,project.dz,n-1),gap=bank.step(project.dx,project.dz,n);
        Location target=stand.at(w);double d=here.distanceSquared(target);
        if(d>.12){
            if(d+1<bestDistance){bestDistance=d;approachUntil=now+12000;}
            if(now>=approachUntil||!nav.approach(body,target)){defer("bridge approach blocked");return false;}
            state="walking to bridge project";nav.setWorkState(state);return true;
        }
        bestDistance=Double.POSITIVE_INFINITY;approachUntil=0;
        Material m=material(bag);
        if(m==null){
            if(bag.count(Material.SAND)>=4&&bag.craft(Map.of(Material.SAND,4),new ItemStack(Material.SANDSTONE,1))){
                state="crafted sandstone for bridge";nav.setWorkState(state);return true;
            }
            state="bridge waiting for materials";return false;
        }
        if(!nav.mineBudgetAvailable())return false;
        if(now<nextEdit)return false;
        Block b=w.getBlockAt(gap.x,gap.y-1,gap.z);
        Location center=b.getLocation().add(.5,.5,.5),eye=body.getEyeLocation();
        var delta=center.toVector().subtract(eye.toVector());
        if(delta.lengthSquared()>9||delta.lengthSquared()<.01||
            w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true)!=null){defer("bridge placement not visible");return false;}
        BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var entity:body.getNearbyEntities(4,4,4))if(entity instanceof LivingEntity&&entity.getBoundingBox().overlaps(box))return false;
        if(!safeGap(w,gap,nav)||!bag.consumePlain(m,1))return false;
        b.setType(m,true);body.swingMainHand();placed++;dirty=true;nextEdit=now+500;nav.countMineEdit();nav.penTerrainChanged();
        state="building remembered bridge";nav.setWorkState(state);return true;
    }
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            if(y.getInt("format")!=1)throw new IllegalArgumentException("format");
            var list=y.getStringList("banks");if(list.size()>LIMIT)throw new IllegalArgumentException("capacity");
            for(String s:list){String[] a=s.split(";");if(a.length!=2)throw new IllegalArgumentException("bank");
                int n=Integer.parseInt(a[1]);if(n<1||n>100)throw new IllegalArgumentException("count");trouble.put(Point.read(a[0]),n);}
            String s=y.getString("project");if(s!=null){String[] a=s.split(";");if(a.length!=4)throw new IllegalArgumentException("project");
                int dx=Integer.parseInt(a[1]),dz=Integer.parseInt(a[2]),n=Integer.parseInt(a[3]);
                if(Math.abs(dx)+Math.abs(dz)!=1||n<1||n>3)throw new IllegalArgumentException("shape");
                project=new Project(Point.read(a[0]),dx,dz,n);}
        }catch(Exception e){trouble.clear();project=null;readable=false;logger.warning("Engineering journal preserved: "+e);}
    }
    void save(){
        if(!dirty||!readable)return;Path tmp=null;
        try{
            Files.createDirectories(file.getParent());tmp=Files.createTempFile(file.getParent(),"engineering-",".tmp");
            YamlConfiguration y=new YamlConfiguration();y.set("format",1);
            y.set("banks",trouble.entrySet().stream().map(e->e.getKey().encode()+";"+e.getValue()).toList());
            if(project!=null)y.set("project",project.bank.encode()+";"+project.dx+";"+project.dz+";"+project.length);
            Files.writeString(tmp,y.saveToString());Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);dirty=false;
        }catch(Exception e){logger.warning("Cannot save engineering: "+e);}
        finally{if(tmp!=null)try{Files.deleteIfExists(tmp);}catch(Exception ignored){}}
    }
}
