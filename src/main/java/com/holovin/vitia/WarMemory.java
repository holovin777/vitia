package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/** Observed hostile dwellings and intrusions, not a global map of player property. */
final class WarMemory {
    private static final BlockFace[] SIDES={BlockFace.NORTH,BlockFace.SOUTH,BlockFace.EAST,BlockFace.WEST};
    private static final int MEMORY_LIMIT=2048;
    record Claim(UUID owner,PirateLedger.Cell anchor,PirateLedger.Cell target,Material material,PirateLedger.Mode mode,boolean intrusion){
        PirateLedger.Permit permit(){return new PirateLedger.Permit(owner,target,material,mode);}
    }
    private final Map<PirateLedger.Cell,Claim> claims=new LinkedHashMap<>();
    private final Map<PirateLedger.Cell,Long> lastSurvey=new LinkedHashMap<>();
    private IslandBuilder home;
    void attachHome(IslandBuilder island){home=island;}
    private boolean homeBlock(PirateLedger.Cell cell,World w){Location q=cell.at(w);return q!=null&&home!=null&&home.defensiveTerritory(q);}
    private final Path file;
    private final Logger log;
    private boolean readable=true,dirty,priorHostility;
    private int homeAttacks,bedsReclaimed,homesObserved,ownBedsPlaced;
    private PirateLedger.Cell ownBed;
    private long nextHomeCheck,nextLocalCheck;
    private PirateLedger.Permit local;
    private final Map<PirateLedger.Cell,Long> rest=new LinkedHashMap<>();
    private String state="watching for enemy homes";

