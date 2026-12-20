package com.holovin.vitia;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.data.type.Bed;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** Durable remote camps and single-use, console-approved game raid targets. */
final class PirateLedger {
    enum Mode { LOOT, BREACH, BED }
    enum Step { WORKING, COMPLETE, UNAVAILABLE }
    record Cell(UUID world,int x,int y,int z) {
        static Cell of(Location p){return new Cell(p.getWorld().getUID(),p.getBlockX(),p.getBlockY(),p.getBlockZ());}
        Location at(World w){return world.equals(w.getUID())?new Location(w,x+.5,y,z+.5):null;}
        String encode(){return world+","+x+","+y+","+z;}
        static Cell decode(String s){
            String[] a=s.split(",");if(a.length!=4)throw new IllegalArgumentException("Invalid cell");
            int x=Integer.parseInt(a[1]),y=Integer.parseInt(a[2]),z=Integer.parseInt(a[3]);
            if(Math.abs((long)x)>30000000||Math.abs((long)z)>30000000||Math.abs((long)y)>4096)throw new IllegalArgumentException("Cell bounds");
            return new Cell(UUID.fromString(a[0]),x,y,z);
        }
    }
    record SeaRoute(Cell homeLand,Cell homeWater,Cell guestLand,Cell guestWater) {
        String encode(){return homeLand.encode()+";"+homeWater.encode()+";"+guestLand.encode()+";"+guestWater.encode();}
        static SeaRoute decode(String raw){
            String[] a=raw.split(";");if(a.length!=4)throw new IllegalArgumentException("Invalid sea route");
            SeaRoute r=new SeaRoute(Cell.decode(a[0]),Cell.decode(a[1]),Cell.decode(a[2]),Cell.decode(a[3]));
            if(!r.valid())throw new IllegalArgumentException("Invalid sea route geometry");return r;
        }
        boolean valid(){
            return homeLand.world().equals(homeWater.world())&&homeLand.world().equals(guestLand.world())
                &&homeLand.world().equals(guestWater.world())&&distance(homeLand,homeWater)<=16
                &&distance(guestLand,guestWater)<=16&&distance(homeWater,guestWater)>=36&&distance(homeWater,guestWater)<=2304;
        }
        private static double distance(Cell a,Cell b){return Math.pow((double)a.x()-b.x(),2)+Math.pow((double)a.y()-b.y(),2)+Math.pow((double)a.z()-b.z(),2);}
    }
    private final List<SeaRoute> seaRoutes=new ArrayList<>();
    List<SeaRoute> seaRoutes(){return List.copyOf(seaRoutes);}
    void rememberSeaRoute(SeaRoute r){
        if(!readable||!r.valid()||seaRoutes.contains(r)||seaRoutes.size()>=32)return;
        seaRoutes.add(r);if(!save())seaRoutes.remove(r);
    }
    record Camp(Cell spawn,Cell foot,Cell head,Material bed,BlockFace direction) {}
    record Permit(UUID enemy,Cell target,Material expected,Mode mode) {}
    record CampPlan(Location spawn,Location foot,Location head,Location column,Material bed,Material roof,BlockFace direction) {}
    private WarMemory war;
    final SecretBases secrets;
    final PublicRailway railway;
    void attachWar(WarMemory memory){war=memory;}
    private final Path file;
    private final Logger logger;
    private final List<Camp> camps=new ArrayList<>();
    private final List<Permit> permits=new ArrayList<>();
    private boolean readable=true;
    private int campsBuilt,raidsCompleted,itemsTaken,blocksBroken,outpostRespawns;
    private String state="awaiting coastal exploration";
    private static final BlockFace[] DIRECTIONS={BlockFace.NORTH,BlockFace.SOUTH,BlockFace.EAST,BlockFace.WEST};
    private static final int MAX_CAMPS=8,MAX_PERMITS=8;

