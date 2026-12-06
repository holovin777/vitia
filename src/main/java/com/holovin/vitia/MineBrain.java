package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** A bounded, lit horizontal adit in real rock. Every cut and torch costs supplies. */
final class MineBrain {
    private static final int LIMIT=12;
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private record Shaft(UUID world,int hx,int hy,int hz,int x,int y,int z,int dx,int dz) {
        boolean matches(Location h){return h!=null&&world.equals(h.getWorld().getUID())&&hx==h.getBlockX()&&hy==h.getBlockY()&&hz==h.getBlockZ();}
        Location cell(World w,int n){return new Location(w,x+dx*n+.5,y,z+dz*n+.5);}
    }
    private final Path file;
    private final Logger logger;
    private Shaft shaft;
    private boolean readable=true,dirty,returning,exhausted;
    private int mined,lit,work,frontier,tripCuts;
    private long nextProbe,nextRetry,nextEdit;
    private Location workBlock;
    private Material workType;
    private String state="waiting for supplies";
    MineBrain(Path file,Logger logger){this.file=file;this.logger=logger;load();}
    void interrupt(){work=0;workBlock=null;workType=null;}
    private static Material pick(Backpack b,Material rock){
        boolean iron=rock==Material.IRON_ORE||rock==Material.DEEPSLATE_IRON_ORE;
        for(Material m:new Material[]{Material.NETHERITE_PICKAXE,Material.DIAMOND_PICKAXE,
                Material.IRON_PICKAXE,Material.STONE_PICKAXE,Material.WOODEN_PICKAXE})
            if((!iron||m!=Material.WOODEN_PICKAXE)&&b.has(m))return m;
        return null;
    }
    private static boolean rock(Material m){
        return switch(m){case STONE,ANDESITE,DIORITE,GRANITE,DEEPSLATE,TUFF,
                COAL_ORE,DEEPSLATE_COAL_ORE,IRON_ORE,DEEPSLATE_IRON_ORE,SANDSTONE,RED_SANDSTONE -> true;default -> false;};
    }
    private static boolean loaded(World w,int x,int y,int z){
        return y>w.getMinHeight()&&y+2<w.getMaxHeight()&&w.isChunkLoaded(x>>4,z>>4);
    }
    private static boolean safeSolid(Block b){return rock(b.getType())||b.getType()==Material.COBBLESTONE||b.getType()==Material.COBBLED_DEEPSLATE;}
    private static boolean open(Block b){return b.getType().isAir()||b.getType()==Material.TORCH;}
    private static boolean visible(Location eye,Block b){
        Vector delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        World w=b.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit!=null&&b.equals(hit.getHitBlock());
    }
    private static boolean dry(Block b){
        return !b.isLiquid()&&b.getType()!=Material.BUBBLE_COLUMN&&
            !(b.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged());
    }
    private boolean safeFace(Location p,Location home,WanderController nav,Backpack bag){
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(Math.max(Math.abs(x-home.getBlockX()),Math.abs(z-home.getBlockZ()))<10
                ||Math.max(Math.abs(x-home.getBlockX()),Math.abs(z-home.getBlockZ()))>32
                ||!loaded(w,x,y,z)||!w.getWorldBorder().isInside(p))return false;
        if(!safeSolid(w.getBlockAt(x,y-1,z))||!safeSolid(w.getBlockAt(x,y+2,z)))return false;
        for(int h=0;h<=1;h++){
            Block b=w.getBlockAt(x,y+h,z);
            if(!open(b)&&(!rock(b.getType())||pick(bag,b.getType())==null||!nav.mineEditAllowed(b)))return false;
            for(int[] d:SIDES){
                int a=x+d[0],c=z+d[1];
                if(!loaded(w,a,y+h,c)||!dry(w.getBlockAt(a,y+h,c)))return false;
            }
        }
        return true;
    }
    private boolean supplies(Backpack bag){
        return pick(bag,Material.STONE)!=null&&(bag.count(Material.TORCH)>0||
                bag.count(Material.STICK)>0&&(bag.count(Material.COAL)>0||bag.count(Material.CHARCOAL)>0));
    }
    private boolean demand(Backpack bag){
        return bag.count(Material.COBBLESTONE)<24||bag.count(Material.COAL)<4||
            bag.count(Material.RAW_IRON)+bag.count(Material.IRON_INGOT)<6;
    }
    private int inside(Location here,Location home){
        if(shaft==null||!shaft.matches(home)||!here.getWorld().getUID().equals(shaft.world()))return 0;
        int x=here.getBlockX()-shaft.x(),z=here.getBlockZ()-shaft.z();
        int n=x*shaft.dx()+z*shaft.dz();
        return here.getBlockY()==shaft.y()&&x==n*shaft.dx()&&z==n*shaft.dz()&&n>0&&n<=LIMIT?n:0;
    }
    int priority(Location home,Location here,Backpack bag,SurvivalNeeds needs){
        if(home==null||!home.getWorld().equals(here.getWorld()))return 0;
        boolean able=needs.food()>=15&&needs.health()>=16&&bag.foodReserve()>=8&&supplies(bag)&&demand(bag);
        int n=inside(here,home);
        if(n==0&&returning){returning=false;tripCuts=0;nextRetry=System.currentTimeMillis()+30_000;}
        if(n>0&&(returning||!able||exhausted||tripCuts>=6))return 240;
        if(System.currentTimeMillis()<nextRetry||!able||exhausted&&shaft!=null&&shaft.matches(home))return 0;
        return bag.count(Material.COBBLESTONE)<8?107:83;
    }
    private boolean choose(Location home,Mannequin body,WanderController nav,Backpack bag){
        World w=home.getWorld();double best=Double.POSITIVE_INFINITY;Shaft chosen=null;
        // Candidate entrance must be an existing dry standing cell next to
        // a real rock face. The direction extends away from the home.
        for(int dx=-18;dx<=18;dx++)for(int dz=-18;dz<=18;dz++){
            int radius=Math.max(Math.abs(dx),Math.abs(dz));if(radius<10)continue;
            int x=home.getBlockX()+dx,z=home.getBlockZ()+dz;
            if(!w.isChunkLoaded(x>>4,z>>4))continue;
            for(int dy=-1;dy<=3;dy++){
                int y=home.getBlockY()+dy;
                Location entry=new Location(w,x+.5,y,z+.5);
                if(!nav.canStand(entry)||nav.targetDeferred(entry,false))continue;
                for(int[] d:SIDES){
                    if(dx*d[0]+dz*d[1]<=0)continue;
                    Location face=entry.clone().add(d[0],0,d[1]);
                    if(!safeFace(face,home,nav,bag)||!rock(face.getBlock().getType())&&!rock(face.clone().add(0,1,0).getBlock().getType()))continue;
                    double score=body.getLocation().distanceSquared(entry)+Math.abs(dy)*8.0;
                    if(score<best){best=score;chosen=new Shaft(w.getUID(),home.getBlockX(),home.getBlockY(),home.getBlockZ(),x,y,z,d[0],d[1]);}
                }
            }
        }
        if(chosen==null){state="no suitable loaded rock entrance";return false;}
        shaft=chosen;dirty=true;returning=false;exhausted=false;tripCuts=0;frontier=0;save();return true;
    }
    private boolean fail(String reason){
        interrupt();state=reason;nextRetry=System.currentTimeMillis()+30_000;return false;
    }
    private boolean retreat(Mannequin body,WanderController nav,Location home){
        int n=inside(body.getLocation(),home);
        if(n==0){returning=false;tripCuts=0;return fail("back outside; taking a break");}
        Location previous=shaft.cell(body.getWorld(),n-1);
        state="leaving mine";
        if(nav.canStand(previous)&&nav.approach(body,previous)){nav.setWorkState(state);return true;}
        return fail("mine exit obstructed; ordinary navigation needed");
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,Location home,SurvivalNeeds needs){
        if(home==null||!home.getWorld().equals(body.getWorld()))return false;
        if(shaft!=null&&!shaft.matches(home)){shaft=null;dirty=true;returning=false;exhausted=false;tripCuts=0;}
        if(priority(home,body.getLocation(),bag,needs)==240){returning=true;return retreat(body,nav,home);}
        if(priority(home,body.getLocation(),bag,needs)==0)return false;
        long now=System.currentTimeMillis();World w=home.getWorld();
        if(shaft==null){
            if(now<nextProbe)return false;nextProbe=now+15_000;
            if(!choose(home,body,nav,bag))return fail(state);
        }
        Location entry=shaft.cell(w,0);
        if(!nav.canStand(entry))return fail("mine entrance blocked or unloaded");
        // Reconstruct progress from the actual world. No saved virtual blocks.
        int last=0;
        for(int n=1;n<=LIMIT;n++){
            Location p=shaft.cell(w,n);
            if(!safeFace(p,home,nav,bag)||!open(p.getBlock())||
                    !open(p.clone().add(0,1,0).getBlock())||!nav.canStand(p))break;
            last=n;
        }
        frontier=last;
        if(last>=LIMIT){exhausted=true;dirty=true;returning=true;return retreat(body,nav,home);}
        // Ensure light at the entrance and every third opened cell, before
        // extending further. Existing torches are never consumed again.
        int light=-1;
        for(int n=0;n<=last;n+=3){
            Location p=shaft.cell(w,n);
            if(p.getBlock().getType()!=Material.TORCH){light=n;break;}
        }
        int workAt=light>=0?light:last;
        Location stand=shaft.cell(w,workAt);
        if(body.getLocation().distanceSquared(stand)>.12){
            state="walking to mine work position";
            if(nav.approach(body,stand)){nav.setWorkState(state);return true;}
            return fail("mine route unavailable");
        }
        if(light>=0){
            if(!stand.getBlock().getType().isAir()||!stand.clone().add(0,-1,0).getBlock().getType().isOccluding())return fail("torch position obstructed");
            if(bag.count(Material.TORCH)==0){
                Material fuel=bag.count(Material.COAL)>0?Material.COAL:Material.CHARCOAL;
                if(!bag.craft(Map.of(fuel,1,Material.STICK,1),new ItemStack(Material.TORCH,4))){
                    returning=true;return retreat(body,nav,home);
                }
                state="crafted mine torches";nav.setWorkState(state);return true;
            }
            if(!bag.consumePlain(Material.TORCH,1))return fail("torch unavailable");
            stand.getBlock().setType(Material.TORCH,true);
            lit++;state="lit mine passage";body.swingMainHand();nav.setWorkState(state);return true;
        }
        Location face=shaft.cell(w,last+1);
        if(!safeFace(face,home,nav,bag)){
            returning=true;exhausted=true;dirty=true;
            state="unsafe rock face; stopped extension";return retreat(body,nav,home);
        }
        Block block=face.clone().add(0,1,0).getBlock();
        if(open(block))block=face.getBlock();
        Material type=block.getType(),tool=pick(bag,type);
        if(!rock(type)||tool==null||!nav.mineEditAllowed(block)||!visible(body.getEyeLocation(),block))return fail("rock face inaccessible");
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+2,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return fail("mining position occupied");
        for(var e:body.getNearbyEntities(4,4,4))if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box))return fail("entity near rock face");
        if(!nav.mineBudgetAvailable()){returning=true;return retreat(body,nav,home);}
        if(now<nextEdit){nav.setWorkState("mining cooldown");return true;}
        if(!block.getLocation().equals(workBlock)||workType!=type){workBlock=block.getLocation();workType=type;work=0;}
        Location look=body.getLocation().setDirection(block.getLocation().add(.5,.5,.5).toVector().subtract(body.getEyeLocation().toVector()));
        body.setRotation(look.getYaw(),look.getPitch());
        state="mining "+type.name();nav.setWorkState(state);
        if(++work<(tool==Material.WOODEN_PICKAXE?40:25))return true;
        var drops=block.getDrops(bag.tool(tool));
        // Supported vanilla rocks yield one stack. Refuse unusual loot rather
        // than silently discard resources or simulate drops.
        if(drops.size()!=1)return fail("unsupported or empty mining loot");
        ItemStack drop=drops.iterator().next();
        if(!bag.useTool(tool,drop))return fail("pickaxe or backpack unavailable");
        block.setType(Material.AIR,true);body.swingMainHand();mined++;tripCuts++;
        nav.countMineEdit();interrupt();nextEdit=now+1000;
        state="mined "+drop.getType().name();nav.setWorkState(state);return true;
    }
    String describe(){
        return "Mine: "+state+" | Entrance: "+(shaft==null?"not chosen":shaft.x()+","+shaft.y()+","+shaft.z())+
                " | Open length: "+frontier+"/"+LIMIT+" | Blocks mined: "+mined+" | Torches placed: "+lit+
                " | Returning: "+returning+" | Stopped: "+exhausted+(readable?"":" | Memory unavailable");
    }
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            if(y.getInt("format",-1)!=1)throw new IllegalArgumentException("mine format");
            String row=y.getString("shaft");if(row==null||row.isEmpty())return;
            String[] a=row.split(",",-1);if(a.length!=9)throw new IllegalArgumentException("mine record");
            int[] p=new int[8];for(int j=0;j<8;j++)p[j]=Integer.parseInt(a[j+1]);
            if(Math.abs((long)p[0])>30_000_000||Math.abs((long)p[2])>30_000_000||
                    Math.abs((long)p[3])>30_000_000||Math.abs((long)p[5])>30_000_000||
                    Math.abs((long)p[1])>4096||Math.abs((long)p[4])>4096||
                    Math.abs((long)p[6])+Math.abs((long)p[7])!=1||
                    Math.max(Math.abs((long)p[0]-p[3]),Math.abs((long)p[2]-p[5]))>18||
                    Math.abs((long)p[1]-p[4])>3)throw new IllegalArgumentException("mine coordinates");
            shaft=new Shaft(UUID.fromString(a[0]),p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7]);
            exhausted=y.getBoolean("stopped");
        }catch(Exception e){shaft=null;readable=false;logger.warning("Cannot load mine memory; original preserved: "+e);}
    }
    void save(){
        if(!dirty||!readable)return;
        Path temp=null;
        try{
            YamlConfiguration y=new YamlConfiguration();y.set("format",1);y.set("stopped",exhausted);
            if(shaft!=null)y.set("shaft",shaft.world()+","+shaft.hx()+","+shaft.hy()+","+shaft.hz()+","+shaft.x()+","+shaft.y()+","+shaft.z()+","+shaft.dx()+","+shaft.dz());
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"mine-",".tmp");
            Files.writeString(temp,y.saveToString());Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);dirty=false;
        }catch(Exception e){logger.warning("Cannot save mine memory: "+e);}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
}
