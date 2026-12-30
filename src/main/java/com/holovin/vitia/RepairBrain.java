package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/** Repair recorded blast damage, not guessed terrain or arbitrary structures. */
final class RepairBrain {
    private static final int LIMIT=256;
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private record Point(UUID world,int x,int y,int z) {
        static Point of(Block b){return new Point(b.getWorld().getUID(),b.getX(),b.getY(),b.getZ());}
        String encode(){return world+","+x+","+y+","+z;}
        Location at(World w){return new Location(w,x+.5,y+.5,z+.5);}
    }
    private record Job(Point point,Material original,Location stand,double distance){}
    private final Path file;
    private final Logger logger;
    private final LinkedHashMap<Point,Material> pending=new LinkedHashMap<>();
    private final LinkedHashMap<Point,Long> retry=new LinkedHashMap<>();
    private boolean readable=true,dirty;
    private long nextProbe,nextPlacement;
    private int recorded,repaired,discarded;
    private String state="waiting for recorded damage";
    private Job job;
    private final java.util.Set<Point> essential=new java.util.HashSet<>();
    void beginHomeInspection(){essential.clear();}
    String report(Location home,Backpack bag){
        StringBuilder out=new StringBuilder(describe()).append("\nEssential targets: ").append(essential.size()).append("\n");
        long now=System.currentTimeMillis();
        for(var en:pending.entrySet()){
            Point p=en.getKey();Material m=en.getValue(),available=supply(m,bag);
            out.append(p.x()).append(',').append(p.y()).append(',').append(p.z())
                .append(" expected=").append(m).append(" available=").append(available)
                .append(" essential=").append(essential.contains(p))
                .append(" retryMs=").append(Math.max(0,retry.getOrDefault(p,0L)-now));
            if(home!=null&&loaded(home.getWorld(),p))out.append(" actual=").append(home.getWorld().getBlockAt(p.x(),p.y(),p.z()).getType());
            else out.append(" actual=unloaded");
            out.append('\n');
        }
        return out.toString();
    }

