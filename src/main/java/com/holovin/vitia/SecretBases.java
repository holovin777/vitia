package com.holovin.vitia;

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

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** Private, real-material hillside caches. Coordinates never enter the report or chat. */
final class SecretBases {
    private static final int[][] DIR={{1,0},{-1,0},{0,1},{0,-1}};
    private static final int MAX_BASES=64;
    record Base(PirateLedger.Cell entry,int dx,int dz,Material lower,Material upper) {
        Location at(World w,int along,int side,int up){
            Location p=entry.at(w);return p==null?null:p.add(dx*along-dz*side,up,dz*along+dx*side);
        }
        List<Location> floor(World w){
            List<Location> cells=new ArrayList<>();
            for(int x=1;x<=5;x++)cells.add(at(w,x,0,0));
            for(int x=3;x<=5;x++)for(int s:new int[]{-1,1})cells.add(at(w,x,s,0));
            return cells;
        }
    }
    private final Path file;
    private final Logger log;
    private final List<Base> bases=new ArrayList<>();
    private final Map<PirateLedger.Cell,Map<String,Integer>> stock=new LinkedHashMap<>();
    private boolean readable=true;
    private Base active;
    private boolean exiting,approached;
    private int edits,visits,seals,deposits,withdrawals,privacyWaits,finished;
    private String state="awaiting a private natural hillside";
    private Map<Material,Integer> arrival=Map.of();