    WarMemory(Path file,Logger log){this.file=file;this.log=log;load();}
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());homeAttacks=Math.max(0,y.getInt("homeAttacks"));priorHostility=y.getBoolean("priorHostility");bedsReclaimed=Math.max(0,y.getInt("bedsReclaimed"));ownBedsPlaced=Math.max(0,y.getInt("ownBedsPlaced"));
            if(y.isString("ownBed"))ownBed=PirateLedger.Cell.decode(y.getString("ownBed"));
            for(String raw:y.getStringList("claims")){
                String[] a=raw.split(";");if(a.length!=6||claims.size()>=MEMORY_LIMIT)throw new IllegalArgumentException("Invalid war memory");
                Claim c=new Claim(UUID.fromString(a[0]),PirateLedger.Cell.decode(a[1]),PirateLedger.Cell.decode(a[2]),Material.valueOf(a[3]),PirateLedger.Mode.valueOf(a[4]),Boolean.parseBoolean(a[5]));
                if(!c.anchor().world().equals(c.target().world())||!PirateLedger.allowed(c.mode(),c.material())||c.intrusion()&&c.mode()!=PirateLedger.Mode.BED)throw new IllegalArgumentException("Invalid observed target");
                claims.put(c.target(),c);
            }
        }catch(Exception e){readable=false;claims.clear();log.warning("Invalid war memory; preserved: "+e.getMessage());}
    }
    void flush(){
        if(!readable||!dirty)return;
        Path temp=null;
        try{
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"war-",".tmp");
            YamlConfiguration y=new YamlConfiguration();y.set("homeAttacks",homeAttacks);y.set("priorHostility",priorHostility);y.set("bedsReclaimed",bedsReclaimed);y.set("ownBedsPlaced",ownBedsPlaced);
            if(ownBed!=null)y.set("ownBed",ownBed.encode());
            y.set("claims",claims.values().stream().map(c->c.owner()+";"+c.anchor().encode()+";"+c.target().encode()+";"+c.material().name()+";"+c.mode()+";"+c.intrusion()).toList());
            Files.writeString(temp,y.saveToString());Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);dirty=false;
        }catch(Exception e){log.warning("Cannot save war memory: "+e.getMessage());}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
    void attack(){if(homeAttacks<Integer.MAX_VALUE)homeAttacks++;dirty=true;}
    void requestFortification(){if(!priorHostility){priorHostility=true;dirty=true;}}
    boolean fortifiedMode(){return homeAttacks>=2||priorHostility;}
    String describe(){return "War memory: "+state+" | Observed enemy targets: "+claims.values().stream().filter(c->!c.intrusion()).count()
            +" | Homes observed: "+homesObserved+" | Home attacks: "+homeAttacks+" | Prior hostility defense: "+priorHostility+" | Intruder beds reclaimed: "+bedsReclaimed+" | Own beds installed: "+ownBedsPlaced;}
    static boolean loaded(Location p){return p!=null&&p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)&&p.getY()>p.getWorld().getMinHeight()
            &&p.getY()+3<p.getWorld().getMaxHeight()&&p.getWorld().getWorldBorder().isInside(p);}
    private static Block otherBed(Block b){
        if(!(b.getBlockData() instanceof Bed d))return null;
        BlockFace dir=d.getPart()==Bed.Part.FOOT?d.getFacing():d.getFacing().getOppositeFace();
        Block other=b.getRelative(dir);
        if(!loaded(other.getLocation())||other.getType()!=b.getType()||!(other.getBlockData() instanceof Bed e)
                ||e.getPart()==d.getPart()||e.getFacing()!=d.getFacing())return null;
        return other;
    }
    private static Block foot(Block b){Block other=otherBed(b);return other==null?null:((Bed)b.getBlockData()).getPart()==Bed.Part.FOOT?b:other;}
    private void remember(Claim c){
        Claim old=claims.get(c.target());
        if(c.equals(old))return;
        if(claims.size()>=MEMORY_LIMIT&&!claims.containsKey(c.target())){
            var it=claims.entrySet().iterator();if(it.hasNext()){it.next();it.remove();}
        }
        claims.put(c.target(),c);dirty=true;
    }
    void changed(Block b){
        PirateLedger.Cell cell=PirateLedger.Cell.of(b.getLocation());
        if(claims.remove(cell)!=null)dirty=true;
        if(claims.entrySet().removeIf(x->x.getValue().anchor().equals(cell)))dirty=true;
        if(cell.equals(ownBed)){ownBed=null;dirty=true;}
    }

    /** Only actual player bed use in sight, or a placement inside Vitia's own house, establishes a dwelling. */
    void observeBed(UUID owner,Block block,boolean intrusion,boolean hostile){
        if(!readable||!intrusion&&!hostile)return;
        Block anchor=foot(block);if(anchor==null)return;
        PirateLedger.Cell a=PirateLedger.Cell.of(anchor.getLocation());
        if(a.equals(ownBed))return;
        Claim bed=new Claim(owner,a,a,anchor.getType(),PirateLedger.Mode.BED,intrusion);
        boolean fresh=!bed.equals(claims.get(a));
        remember(bed);
        if(intrusion){state="observed foreign bed at home";return;}
        long now=System.currentTimeMillis();if(now<lastSurvey.getOrDefault(a,0L))return;
        lastSurvey.entrySet().removeIf(e->e.getValue()<=now);lastSurvey.put(a,now+15000);
        if(fresh)homesObserved++;state="observed confirmed enemy dwelling";
        scanRoom(owner,anchor,a);
    }
    private static boolean solidBoundary(Block b){Material m=b.getType();return m.isOccluding()||m==Material.GLASS||m==Material.GLASS_PANE||m.name().endsWith("_STAINED_GLASS")||m.name().endsWith("_STAINED_GLASS_PANE");}
    private static boolean roofed(Block b){
        if(!loaded(b.getLocation())||!b.getRelative(0,-1,0).getType().isOccluding())return false;
        for(int y=2;y<=3;y++)if(solidBoundary(b.getRelative(0,y,0)))return true;
        return false;
    }
    private static boolean roomCell(Block b){
        return roofed(b)&&(b.getType().isAir()||b.getBlockData() instanceof Bed||b.getType()==Material.TORCH)
                &&b.getRelative(0,1,0).isPassable();
    }
    private void scanRoom(UUID owner,Block bed,PirateLedger.Cell anchor){
        if(!roomCell(bed))return;
        ArrayDeque<Block> queue=new ArrayDeque<>();Set<PirateLedger.Cell> seen=new HashSet<>();
        List<Claim> candidates=new ArrayList<>();queue.add(bed);seen.add(anchor);
        boolean enclosed=true;
        while(!queue.isEmpty()){
            Block b=queue.removeFirst();
            if(Math.abs(b.getX()-bed.getX())>10||Math.abs(b.getZ()-bed.getZ())>10||seen.size()>128){enclosed=false;break;}
            for(BlockFace d:SIDES){
                Block q=b.getRelative(d);
                if(!loaded(q.getLocation())){enclosed=false;continue;}
                if(roomCell(q)){
                    if(seen.add(PirateLedger.Cell.of(q.getLocation())))queue.add(q);
                    continue;
                }
                if(q.getType()==Material.CHEST&&roofed(q)){
                    candidates.add(new Claim(owner,anchor,PirateLedger.Cell.of(q.getLocation()),q.getType(),PirateLedger.Mode.LOOT,false));continue;
                }
                if(q.getBlockData() instanceof org.bukkit.block.data.type.Door){
                    if(PirateLedger.allowed(PirateLedger.Mode.BREACH,q.getType()))candidates.add(new Claim(owner,anchor,PirateLedger.Cell.of(q.getLocation()),q.getType(),PirateLedger.Mode.BREACH,false));continue;
                }
                // An unenclosed or uncertain area never attributes surrounding structures to the bed owner.
                if(!solidBoundary(q)||!solidBoundary(q.getRelative(0,1,0))){enclosed=false;continue;}
                for(int y=0;y<=1;y++){
                    Block wall=q.getRelative(0,y,0);
                    if(PirateLedger.allowed(PirateLedger.Mode.BREACH,wall.getType()))
                        candidates.add(new Claim(owner,anchor,PirateLedger.Cell.of(wall.getLocation()),wall.getType(),PirateLedger.Mode.BREACH,false));
                }
            }
        }
        if(enclosed)for(Claim c:candidates)if(!claims.containsKey(c.target())&&!homeBlock(c.target(),bed.getWorld()))remember(c);
    }

    boolean approved(PirateLedger.Permit p,GearBrain gear){
        if(!readable||p==null||!gear.raidEnemy(p.enemy()))return false;
        Claim c=claims.get(p.target());
        return c!=null&&!c.intrusion()&&c.permit().equals(p)&&(home==null||home.site()==null||!homeBlock(c.target(),home.site().getWorld()));
    }
    private boolean valid(Claim c,Location here,GearBrain gear){
        Location p=c.target().at(here.getWorld());
        return !c.intrusion()&&gear.raidEnemy(c.owner())&&loaded(p)&&!homeBlock(c.target(),here.getWorld())&&p.getBlock().getType()==c.material()
                &&rest.getOrDefault(c.target(),0L)<=System.currentTimeMillis();
    }
    static int priority(PirateLedger.Mode mode){return mode==PirateLedger.Mode.LOOT?0:mode==PirateLedger.Mode.BREACH?1:2;}
    PirateLedger.Permit target(Location here,GearBrain gear,double min,double max,UUID owner,PirateLedger.Cell anchor){
        if(!readable)return null;
        return claims.values().stream().filter(c->valid(c,here,gear)&& (owner==null||owner.equals(c.owner()))&&(anchor==null||anchor.equals(c.anchor())))
                .filter(c->{double d=c.target().at(here.getWorld()).distanceSquared(here);return d>=min*min&&d<=max*max;})
                .min(Comparator.<Claim>comparingInt(c->priority(c.mode())).thenComparingDouble(c->c.target().at(here.getWorld()).distanceSquared(here)))
                .map(Claim::permit).orElse(null);
    }
    PirateLedger.Cell anchor(PirateLedger.Permit p){Claim c=claims.get(p.target());return c==null?null:c.anchor();}
    void completed(PirateLedger.Permit p,boolean remaining){
        if(!remaining){claims.remove(p.target());dirty=true;}
        rest.remove(p.target());state="completed autonomous enemy action";
    }
    void defer(PirateLedger.Permit p){
        if(p==null)return;
        long now=System.currentTimeMillis();rest.entrySet().removeIf(x->x.getValue()<=now);
        rest.put(p.target(),now+60000);
    }

    boolean localRaid(Mannequin body,WanderController nav,Backpack bag,GearBrain gear,PirateLedger pirates,Location home){
        if(home==null||body.getLocation().distanceSquared(home)>24*24)return false;
        long now=System.currentTimeMillis();
        if(local==null){
            if(now<nextLocalCheck)return false;
            nextLocalCheck=now+10000;local=target(body.getLocation(),gear,0,14,null,null);
        }
        if(local==null)return false;
        PirateLedger.Step step=pirates.raidStep(local,body,nav,bag,gear);
        if(step==PirateLedger.Step.WORKING)return true;
        if(step==PirateLedger.Step.UNAVAILABLE)defer(local);
        local=null;nextLocalCheck=now+1000;return step==PirateLedger.Step.COMPLETE;
    }
    boolean defendHome(Mannequin body,WanderController nav,Backpack bag,GearBrain gear,IslandBuilder island){
        if(!readable||island==null||island.site()==null||!body.getWorld().equals(island.site().getWorld())
                ||body.getLocation().distanceSquared(island.site())>16*16)return false;
        long now=System.currentTimeMillis();if(now<nextHomeCheck)return false;nextHomeCheck=now+500;
        for(Claim c:List.copyOf(claims.values())){
            if(!c.intrusion()||!gear.raidEnemy(c.owner()))continue;
            Location bed=c.target().at(body.getWorld());
            if(!loaded(bed)||!island.defensiveTerritory(bed))continue;
            if(bed.getBlock().getType()!=c.material()||otherBed(bed.getBlock())==null){claims.remove(c.target());dirty=true;continue;}
            if(!PirateLedger.visible(body,bed)){
                for(BlockFace d:SIDES){
                    Location q=bed.clone().add(d.getModX(),0,d.getModZ());
                    if(nav.canStand(q)&&nav.visitWalk(body,q)){state="approaching intruder bed";return true;}
                }
                continue;
            }
            if(removeBed(bed.getBlock(),bag)){claims.remove(c.target());dirty=true;bedsReclaimed++;state="reclaimed hostile bed at home";island.damageDetected();body.swingMainHand();return true;}
        }
        if(ownBed!=null){Location own=ownBed.at(body.getWorld());if(loaded(own)&&otherBed(own.getBlock())==null){ownBed=null;dirty=true;}}
        if(bedsReclaimed>0&&ownBed==null&&PirateLedger.bedItem(bag)!=null)return installHomeBed(body,nav,bag,island);
        return false;
    }
    static boolean removeBed(Block b,Backpack bag){
        Block other=otherBed(b);if(other==null)return false;
        if(b.getWorld().getNearbyEntities(b.getLocation().add(.5,.8,.5),.55,.8,.55).stream().anyMatch(e->e instanceof LivingEntity)
                ||other.getWorld().getNearbyEntities(other.getLocation().add(.5,.8,.5),.55,.8,.55).stream().anyMatch(e->e instanceof LivingEntity))return false;
        if(!bag.add(new ItemStack(b.getType())))return false;
        b.setType(Material.AIR,false);other.setType(Material.AIR,false);return true;
    }
    private boolean installHomeBed(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island){
        Location site=island.site();Material material=PirateLedger.bedItem(bag);
        for(int dx=-1;dx<=2;dx++)for(int dz=1;dz<=5;dz++)for(BlockFace d:SIDES){
            Location work=site.clone().add(dx,0,dz),head=work.clone().add(d.getModX(),0,d.getModZ());
            if(!island.safeBedPair(work,head)||!nav.canStand(work)||!nav.canStand(head)
                    ||body.getLocation().distanceSquared(work)>9||body.getLocation().distanceSquared(head)>9)continue;
            if(body.getWorld().getNearbyEntities(work.clone().add(0,.5,0),.7,1,.7).stream().anyMatch(e->e instanceof LivingEntity)
                    ||body.getWorld().getNearbyEntities(head.clone().add(0,.5,0),.7,1,.7).stream().anyMatch(e->e instanceof LivingEntity))continue;
            if(!bag.consumePlain(material,1))return false;
            Bed a=(Bed)material.createBlockData(),b=(Bed)material.createBlockData();a.setFacing(d);a.setPart(Bed.Part.FOOT);b.setFacing(d);b.setPart(Bed.Part.HEAD);
            work.getBlock().setBlockData(a,false);head.getBlock().setBlockData(b,false);
            ownBed=PirateLedger.Cell.of(work);dirty=true;ownBedsPlaced++;island.damageDetected();state="installed reclaimed bed as own";return true;
        }
        return false;
    }
}
