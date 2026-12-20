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
    static final int HOME_SEARCH_BATCH=64;
    record SearchOffset(int x,int z) {}
    private static final int[][] SEARCH_DIRECTIONS={{2,0},{-2,0},{0,2},{0,-2},{2,2},{-2,2},{2,-2},{-2,-2},{1,2},{-1,2},{1,-2},{-1,-2},{2,1},{-2,1},{2,-1},{-2,-1}};
    private static final List<SearchOffset> HOME_SEARCH=homeSearchOffsets();
    static List<SearchOffset> homeSearchOffsets(){
        var offsets=new java.util.LinkedHashSet<SearchOffset>();
        // Keep the existing wide coarse survey first, then fill every hole in it.
        for(int radius:new int[]{8,12,16,20})for(int[] d:SEARCH_DIRECTIONS){
            int x=radius*d[0]/2,z=radius*d[1]/2,d2=x*x+z*z;
            if(d2>=64&&d2<=576)offsets.add(new SearchOffset(x,z));
        }
        for(int radius=0;radius<=24;radius++)for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++){
            int d2=x*x+z*z;
            if(Math.max(Math.abs(x),Math.abs(z))==radius&&d2>=64&&d2<=576)offsets.add(new SearchOffset(x,z));
        }
        return List.copyOf(offsets);
    }
    static int nextHomeSearchCursor(int cursor,int size){
        return Math.floorMod(cursor+Math.min(HOME_SEARCH_BATCH,size),size);
    }
    static final int FLAT_STEPS=4;
    static final int FLAT_CAPS=3;
    static int flatStepHeight(int step){return -step;}
    static boolean flatSoilNeeded(boolean ready,int dirt,int torches){return !ready&&dirt<FLAT_CAPS&&torches>0;}
    static boolean flatCapMaterial(Material m){return m==Material.DIRT||m==Material.GRASS_BLOCK;}
    record Base(PirateLedger.Cell entry,int dx,int dz,Material lower,Material upper,boolean stairs) {
        Base(PirateLedger.Cell entry,int dx,int dz,Material lower,Material upper){this(entry,dx,dz,lower,upper,false);}
        Location surface(World w,int along,int side,int up){
            Location p=entry.at(w);return p==null?null:p.add(dx*along-dz*side,up,dz*along+dx*side);
        }
        Location stair(World w,int step){return surface(w,step,0,flatStepHeight(step));}
        Location roomEntry(World w){return stairs?stair(w,FLAT_STEPS):entry.at(w);}
        Location cap(World w,int step){return surface(w,step,0,-1);}
        boolean isCap(Location p){
            if(!stairs)return false;
            for(int i=1;i<=FLAT_CAPS;i++)if(cap(p.getWorld(),i).equals(p))return true;
            return false;
        }
        Location at(World w,int along,int side,int up){
            Location p=roomEntry(w);return p==null?null:p.add(dx*along-dz*side,up,dz*along+dx*side);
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
    private boolean exiting,approached,homeWork,stairsReady;
    private long nextHomeProbe;
    private PirateLedger.Cell homeSearchAnchor;
    private int homeSearchCursor;
    private long homePositionsChecked,homeStandCandidates,homeShellCandidates,homeRouteRejections;
    private long flatProbes,flatGeometryCandidates,flatRouteRejections,flatStairCuts,flatSeals;
    private Material requestedMaterial;
    private int requestedTarget;
    private final Map<Material,Long> withdrawalHold=new java.util.EnumMap<>(Material.class);
    private final java.util.Set<PirateLedger.Cell> homeSites=new java.util.HashSet<>();
    private int homeVisits,homePriorityDeferrals,remotePriorityDeferrals;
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
    static int secureReserve(Material m){return m==Material.IRON_INGOT?8:0;}
    static boolean valuable(Material m){return switch(m){
        case DIAMOND, EMERALD, GOLD_INGOT, GOLD_BLOCK, DIAMOND_BLOCK, EMERALD_BLOCK, NETHERITE_INGOT, NETHERITE_SCRAP, NETHERITE_BLOCK, ANCIENT_DEBRIS, RAW_GOLD, RAW_GOLD_BLOCK, LAPIS_LAZULI, LAPIS_BLOCK, IRON_INGOT, IRON_BLOCK -> true;
        default -> false;
    };}
    static boolean shouldSecure(Material m,int count){return valuable(m)&&count>secureReserve(m);}
    private static final Material[] VALUABLES=java.util.Arrays.stream(Material.values()).filter(SecretBases::valuable).toArray(Material[]::new);
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            for(String raw:y.getStringList("bases")){
                String[] a=raw.split(";");if((a.length!=5&&a.length!=6)||bases.size()>=MAX_BASES||a.length==6&&!a[5].equals("stairs"))throw new IllegalArgumentException("Invalid private base");
                Base b=new Base(PirateLedger.Cell.decode(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),Material.valueOf(a[3]),Material.valueOf(a[4]),a.length==6);
                if(!direction(b.dx(),b.dz())||!camouflage(b.lower())||!camouflage(b.upper())||b.stairs()&&(b.lower()!=Material.DIRT||b.upper()!=Material.DIRT))throw new IllegalArgumentException("Invalid base geometry");
                bases.add(b);
                Map<String,Integer> items=new LinkedHashMap<>();
                for(String pair:y.getStringList("stock."+bases.size())){String[] kv=pair.split(":");if(kv.length==2){Material mat=Material.valueOf(kv[0]);int n=Integer.parseInt(kv[1]);if(n>0&&n<=1728)items.put(mat.name(),n);}}
                stock.put(b.entry(),items);
            }
            for(String raw:y.getStringList("home-sites")){PirateLedger.Cell cell=PirateLedger.Cell.decode(raw);if(bases.stream().anyMatch(b->b.entry().equals(cell)))homeSites.add(cell);}
        }catch(Exception ex){bases.clear();stock.clear();readable=false;log.warning("Private base ledger could not be loaded; preserved.");}
    }
    private boolean save(){
        if(!readable)return false;
        Path tmp=null;
        try{
            Files.createDirectories(file.getParent());tmp=Files.createTempFile(file.getParent(),"secret-bases-",".tmp");
            YamlConfiguration y=new YamlConfiguration();
            y.set("home-sites",homeSites.stream().map(PirateLedger.Cell::encode).toList());
            y.set("bases",bases.stream().map(b->b.entry().encode()+";"+b.dx()+";"+b.dz()+";"+b.lower().name()+";"+b.upper().name()+(b.stairs()?";stairs":"")).toList());
            for(int i=0;i<bases.size();i++)y.set("stock."+(i+1),stock.getOrDefault(bases.get(i).entry(),Map.of()).entrySet().stream().map(e->e.getKey()+":"+e.getValue()).toList());
            Files.writeString(tmp,y.saveToString());Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return true;
        }catch(Exception ex){log.warning("Private base ledger could not be saved.");return false;}
        finally{if(tmp!=null)try{Files.deleteIfExists(tmp);}catch(Exception ignored){}}
    }
    String describe(){
        int remembered=stock.values().stream().flatMap(m->m.values().stream()).mapToInt(Integer::intValue).sum();
        return "Secret bases: "+state+" | Private work active: "+active()+" | Registered secret sites: "+bases.size()+" | Furnished base visits: "+finished+" | Private base visits: "+visits
                +" | Private excavation blocks: "+edits+" | Concealed entrances: "+seals+" | Cached items deposited: "+deposits+" | Cached items withdrawn: "+withdrawals+" | Remembered cached items: "+remembered+" | Privacy deferrals: "+privacyWaits+" | Main island sites: "+homeSites.size()+" | Main island cache visits: "+homeVisits+" | Main site deferrals: "+homePriorityDeferrals+" | Island priority deferrals: "+remotePriorityDeferrals
                +" | Main search cursor/size: "+homeSearchCursor+"/"+HOME_SEARCH.size()+" | Main site positions checked: "+homePositionsChecked+" | Main site stand candidates: "+homeStandCandidates+" | Main site shell candidates: "+homeShellCandidates+" | Main site route rejections: "+homeRouteRejections
                +" | Flat site probes: "+flatProbes+" | Flat site candidates: "+flatGeometryCandidates+" | Flat site route rejections: "+flatRouteRejections+" | Flat stair cuts: "+flatStairCuts+" | Flat entrances restored: "+flatSeals;
    }
    boolean active(){return active!=null;}
    boolean homeActive(){return active!=null&&homeWork;}
    void deferRemote(){remotePriorityDeferrals++;}
    void landed(Backpack bag){arrival=counts(bag);}
    private static Map<Material,Integer> counts(Backpack bag){
        Map<Material,Integer> m=new java.util.EnumMap<>(Material.class);
        for(ItemStack item:bag.snapshot())if(!item.hasItemMeta())m.merge(item.getType(),item.getAmount(),Integer::sum);
        return m;
    }
    boolean kit(Backpack bag){return bag.count(Material.CHEST)>0&&bag.count(Material.TORCH)>0&&PirateLedger.bedItem(bag)!=null;}
    static Map<Material,Integer> chestRecipe(Backpack bag){
        Map<Material,Integer> recipe=new java.util.EnumMap<>(Material.class);int left=8;
        for(Material p:Material.values())if(p.name().endsWith("_PLANKS")){
            int n=Math.min(left,bag.count(p));if(n>0){recipe.put(p,n);left-=n;}if(left==0)return recipe;
        }
        return Map.of();
    }
    boolean prepare(Mannequin body,WanderController nav,Backpack bag,boolean craft){
        if(!readable||!craft||bag.count(Material.CHEST)>0)return false;
        if(nav.visibleStoredSupply(Material.CHEST)>0&&nav.fetchSupply(body,bag,Material.CHEST,1))return true;
        Map<Material,Integer> recipe=chestRecipe(bag);
        if(!recipe.isEmpty()){
            // A carried real workbench gives the expedition kit the same portable
            // crafting opportunity used by the initial settlement bootstrap.
            if(!bag.has(Material.CRAFTING_TABLE)){
                int access=nav.workshopAccess(body,bag);
                if(access!=2)return access==1;
                if(!nav.installedWorkbench()&&!bag.has(Material.CRAFTING_TABLE))return CraftingBrain.prepareTable(bag);
            }
            if(bag.craft(recipe,new ItemStack(Material.CHEST))){state="crafted real private cache chest";body.swingMainHand();return true;}
            return false;
        }
        for(Material log:Material.values())if(log.name().endsWith("_LOG")&&bag.count(log)>0){
            Material planks=Material.matchMaterial(log.name().replace("_LOG","_PLANKS"));
            if(planks!=null&&bag.craft(Map.of(log,1),new ItemStack(planks,4)))return true;
        }
        for(Material p:Material.values())if(p.name().endsWith("_PLANKS")&&nav.visibleStoredSupply(p)>0&&nav.fetchSupply(body,bag,p,bag.count(p)+Math.min(8,nav.visibleStoredSupply(p))))return true;
        return false;
    }
    boolean starterPriority(Mannequin body,WanderController nav,Backpack bag,Location spawn,CraftingBrain craft,Woodwork woodwork,CookingBrain cooking){
        if(active!=null||spawn==null||!craft.enabled()||body.getLocation().distanceSquared(spawn)>24*24)return false;
        if(readyNear(spawn,nav,true))return false;
        if(!privateArea(body.getLocation()))return false;
        if(CraftingBrain.bestTool(bag,"PICKAXE")==null||CraftingBrain.bestTool(bag,"SHOVEL")==null){
            state="starter cache: acquiring tools";return craft.tick(body,nav,bag,woodwork,cooking);
        }
        if(bag.count(Material.CHEST)==0){
            if(prepare(body,nav,bag,true))return true;
            if(woodwork.tick(body,nav,bag)){state="starter cache: collecting chest timber";return true;}
        }
        if(bag.count(Material.TORCH)==0&&bag.count(Material.STICK)>0){
            Material fuel=bag.count(Material.COAL)>0?Material.COAL:bag.count(Material.CHARCOAL)>0?Material.CHARCOAL:null;
            if(fuel!=null&&bag.craft(Map.of(fuel,1,Material.STICK,1),new ItemStack(Material.TORCH,4)))return true;
        }
        return mainPriority(body,nav,bag,spawn,true);
    }
    boolean railExcluded(Location p){
        for(Base base:bases){Location entry=base.entry().at(p.getWorld());if(entry!=null&&entry.distanceSquared(p)<12*12)return true;}
        return false;
    }
    private static boolean loaded(Location p){return WarMemory.loaded(p);}
    private static boolean privateArea(Location p){
        return p.getWorld().getPlayers().stream().noneMatch(player->!player.isDead()&&player.getLocation().distanceSquared(p)<24*24);
    }
    private static boolean solid(Location p){return loaded(p)&&natural(p.getBlock().getType());}
    static boolean shellMaterial(Material m){return natural(m)||m==Material.GRASS_BLOCK;}
    private static boolean shellSolid(Location p){return loaded(p)&&shellMaterial(p.getBlock().getType());}
    private static boolean noOccupant(Location p,Mannequin body){
        return p.getWorld().getNearbyEntities(p.clone().add(0,.5,0),.7,1.3,.7).stream().noneMatch(e->e instanceof LivingEntity&&e!=body);
    }
    private static boolean inRoom(int x,int side){return x>=1&&x<=5&&(side==0||x>=3&&Math.abs(side)==1);}
    // The entire floor, two roof layers and outer walls must be natural solid blocks.
    static boolean shell(Base b,World w){
        if(b.stairs()&&!stairShell(b,w))return false;
        for(int x=1;x<=5;x++)for(int side=-1;side<=1;side++){
            if(!inRoom(x,side))continue;
            if(!shellSolid(b.at(w,x,side,-1))||!shellSolid(b.at(w,x,side,2))||!shellSolid(b.at(w,x,side,3)))return false;
            for(int[] d:DIR){
                int nx=x+d[0],ns=side+d[1];
                if(inRoom(nx,ns)||nx==0&&ns==0)continue;
                if(!shellSolid(b.at(w,nx,ns,0))||!shellSolid(b.at(w,nx,ns,1)))return false;
            }
        }
        return true;
    }
    private static boolean stairShell(Base b,World w){
        if(!loaded(b.entry().at(w)))return false;
        for(int i=1;i<=FLAT_STEPS;i++){
            Location step=b.stair(w,i);
            if(!shellSolid(step.clone().add(0,-1,0)))return false;
            // Keep the side walls intact below the original surface.
            for(int side:new int[]{-1,1})for(int up=0;up<=1;up++){
                Location sideCell=b.surface(w,i,side,flatStepHeight(i)+up);
                if(up<i&&!shellSolid(sideCell))return false;
            }
        }
        // The last step is covered by untouched natural surface.
        return shellSolid(b.surface(w,FLAT_STEPS,0,-1));
    }
    private static boolean freshFlat(Base b,World w,WanderController nav){
        if(!fresh(b,w))return false;
        for(int i=1;i<=FLAT_STEPS;i++)for(int up=0;up<=2;up++){
            Location p=b.stair(w,i).add(0,up,0);
            if(!loaded(p)||!nav.privateEditAllowed(p.getBlock()))return false;
            if(up>=i){if(!air(p))return false;}
            else if(b.isCap(p)){if(!flatCapMaterial(p.getBlock().getType())||!air(p.clone().add(0,1,0)))return false;}
            else if(!solid(p))return false;
        }
        for(Location p:b.floor(w))if(!nav.privateEditAllowed(p.getBlock())||!nav.privateEditAllowed(p.clone().add(0,1,0).getBlock()))return false;
        return true;
    }
    private static boolean fresh(Base b,World w){
        if(!shell(b,w))return false;
        for(Location p:b.floor(w))if(!solid(p)||!solid(p.clone().add(0,1,0)))return false;
        return true;
    }
    private Base choose(Mannequin body,WanderController nav,Backpack bag,Location shore,boolean home){
        World w=body.getWorld();Location here=body.getLocation();
        for(Base b:bases){
            Location p=b.entry().at(w);
            if(loaded(p)&&p.distanceSquared(shore)<=28*28&&shell(b,w)&&nav.canStand(p)&&homeSites.contains(b.entry())==home&&nav.dryVisitReachable(shore,p))return b;
        }
        if(bases.size()>=MAX_BASES)return null;
        Location origin=home?shore:here;
        List<SearchOffset> offsets=new ArrayList<>();
        if(home){
            PirateLedger.Cell anchor=PirateLedger.Cell.of(shore);
            if(!anchor.equals(homeSearchAnchor)){homeSearchAnchor=anchor;homeSearchCursor=0;}
            for(int i=0;i<Math.min(HOME_SEARCH_BATCH,HOME_SEARCH.size());i++)
                offsets.add(HOME_SEARCH.get((homeSearchCursor+i)%HOME_SEARCH.size()));
            homeSearchCursor=nextHomeSearchCursor(homeSearchCursor,HOME_SEARCH.size());
        }else{
            for(int radius:new int[]{0,2,4,6})for(int[] d:SEARCH_DIRECTIONS)
                offsets.add(new SearchOffset(radius*d[0]/2,radius*d[1]/2));
        }
        List<Location> flatStands=new ArrayList<>();
        for(SearchOffset offset:offsets)for(int dy:new int[]{0,1,-1,2,-2,3,-3,4,-4}){
            Location p=new Location(w,origin.getBlockX()+.5+offset.x(),origin.getBlockY()+dy,origin.getBlockZ()+.5+offset.z());
            if(home)homePositionsChecked++;
            if(!loaded(p)||!nav.canStand(p)||p.distanceSquared(shore)<(home?64:16)||p.distanceSquared(shore)>24*24||!privateArea(p))continue;
            if(home)homeStandCandidates++;
            if(flatStands.size()<12&&bag.count(Material.DIRT)>=FLAT_CAPS&&bag.count(Material.TORCH)>0)flatStands.add(p);
            for(int[] d:DIR){
                Location lo=p.clone().add(d[0],0,d[1]),hi=lo.clone().add(0,1,0);
                if(!loaded(lo)||!loaded(hi)||!camouflage(lo.getBlock().getType())||!camouflage(hi.getBlock().getType()))continue;
                Base b=new Base(PirateLedger.Cell.of(p),d[0],d[1],lo.getBlock().getType(),hi.getBlock().getType());
                if(!fresh(b,w))continue;
                if(home)homeShellCandidates++;
                if(!nav.dryVisitReachable(shore,p)||!nav.dryVisitReachable(here,p)){if(home)homeRouteRejections++;continue;}
                bases.add(b);if(home)homeSites.add(b.entry());if(!save()){bases.remove(b);homeSites.remove(b.entry());return null;}return b;
            }
        }
        // A flat island cannot supply a hillside. Try a bounded batch of
        // four-step access geometries after the horizontal entrance survey.
        for(Location p:flatStands)for(int[] d:DIR){
            flatProbes++;
            Base b=new Base(PirateLedger.Cell.of(p),d[0],d[1],Material.DIRT,Material.DIRT,true);
            if(!freshFlat(b,w,nav))continue;
            flatGeometryCandidates++;
            if(!nav.dryVisitReachable(shore,p)||!nav.dryVisitReachable(here,p)){flatRouteRejections++;continue;}
            bases.add(b);if(home)homeSites.add(b.entry());
            if(!save()){bases.remove(b);homeSites.remove(b.entry());return null;}
            return b;
        }
        return null;
    }
    private boolean start(Mannequin body,WanderController nav,Backpack bag,Location shore,boolean home){
        if(active!=null)return true;
        if(!readable||!privateArea(body.getLocation())){privacyWaits++;state="deferring while players are nearby";return false;}
        if(CraftingBrain.bestTool(bag,"PICKAXE")==null||CraftingBrain.bestTool(bag,"SHOVEL")==null){state="private excavation awaits tools";return false;}
        Base b=choose(body,nav,bag,shore,home);
        if(b==null){state=bag.count(Material.DIRT)<FLAT_CAPS||bag.count(Material.TORCH)==0?"no hillside; stair survey awaits soil and light":"no verified concealed hillside or stair site";return false;}
        active=b;homeWork=home;approached=false;exiting=false;stairsReady=false;visits++;if(home)homeVisits++;return true;
    }
    boolean start(Mannequin body,WanderController nav,Backpack bag,Location shore){return start(body,nav,bag,shore,false);}
    private static boolean secured(Base b,World w){
        Location lo=b.at(w,1,0,0),hi=b.at(w,1,0,1),torch=b.at(w,5,1,0);
        boolean closed;
        if(b.stairs()){
            closed=true;
            for(int i=1;i<=FLAT_CAPS;i++){Location cap=b.cap(w,i);if(!loaded(cap)||!flatCapMaterial(cap.getBlock().getType()))closed=false;}
        }else closed=loaded(lo)&&loaded(hi)&&lo.getBlock().getType()==b.lower()&&hi.getBlock().getType()==b.upper();
        return closed&&shell(b,w)&&chestAt(b.at(w,4,1,0))&&loaded(torch)&&torch.getBlock().getType()==Material.TORCH;
    }
    boolean readyNear(Location shore,WanderController nav,boolean home){
        if(shore==null)return false;
        World w=shore.getWorld();
        for(Base b:bases){
            Location p=b.entry().at(w);
            if(homeSites.contains(b.entry())==home&&loaded(p)&&p.distanceSquared(shore)<=28*28&&secured(b,w)&&nav.dryVisitReachable(shore,p))return true;
        }
        return false;
    }
    int homeStock(Material m,Location home){
        if(home==null||!readable)return 0;
        return bases.stream().filter(b->homeSites.contains(b.entry())&&b.entry().at(home.getWorld())!=null&&b.entry().at(home.getWorld()).distanceSquared(home)<=28*28)
                .mapToInt(b->stock.getOrDefault(b.entry(),Map.of()).getOrDefault(m.name(),0)).sum();
    }
    boolean requestHomeSupply(Mannequin body,WanderController nav,Backpack bag,Location home,Material m,int target){
        if(active!=null||home==null||target<=bag.count(m)||homeStock(m,home)<=0||body.getLocation().distanceSquared(home)>24*24||body.getWorld().getTime()>=10500)return false;
        if(!start(body,nav,bag,home,true))return false;
        requestedMaterial=m;requestedTarget=target;return true;
    }
    private boolean heldForUse(Material m){return withdrawalHold.getOrDefault(m,0L)>System.currentTimeMillis();}
    boolean mainPriority(Mannequin body,WanderController nav,Backpack bag,Location home,boolean craft){
        if(active!=null)return false;
        long now=System.currentTimeMillis();if(now<nextHomeProbe)return false;
        if(!privateArea(body.getLocation())){nextHomeProbe=now+30000;homePriorityDeferrals++;return false;}
        boolean ready=readyNear(home,nav,true);
        if(!ready&&prepare(body,nav,bag,craft)){nextHomeProbe=0;return true;}
        if(!ready&&bag.count(Material.TORCH)==0&&nav.storedSupply(Material.TORCH)>0&&nav.fetchSupply(body,bag,Material.TORCH,4)){nextHomeProbe=now+500;return true;}
        if(!ready&&bag.count(Material.CHEST)==0&&bases.stream().noneMatch(b->homeSites.contains(b.entry())&&b.entry().at(home.getWorld())!=null&&b.entry().at(home.getWorld()).distanceSquared(home)<=28*28)){nextHomeProbe=now+30000;homePriorityDeferrals++;state="main cache awaits real chest";return false;}
        // Withdraw plain valuables from registered settlement storage using its real access and transfer code.
        if(ready&&java.util.Arrays.stream(VALUABLES).noneMatch(m->!heldForUse(m)&&shouldSecure(m,bag.count(m)))){
            for(Material m:VALUABLES){
                if(heldForUse(m))continue;
                int stock=nav.visibleStoredSupply(m),retain=m==Material.IRON_INGOT?16:0;
                if(stock<=retain)continue;
                int target=bag.count(m)+Math.min(16,stock-retain);
                if(nav.fetchSupply(body,bag,m,target)){nextHomeProbe=now+500;return true;}
            }
        }
        boolean needsVisit=!ready||java.util.Arrays.stream(VALUABLES).anyMatch(m->!heldForUse(m)&&shouldSecure(m,bag.count(m)));
        if(!needsVisit){
            boolean bedMissing=bases.stream().filter(b->homeSites.contains(b.entry())&&b.entry().at(home.getWorld())!=null&&b.entry().at(home.getWorld()).distanceSquared(home)<=28*28).anyMatch(b->!bedAt(b,home.getWorld()));
            needsVisit=bedMissing&&PirateLedger.bedItem(bag)!=null;
        }
        if(!needsVisit){nextHomeProbe=now+30000;return false;}
        // A failed hillside search must not leave the flat fallback waiting
        // forever for the final cap. Use real owned stock before optional work.
        if(homePositionsChecked>0&&flatSoilNeeded(ready,bag.count(Material.DIRT),bag.count(Material.TORCH))
                &&CraftingBrain.bestTool(bag,"PICKAXE")!=null&&CraftingBrain.bestTool(bag,"SHOVEL")!=null
                &&nav.visibleStoredSupply(Material.DIRT)>0&&nav.fetchSupply(body,bag,Material.DIRT,FLAT_CAPS)){
            nextHomeProbe=now+500;state="main cache: collecting entrance soil from owned storage";return true;
        }
        landed(bag);
        if(start(body,nav,bag,home,true)){nextHomeProbe=now+15000;return true;}
        nextHomeProbe=now+45000;homePriorityDeferrals++;return false;
    }
    private boolean dig(Mannequin body,WanderController nav,Backpack bag,Location p){
        if(!loaded(p))return false;
        Block block=p.getBlock();Material m=block.getType();
        if((!natural(m)&&!(active.isCap(p)&&flatCapMaterial(m)))||!nav.privateEditAllowed(block)||!noOccupant(p,body)||!privateArea(active.entry().at(body.getWorld())))return false;
        String kind=m==Material.DIRT||m==Material.GRASS_BLOCK||m==Material.COARSE_DIRT||m==Material.ROOTED_DIRT?"SHOVEL":"PICKAXE";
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
        if(requestedMaterial!=null){
            for(int j=0;j<inv.getSize();j++){
                ItemStack old=inv.getItem(j);if(old==null||old.hasItemMeta()||old.getType()!=requestedMaterial)continue;
                int n=Math.min(old.getAmount(),requestedTarget-bag.count(requestedMaterial));if(n<=0)break;
                ItemStack taken=old.clone();taken.setAmount(n);if(!bag.add(taken))break;
                if(n==old.getAmount())inv.setItem(j,null);else{ItemStack remaining=old.clone();remaining.setAmount(old.getAmount()-n);inv.setItem(j,remaining);}
                withdrawals+=n;withdrawalHold.put(requestedMaterial,System.currentTimeMillis()+180000);snapshot(active,chest);return true;
            }
            requestedMaterial=null;exiting=true;return true;
        }
        // Keep all departure equipment and reserves; transfer only surplus acquired since landing.
        for(ItemStack i:bag.snapshot()){
            Material m=i.getType();if(i.hasItemMeta()||!depositable(m)&&!valuable(m))continue;
            if(homeWork&&(!valuable(m)||heldForUse(m)))continue;
            int keep=valuable(m)?secureReserve(m):Math.max(arrival.getOrDefault(m,0),camouflage(m)?4:0);
            int n=Math.min(i.getAmount(),bag.count(m)-keep);
            if(n<=0)continue;
            int slot=-1;
            for(int j=0;j<inv.getSize();j++){ItemStack old=inv.getItem(j);if(old!=null&&old.isSimilar(i)&&old.getAmount()<old.getMaxStackSize()){slot=j;n=Math.min(n,old.getMaxStackSize()-old.getAmount());break;}}
            if(slot<0)slot=inv.firstEmpty();
            if(slot<0)continue;
            ItemStack paid=bag.takeExact(i,n);if(paid==null)continue;
            ItemStack old=inv.getItem(slot);if(old!=null&&!old.getType().isAir()){paid.setAmount(paid.getAmount()+old.getAmount());}
            inv.setItem(slot,paid);deposits+=n;snapshot(active,chest);return true;
        }
        if(bag.foodReserve()<20){
            for(int slot=0;slot<inv.getSize();slot++){
                ItemStack i=inv.getItem(slot);if(i==null||i.getType()!=Material.SWEET_BERRIES)continue;
                if(bag.add(i)){inv.setItem(slot,null);withdrawals+=i.getAmount();snapshot(active,chest);return true;}
            }
        }
        return false;
    }
    // Never close the only exit while still below ground. Recovered soil
    // restores the surface blocks; ordinary grass can regrow on the dirt.
    private void sealFlat(Mannequin body,WanderController nav,Backpack bag){
        World w=body.getWorld();List<Location> open=new ArrayList<>();
        for(int i=1;i<=FLAT_CAPS;i++){
            Location p=active.cap(w,i);
            if(!loaded(p)||!noOccupant(p,body)||!nav.privateEditAllowed(p.getBlock()))return;
            if(air(p))open.add(p);else if(!flatCapMaterial(p.getBlock().getType()))return;
        }
        if(open.isEmpty()||!bag.consumePlain(Material.DIRT,open.size()))return;
        for(Location p:open)p.getBlock().setType(Material.DIRT,false);
        seals++;flatSeals++;
    }
    private void seal(Mannequin body,WanderController nav,Backpack bag){
        if(active.stairs()){sealFlat(body,nav,bag);return;}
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
    private boolean prepareStairs(Mannequin body,WanderController nav,Backpack bag){
        World w=body.getWorld();
        for(int i=1;i<=FLAT_STEPS;i++){
            Location stand=active.stair(w,i-1),target=active.stair(w,i);
            for(int up=2;up>=0;up--){
                Location cut=target.clone().add(0,up,0);
                if(air(cut))continue;
                if(!nav.canStand(stand)){exiting=true;state="private stair stand obstructed";return true;}
                if(body.getLocation().distanceSquared(stand)>.12){
                    if(approach(body,nav,stand))return true;
                    exiting=true;state="private stair approach unavailable";return true;
                }
                if(dig(body,nav,bag,cut)){flatStairCuts++;state="excavating concealed stairs";return true;}
                exiting=true;state="private stair excavation deferred";return true;
            }
            if(!nav.canStand(target)){exiting=true;state="private stair footing unavailable";return true;}
        }
        if(!nav.dryVisitReachable(active.entry().at(w),active.roomEntry(w))){
            exiting=true;state="private stair reverse route unavailable";return true;
        }
        stairsReady=true;return false;
    }
    boolean step(Mannequin body,WanderController nav,Backpack bag,boolean urgent){
        if(active==null)return false;
        World w=body.getWorld();Location entry=active.entry().at(w);
        if(!loaded(entry)){clear();return false;}
        if(urgent||!privateArea(entry)||!privateArea(body.getLocation())||!shell(active,w)){exiting=true;}
        if(exiting){
            if(body.getLocation().distanceSquared(entry)>.12&&approached){
                if(approach(body,nav,entry)){state="leaving private site";return true;}
                clear();state="private exit route unavailable; opening left accessible";return false;
            }
            if(approached&&body.getLocation().distanceSquared(entry)<=.12)seal(body,nav,bag);
            if(homeWork&&!secured(active,w))nextHomeProbe=Math.max(nextHomeProbe,System.currentTimeMillis()+30000);
            clear();state="private site visit ended";return false;
        }
        if(!approached){
            if(body.getLocation().distanceSquared(entry)>.12){
                if(approach(body,nav,entry)){state="approaching private site";return true;}
                clear();return false;
            }
            approached=true;
        }
        if(active.stairs()&&!stairsReady&&prepareStairs(body,nav,bag))return true;
        Location roomEntry=active.roomEntry(w);
        for(Location p:active.floor(w)){
            Location up=p.clone().add(0,1,0);
            boolean furniture=p.distanceSquared(active.at(w,4,1,0))<.1&&chestAt(p)
                    ||(p.distanceSquared(active.at(w,4,-1,0))<.1||p.distanceSquared(active.at(w,5,-1,0))<.1)&&bedAt(active,w)
                    ||p.distanceSquared(active.at(w,5,1,0))<.1&&p.getBlock().getType()==Material.TORCH;
            if((air(p)||furniture)&&air(up))continue;
            int x=(p.getBlockX()-roomEntry.getBlockX())*active.dx()+(p.getBlockZ()-roomEntry.getBlockZ())*active.dz();
            int s=-(p.getBlockX()-roomEntry.getBlockX())*active.dz()+(p.getBlockZ()-roomEntry.getBlockZ())*active.dx();
            Location stand=s==0?active.at(w,x-1,0,0):active.at(w,x,0,0);
            if(!nav.canStand(stand)){exiting=true;return true;}
            if(body.getLocation().distanceSquared(stand)>.12){
                if(approach(body,nav,stand))return true;
                exiting=true;return true;
            }
            if((!air(up)&&dig(body,nav,bag,up))||(!air(p)&&dig(body,nav,bag,p))){state="excavating private room";return true;}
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
    void clear(){active=null;approached=false;exiting=false;homeWork=false;stairsReady=false;requestedMaterial=null;requestedTarget=0;}
    Location respawn(Location death,Location home,WanderController nav){
        if(death==null||!death.getWorld().equals(home.getWorld())||death.distanceSquared(home)<256)return null;
        World w=death.getWorld();
        return bases.stream().filter(b->b.entry().at(w)!=null&&bedAt(b,w)&&chestAt(b.at(w,4,1,0))&&shell(b,w))
                .map(b->b.entry().at(w)).filter(p->loaded(p)&&nav.canStand(p)&&p.distanceSquared(death)<=32*32&&p.distanceSquared(home)>=12*12)
                .min(java.util.Comparator.comparingDouble(p->p.distanceSquared(death))).orElse(null);
    }
}