    SecretBases(Path file,Logger log){this.file=file;this.log=log;load();}
    static boolean natural(Material m){return switch(m){
        case STONE, ANDESITE, DIORITE, GRANITE, DIRT, COARSE_DIRT, ROOTED_DIRT, TUFF, DEEPSLATE -> true;
        default -> false;
    };}
    static boolean camouflage(Material m){return natural(m)&&m!=Material.STONE&&m!=Material.DEEPSLATE&&m!=Material.ROOTED_DIRT;}
    static boolean direction(int dx,int dz){return Math.abs((long)dx)+Math.abs((long)dz)==1;}
    static boolean depositable(Material m){
        String n=m.name();return m==Material.COBBLESTONE||m==Material.COBBLED_DEEPSLATE||m==Material.DIRT||m==Material.COARSE_DIRT||m==Material.ANDESITE||m==Material.DIORITE||m==Material.GRANITE||m==Material.TUFF
                ||n.endsWith("_LOG")||n.endsWith("_ORE")||n.startsWith("RAW_")||m==Material.DIAMOND||m==Material.EMERALD||m==Material.SWEET_BERRIES;
    }
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            for(String raw:y.getStringList("bases")){
                String[] a=raw.split(";");if(a.length!=5||bases.size()>=MAX_BASES)throw new IllegalArgumentException("Invalid private base");
                Base b=new Base(PirateLedger.Cell.decode(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),Material.valueOf(a[3]),Material.valueOf(a[4]));
                if(!direction(b.dx(),b.dz())||!camouflage(b.lower())||!camouflage(b.upper()))throw new IllegalArgumentException("Invalid base geometry");
                bases.add(b);
                Map<String,Integer> items=new LinkedHashMap<>();
                for(String pair:y.getStringList("stock."+bases.size())){String[] kv=pair.split(":");if(kv.length==2){Material mat=Material.valueOf(kv[0]);int n=Integer.parseInt(kv[1]);if(n>0&&n<=1728)items.put(mat.name(),n);}}
                stock.put(b.entry(),items);
            }
        }catch(Exception ex){bases.clear();stock.clear();readable=false;log.warning("Private base ledger could not be loaded; preserved.");}
    }
    private boolean save(){
        if(!readable)return false;
        Path tmp=null;
        try{
            Files.createDirectories(file.getParent());tmp=Files.createTempFile(file.getParent(),"secret-bases-",".tmp");
            YamlConfiguration y=new YamlConfiguration();
            y.set("bases",bases.stream().map(b->b.entry().encode()+";"+b.dx()+";"+b.dz()+";"+b.lower().name()+";"+b.upper().name()).toList());
            for(int i=0;i<bases.size();i++)y.set("stock."+(i+1),stock.getOrDefault(bases.get(i).entry(),Map.of()).entrySet().stream().map(e->e.getKey()+":"+e.getValue()).toList());
            Files.writeString(tmp,y.saveToString());Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return true;
        }catch(Exception ex){log.warning("Private base ledger could not be saved.");return false;}
        finally{if(tmp!=null)try{Files.deleteIfExists(tmp);}catch(Exception ignored){}}
    }
    String describe(){
        int remembered=stock.values().stream().flatMap(m->m.values().stream()).mapToInt(Integer::intValue).sum();
        return "Secret bases: "+state+" | Registered secret sites: "+bases.size()+" | Furnished base visits: "+finished+" | Private base visits: "+visits
                +" | Private excavation blocks: "+edits+" | Concealed entrances: "+seals+" | Cached items deposited: "+deposits+" | Cached items withdrawn: "+withdrawals+" | Remembered cached items: "+remembered+" | Privacy deferrals: "+privacyWaits;
    }
    boolean active(){return active!=null;}
    void landed(Backpack bag){arrival=counts(bag);}
    private static Map<Material,Integer> counts(Backpack bag){
        Map<Material,Integer> m=new java.util.EnumMap<>(Material.class);
        for(ItemStack item:bag.snapshot())if(!item.hasItemMeta())m.merge(item.getType(),item.getAmount(),Integer::sum);
        return m;
    }
    boolean kit(Backpack bag){return bag.count(Material.CHEST)>0&&bag.count(Material.TORCH)>0&&PirateLedger.bedItem(bag)!=null;}
    boolean prepare(Mannequin body,WanderController nav,Backpack bag,boolean craft){
        if(!readable||!craft)return false;
        if(bag.count(Material.CHEST)==0){
            if(nav.storedSupply(Material.CHEST)>0&&nav.fetchSupply(body,bag,Material.CHEST,1))return true;
            for(Material p:Material.values())if(p.name().endsWith("_PLANKS")){
                if(bag.count(p)>=8){
                    int access=nav.workshopAccess(body,bag);
                    if(access!=2)return access==1;
                    if(bag.craft(Map.of(p,8),new ItemStack(Material.CHEST)))return true;
                }else if(bag.count(p)+nav.storedSupply(p)>=8&&nav.fetchSupply(body,bag,p,8))return true;
            }
        }
        return false;
    }
    private static boolean loaded(Location p){return WarMemory.loaded(p);}
    private static boolean privateArea(Location p){
        return p.getWorld().getPlayers().stream().noneMatch(player->!player.isDead()&&player.getLocation().distanceSquared(p)<24*24);
    }
    private static boolean solid(Location p){return loaded(p)&&natural(p.getBlock().getType());}
    private static boolean noOccupant(Location p,Mannequin body){
        return p.getWorld().getNearbyEntities(p.clone().add(0,.5,0),.7,1.3,.7).stream().noneMatch(e->e instanceof LivingEntity&&e!=body);
    }
    private static boolean inRoom(int x,int side){return x>=1&&x<=5&&(side==0||x>=3&&Math.abs(side)==1);}
    // The entire floor, two roof layers and outer walls must be natural solid blocks.
    static boolean shell(Base b,World w){
        for(int x=1;x<=5;x++)for(int side=-1;side<=1;side++){
            if(!inRoom(x,side))continue;
            if(!solid(b.at(w,x,side,-1))||!solid(b.at(w,x,side,2))||!solid(b.at(w,x,side,3)))return false;
            for(int[] d:DIR){
                int nx=x+d[0],ns=side+d[1];
                if(inRoom(nx,ns)||nx==0&&ns==0)continue;
                if(!solid(b.at(w,nx,ns,0))||!solid(b.at(w,nx,ns,1)))return false;
            }
        }
        return true;
    }
    private static boolean fresh(Base b,World w){
        if(!shell(b,w))return false;
        for(Location p:b.floor(w))if(!solid(p)||!solid(p.clone().add(0,1,0)))return false;
        return true;
    }
    private Base choose(Mannequin body,WanderController nav,Location shore){
        World w=body.getWorld();Location here=body.getLocation();
        for(Base b:bases){
            Location p=b.entry().at(w);
            if(loaded(p)&&p.distanceSquared(shore)<=28*28&&shell(b,w)&&nav.canStand(p))return b;
        }
        if(bases.size()>=MAX_BASES)return null;
        for(int radius:new int[]{0,2,4,6})for(int[] offset:DIR)for(int dy:new int[]{0,1,-1}){
            Location p=new Location(w,here.getBlockX()+.5+radius*offset[0],here.getBlockY()+dy,here.getBlockZ()+.5+radius*offset[1]);
            if(!loaded(p)||!nav.canStand(p)||p.distanceSquared(shore)<16||p.distanceSquared(shore)>24*24||!privateArea(p))continue;
            for(int[] d:DIR){
                Location lo=p.clone().add(d[0],0,d[1]),hi=lo.clone().add(0,1,0);
                if(!loaded(lo)||!loaded(hi)||!camouflage(lo.getBlock().getType())||!camouflage(hi.getBlock().getType()))continue;
                Base b=new Base(PirateLedger.Cell.of(p),d[0],d[1],lo.getBlock().getType(),hi.getBlock().getType());
                if(!fresh(b,w))continue;
                bases.add(b);if(!save()){bases.remove(b);return null;}return b;
            }
        }
        return null;
    }
    boolean start(Mannequin body,WanderController nav,Backpack bag,Location shore){
        if(active!=null)return true;
        if(!readable||!privateArea(body.getLocation())){privacyWaits++;state="deferring while players are nearby";return false;}
        if(CraftingBrain.bestTool(bag,"PICKAXE")==null||CraftingBrain.bestTool(bag,"SHOVEL")==null){state="private excavation awaits tools";return false;}
        Base b=choose(body,nav,shore);
        if(b==null){state="no verified concealed hillside";return false;}
        active=b;approached=false;exiting=false;visits++;return true;
    }
    private boolean dig(Mannequin body,Backpack bag,Location p){
        Block block=p.getBlock();Material m=block.getType();
        if(!natural(m)||!noOccupant(p,body)||!privateArea(active.entry().at(body.getWorld())))return false;
        String kind=m==Material.DIRT||m==Material.COARSE_DIRT||m==Material.ROOTED_DIRT?"SHOVEL":"PICKAXE";
        Material tool=CraftingBrain.bestTool(bag,kind);ItemStack held=tool==null?null:bag.tool(tool);
        if(held==null||!bag.useToolAll(tool,new ArrayList<>(block.getDrops(held,body))))return false;
        block.setType(Material.AIR,false);edits++;body.swingMainHand();return true;
    }
    private static boolean air(Location p){return loaded(p)&&p.getBlock().getType().isAir();}
    private boolean approach(Mannequin body,WanderController nav,Location p){
        if(body.getLocation().distanceSquared(p)<=.12)return false;
        return nav.visitWalk(body,p);
    }
    private static boolean chestAt(Location p){
        return loaded(p)&&p.getBlock().getBlockData() instanceof org.bukkit.block.data.type.Chest c&&c.getType()==org.bukkit.block.data.type.Chest.Type.SINGLE&&p.getBlock().getState() instanceof Chest;
    }
    private static boolean bedAt(Base b,World w){
        Location a=b.at(w,4,-1,0),h=b.at(w,5,-1,0);
        return loaded(a)&&loaded(h)&&a.getBlock().getBlockData() instanceof Bed foot&&h.getBlock().getBlockData() instanceof Bed head&&foot.getPart()==Bed.Part.FOOT&&head.getPart()==Bed.Part.HEAD&&foot.getFacing().getModX()==b.dx()&&foot.getFacing().getModZ()==b.dz()&&head.getFacing()==foot.getFacing()&&a.getBlock().getType()==h.getBlock().getType();
    }
    private boolean furnish(Mannequin body,Backpack bag){
        World w=body.getWorld();Base b=active;
        Location chest=b.at(w,4,1,0),foot=b.at(w,4,-1,0),head=b.at(w,5,-1,0),torch=b.at(w,5,1,0);
        if(!chestAt(chest)&&air(chest)&&noOccupant(chest,body)&&bag.consumePlain(Material.CHEST,1)){
            chest.getBlock().setType(Material.CHEST,false);state="installed private chest";return true;
        }
        Material bed=PirateLedger.bedItem(bag);
        if(!bedAt(b,w)&&bed!=null&&air(foot)&&air(head)&&noOccupant(foot,body)&&noOccupant(head,body)&&bag.consumePlain(bed,1)){
            BlockFace facing=b.dx()==1?BlockFace.EAST:b.dx()==-1?BlockFace.WEST:b.dz()==1?BlockFace.SOUTH:BlockFace.NORTH;
            Bed a=(Bed)bed.createBlockData(),h=(Bed)bed.createBlockData();a.setFacing(facing);a.setPart(Bed.Part.FOOT);h.setFacing(facing);h.setPart(Bed.Part.HEAD);
            foot.getBlock().setBlockData(a,false);head.getBlock().setBlockData(h,false);state="installed private bed";return true;
        }
        if(air(torch)&&noOccupant(torch,body)&&bag.consumePlain(Material.TORCH,1)){torch.getBlock().setType(Material.TORCH,true);state="lit underground room";return true;}
        return false;
    }
    private void snapshot(Base b,Chest chest){
        Map<String,Integer> items=new LinkedHashMap<>();
        for(ItemStack i:chest.getBlockInventory().getStorageContents())if(i!=null&&!i.getType().isAir())items.merge(i.getType().name(),i.getAmount(),Integer::sum);
        if(!items.equals(stock.get(b.entry()))){stock.put(b.entry(),items);save();}
    }
    private boolean cache(Mannequin body,Backpack bag){
        Location p=active.at(body.getWorld(),4,1,0);
        if(!chestAt(p))return false;
        Chest chest=(Chest)p.getBlock().getState();var inv=chest.getBlockInventory();snapshot(active,chest);
        // Keep all departure equipment and reserves; transfer only surplus acquired since landing.
        for(ItemStack i:bag.snapshot()){
            Material m=i.getType();if(i.hasItemMeta()||!depositable(m))continue;
            int n=Math.min(i.getAmount(),bag.count(m)-Math.max(arrival.getOrDefault(m,0),camouflage(m)?4:0));
            if(n<=0)continue;
            int slot=inv.firstEmpty();if(slot<0)break;
            ItemStack paid=bag.takeExact(i,n);if(paid==null)continue;
            inv.setItem(slot,paid);deposits+=paid.getAmount();snapshot(active,chest);return true;
        }
        if(bag.foodReserve()<20){
            for(int slot=0;slot<inv.getSize();slot++){
                ItemStack i=inv.getItem(slot);if(i==null||i.getType()!=Material.SWEET_BERRIES)continue;
                if(bag.add(i)){inv.setItem(slot,null);withdrawals+=i.getAmount();snapshot(active,chest);return true;}
            }
        }
        return false;
    }
    private void seal(Mannequin body,Backpack bag){
        World w=body.getWorld();Location lo=active.at(w,1,0,0),hi=active.at(w,1,0,1);
        Map<Material,Integer> needed=new java.util.EnumMap<>(Material.class);
        if(air(lo))needed.merge(active.lower(),1,Integer::sum);
        if(air(hi))needed.merge(active.upper(),1,Integer::sum);
        if((!air(lo)&&lo.getBlock().getType()!=active.lower())||(!air(hi)&&hi.getBlock().getType()!=active.upper()))return;
        if(needed.isEmpty()||!noOccupant(lo,body)||!noOccupant(hi,body)||!bag.consumeMaterials(needed))return;
        if(air(lo))lo.getBlock().setType(active.lower(),false);
        if(air(hi))hi.getBlock().setType(active.upper(),false);
        seals++;
    }
    boolean step(Mannequin body,WanderController nav,Backpack bag,boolean urgent){
        if(active==null)return false;
        World w=body.getWorld();Location entry=active.entry().at(w);
        if(!loaded(entry)){clear();return false;}
        if(urgent||!privateArea(entry)||!shell(active,w)){exiting=true;}
        if(exiting){
            if(body.getLocation().distanceSquared(entry)>.12&&approached){
                if(approach(body,nav,entry)){state="leaving private site";return true;}
                clear();return false;
            }
            if(approached&&body.getLocation().distanceSquared(entry)<=.12)seal(body,bag);
            clear();state="private site visit ended";return false;
        }
        if(!approached){
            if(body.getLocation().distanceSquared(entry)>.12){
                if(approach(body,nav,entry)){state="approaching private site";return true;}
                clear();return false;
            }
            approached=true;
        }
        for(Location p:active.floor(w)){
            Location up=p.clone().add(0,1,0);
            boolean furniture=p.distanceSquared(active.at(w,4,1,0))<.1&&chestAt(p)
                    ||(p.distanceSquared(active.at(w,4,-1,0))<.1||p.distanceSquared(active.at(w,5,-1,0))<.1)&&bedAt(active,w)
                    ||p.distanceSquared(active.at(w,5,1,0))<.1&&p.getBlock().getType()==Material.TORCH;
            if((air(p)||furniture)&&air(up))continue;
            int x=(p.getBlockX()-entry.getBlockX())*active.dx()+(p.getBlockZ()-entry.getBlockZ())*active.dz();
            int s=-(p.getBlockX()-entry.getBlockX())*active.dz()+(p.getBlockZ()-entry.getBlockZ())*active.dx();
            Location stand=s==0?active.at(w,x-1,0,0):active.at(w,x,0,0);
            if(!nav.canStand(stand)){exiting=true;return true;}
            if(body.getLocation().distanceSquared(stand)>.12){
                if(approach(body,nav,stand))return true;
                exiting=true;return true;
            }
            if((!air(up)&&dig(body,bag,up))||(!air(p)&&dig(body,bag,p))){state="excavating private room";return true;}
            exiting=true;return true;
        }
        Location work=active.at(w,4,0,0);
        if(body.getLocation().distanceSquared(work)>.12){
            if(approach(body,nav,work))return true;
            exiting=true;return true;
        }
        if(furnish(body,bag)||cache(body,bag))return true;
        if(bedAt(active,w)&&chestAt(active.at(w,4,1,0)))finished++;
        exiting=true;return true;
    }
    void clear(){active=null;approached=false;exiting=false;}
    Location respawn(Location death,Location home,WanderController nav){
        if(death==null||!death.getWorld().equals(home.getWorld())||death.distanceSquared(home)<256)return null;
        World w=death.getWorld();
        return bases.stream().filter(b->b.entry().at(w)!=null&&bedAt(b,w)&&chestAt(b.at(w,4,1,0))&&shell(b,w))
                .map(b->b.entry().at(w)).filter(p->loaded(p)&&nav.canStand(p)&&p.distanceSquared(death)<=32*32&&p.distanceSquared(home)>=12*12)
                .min(java.util.Comparator.comparingDouble(p->p.distanceSquared(death))).orElse(null);
    }
}