    PirateLedger(Path file,Logger logger){this.file=file;this.logger=logger;secrets=new SecretBases(file.resolveSibling("secret-bases.yml"),logger);railway=new PublicRailway(file.resolveSibling("public-railway.yml"),logger);load();}
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            for(String s:y.getStringList("camps")){
                String[] a=s.split(";");if(a.length!=5||camps.size()>=MAX_CAMPS)throw new IllegalArgumentException("Invalid camp");
                Camp c=new Camp(Cell.decode(a[0]),Cell.decode(a[1]),Cell.decode(a[2]),Material.valueOf(a[3]),BlockFace.valueOf(a[4]));
                if(!campGeometry(c))throw new IllegalArgumentException("Invalid camp geometry");
                camps.add(c);
            }
            for(String s:y.getStringList("sea-routes")){if(seaRoutes.size()>=32)throw new IllegalArgumentException("Too many sea routes");seaRoutes.add(SeaRoute.decode(s));}
            for(String s:y.getStringList("permits")){
                String[] a=s.split(";");if(a.length!=4||permits.size()>=MAX_PERMITS)throw new IllegalArgumentException("Invalid permit");
                Permit p=new Permit(UUID.fromString(a[0]),Cell.decode(a[1]),Material.valueOf(a[2]),Mode.valueOf(a[3]));
                if(!allowed(p.mode(),p.expected()))throw new IllegalArgumentException("Invalid raid material");
                permits.add(p);
            }
        }catch(Exception e){readable=false;camps.clear();permits.clear();seaRoutes.clear();logger.warning("Cannot read pirate ledger; preserved: "+e.getMessage());}
    }
    private boolean save(){
        if(!readable)return false;
        Path temp=null;
        try{
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"pirate-",".tmp");
            YamlConfiguration y=new YamlConfiguration();
            y.set("sea-routes",seaRoutes.stream().map(SeaRoute::encode).toList());
            y.set("camps",camps.stream().map(c->c.spawn().encode()+";"+c.foot().encode()+";"+c.head().encode()+";"+c.bed().name()+";"+c.direction().name()).toList());
            y.set("permits",permits.stream().map(p->p.enemy()+";"+p.target().encode()+";"+p.expected().name()+";"+p.mode().name()).toList());
            Files.writeString(temp,y.saveToString());
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return true;
        }catch(Exception e){logger.warning("Cannot save pirate ledger: "+e.getMessage());return false;}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
    static boolean raidEligible(int incidents,long truceUntil,long now){return incidents>=2&&truceUntil<=now;}
    static boolean allowed(Mode mode,Material material){
        if(mode==Mode.LOOT)return material==Material.CHEST;
        if(mode==Mode.BED)return material.name().endsWith("_BED");
        return IslandBuilder.shellMaterial(material)||material.name().endsWith("_LOG")||material.name().endsWith("_WOOD")
                ||material.name().endsWith("_DOOR")||material==Material.GLASS||material==Material.GLASS_PANE
                ||material.name().endsWith("_STAINED_GLASS")||material.name().endsWith("_STAINED_GLASS_PANE")
                ||material==Material.DIRT||material==Material.GRASS_BLOCK;
    }
    static boolean campGeometry(Camp c){
        if(!c.bed().name().endsWith("_BED")||!List.of(DIRECTIONS).contains(c.direction()))return false;
        Cell s=c.spawn(),f=c.foot(),h=c.head();BlockFace d=c.direction();
        return s.world().equals(f.world())&&f.world().equals(h.world())&&s.y()==f.y()&&f.y()==h.y()
                &&f.x()-s.x()==d.getModX()&&f.z()-s.z()==d.getModZ()
                &&h.x()-f.x()==d.getModX()&&h.z()-f.z()==d.getModZ();
    }
    private static boolean loaded(Location p){return p!=null&&p.getWorld().isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)
            &&p.getY()>p.getWorld().getMinHeight()&&p.getY()+3<p.getWorld().getMaxHeight()&&p.getWorld().getWorldBorder().isInside(p);}
    private static boolean singleChest(Block b){
        return b.getType()==Material.CHEST&&b.getBlockData() instanceof org.bukkit.block.data.type.Chest d
                &&d.getType()==org.bukkit.block.data.type.Chest.Type.SINGLE&&b.getState() instanceof Chest;
    }
    boolean permit(UUID enemy,Block b,Mode mode){
        if(!readable||mode==Mode.BED||!allowed(mode,b.getType())||mode==Mode.LOOT&&!singleChest(b)||permits.size()>=MAX_PERMITS)return false;
        Permit p=new Permit(enemy,Cell.of(b.getLocation()),b.getType(),mode);
        if(permits.stream().anyMatch(old->old.target().equals(p.target())))return false;
        permits.add(p);if(!save()){permits.remove(p);return false;}return true;
    }
    boolean clearPermits(){
        var old=List.copyOf(permits);permits.clear();if(save())return true;permits.addAll(old);return false;
    }
    Permit target(Location here,GearBrain gear){
        if(!readable)return null;
        Permit observed=war==null?null:war.target(here,gear,8,56,null,null);
        if(observed!=null)return observed;
        return permits.stream().filter(p->gear.raidEnemy(p.enemy()))
                .filter(p->{Location q=p.target().at(here.getWorld());return loaded(q)&&q.distanceSquared(here)>=64&&q.distanceSquared(here)<=56*56
                        &&q.getBlock().getType()==p.expected()&&(p.mode()!=Mode.LOOT||singleChest(q.getBlock()));})
                .min(Comparator.comparingDouble(p->p.target().at(here.getWorld()).distanceSquared(here))).orElse(null);
    }
    boolean permitted(Permit p,GearBrain gear){
        return readable&&p!=null&&gear.raidEnemy(p.enemy())&&(permits.contains(p)||war!=null&&war.approved(p,gear));
    }
    PirateLedger.Cell automaticAnchor(Permit p){return war==null||p==null?null:war.anchor(p);}
    Permit nextAutomatic(Permit p,PirateLedger.Cell anchor,Location here,GearBrain gear){return war==null||p==null||anchor==null?null:war.target(here,gear,0,20,p.enemy(),anchor);}
    void deferAutomatic(Permit p){if(war!=null)war.defer(p);}
    String describe(){
        return "Pirate: "+state+" | Registered camps: "+camps.size()+" | Camps built: "+campsBuilt+" | Outpost respawns: "+outpostRespawns
                +" | Approved raid targets: "+permits.size()+" | Raids completed: "+raidsCompleted+" | Raid items taken: "+itemsTaken+" | Raid blocks broken: "+blocksBroken+"\n"+secrets.describe()+"\n"+railway.describe();
    }
    static Material bedItem(Backpack bag){
        for(org.bukkit.DyeColor color:org.bukkit.DyeColor.values()){
            Material m=Material.valueOf(color.name()+"_BED");if(bag.count(m)>0)return m;
        }
        return null;
    }
    static Material roofItem(Backpack bag){
        for(Material m:Material.values())if(m.name().endsWith("_PLANKS")&&bag.count(m)>=5)return m;
        return null;
    }
    boolean campKit(Backpack bag){return bedItem(bag)!=null&&roofItem(bag)!=null;}
    boolean prepareCampKit(Mannequin body,WanderController nav,Backpack bag,boolean craft){
        if(!craft||!readable)return false;
        if(bedItem(bag)==null){
            for(org.bukkit.DyeColor color:org.bukkit.DyeColor.values()){
                Material bed=Material.valueOf(color.name()+"_BED"),wool=Material.valueOf(color.name()+"_WOOL");
                if(nav.storedSupply(bed)>0&&nav.fetchSupply(body,bag,bed,1))return true;
                if(bag.count(wool)+nav.storedSupply(wool)<3)continue;
                if(bag.count(wool)<3&&nav.fetchSupply(body,bag,wool,3))return true;
                for(Material p:Material.values())if(p.name().endsWith("_PLANKS")&&bag.count(p)>=3){
                    int access=nav.workshopAccess(body,bag);if(access!=2)return access==1;
                    if(bag.craft(Map.of(p,3,wool,3),new ItemStack(bed))){state="crafted expedition bed";return true;}
                }
            }
        }
        if(roofItem(bag)==null)for(Material p:Material.values())if(p.name().endsWith("_PLANKS")&&bag.count(p)+nav.storedSupply(p)>=5){
            if(nav.fetchSupply(body,bag,p,5))return true;
        }
        return false;
    }
    private static boolean naturalFloor(Location p){
        Material m=p.clone().subtract(0,1,0).getBlock().getType();
        return m==Material.GRASS_BLOCK||m==Material.DIRT||m==Material.SAND||m==Material.STONE||m==Material.GRAVEL||m==Material.COARSE_DIRT;
    }
    CampPlan planCamp(Mannequin body,WanderController nav,Backpack bag,Location shore,Location raidTarget){
        if(!readable||camps.size()>=MAX_CAMPS||!campKit(bag))return null;
        Material bed=bedItem(bag),roof=roofItem(bag);
        CampPlan best=null;double score=Double.POSITIVE_INFINITY;
        for(int dx=-4;dx<=4;dx++)for(int dz=-4;dz<=4;dz++)for(int dy=-1;dy<=1;dy++){
            Location spawn=shore.clone().add(dx,dy,dz);
            if(!loaded(spawn)||!nav.canStand(spawn)||!naturalFloor(spawn))continue;
            if(raidTarget!=null&&spawn.distanceSquared(raidTarget)<64)continue;
            for(BlockFace d:DIRECTIONS){
                Location foot=spawn.clone().add(d.getModX(),0,d.getModZ()),head=foot.clone().add(d.getModX(),0,d.getModZ());
                for(BlockFace side:DIRECTIONS){
                    if(side==d||side==d.getOppositeFace())continue;
                    Location column=foot.clone().add(side.getModX(),0,side.getModZ());
                    CampPlan p=new CampPlan(spawn,foot,head,column,bed,roof,d);
                    if(!canBuild(p,nav,body,false))continue;
                    // Prefer camps sheltered by nearby natural blocks rather than exposed shore.
                    double n=body.getLocation().distanceSquared(spawn);
                    for(BlockFace cover:DIRECTIONS){
                        Location q=head.clone().add(cover.getModX(),0,cover.getModZ());
                        if(loaded(q)&&q.getBlock().getType().isOccluding())n-=2;
                    }
                    if(n<score){score=n;best=p;}
                }
            }
        }
        return best;
    }
    private boolean canBuild(CampPlan p,WanderController nav,Mannequin body,boolean occupants){
        if(!nav.canStand(p.spawn())||!naturalFloor(p.spawn()))return false;
        for(Location q:List.of(p.foot(),p.head(),p.column())){
            if(!loaded(q)||!nav.canStand(q)||!naturalFloor(q)||!q.getBlock().getType().isAir()
                    ||!q.clone().add(0,1,0).getBlock().getType().isAir()||!q.clone().add(0,2,0).getBlock().getType().isAir())return false;
            if(occupants&&q.getWorld().getNearbyEntities(q.clone().add(0,.5,0),.7,1.2,.7).stream().anyMatch(e->e instanceof LivingEntity&&e!=body))return false;
        }
        return true;
    }
    boolean buildCamp(CampPlan p,WanderController nav,Mannequin body,Backpack bag){
        if(!readable||camps.size()>=MAX_CAMPS||!canBuild(p,nav,body,true)||body.getLocation().distanceSquared(p.spawn())>.12)return false;
        if(!bag.consumeMaterials(Map.of(p.bed(),1,p.roof(),5)))return false;
        Bed foot=(Bed)p.bed().createBlockData(),head=(Bed)p.bed().createBlockData();
        foot.setFacing(p.direction());foot.setPart(Bed.Part.FOOT);
        head.setFacing(p.direction());head.setPart(Bed.Part.HEAD);
        p.foot().getBlock().setBlockData(foot,false);p.head().getBlock().setBlockData(head,false);
        for(int y=0;y<=2;y++)p.column().clone().add(0,y,0).getBlock().setType(p.roof(),false);
        p.foot().clone().add(0,2,0).getBlock().setType(p.roof(),false);
        p.head().clone().add(0,2,0).getBlock().setType(p.roof(),false);
        Camp c=new Camp(Cell.of(p.spawn()),Cell.of(p.foot()),Cell.of(p.head()),p.bed(),p.direction());
        camps.add(c);if(!save()){camps.remove(c);state="camp built but ledger write failed";return false;}
        campsBuilt++;state="built sheltered expedition bed";body.swingMainHand();return true;
    }
    private boolean valid(Camp c,World w,WanderController nav){
        Location spawn=c.spawn().at(w),foot=c.foot().at(w),head=c.head().at(w);
        if(!loaded(spawn)||!loaded(foot)||!loaded(head)||!nav.canStand(spawn))return false;
        return foot.getBlock().getType()==c.bed()&&head.getBlock().getType()==c.bed()
                &&foot.getBlock().getBlockData() instanceof Bed a&&head.getBlock().getBlockData() instanceof Bed b
                &&a.getPart()==Bed.Part.FOOT&&b.getPart()==Bed.Part.HEAD&&a.getFacing()==c.direction()&&b.getFacing()==c.direction();
    }
    boolean hasCampNear(Location shore,WanderController nav){
        return camps.stream().anyMatch(c->valid(c,shore.getWorld(),nav)&&c.spawn().at(shore.getWorld()).distanceSquared(shore)<=64);
    }
    Location respawn(Location death,Location home,WanderController nav){
        if(death==null||!death.getWorld().equals(home.getWorld())||death.distanceSquared(home)<16*16)return null;
        Location secret=secrets.respawn(death,home,nav);if(secret!=null)return secret;
        return camps.stream().filter(c->valid(c,death.getWorld(),nav)).map(c->c.spawn().at(death.getWorld()))
                .filter(p->p.distanceSquared(death)<=32*32&&p.distanceSquared(home)>=12*12)
                .min(Comparator.comparingDouble(p->p.distanceSquared(death))).orElse(null);
    }
    void respawned(){outpostRespawns++;state="respawned at verified expedition bed";}
    static boolean visible(Mannequin body,Location target){
        Location eye=body.getEyeLocation(),center=target.clone().add(0,.5,0);
        Vector delta=center.toVector().subtract(eye.toVector());double d=delta.length();
        if(d<.01||d>3.0)return false;
        var hit=body.getWorld().rayTraceBlocks(eye,delta.normalize(),d,FluidCollisionMode.NEVER,true);
        return hit!=null&&hit.getHitBlock()!=null&&hit.getHitBlock().equals(target.getBlock());
    }
    Step raidStep(Permit permit,Mannequin body,WanderController nav,Backpack bag,GearBrain gear){
        if(!permitted(permit,gear))return Step.UNAVAILABLE;
        boolean automatic=war!=null&&war.approved(permit,gear);
        boolean remaining=false;
        Location target=permit.target().at(body.getWorld());
        if(!loaded(target)||target.getBlock().getType()!=permit.expected()||permit.mode()==Mode.LOOT&&!automatic&&!singleChest(target.getBlock()))return Step.UNAVAILABLE;
        if(!visible(body,target)){
            Location here=body.getLocation();List<Location> candidates=new ArrayList<>();
            for(BlockFace dir:DIRECTIONS)for(int radius=1;radius<=2;radius++)for(int dy=-1;dy<=1;dy++){
                Location q=target.clone().add(dir.getModX()*radius,dy,dir.getModZ()*radius);
                if(loaded(q)&&nav.canStand(q))candidates.add(q);
            }
            candidates.sort(Comparator.comparingDouble(q->q.distanceSquared(here)));
            for(Location q:candidates)if(q.distanceSquared(here)>.12&&nav.visitWalk(body,q)){state="approaching approved raid target";return Step.WORKING;}
            return Step.UNAVAILABLE;
        }
        Block block=target.getBlock();
        if(permit.mode()==Mode.LOOT){
            if(!(block.getState() instanceof Chest chest)||!automatic&&!singleChest(block))return Step.UNAVAILABLE;
            var inv=chest.getBlockInventory();
            boolean taken=false;
            for(int i=0;i<inv.getSize();i++){
                ItemStack old=inv.getItem(i);
                if(old==null||old.getType().isAir()||!automatic&&(old.hasItemMeta()||old.getType().name().endsWith("SHULKER_BOX")||old.getType().name().endsWith("BUNDLE")))continue;
                ItemStack part=old.clone();part.setAmount(automatic?old.getAmount():Math.min(8,old.getAmount()));
                if(!bag.add(part))continue;
                int left=old.getAmount()-part.getAmount();
                if(left==0)inv.setItem(i,null);else{ItemStack remainder=old.clone();remainder.setAmount(left);inv.setItem(i,remainder);}
                itemsTaken+=part.getAmount();taken=true;break;
            }
            if(!taken)return Step.UNAVAILABLE;
            remaining=java.util.Arrays.stream(inv.getStorageContents()).anyMatch(item->item!=null&&!item.getType().isAir());
        }else if(permit.mode()==Mode.BED){
            if(!automatic||!WarMemory.removeBed(block,bag))return Step.UNAVAILABLE;
            blocksBroken++;
        }else{
            // The console grants one precise block, not a region or arbitrary adjacent blocks.
            String name=permit.expected().name();String tool=name.endsWith("_PLANKS")||name.endsWith("_LOG")||name.endsWith("_WOOD")||name.endsWith("_DOOR")&&permit.expected()!=Material.IRON_DOOR?"AXE":permit.expected()==Material.DIRT||permit.expected()==Material.GRASS_BLOCK?"SHOVEL":"PICKAXE";
            Material type=CraftingBrain.bestTool(bag,tool);ItemStack held=type==null?null:bag.tool(type);
            if(held==null||!allowed(permit.mode(),block.getType()))return Step.UNAVAILABLE;
            if(body.getWorld().getNearbyEntities(target.clone().add(0,1,0),.7,1.2,.7).stream().anyMatch(e->e instanceof LivingEntity))return Step.UNAVAILABLE;
            Block doorOther=null;
            if(block.getBlockData() instanceof org.bukkit.block.data.type.Door door){
                doorOther=block.getRelative(0,door.getHalf()==org.bukkit.block.data.Bisected.Half.BOTTOM?1:-1,0);
                if(doorOther.getType()!=block.getType()||!(doorOther.getBlockData() instanceof org.bukkit.block.data.type.Door opposite)||opposite.getHalf()==door.getHalf()
                        ||body.getWorld().getNearbyEntities(doorOther.getLocation().add(.5,.8,.5),.7,1,.7).stream().anyMatch(e->e instanceof LivingEntity))return Step.UNAVAILABLE;
            }
            Block dropSource=doorOther!=null&&((org.bukkit.block.data.type.Door)block.getBlockData()).getHalf()==org.bukkit.block.data.Bisected.Half.TOP?doorOther:block;
            if(!bag.useToolAll(type,new ArrayList<>(dropSource.getDrops(held,body))))return Step.UNAVAILABLE;
            if(doorOther!=null){doorOther.setType(Material.AIR,false);block.setType(Material.AIR,false);}else block.setType(Material.AIR,true);blocksBroken++;
        }
        if(automatic)war.completed(permit,remaining);else{permits.remove(permit);if(!save())readable=false;}
        raidsCompleted++;state=automatic?"autonomous enemy action completed":"approved raid action completed";body.swingMainHand();return Step.COMPLETE;
    }
}