    RepairBrain(Path file,Logger logger){this.file=file;this.logger=logger;load();}
    boolean hasWork(){return !pending.isEmpty();}
    boolean hasEssentialWork(){return essential.stream().anyMatch(pending::containsKey);}
    // In a secure, possibly adapted shelter, only restore a missing support
    // directly beneath an existing planned wall, over solid non-falling ground.
    // Do not fill interior space, entrances, deep holes, or surrounding terrain.
    void seedSettledFoundation(Location home){
        if(home==null)return;
        World w=home.getWorld();int y=home.getBlockY(),x=home.getBlockX(),z=home.getBlockZ();
        if(y-2<=w.getMinHeight()||y+1>=w.getMaxHeight())return;
        for(int a=-1;a<=2;a++)for(int b=-1;b<=2;b++){
            if(a!=-1&&a!=2&&b!=-1&&b!=2||a==0&&b==-1)continue;
            int px=x+a,pz=z+b;
            if(!w.isChunkLoaded(px>>4,pz>>4))continue;
            Block gap=w.getBlockAt(px,y-1,pz),base=w.getBlockAt(px,y-2,pz);
            Material wall=w.getBlockAt(px,y,pz).getType(),bottom=base.getType();
            if(!gap.getType().isAir()||!supported(wall)||!wall.isOccluding()
                    ||wall.hasGravity()||!bottom.isOccluding()||bottom.hasGravity()
                    ||bottom==Material.MAGMA_BLOCK||!supported(bottom))continue;
            Point point=Point.of(gap);essential.add(point);seedEssential(point,Material.COBBLESTONE);
        }
    }
    boolean needsLocalSupplies(Location home,Backpack bag){
        if(home==null)return false;
        World w=home.getWorld();
        for(var en:pending.entrySet()){
            Point p=en.getKey();
            if(essential.contains(p)&&inArea(p,home)&&loaded(w,p)
                    &&missing(w.getBlockAt(p.x(),p.y(),p.z()))&&supply(en.getValue(),bag)==null)return true;
        }
        return false;
    }
    String describe(){
        return "Repair: "+state+" | Pending: "+pending.size()+"/"+LIMIT+
                " | Recorded/repaired/skipped: "+recorded+"/"+repaired+"/"+discarded+
                (job==null?"":" | Target: "+job.point().x()+","+job.point().y()+","+job.point().z())+
                (readable?"":" | Save unavailable; session only");
    }
    private static boolean supported(Material m){
        return switch(m.name()){
            case "DIRT","GRASS_BLOCK","COARSE_DIRT","SAND","RED_SAND","GRAVEL",
                "STONE","COBBLESTONE","DEEPSLATE","COBBLED_DEEPSLATE","ANDESITE","DIORITE","GRANITE","TUFF",
                "SANDSTONE","RED_SANDSTONE","OAK_PLANKS","SPRUCE_PLANKS","BIRCH_PLANKS","JUNGLE_PLANKS",
                "ACACIA_PLANKS","DARK_OAK_PLANKS","MANGROVE_PLANKS","CHERRY_PLANKS","PALE_OAK_PLANKS" -> true;
            default -> false;
        };
    }
    private static boolean inArea(Point p,Location home){
        return home!=null&&home.getWorld().getUID().equals(p.world())&&
                Math.abs(p.x()-home.getBlockX())<=24&&Math.abs(p.z()-home.getBlockZ())<=24&&
                Math.abs(p.y()-home.getBlockY())<=12;
    }
    // Snapshot the final uncancelled explosion block list before destruction.
    // Later checks require the recorded block to actually be absent.
    void capture(List<Block> blocks,Location home){
        if(home==null)return;
        for(Block block:blocks){
            Point p=Point.of(block);
            if(!inArea(p,home)||!supported(block.getType())||pending.containsKey(p))continue;
            if(pending.size()>=LIMIT){
                Point worst=null;double far=p.at(home.getWorld()).distanceSquared(home);
                for(Point old:pending.keySet()){
                    if(essential.contains(old)||!old.world().equals(p.world()))continue;
                    double d=old.at(home.getWorld()).distanceSquared(home);
                    if(d>far){far=d;worst=old;}
                }
                if(worst==null)continue;
                pending.remove(worst);retry.remove(worst);
                if(job!=null&&job.point().equals(worst))job=null;
                discarded++;
            }
            pending.put(p,block.getType());recorded++;dirty=true;
        }
    }
    // The planned 4x4 house needs a real foundation even if the blast was
    // missed by the event journal. Seed only missing cells over stable ground.
    void seedShell(List<Block> blocks){
        for(Block block:blocks){
            Point p=Point.of(block);
            if(block.getType().isAir()){essential.add(p);seedEssential(p,Material.OAK_PLANKS);}
        }
    }
    private void seedEssential(Point p,Material m){
        if(pending.containsKey(p))return;
        if(pending.size()>=LIMIT){
            // Preserve the bounded journal, but prefer essential missing home blocks.
            var iter=pending.keySet().iterator();
            while(iter.hasNext()){Point old=iter.next();if(!essential.contains(old)){iter.remove();retry.remove(old);if(job!=null&&job.point().equals(old))job=null;discarded++;break;}}
        }
        if(pending.size()<LIMIT){pending.put(p,m);dirty=true;recorded++;}
    }
    void seedHomeFoundation(Location home){
        if(home==null)return;
        World w=home.getWorld();int y=home.getBlockY();
        for(int a=-1;a<=2;a++)for(int z=-2;z<=2;z++){
            if(z==-2&&a!=0)continue;
            int x=home.getBlockX()+a,b=home.getBlockZ()+z;
            if(y-4<w.getMinHeight()||!w.isChunkLoaded(x>>4,b>>4))continue;
            int bottom=y-1;
            while(bottom>=y-3&&w.getBlockAt(x,bottom,b).getType().isAir())bottom--;
            if(bottom==y-1||bottom<y-3)continue;
            Material m=w.getBlockAt(x,bottom,b).getType();
            if(!m.isOccluding()||m.hasGravity()||!supported(m))continue;
            for(int k=bottom+1;k<y;k++){
                Point p=new Point(w.getUID(),x,k,b);essential.add(p);seedEssential(p,Material.COBBLESTONE);
            }
        }
    }
    void forget(Block block){
        Point p=Point.of(block);
        if(pending.remove(p)!=null){dirty=true;discarded++;}
        retry.remove(p);
        if(job!=null&&job.point().equals(p))job=null;
    }
    void interrupt(){job=null;nextProbe=0;}
    void scaffoldPlaced(Block block,Material material){
        Point p=Point.of(block);Material original=pending.get(p);
        if(original==material||original==Material.GRASS_BLOCK&&material==Material.DIRT){pending.remove(p);retry.remove(p);dirty=true;repaired++;job=null;state="repaired using temporary stairs";}
    }
    private static boolean loaded(World w,Point p){
        return w.getUID().equals(p.world())&&p.y()>w.getMinHeight()&&p.y()+1<w.getMaxHeight()&&
                w.isChunkLoaded(p.x()>>4,p.z()>>4);
    }
    private static boolean missing(Block b){return b.getType().isAir()||b.getType()==Material.WATER;}
    private static Material supply(Material original,Backpack bag){
        if(bag.count(original)>0)return original;
        // Grass can spread naturally from nearby grass; no free grass blocks.
        if(original==Material.GRASS_BLOCK&&bag.count(Material.DIRT)>0)return Material.DIRT;
        if(original.name().endsWith("_PLANKS")){
            for(Material m:Material.values())if(m.name().endsWith("_PLANKS")&&bag.count(m)>0)return m;
            for(Material m:new Material[]{Material.COBBLESTONE,Material.COBBLED_DEEPSLATE,Material.SANDSTONE,Material.RED_SANDSTONE,Material.STONE,Material.DIRT,Material.COARSE_DIRT})if(bag.count(m)>0)return m;
        }else if(supported(original)){
            for(Material m:new Material[]{Material.COBBLESTONE,Material.COBBLED_DEEPSLATE,Material.DIRT,Material.COARSE_DIRT,Material.SANDSTONE,Material.STONE})if(bag.count(m)>0)return m;
        }
        return supported(original)?MaterialEconomy.support(bag,8):null;
    }
    private static boolean supportedPlacement(Block b,Material m,WanderController nav){
        World w=b.getWorld();int x=b.getX(),y=b.getY(),z=b.getZ();
        if(y<=w.getMinHeight()||y+1>=w.getMaxHeight()||
                !w.getWorldBorder().isInside(b.getLocation().add(.5,.5,.5)))return false;
        // Repair from solid foundations, never create floating or falling blocks.
        Block bottom=w.getBlockAt(x,y-1,z);
        if(bottom.getType().isOccluding()&&!bottom.getType().hasGravity()&&bottom.getType()!=Material.MAGMA_BLOCK&&!nav.scaffoldBlock(bottom.getLocation()))return true;
        // Recorded wooden roof/wall blocks may attach sideways to permanent wood.
        if(m.hasGravity()||!m.isOccluding()||m==Material.DIRT||m==Material.GRASS_BLOCK||m==Material.COARSE_DIRT)return false;
        for(int[] d:SIDES){Block side=b.getRelative(d[0],0,d[1]);
            if(w.isChunkLoaded(side.getX()>>4,side.getZ()>>4)&&supported(side.getType())&&side.getType().isOccluding()&&!side.getType().hasGravity()&&!nav.scaffoldBlock(side.getLocation()))return true;}
        return false;
    }
    private static boolean visible(Location eye,Block b){
        World w=b.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        Vector delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        return w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true)==null;
    }
    record CorePlacement(Block block, Material material) {}
    boolean corePlacementSafe(Mannequin body,WanderController nav,Backpack bag,Location home,CorePlacement target){
        if(target==null||home==null||!org.bukkit.Bukkit.isPrimaryThread()||!body.isValid()||body.isDead())return false;
        Block b=target.block();Point p=Point.of(b);Material original=pending.get(p),mat=target.material();
        if(original==null||!inArea(p,home)||!loaded(body.getWorld(),p)||!b.getType().isAir()
            ||mat!=original||!mat.isOccluding()||mat.hasGravity()||bag.count(mat)<1
            ||nav.preserveRoomOpening(b)||!supportedPlacement(b,mat,nav)||!visible(body.getEyeLocation(),b))return false;
        BoundingBox box=new BoundingBox(p.x(),p.y(),p.z(),p.x()+1,p.y()+1,p.z()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        return body.getNearbyEntities(5,5,5).stream().noneMatch(e->e.getBoundingBox().overlaps(box));
    }
    // Only recorded, currently missing blocks with the original material in the backpack.
    List<Location> corePlacementTargets(World world,Backpack bag,Location home){
        if(home==null||!world.equals(home.getWorld()))return List.of();
        var result=new ArrayList<Location>();
        for(var entry:pending.entrySet()){
            var p=entry.getKey();var m=entry.getValue();
            if(loaded(world,p)&&inArea(p,home)&&m.isOccluding()&&!m.hasGravity()&&bag.count(m)>0
                    &&world.getBlockAt(p.x(),p.y(),p.z()).getType().isAir())result.add(p.at(world));
        }
        return List.copyOf(result);
    }
    boolean corePlacementReach(Mannequin body,WanderController nav,Backpack bag,Location home,Location stand,Location eye){
        if(home==null||!stand.getWorld().equals(home.getWorld()))return false;
        World world=stand.getWorld();
        for(var entry:pending.entrySet()){
            var p=entry.getKey();var mat=entry.getValue();
            if(!loaded(world,p)||!inArea(p,home)||p.at(world).distanceSquared(eye)>9
                    ||!mat.isOccluding()||mat.hasGravity()||bag.count(mat)<1)continue;
            Block block=world.getBlockAt(p.x(),p.y(),p.z());
            if(!block.getType().isAir()||nav.preserveRoomOpening(block)||!supportedPlacement(block,mat,nav)
                    ||!visible(eye,block))continue;
            var box=new BoundingBox(p.x(),p.y(),p.z(),p.x()+1,p.y()+1,p.z()+1);
            // Reject projected body overlap; live placement checks all entities again.
            var occupied=new BoundingBox(stand.getX()-.3,stand.getY(),stand.getZ()-.3,stand.getX()+.3,stand.getY()+2,stand.getZ()+.3);
            if(!occupied.overlaps(box)&&world.getNearbyEntities(box).stream().noneMatch(e->e.getBoundingBox().overlaps(box)))return true;
        }
        return false;
    }
    CorePlacement probeCorePlacement(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(home==null)return null;
        World w=body.getWorld();
        for(var entry:pending.entrySet()){
            Point p=entry.getKey();if(!loaded(w,p)||!inArea(p,home)||p.at(w).distanceSquared(body.getEyeLocation())>9)continue;
            var target=new CorePlacement(w.getBlockAt(p.x(),p.y(),p.z()),entry.getValue());
            if(corePlacementSafe(body,nav,bag,home,target))return target;
        }
        return null;
    }
    com.holovin.vitia.runtime.CoreTaskExecutor.Port corePlacementPort(Mannequin body,WanderController nav,Backpack bag,Location home,CorePlacement target){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return corePlacementSafe(body,nav,bag,home,target);}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe())return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                Material mat=target.material();Block b=target.block();int before=bag.count(mat);
                if(!bag.consumePlain(mat,1))return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                b.setType(mat,true);body.swingMainHand();
                if(b.getType()!=mat||bag.count(mat)!=before-1)return com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
                Point p=Point.of(b);pending.remove(p);retry.remove(p);job=null;dirty=true;repaired++;
                return com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED;
            }
            public void interrupt(){}
        };
    }
    private void defer(Point p,long now){
        retry.entrySet().removeIf(e->e.getValue()<=now);
        if(retry.size()>=LIMIT)retry.remove(retry.keySet().iterator().next());
        retry.put(p,now+30_000L);job=null;
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,Location home){
        return tick(body,nav,bag,home,false);
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,Location home,boolean essentialOnly){
        boolean restrict=essentialOnly||nav.repairingHome();
        Location here=body.getLocation();World w=here.getWorld();
        long now=System.currentTimeMillis();
        if(job!=null&&(!pending.containsKey(job.point())||!inArea(job.point(),home)
                ||!loaded(w,job.point())||!nav.canStand(job.stand())||restrict&&!essential.contains(job.point()))){job=null;}
        if(job==null){
            if(now<nextProbe)return false;
            nextProbe=now+2000;
            // Do not load chunks or overwrite blocks placed since the blast.
            var iter=pending.entrySet().iterator();
            List<Job> options=new ArrayList<>();
            boolean needMaterial=false;
            while(iter.hasNext()){
                var entry=iter.next();Point p=entry.getKey();
                if(!inArea(p,home)||!loaded(w,p))continue;
                Block block=w.getBlockAt(p.x(),p.y(),p.z());
                if(!missing(block)||nav.preserveRoomOpening(block)){iter.remove();dirty=true;discarded++;continue;}
                if(restrict&&!essential.contains(p))continue;
                if(p.at(w).distanceSquared(here)>32*32||retry.getOrDefault(p,0L)>now)continue;
                Material mat=supply(entry.getValue(),bag);
                if(mat==null){needMaterial=true;continue;}
                if(!supportedPlacement(block,mat,nav))continue;
                options.add(new Job(p,entry.getValue(),null,p.at(w).distanceSquared(here)));
            }
            // Bottom-up first, then nearest within that layer. Limit geometry work.
            options.sort(Comparator.comparingInt((Job j)->essential.contains(j.point())?0:1).thenComparingInt(j->Math.max(Math.abs(j.point().x()-home.getBlockX()),Math.abs(j.point().z()-home.getBlockZ()))<=3?0:1).thenComparingInt(j->j.point().y()).thenComparingDouble(Job::distance));
            for(Job option:options.stream().limit(16).toList()){
                Point p=option.point();Block block=w.getBlockAt(p.x(),p.y(),p.z());
                Location best=null;double score=Double.POSITIVE_INFINITY;
                for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-2;dy<=2;dy++){
                    int horizontal=Math.abs(dx)+Math.abs(dz);
                    if(horizontal<1||horizontal>3)continue;
                    Location stand=new Location(w,p.x()+dx+.5,p.y()+dy,p.z()+dz+.5);
                    if(!nav.repairStandSafe(stand,block)||nav.targetDeferred(stand,false)
                            ||!visible(stand.clone().add(0,1.62,0),block))continue;
                    int distance=here.distanceSquared(stand)<=.12?0:nav.timberDistance(here,stand);
                    if(distance==Integer.MAX_VALUE||distance>=score)continue;
                    best=stand;score=distance;
                }
                if(best!=null){job=new Job(p,option.original(),best,option.distance());break;}
                if(nav.scaffoldPlacement(body,bag,block,supply(option.original(),bag))){state="building temporary access to recorded damage";return true;}
                defer(p,now);
            }
            if(job==null&&needMaterial&&!restrict&&MaterialEconomy.supportCount(bag)<12&&nav.storedBuildingStone()>0
                    &&nav.fetchBuildingStone(body,bag,20)){state="fetching owned repair stone";return true;}
            if(job==null){state=pending.isEmpty()?"no recorded damage":restrict&&essential.isEmpty()?"no missing planned home blocks":needMaterial?"waiting for repair materials":"no accessible supported repair";return false;}
        }
        Point p=job.point();Block block=w.getBlockAt(p.x(),p.y(),p.z());
        Material mat=supply(job.original(),bag);
        if(!missing(block)||nav.preserveRoomOpening(block)){forget(block);return false;}
        if(mat==null||!supportedPlacement(block,mat,nav)||!nav.repairStandSafe(job.stand(),block)){
            defer(p,now);state="repair site or supplies changed";return false;
        }
        if(here.distanceSquared(job.stand())>.12){
            if(nav.approachProject(body,job.stand())){state="walking to damage";nav.setWorkState("walking to repair site");return true;}
            if(nav.scaffoldPlacement(body,bag,block,mat)){job=null;state="temporary access to damage";return true;}
            defer(p,now);state="repair route unreachable";return false;
        }
        if(now<nextPlacement){nav.setWorkState("building terrain repair");return true;}
        if(!visible(body.getEyeLocation(),block)){defer(p,now);state="repair blocked from view";return false;}
        BoundingBox box=new BoundingBox(p.x(),p.y(),p.z(),p.x()+1,p.y()+1,p.z()+1);
        if(body.getBoundingBox().overlaps(box)){defer(p,now);return false;}
        for(var e:body.getNearbyEntities(5,5,5))
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){defer(p,now);state="repair occupied";return false;}
        if(!bag.consumePlain(mat,1)){defer(p,now);state="material unavailable";return false;}
        body.setRotation(here.clone().setDirection(p.at(w).toVector().subtract(body.getEyeLocation().toVector())).getYaw(),
                here.clone().setDirection(p.at(w).toVector().subtract(body.getEyeLocation().toVector())).getPitch());
        block.setType(mat,true);body.swingMainHand();
        pending.remove(p);retry.remove(p);job=null;dirty=true;repaired++;
        nextPlacement=now+1500;nextProbe=nextPlacement;
        state="replaced "+mat.name();nav.setWorkState("building terrain repair");return true;
    }

    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            if(y.getInt("format",-1)!=1)throw new IllegalArgumentException("unknown repair format");
            List<String> rows=y.getStringList("damage");
            if(rows.size()>LIMIT)throw new IllegalArgumentException("repair capacity");
            for(String row:rows){
                String[] a=row.split(",",-1);
                if(a.length!=5)throw new IllegalArgumentException("invalid repair record");
                Point p=new Point(UUID.fromString(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]));
                Material m=Material.valueOf(a[4]);
                if(!supported(m)||Math.abs((long)p.x())>30_000_000||Math.abs((long)p.z())>30_000_000||
                        Math.abs((long)p.y())>4096)throw new IllegalArgumentException("invalid repair location");
                pending.put(p,m);
            }
        }catch(Exception e){pending.clear();readable=false;logger.warning("Cannot load repair memory; original preserved: "+e);}
    }
    void save(){
        if(!readable||!dirty)return;
        Path temp=null;
        try{
            YamlConfiguration y=new YamlConfiguration();y.set("format",1);
            List<String> rows=new ArrayList<>();
            pending.forEach((p,m)->rows.add(p.encode()+","+m.name()));y.set("damage",rows);
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"repair-",".tmp");
            Files.writeString(temp,y.saveToString());
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);dirty=false;
        }catch(Exception e){logger.warning("Cannot save repair memory: "+e);}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
}
