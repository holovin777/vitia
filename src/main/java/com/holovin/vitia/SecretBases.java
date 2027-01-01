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
    private static final List<SearchOffset> REFUGE_SEARCH=refugeSearchOffsets();
    static List<SearchOffset> refugeSearchOffsets(){
        var offsets=new java.util.LinkedHashSet<SearchOffset>();
        for(int r=2;r<=7;r++)for(int x=-r;x<=r;x++)for(int z=-r;z<=r;z++)if(Math.max(Math.abs(x),Math.abs(z))==r)offsets.add(new SearchOffset(x,z));
        offsets.addAll(HOME_SEARCH);return List.copyOf(offsets);
    }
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
    enum Expansion { NONE, STRAIGHT, LEFT, RIGHT }
    record RoomCell(int along,int side) {}
    static final List<RoomCell> CACHE_ROOM=List.of(new RoomCell(0,0),new RoomCell(1,0),new RoomCell(2,0),
            new RoomCell(2,1),new RoomCell(2,-1),new RoomCell(3,0),new RoomCell(4,0));
    record Base(PirateLedger.Cell entry,int dx,int dz,Material lower,Material upper,boolean stairs,boolean refuge,Expansion expansion) {
        Base(PirateLedger.Cell entry,int dx,int dz,Material lower,Material upper){this(entry,dx,dz,lower,upper,false,false);}
        Base(PirateLedger.Cell entry,int dx,int dz,Material lower,Material upper,boolean stairs){this(entry,dx,dz,lower,upper,stairs,false);}
        Base(PirateLedger.Cell entry,int dx,int dz,Material lower,Material upper,boolean stairs,boolean refuge){this(entry,dx,dz,lower,upper,stairs,refuge,Expansion.NONE);}
        boolean expanded(){return refuge&&expansion!=Expansion.NONE;}
        boolean cacheSite(){return !refuge||expanded();}
        Base expand(Expansion turn){return new Base(entry,dx,dz,lower,upper,stairs,refuge,turn);}
        int cacheDx(){return switch(expansion){case LEFT -> dz;case RIGHT -> -dz;default -> dx;};}
        int cacheDz(){return switch(expansion){case LEFT -> -dx;case RIGHT -> dx;default -> dz;};}
        int steps(){return refuge?3:FLAT_STEPS;}
        int caps(){return refuge?0:FLAT_CAPS;}
        Location surface(World w,int along,int side,int up){
            Location p=entry.at(w);return p==null?null:p.add(dx*along-dz*side,up,dz*along+dx*side);
        }
        Location stair(World w,int step){return surface(w,step,0,flatStepHeight(step));}
        Location roomEntry(World w){return stairs?stair(w,steps()):entry.at(w);}
        Location cap(World w,int step){return surface(w,step,0,-1);}
        boolean isCap(Location p){
            if(!stairs)return false;
            for(int i=1;i<=caps();i++)if(cap(p.getWorld(),i).equals(p))return true;
            return false;
        }
        Location at(World w,int along,int side,int up){
            Location p=roomEntry(w);return p==null?null:p.add(dx*along-dz*side,up,dz*along+dx*side);
        }
        PirateLedger.Cell expansionCell(int along,int side,int up){
            return new PirateLedger.Cell(entry.world(),entry.x()+4*dx+cacheDx()*along-cacheDz()*side,
                    entry.y()-3+up,entry.z()+4*dz+cacheDz()*along+cacheDx()*side);
        }
        Location extension(World w,int along,int side,int up){return expansionCell(along,side,up).at(w);}
        Location chest(World w){return expanded()?extension(w,2,1,0):at(w,4,1,0);}
        Location torch(World w){return expanded()?extension(w,2,-1,0):at(w,5,1,0);}
        Location bedFoot(World w){return expanded()?extension(w,3,0,0):at(w,4,-1,0);}
        Location bedHead(World w){return expanded()?extension(w,4,0,0):at(w,5,-1,0);}
        List<Location> floor(World w){
            List<Location> cells=new ArrayList<>();
            if(expanded()){for(RoomCell c:CACHE_ROOM)cells.add(extension(w,c.along(),c.side(),0));return cells;}
            if(refuge){cells.add(at(w,1,0,0));return cells;}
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
    private boolean exiting,approached,homeWork,stairsReady,cacheWork,cacheVisit;
    private long refugeRetry,handCutAt;
    private boolean lastRefugeNight;
    private final Map<PirateLedger.Cell,Long> refugeDeferred=new LinkedHashMap<>();
    private int refugeSearchCursor,refugeProbes,refugeCuts,refugeNights,refugeCovers;
    private int refugeReuses,refugeReuseDeferrals,refugeRecoveries,refugeReplacements,cacheReuseDeferrals;
    private boolean refugeRestartChecked;
    private int expansionPlans,expansionProbes,expansionDeferrals,expansionCuts,expansionFurniture,expansionSecuredVisits;
    private Location handCutTarget;
    private boolean refugeHolding;
    private long nextHomeProbe,nextBedProbe,nextExpansionRetry;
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
            Map<PirateLedger.Cell,Expansion> expansions=new LinkedHashMap<>();
            for(String raw:y.getStringList("refuge-expansions")){
                String[] parts=raw.split(";");
                if(parts.length!=2||expansions.size()>=MAX_BASES)throw new IllegalArgumentException("Invalid refuge expansion");
                Expansion turn=Expansion.valueOf(parts[1]);
                if(turn==Expansion.NONE||expansions.put(PirateLedger.Cell.decode(parts[0]),turn)!=null)throw new IllegalArgumentException("Invalid refuge expansion");
            }
            for(String raw:y.getStringList("bases")){
                String[] a=raw.split(";");if((a.length!=5&&a.length!=6)||bases.size()>=MAX_BASES||a.length==6&&!a[5].equals("stairs")&&!a[5].equals("refuge"))throw new IllegalArgumentException("Invalid private base");
                Base b=new Base(PirateLedger.Cell.decode(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),Material.valueOf(a[3]),Material.valueOf(a[4]),a.length==6,a.length==6&&a[5].equals("refuge"));
                if(!direction(b.dx(),b.dz())||!camouflage(b.lower())||!camouflage(b.upper())||b.stairs()&&(b.lower()!=Material.DIRT||b.upper()!=Material.DIRT))throw new IllegalArgumentException("Invalid base geometry");
                Expansion turn=expansions.remove(b.entry());
                if(turn!=null){if(!b.refuge())throw new IllegalArgumentException("Expansion without refuge");b=b.expand(turn);}
                bases.add(b);
                Map<String,Integer> items=new LinkedHashMap<>();
                for(String pair:y.getStringList("stock."+bases.size())){String[] kv=pair.split(":");if(kv.length==2){Material mat=Material.valueOf(kv[0]);int n=Integer.parseInt(kv[1]);if(n>0&&n<=1728)items.put(mat.name(),n);}}
                stock.put(b.entry(),items);
            }
            if(!expansions.isEmpty())throw new IllegalArgumentException("Unknown refuge expansion");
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
            y.set("bases",bases.stream().map(b->b.entry().encode()+";"+b.dx()+";"+b.dz()+";"+b.lower().name()+";"+b.upper().name()+(b.refuge()?";refuge":b.stairs()?";stairs":"")).toList());
            y.set("refuge-expansions",bases.stream().filter(Base::expanded).map(b->b.entry().encode()+";"+b.expansion().name()).toList());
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
                +" | Flat site probes: "+flatProbes+" | Flat site candidates: "+flatGeometryCandidates+" | Flat site route rejections: "+flatRouteRejections+" | Flat stair cuts: "+flatStairCuts+" | Flat entrances restored: "+flatSeals
                +" | Starter refuges: "+bases.stream().filter(Base::refuge).count()+" | Refuge probes: "+refugeProbes+" | Refuge excavation blocks: "+refugeCuts+" | Refuge nights started: "+refugeNights+" | Refuge surface caps placed: "+refugeCovers+" | Refuge holding: "+refugeHolding
                +" | Refuge reuses: "+refugeReuses+" | Refuge reuse deferrals: "+refugeReuseDeferrals
                +" | Refuge restart recoveries: "+refugeRecoveries+" | Refuge replacements: "+refugeReplacements
                +" | Cache reuse deferrals: "+cacheReuseDeferrals
                +" | Main island refuge sites: "+bases.stream().filter(b->b.refuge()&&homeSites.contains(b.entry())).count()
                +" | Main island cache sites: "+bases.stream().filter(b->b.cacheSite()&&homeSites.contains(b.entry())).count()
                +" | Refuge expansion plans: "+expansionPlans+" | Registered refuge expansions: "+bases.stream().filter(Base::expanded).count()
                +" | Refuge expansion probes: "+expansionProbes+" | Refuge expansion deferrals: "+expansionDeferrals
                +" | Refuge expansion cuts: "+expansionCuts+" | Refuge expansion furniture: "+expansionFurniture+" | Refuge expansion secured visits: "+expansionSecuredVisits;
    }
    boolean reportLocationPrivate(Location location){
        if(!readable||active!=null)return true;
        if(location==null)return false;
        for(Base base:bases){
            Location entry=base.entry().at(location.getWorld());
            if(entry!=null&&Math.abs(entry.getBlockX()-location.getBlockX())<=16
                    &&Math.abs(entry.getBlockZ()-location.getBlockZ())<=16)return true;
        }
        return false;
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
        if(refugePriority(body,nav,bag,spawn,true))return true;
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
    int mineBufferOverlaps(Location p){
        int count=0;
        for(Base base:bases){Location entry=base.entry().at(p.getWorld());if(entry!=null&&entry.distanceSquared(p)<12*12)count++;}
        return count;
    }
    boolean railExcluded(Location p){return mineBufferOverlaps(p)>0;}
    // The full privacy buffer still applies to construction and unrelated
    // movement. Only the registered mine's public access may cross it, and
    // never through the actual secret entrance, shaft, shell or expansion.
    boolean mineTransitAllowed(Location p,boolean registeredAccess){
        if(!com.holovin.vitia.runtime.MineTransit.bufferTransit(readable,registeredAccess,false))return false;
        for(Base base:bases)if(privateGeometry(base,p))return false;
        return active==null||!privateGeometry(active,p);
    }
    private static boolean privateGeometry(Base b,Location p){
        World w=p.getWorld();
        if(w==null||!b.entry().world().equals(w.getUID()))return false;
        if(privateColumn(b.entry().at(w),p))return true;
        if(b.stairs())for(int i=1;i<=b.steps();i++)if(privateColumn(b.stair(w,i),p))return true;
        for(Location floor:b.floor(w))if(privateColumn(floor,p))return true;
        // An expanded refuge retains its original chamber and connecting shell.
        return b.expanded()&&privateColumn(b.at(w,1,0,0),p);
    }
    private static boolean privateColumn(Location anchor,Location p){
        return com.holovin.vitia.runtime.MineTransit.protectedColumn(
            p.getBlockX()-anchor.getBlockX(),p.getBlockY()-anchor.getBlockY(),p.getBlockZ()-anchor.getBlockZ());
    }
    private static boolean loaded(Location p){return WarMemory.loaded(p);}
    static boolean withinPrivacyRadius(double dx,double dz){
        return dx*dx+dz*dz<=64.0*64.0;
    }
    private static boolean privateArea(Location p){
        if(p==null||p.getWorld()==null)return false;
        // Horizontal radius also protects shallow underground entrances.
        // All players count, including operators and spectators.
        return p.getWorld().getPlayers().stream().noneMatch(player->{
            Location q=player.getLocation();
            return withinPrivacyRadius(q.getX()-p.getX(),q.getZ()-p.getZ());
        });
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
        if(b.refuge())return refugeShell(b,w);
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
    // A failed bounded route or an unloaded chunk does not prove that the
    // registered site is destroyed, nor that water separates two islands.
    private boolean inScope(Base b,Location anchor,boolean home){
        Location p=b.entry().at(anchor.getWorld());
        return p!=null&&homeSites.contains(b.entry())==home&&p.distanceSquared(anchor)<=28*28;
    }
    private static boolean siteAreaLoaded(Base b,World w){
        Location entry=b.entry().at(w);
        if(!loaded(entry))return false;
        int along=b.refuge()?2:6,side=b.refuge()?1:2;
        Location a=b.at(w,along,side,0),c=b.at(w,along,-side,0);
        Location e=b.surface(w,0,side,0),f=b.surface(w,0,-side,0);
        int minX=Math.min(Math.min(a.getBlockX(),c.getBlockX()),Math.min(e.getBlockX(),f.getBlockX()));
        int maxX=Math.max(Math.max(a.getBlockX(),c.getBlockX()),Math.max(e.getBlockX(),f.getBlockX()));
        int minZ=Math.min(Math.min(a.getBlockZ(),c.getBlockZ()),Math.min(e.getBlockZ(),f.getBlockZ()));
        int maxZ=Math.max(Math.max(a.getBlockZ(),c.getBlockZ()),Math.max(e.getBlockZ(),f.getBlockZ()));
        for(int x=minX>>4;x<=maxX>>4;x++)for(int z=minZ>>4;z<=maxZ>>4;z++)
            if(!w.isChunkLoaded(x,z))return false;
        if(b.expanded())for(Location p:b.floor(w)){
            if(!loaded(p.clone().add(0,-1,0))||!loaded(p.clone().add(0,2,0)))return false;
            for(int[] d:DIR)if(!loaded(p.clone().add(d[0],0,d[1])))return false;
        }
        return true;
    }
    enum ReuseStatus { DAMAGED, WAIT, COMPLETE, AVAILABLE }
    // A new refuge is an emergency fallback only when every registered
    // candidate in scope has a fully loaded, failed shell inspection.
    static boolean allowNewSite(List<ReuseStatus> existing,boolean replacementAllowed){
        return existing.isEmpty()||replacementAllowed&&existing.stream().allMatch(s->s==ReuseStatus.DAMAGED);
    }
    static int chooseRefuge(List<ReuseStatus> statuses,boolean night){
        if(!night&&statuses.contains(ReuseStatus.COMPLETE))return -1;
        return statuses.indexOf(ReuseStatus.AVAILABLE);
    }
    private Base planRefugeExpansion(Mannequin body,WanderController nav,Backpack bag,Location shore,boolean home){
        if(System.currentTimeMillis()<nextExpansionRetry||refugeNight(body.getWorld().getTime())||bag.count(Material.CHEST)==0||bag.count(Material.TORCH)==0)return null;
        World w=body.getWorld();Location here=body.getLocation();
        // Keep one primary expansion in this scope even if it is temporarily
        // blocked; do not convert the emergency backup as a second cache.
        if(bases.stream().anyMatch(b->b.expanded()&&inScope(b,shore,home)))return null;
        int routes=0;
        for(int i=0;i<bases.size();i++){
            Base b=bases.get(i);
            if(!b.refuge()||!inScope(b,shore,home)||!siteAreaLoaded(b,w)||!refugeComplete(b,w))continue;
            Location entry=b.entry().at(w);
            if(routes++>=4||!nav.dryVisitReachable(here,entry)||!home&&!nav.dryVisitReachable(shore,entry))continue;
            for(Expansion turn:List.of(Expansion.STRAIGHT,Expansion.LEFT,Expansion.RIGHT)){
                Base candidate=b.expand(turn);expansionProbes++;
                if(!freshExpansion(candidate,w,nav))continue;
                bases.set(i,candidate);
                if(!save()){bases.set(i,b);return null;}
                expansionPlans++;return candidate;
            }
        }
        return null;
    }
    private boolean freshExpansion(Base b,World w,WanderController nav){
        if(!siteAreaLoaded(b,w)||!refugeShell(b,w))return false;
        for(RoomCell cell:CACHE_ROOM){
            if(cell.along()==0)continue;
            Location p=b.extension(w,cell.along(),cell.side(),0);
            for(Base other:bases){
                Location entry=other.entry().at(w);
                if(!other.entry().equals(b.entry())&&entry!=null&&entry.distanceSquared(p)<=8*8)return false;
            }
            for(int up=0;up<=1;up++){
                Location cut=p.clone().add(0,up,0);
                if(!refugeSolid(cut)||!nav.privateEditAllowed(cut.getBlock()))return false;
            }
        }
        return true;
    }
    private Base choose(Mannequin body,WanderController nav,Backpack bag,Location shore,boolean home){
        World w=body.getWorld();Location here=body.getLocation();
        List<ReuseStatus> checks=new ArrayList<>();
        int routeChecks=0;
        for(Base b:bases){
            if(!b.cacheSite()||!inScope(b,shore,home))continue;
            if(b.expanded()&&System.currentTimeMillis()<nextExpansionRetry){checks.add(ReuseStatus.WAIT);continue;}
            Location p=b.entry().at(w);
            if(!siteAreaLoaded(b,w)){checks.add(ReuseStatus.WAIT);continue;}
            if(!shell(b,w)){checks.add(ReuseStatus.DAMAGED);continue;}
            if(routeChecks++<4&&privateArea(p)&&nav.canStand(p)&&nav.dryVisitReachable(shore,p)&&nav.dryVisitReachable(here,p))return b;
            checks.add(ReuseStatus.WAIT);
        }
        // Keep the registered cache during temporary access failures. A
        // replacement never deletes the old geometry or its remembered stock.
        if(!allowNewSite(checks,true)){cacheReuseDeferrals++;return null;}
        if(bases.stream().anyMatch(b->b.refuge()&&inScope(b,shore,home))){
            Base upgraded=planRefugeExpansion(body,nav,bag,shore,home);
            if(upgraded==null){cacheReuseDeferrals++;expansionDeferrals++;}
            return upgraded;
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
                if(bases.stream().anyMatch(old->old.entry().equals(b.entry()))||!fresh(b,w))continue;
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
            if(bases.stream().anyMatch(old->old.entry().equals(b.entry()))||!freshFlat(b,w,nav))continue;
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
        int deferredBefore=cacheReuseDeferrals,expansionBefore=expansionDeferrals;
        Base b=choose(body,nav,bag,shore,home);
        if(b==null){if(cacheReuseDeferrals>deferredBefore){state=expansionDeferrals>expansionBefore?"registered refuge expansion awaits safe geometry, access or supplies":"registered cache awaiting safe access";return false;}state=bag.count(Material.DIRT)<FLAT_CAPS||bag.count(Material.TORCH)==0?"no hillside; stair survey awaits soil and light":"no verified concealed hillside or stair site";return false;}
        active=b;homeWork=home;cacheWork=b.expanded();cacheVisit=cacheWork;approached=false;exiting=false;stairsReady=false;visits++;if(home)homeVisits++;return true;
    }
    boolean start(Mannequin body,WanderController nav,Backpack bag,Location shore){return refugePriority(body,nav,bag,shore,false)||start(body,nav,bag,shore,false);}
    private static boolean secured(Base b,World w){
        if(b.expanded()){
            if(!refugeComplete(b,w)||!chestAt(b.chest(w))||!loaded(b.torch(w))||b.torch(w).getBlock().getType()!=Material.TORCH)return false;
            for(Location p:b.floor(w))if(!expansionCellClear(b,w,p))return false;
            for(int i=1;i<=b.steps();i++){
                Location cap=b.surface(w,i,0,-1);
                if(!loaded(cap)||!refugeRoof(cap.getBlock().getType()))return false;
            }
            return true;
        }
        if(b.refuge())return false;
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
    private boolean prepareRefugeBed(Mannequin body,WanderController nav,Backpack bag){
        for(org.bukkit.DyeColor color:org.bukkit.DyeColor.values()){
            Material bed=Material.valueOf(color.name()+"_BED"),wool=Material.valueOf(color.name()+"_WOOL");
            if(nav.visibleStoredSupply(bed)>0&&nav.fetchSupply(body,bag,bed,1))return true;
            if(bag.count(wool)+nav.visibleStoredSupply(wool)<3)continue;
            if(bag.count(wool)<3&&nav.fetchSupply(body,bag,wool,3))return true;
            for(Material plank:Material.values())if(plank.name().endsWith("_PLANKS")&&bag.count(plank)+nav.visibleStoredSupply(plank)>=3){
                if(bag.count(plank)<3&&nav.fetchSupply(body,bag,plank,3))return true;
                if(bag.count(plank)<3||bag.count(wool)<3)continue;
                int access=nav.workshopAccess(body,bag);
                if(access!=2)return access==1;
                if(bag.craft(Map.of(plank,3,wool,3),new ItemStack(bed))){state="crafted real refuge bed";return true;}
            }
        }
        return false;
    }
    boolean mainPriority(Mannequin body,WanderController nav,Backpack bag,Location home,boolean craft){
        if(active!=null)return false;
        long now=System.currentTimeMillis();if(now<nextHomeProbe)return false;
        if(!privateArea(body.getLocation())){nextHomeProbe=now+30000;homePriorityDeferrals++;return false;}
        boolean ready=readyNear(home,nav,true);
        boolean installedChest=bases.stream().anyMatch(b->b.cacheSite()&&inScope(b,home,true)&&chestAt(b.chest(home.getWorld())));
        if(!ready&&!installedChest&&prepare(body,nav,bag,craft)){nextHomeProbe=0;return true;}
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
            boolean bedMissing=bases.stream().filter(b->b.cacheSite()&&inScope(b,home,true)).anyMatch(b->!bedAt(b,home.getWorld()));
            needsVisit=bedMissing&&PirateLedger.bedItem(bag)!=null;
            if(bedMissing&&!needsVisit&&craft&&now>=nextBedProbe){
                nextBedProbe=now+30000;
                if(prepareRefugeBed(body,nav,bag)){nextBedProbe=now+500;nextHomeProbe=now+500;return true;}
            }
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

    // A small survival shelter is deliberately independent of the cache kit.
    // Three reversible descending steps lead to one covered standing cell.
    // Nothing is generated: soft blocks are dug by hand, hard rock without a
    // pick is slow and yields no item, and the doorway uses recovered blocks.
    static boolean refugeMaterial(Material m){
        return shellMaterial(m)||m==Material.SAND||m==Material.RED_SAND||m==Material.SANDSTONE||m==Material.RED_SANDSTONE;
    }
    static boolean refugeSoft(Material m){
        return m==Material.DIRT||m==Material.GRASS_BLOCK||m==Material.COARSE_DIRT||m==Material.ROOTED_DIRT||m==Material.SAND||m==Material.RED_SAND;
    }
    static boolean refugeRoof(Material m){return (refugeMaterial(m)&&m!=Material.SAND&&m!=Material.RED_SAND)||m==Material.COBBLESTONE||m==Material.COBBLED_DEEPSLATE;}
    static boolean refugePlug(Material m){return m==Material.DIRT||m==Material.COARSE_DIRT||m==Material.SAND||m==Material.RED_SAND||m==Material.SANDSTONE||m==Material.RED_SANDSTONE||m==Material.COBBLESTONE||m==Material.COBBLED_DEEPSLATE;}
    static long refugeHandMillis(Material m){return refugeSoft(m)?1000:8000;}
    static boolean refugeNight(long time){return time>=11500&&time<23000;}
    private static boolean refugeSolid(Location p){return loaded(p)&&refugeMaterial(p.getBlock().getType());}
    private static boolean refugeShell(Base b,World w){
        if(!loaded(b.entry().at(w)))return false;
        for(int i=1;i<=b.steps();i++){
            Location p=b.stair(w,i);
            if(!refugeSolid(p.clone().add(0,-1,0)))return false;
            for(int side:new int[]{-1,1})for(int up=0;up<=1;up++)
                if(up<i&&!refugeSolid(b.surface(w,i,side,-i+up)))return false;
        }
        if(b.expanded())return expansionShell(b,w);
        Location p=b.at(w,1,0,0),roof=p.clone().add(0,2,0);
        if(!refugeSolid(p.clone().add(0,-1,0))||!loaded(roof))return false;
        // Sand is only acceptable before the chamber has been excavated.
        if(!refugeRoof(roof.getBlock().getType())&&(!refugeSolid(roof)||!refugeSolid(p.clone().add(0,1,0))))return false;
        for(int up=0;up<=1;up++){
            if(!refugeSolid(b.at(w,2,0,up)))return false;
            for(int side:new int[]{-1,1})if(!refugeSolid(b.at(w,1,side,up)))return false;
        }
        return true;
    }
    private static boolean expansionShell(Base b,World w){
        List<Location> floor=b.floor(w);
        Location entry=b.roomEntry(w);
        for(Location p:floor){
            Location roof=p.clone().add(0,2,0);
            if(!refugeSolid(p.clone().add(0,-1,0))||!loaded(roof)||!refugeRoof(roof.getBlock().getType()))return false;
            for(int[] d:DIR){
                Location wall=p.clone().add(d[0],0,d[1]);
                if(floor.contains(wall)||wall.equals(entry))continue;
                if(!refugeSolid(wall)||!refugeSolid(wall.clone().add(0,1,0)))return false;
            }
        }
        return true;
    }
    private static List<Location> refugeCuts(Base b,World w){
        List<Location> result=new ArrayList<>();
        for(int i=1;i<=b.steps();i++)for(int up=2;up>=0;up--)result.add(b.stair(w,i).add(0,up,0));
        result.add(b.at(w,1,0,1));result.add(b.at(w,1,0,0));return result;
    }
    private static boolean freshRefuge(Base b,World w,WanderController nav){
        if(!refugeShell(b,w)||!nav.privateEditAllowed(b.at(w,1,0,2).getBlock()))return false;
        for(int i=1;i<=b.steps();i++){
            Location above=b.stair(w,i).add(0,3,0);
            if(!loaded(above)||above.getBlock().getType().hasGravity())return false;
        }
        for(Location p:refugeCuts(b,w)){
            if(!loaded(p)||!nav.privateEditAllowed(p.getBlock()))return false;
            if(!air(p)&&!refugeSolid(p))return false;
        }
        return refugeSolid(b.at(w,1,0,0))&&refugeSolid(b.at(w,1,0,1));
    }
    private static boolean refugeComplete(Base b,World w){
        return refugeShell(b,w)&&air(b.at(w,1,0,0))&&air(b.at(w,1,0,1));
    }
    private boolean refugeClosed(Base b,World w){
        return refugeComplete(b,w)&&plugAt(b.roomEntry(w))&&plugAt(b.roomEntry(w).add(0,1,0));
    }
    private static boolean plugAt(Location p){return loaded(p)&&refugePlug(p.getBlock().getType());}
    boolean refugeHolding(){return refugeActive()&&refugeHolding;}
    boolean refugeActive(){return active!=null&&active.refuge();}
    boolean refugeCacheWork(){return refugeActive()&&cacheWork;}
    boolean refugeSheltered(Location p){return refugeActive()&&loaded(active.entry().at(p.getWorld()))&&p.distanceSquared(active.at(p.getWorld(),1,0,0))<.3&&refugeClosed(active,p.getWorld());}
    // No surface-entry match: walking past a remembered refuge must not
    // reactivate private work or bypass the normal player-presence guard.
    static boolean occupiedRefugeCell(Base b,PirateLedger.Cell cell){
        if(!b.refuge()||!b.entry().world().equals(cell.world()))return false;
        if(b.expanded()&&CACHE_ROOM.stream().anyMatch(c->b.expansionCell(c.along(),c.side(),0).equals(cell)))return true;
        int dx=cell.x()-b.entry().x(),dz=cell.z()-b.entry().z(),dy=cell.y()-b.entry().y();
        int along=dx*b.dx()+dz*b.dz(),side=-dx*b.dz()+dz*b.dx();
        return side==0&&(along>=1&&along<=b.steps()&&dy==-along||along==b.steps()+1&&dy==-b.steps());
    }
    void recoverOccupiedRefuge(Location p,WanderController nav){
        if(refugeRestartChecked)return;
        refugeRestartChecked=true;
        if(active!=null||!readable||!nav.canStand(p))return;
        World w=p.getWorld();
        for(Base b:bases){
            if(!occupiedRefugeCell(b,PirateLedger.Cell.of(p))||!siteAreaLoaded(b,w)||!refugeShell(b,w))continue;
            boolean room=p.distanceSquared(b.at(w,1,0,0))<.3;
            boolean extension=b.expanded()&&b.floor(w).stream().anyMatch(cell->p.distanceSquared(cell)<.3);
            if(!room&&!extension&&java.util.stream.IntStream.rangeClosed(1,b.steps()).noneMatch(i->p.distanceSquared(b.stair(w,i))<.3))continue;
            active=b;homeWork=homeSites.contains(b.entry());approached=true;exiting=!room;stairsReady=room||extension;
            refugeRecoveries++;state="restored occupied registered refuge";return;
        }
    }
    boolean refugeOwns(Location p,WanderController nav){
        if(active==null||!active.refuge()||!loaded(active.entry().at(p.getWorld()))||!nav.canStand(p)||!refugeShell(active,p.getWorld()))return false;
        World w=p.getWorld();
        for(int i=0;i<=active.steps();i++)if(p.distanceSquared(active.stair(w,i))<.3)return true;
        return p.distanceSquared(active.at(w,1,0,0))<.3||active.expanded()&&active.floor(w).stream().anyMatch(cell->p.distanceSquared(cell)<.3);
    }
    boolean refugeOwnsInterior(Location p,WanderController nav){
        return refugeActive()&&occupiedRefugeCell(active,PirateLedger.Cell.of(p))&&refugeOwns(p,nav);
    }
    // Observation only: do not activate the legacy refuge state machine.
    Base probeCoreRefuge(Mannequin body,WanderController nav){
        if(!readable||active!=null||bases.size()>=MAX_BASES||!privateArea(body.getLocation()))return null;
        Location p=body.getLocation().getBlock().getLocation().add(.5,0,.5);
        for(int[] d:DIR){
            Base b=new Base(PirateLedger.Cell.of(p),d[0],d[1],Material.DIRT,Material.DIRT,true,true);
            if(coreRefugeSiteSafe(body,nav,b))return b;
        }
        return null;
    }
    boolean coreRefugeSiteSafe(Mannequin body,WanderController nav,Base b){
        if(b==null||!readable||active!=null||bases.size()>=MAX_BASES||!body.isValid()||body.isDead())return false;
        World w=body.getWorld();
        if(!b.entry().world().equals(w.getUID()) )return false;
        Location p=b.entry().at(w);
        return loaded(p)&&body.getLocation().distanceSquared(p)<.3&&nav.canStand(p)&&privateArea(p)
            &&privateArea(body.getLocation())&&siteAreaLoaded(b,w)&&freshRefuge(b,w,nav)
            &&bases.stream().noneMatch(old->old.entry().equals(b.entry()));
    }
    com.holovin.vitia.runtime.CoreTaskExecutor.Port coreRefugeSitePort(Mannequin body,WanderController nav,Base b){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return coreRefugeSiteSafe(body,nav,b);}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                var refused=com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                if(!safe())return refused;
                bases.add(b);
                if(!save()){bases.remove(b);return refused;}
                return com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED;
            }
            public void interrupt(){}
        };
    }
    record CoreRefugeCut(Base base, Location cell, Material expected) {}
    CoreRefugeCut probeCoreRefugeCut(Mannequin body,WanderController nav,Backpack bag){
        if(!readable||active!=null)return null;
        World w=body.getWorld();
        for(Base b:bases){
            if(!b.refuge()||b.expanded()||!b.entry().world().equals(w.getUID())||!siteAreaLoaded(b,w)||refugeComplete(b,w))continue;
            for(Location p:refugeCuts(b,w)){
                if(air(p))continue;
                var target=new CoreRefugeCut(b,p,p.getBlock().getType());
                if(coreRefugeCutSafe(body,nav,bag,target))return target;
                break;
            }
        }
        return null;
    }
    boolean coreRefugeCutSafe(Mannequin body,WanderController nav,Backpack bag,CoreRefugeCut t){
        if(t==null||!org.bukkit.Bukkit.isPrimaryThread()||!readable||active!=null||!body.isValid()||body.isDead()||!bases.contains(t.base()))return false;
        World w=body.getWorld(); Location p=t.cell();
        if(!w.equals(p.getWorld())||!siteAreaLoaded(t.base(),w)||!refugeShell(t.base(),w)||!privateArea(body.getLocation())||!privateArea(t.base().entry().at(w))||!loaded(p))return false;
        Block b=p.getBlock();
        if(b.getType()!=t.expected()||!refugeMaterial(t.expected())||!nav.privateEditAllowed(b)||!noOccupant(p,body)||!refugeCuts(t.base(),w).contains(p))return false;
        if(!refugeRoof(t.base().at(w,1,0,2).getBlock().getType()))return false;
        for(BlockFace face:List.of(BlockFace.UP,BlockFace.DOWN,BlockFace.NORTH,BlockFace.SOUTH,BlockFace.EAST,BlockFace.WEST)){
            Block n=b.getRelative(face);
            if(!loaded(n.getLocation())||n.isLiquid()||n.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged()||face==BlockFace.UP&&n.getType().hasGravity())return false;
        }
        Location eye=body.getEyeLocation(); var delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()>9||delta.lengthSquared()<.01)return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),org.bukkit.FluidCollisionMode.NEVER,true);
        return hit!=null&&b.equals(hit.getHitBlock())&&CraftingBrain.bestTool(bag,refugeSoft(t.expected())?"SHOVEL":"PICKAXE")!=null;
    }
    com.holovin.vitia.runtime.CoreTaskExecutor.Port coreRefugeCutPort(Mannequin body,WanderController nav,Backpack bag,CoreRefugeCut t){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return coreRefugeCutSafe(body,nav,bag,t);}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe()||!refugeDig(body,nav,bag,t.cell(),false))return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                return air(t.cell())?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
            }
            public void interrupt(){}
        };
    }
    record CoreRefugeSeal(Base base, Location cell, Material material) {}
    CoreRefugeSeal probeCoreRefugeSeal(Mannequin body,WanderController nav,Backpack bag){
        if(!readable||active!=null)return null;
        World w=body.getWorld();
        for(Base b:bases){
            if(!b.refuge()||b.expanded()||!b.entry().world().equals(w.getUID())||!siteAreaLoaded(b,w)||!refugeComplete(b,w))continue;
            for(Location cell:List.of(b.roomEntry(w),b.roomEntry(w).add(0,1,0))){
                if(plugAt(cell))continue;
                for(Material m:Material.values())if(refugePlug(m)&&!m.hasGravity()&&bag.count(m)>0){
                    var t=new CoreRefugeSeal(b,cell,m);
                    if(coreRefugeSealSafe(body,nav,bag,t))return t;
                }
                break;
            }
        }
        return null;
    }
    boolean coreRefugeSealSafe(Mannequin body,WanderController nav,Backpack bag,CoreRefugeSeal t){
        if(t==null||!org.bukkit.Bukkit.isPrimaryThread()||!readable||active!=null||!body.isValid()||body.isDead()||!bases.contains(t.base()))return false;
        World w=body.getWorld(); Base b=t.base(); Location p=t.cell();
        if(!b.entry().world().equals(w.getUID())||!w.equals(p.getWorld())||!siteAreaLoaded(b,w)||!refugeComplete(b,w)||!privateArea(body.getLocation())||!privateArea(b.entry().at(w)))return false;
        if(body.getLocation().distanceSquared(b.at(w,1,0,0))>=.3||!refugeNight(w.getTime()))return false;
        return (p.equals(b.roomEntry(w))||p.equals(b.roomEntry(w).add(0,1,0)))&&air(p)&&nav.privateEditAllowed(p.getBlock())&&noOccupant(p,body)&&refugePlug(t.material())&&!t.material().hasGravity()&&bag.count(t.material())>0;
    }
    com.holovin.vitia.runtime.CoreTaskExecutor.Port coreRefugeSealPort(Mannequin body,WanderController nav,Backpack bag,CoreRefugeSeal t){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return coreRefugeSealSafe(body,nav,bag,t);}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe())return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                int before=bag.count(t.material());
                if(!bag.consumePlain(t.material(),1))return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                t.cell().getBlock().setType(t.material(),false);
                return plugAt(t.cell())&&bag.count(t.material())==before-1?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
            }
            public void interrupt(){}
        };
    }
    boolean coreRestSafe(Mannequin body){
        if(!org.bukkit.Bukkit.isPrimaryThread()||!readable||!body.isValid()||body.isDead())return false;
        World w=body.getWorld();
        if(!refugeNight(w.getTime())||!privateArea(body.getLocation()))return false;
        for(Base b:bases)if(b.refuge()&&!b.expanded()&&b.entry().world().equals(w.getUID())
                &&siteAreaLoaded(b,w)&&body.getLocation().distanceSquared(b.at(w,1,0,0))<.3
                &&refugeClosed(b,w))return true;
        return false;
    }
    com.holovin.vitia.runtime.CoreTaskExecutor.Port coreRestPort(Mannequin body,SurvivalNeeds needs){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            private int ticks;
            public boolean safe(){return coreRestSafe(body)&&!needs.shouldEat();}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe())return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                body.setVelocity(new org.bukkit.util.Vector(0,0,0));
                return ++ticks>=20?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.RUNNING;
            }
            public void interrupt(){}
        };
    }
    record CoreRefugeOpen(Base base, Location cell, Material expected) {}
    CoreRefugeOpen probeCoreRefugeOpen(Mannequin body,WanderController nav,Backpack bag){
        if(!readable||active!=null)return null;
        World w=body.getWorld();
        for(Base b:bases){
            if(!b.refuge()||b.expanded()||!b.entry().world().equals(w.getUID())||!siteAreaLoaded(b,w))continue;
            for(Location p:List.of(b.roomEntry(w).add(0,1,0),b.roomEntry(w))){
                if(!plugAt(p))continue;
                var t=new CoreRefugeOpen(b,p,p.getBlock().getType());
                if(coreRefugeOpenSafe(body,nav,bag,t))return t;
            }
        }
        return null;
    }
    boolean coreRefugeOpenSafe(Mannequin body,WanderController nav,Backpack bag,CoreRefugeOpen t){
        if(t==null||!org.bukkit.Bukkit.isPrimaryThread()||!readable||active!=null||!body.isValid()||body.isDead()||!bases.contains(t.base()))return false;
        World w=body.getWorld(); Base b=t.base(); Location p=t.cell();
        if(!b.entry().world().equals(w.getUID())||!w.equals(p.getWorld())||!siteAreaLoaded(b,w)||!refugeComplete(b,w)||refugeNight(w.getTime())||!privateArea(body.getLocation())||!privateArea(b.entry().at(w)))return false;
        if(body.getLocation().distanceSquared(b.at(w,1,0,0))>=.3||!(p.equals(b.roomEntry(w))||p.equals(b.roomEntry(w).add(0,1,0))))return false;
        Block block=p.getBlock();
        if(block.getType()!=t.expected()||!refugePlug(t.expected())||!nav.privateEditAllowed(block)||!noOccupant(p,body))return false;
        for(BlockFace face:List.of(BlockFace.UP,BlockFace.DOWN,BlockFace.NORTH,BlockFace.SOUTH,BlockFace.EAST,BlockFace.WEST)){
            Block n=block.getRelative(face);
            if(!loaded(n.getLocation())||n.isLiquid()||n.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged()||face==BlockFace.UP&&n.getType().hasGravity())return false;
        }
        Location eye=body.getEyeLocation(); var delta=p.clone().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()>9||delta.lengthSquared()<.01)return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),org.bukkit.FluidCollisionMode.NEVER,true);
        return hit!=null&&block.equals(hit.getHitBlock())&&CraftingBrain.bestTool(bag,refugeSoft(t.expected())?"SHOVEL":"PICKAXE")!=null;
    }
    com.holovin.vitia.runtime.CoreTaskExecutor.Port coreRefugeOpenPort(Mannequin body,WanderController nav,Backpack bag,CoreRefugeOpen t){
        return new com.holovin.vitia.runtime.CoreTaskExecutor.Port(){
            public boolean safe(){return coreRefugeOpenSafe(body,nav,bag,t);}
            public com.holovin.vitia.runtime.CoreTaskExecutor.State step(){
                if(!safe()||!refugeDig(body,nav,bag,t.cell(),false))return com.holovin.vitia.runtime.CoreTaskExecutor.State.REFUSED;
                return air(t.cell())?com.holovin.vitia.runtime.CoreTaskExecutor.State.VERIFIED:com.holovin.vitia.runtime.CoreTaskExecutor.State.UNCERTAIN;
            }
            public void interrupt(){}
        };
    }
    boolean refugePriority(Mannequin body,WanderController nav,Backpack bag,Location anchor,boolean home){
        if(active!=null||anchor==null||!readable||!body.getWorld().equals(anchor.getWorld()))return false;
        if(!privateArea(body.getLocation())){privacyWaits++;state="refuge visit deferred while players are nearby";return false;}
        World w=body.getWorld();Location here=body.getLocation();
        boolean night=refugeNight(w.getTime());
        long now=System.currentTimeMillis();
        if(night&&!lastRefugeNight)refugeRetry=0;
        lastRefugeNight=night;
        if(now<refugeRetry)return false;
        // Try all eligible remembered alternatives before considering new
        // ground. Prefer a completed room to an unfinished excavation.
        List<Base> candidates=new ArrayList<>();
        List<ReuseStatus> checks=new ArrayList<>();
        for(Base b:bases){
            if(!b.refuge()||!inScope(b,anchor,home))continue;
            candidates.add(b);
        }
        candidates.sort(java.util.Comparator.comparing((Base b)->!refugeComplete(b,w)).thenComparing(b->!b.expanded()));
        int routeChecks=0;
        for(Base b:candidates){
            Location p=b.entry().at(w);
            if(refugeDeferred.getOrDefault(b.entry(),0L)>now||!siteAreaLoaded(b,w)){checks.add(ReuseStatus.WAIT);continue;}
            if(!refugeShell(b,w)){checks.add(ReuseStatus.DAMAGED);continue;}
            if(refugeComplete(b,w)&&!night){checks.add(ReuseStatus.COMPLETE);continue;}
            if(!privateArea(p)||routeChecks++>=4||!home&&!nav.dryVisitReachable(anchor,p)||!nav.dryVisitReachable(here,p)){
                checks.add(ReuseStatus.WAIT);continue;
            }
            checks.add(ReuseStatus.AVAILABLE);
        }
        int chosen=chooseRefuge(checks,night);
        if(chosen>=0){
            active=candidates.get(chosen);homeWork=home;approached=false;exiting=false;stairsReady=false;
            visits++;refugeReuses++;refugeRetry=now+10000;state="reusing registered refuge";return true;
        }
        if(!allowNewSite(checks,night)){
            if(checks.contains(ReuseStatus.COMPLETE))state="starter refuge completed; awaiting night";
            else{refugeReuseDeferrals++;state="registered refuge awaiting safe access or repair";}
            refugeRetry=now+10000;return false;
        }
        boolean replacing=!checks.isEmpty();
        if(bases.size()>=MAX_BASES)return false;
        refugeRetry=now+10000;
        // Nearby dry terrain first, with a rotating bounded wider survey.
        List<SearchOffset> offsets=REFUGE_SEARCH;
        int batch=Math.min(48,offsets.size());
        for(int j=0;j<batch;j++){
            SearchOffset o=offsets.get((refugeSearchCursor+j)%offsets.size());
            for(int dy:new int[]{0,1,-1,2,-2}){
                Location p=new Location(w,anchor.getBlockX()+.5+o.x(),anchor.getBlockY()+dy,anchor.getBlockZ()+.5+o.z());
                if(!loaded(p)||!nav.canStand(p)||!privateArea(p))continue;
                for(int[] d:DIR){
                    refugeProbes++;
                    Base b=new Base(PirateLedger.Cell.of(p),d[0],d[1],Material.DIRT,Material.DIRT,true,true);
                    if(!freshRefuge(b,w,nav)||!nav.dryVisitReachable(anchor,p)||!nav.dryVisitReachable(here,p))continue;
                    if(bases.stream().anyMatch(old->old.entry().equals(b.entry())))continue;
                    bases.add(b);if(home)homeSites.add(b.entry());
                    if(!save()){bases.remove(b);homeSites.remove(b.entry());return false;}
                    active=b;homeWork=home;approached=false;exiting=false;stairsReady=false;visits++;
                    if(replacing)refugeReplacements++;
                    state=replacing?"starting emergency replacement refuge":"starting tool-independent survival refuge";return true;
                }
            }
        }
        refugeSearchCursor=(refugeSearchCursor+batch)%offsets.size();
        state="no dry covered starter refuge site in current survey";return false;
    }
    private boolean refugeDig(Mannequin body,WanderController nav,Backpack bag,Location p){
        return refugeDig(body,nav,bag,p,true);
    }
    private boolean refugeDig(Mannequin body,WanderController nav,Backpack bag,Location p,boolean allowHand){
        if(!loaded(p)||!nav.privateEditAllowed(p.getBlock())||!noOccupant(p,body))return false;
        Block block=p.getBlock();Material m=block.getType();
        if(!refugeMaterial(m)&&!refugePlug(m))return false;
        Material tool=CraftingBrain.bestTool(bag,refugeSoft(m)?"SHOVEL":"PICKAXE");
        ItemStack held=tool==null?null:bag.tool(tool);
        if(held!=null&&bag.useToolAll(tool,new ArrayList<>(block.getDrops(held,body)))){
            handCutTarget=null;
        }else{
            if(!allowHand)return false;
            long now=System.currentTimeMillis();
            if(!p.equals(handCutTarget)){handCutTarget=p.clone();handCutAt=now;body.swingMainHand();return true;}
            if(now-handCutAt<refugeHandMillis(m))return true;
            // Hand mining stone yields no item. Soft natural blocks drop normally.
            if(refugeSoft(m)){
                Material drop=m==Material.GRASS_BLOCK?Material.DIRT:m;
                ItemStack item=new ItemStack(drop);
                if(!bag.add(item))block.getWorld().dropItemNaturally(p,item);
            }
            handCutTarget=null;
        }
        block.setType(Material.AIR,false);edits++;refugeCuts++;body.swingMainHand();return true;
    }
    private boolean refugeSeal(Mannequin body,WanderController nav,Backpack bag,Base b){
        World w=body.getWorld();Location p=b.roomEntry(w),hi=p.clone().add(0,1,0);
        for(Location cell:List.of(p,hi)){
            if(plugAt(cell))continue;
            if(!air(cell)||!nav.privateEditAllowed(cell.getBlock())||!noOccupant(cell,body))return false;
            for(Material m:Material.values())if(refugePlug(m)&&bag.consumePlain(m,1)){
                cell.getBlock().setType(m,false);return true;
            }
            return false;
        }
        return false;
    }
    // A cap must resist gravity when unsupported above the staircase.
    // Recovered sand can become sandstone using the real four-item recipe.
    private void coverRefuge(Mannequin body,WanderController nav,Backpack bag,Base b){
        World w=body.getWorld();
        if(!privateArea(b.entry().at(w)))return;
        for(int i=b.steps();i>=1;i--){
            Location p=b.surface(w,i,0,-1);
            if(!air(p))continue;
            if(!nav.privateEditAllowed(p.getBlock())||!noOccupant(p,body))continue;
            Material material=null;
            for(Material m:new Material[]{Material.DIRT,Material.COARSE_DIRT,Material.SANDSTONE,Material.RED_SANDSTONE,Material.COBBLESTONE,Material.COBBLED_DEEPSLATE})
                if(bag.consumePlain(m,1)){material=m;break;}
            if(material==null){
                if(bag.craft(Map.of(Material.SAND,4),new ItemStack(Material.SANDSTONE))&&bag.consumePlain(Material.SANDSTONE,1))material=Material.SANDSTONE;
                else if(bag.craft(Map.of(Material.RED_SAND,4),new ItemStack(Material.RED_SANDSTONE))&&bag.consumePlain(Material.RED_SANDSTONE,1))material=Material.RED_SANDSTONE;
            }
            if(material!=null){p.getBlock().setType(material,false);refugeCovers++;}
        }
    }
    private boolean stabilizeRefugeRoof(Mannequin body,WanderController nav,Backpack bag,Base b){
        Location roof=b.at(body.getWorld(),1,0,2);
        Material old=roof.getBlock().getType();
        if(refugeRoof(old))return false;
        if(!refugeSoft(old)||!nav.privateEditAllowed(roof.getBlock())||!noOccupant(roof,body))return false;
        Material replacement=null;
        for(Material m:new Material[]{Material.DIRT,Material.SANDSTONE,Material.RED_SANDSTONE,Material.COARSE_DIRT,Material.COBBLESTONE,Material.COBBLED_DEEPSLATE})
            if(bag.consumePlain(m,1)){replacement=m;break;}
        if(replacement==null){
            Material sand=old==Material.RED_SAND?Material.RED_SAND:Material.SAND;
            Material stone=sand==Material.RED_SAND?Material.RED_SANDSTONE:Material.SANDSTONE;
            if(bag.craft(Map.of(sand,4),new ItemStack(stone))&&bag.consumePlain(stone,1))replacement=stone;
        }
        if(replacement==null)return false;
        roof.getBlock().setType(replacement,false);
        ItemStack recovered=new ItemStack(old);
        if(!bag.add(recovered))roof.getWorld().dropItemNaturally(roof,recovered);
        state="stabilized starter refuge roof with real material";return true;
    }
    static boolean holdSealedRefuge(boolean night,boolean observed,boolean urgent,boolean sealed){
        return sealed&&!urgent&&(night||observed);
    }
    private static boolean expansionFurnitureAt(Base b,World w,Location p){
        return p.equals(b.chest(w))&&chestAt(p)
                ||(p.equals(b.bedFoot(w))||p.equals(b.bedHead(w)))&&bedAt(b,w)
                ||p.equals(b.torch(w))&&loaded(p)&&p.getBlock().getType()==Material.TORCH;
    }
    private static boolean expansionCellClear(Base b,World w,Location p){
        return (air(p)||expansionFurnitureAt(b,w,p))&&air(p.clone().add(0,1,0));
    }
    private boolean deferExpansion(WanderController nav){
        expansionDeferrals++;
        nextExpansionRetry=System.currentTimeMillis()+45000;
        nextHomeProbe=Math.max(nextHomeProbe,nextExpansionRetry);
        cacheWork=false;exiting=true;
        return true;
    }
    private boolean expansionStep(Mannequin body,WanderController nav,Backpack bag,Base b){
        World w=body.getWorld();Location baseRoom=b.extension(w,0,0,0);
        // Every new cell is approached from an already open corridor cell.
        // Leave the original room and its sole stair exit traversable.
        for(RoomCell c:CACHE_ROOM){
            if(c.along()==0)continue;
            Location p=b.extension(w,c.along(),c.side(),0),up=p.clone().add(0,1,0);
            boolean furniture=expansionFurnitureAt(b,w,p);
            if(expansionCellClear(b,w,p))continue;
            int standAlong=c.side()==0?c.along()-1:c.along();
            Location stand=b.extension(w,standAlong,0,0);
            if(!nav.canStand(stand)||!nav.dryVisitReachable(baseRoom,stand)||!nav.dryVisitReachable(body.getLocation(),stand)){
                return deferExpansion(nav);
            }
            if(body.getLocation().distanceSquared(stand)>.12){
                if(approach(body,nav,stand))return true;
                return deferExpansion(nav);
            }
            Location cut=air(up)?p:up;
            // Do not hand-mine optional enlargement or break any existing furniture.
            if(furniture&&cut.equals(p)||!refugeSolid(cut)||CraftingBrain.bestTool(bag,refugeSoft(cut.getBlock().getType())?"SHOVEL":"PICKAXE")==null){
                return deferExpansion(nav);
            }
            int before=refugeCuts;
            if(refugeDig(body,nav,bag,cut,false)){expansionCuts+=refugeCuts-before;state="excavating existing refuge expansion";return true;}
            return deferExpansion(nav);
        }
        Location work=b.extension(w,2,0,0);
        if(!nav.canStand(work)||!nav.dryVisitReachable(baseRoom,work)||!nav.dryVisitReachable(body.getLocation(),work)){
            return deferExpansion(nav);
        }
        if(body.getLocation().distanceSquared(work)>.12){
            if(approach(body,nav,work))return true;
            return deferExpansion(nav);
        }
        // Furniture and storage use the existing material-backed transfers.
        if(furnish(body,nav,bag)){expansionFurniture++;return true;}
        if(cache(body,bag))return true;
        if(bedAt(b,w)&&chestAt(b.chest(w)))finished++;
        cacheWork=false;exiting=true;return true;
    }
    private boolean refugeStep(Mannequin body,WanderController nav,Backpack bag,boolean urgent){
        Base b=active;World w=body.getWorld();Location entry=b.entry().at(w),room=b.at(w,1,0,0);
        if(!loaded(entry)||!refugeShell(b,w)){clear();return false;}
        boolean night=refugeNight(w.getTime()),inside=body.getLocation().distanceSquared(room)<.3;
        boolean observed=!privateArea(entry)||!privateArea(body.getLocation());
        boolean inExtension=b.expanded()&&!inside&&b.floor(w).stream().anyMatch(p->body.getLocation().distanceSquared(p)<.3);
        if(night||urgent||observed)cacheWork=false;
        if(!inside&&!inExtension&&observed)urgent=true;
        if((inside||inExtension)&&cacheWork&&!exiting)return expansionStep(body,nav,bag,b);
        if(inExtension){
            if(approach(body,nav,room))return true;
            clear();state="refuge extension exit route unavailable";return false;
        }
        if(inside){
            if(holdSealedRefuge(night,observed,urgent,refugeClosed(b,w))&&noOccupant(room,body)){
                if(night&&!refugeHolding)refugeNights++;
                refugeHolding=true;
                state=observed?"remaining sealed until nearby players leave":"sheltering inside sealed starter refuge";
                return true;
            }
            if((night||observed)&&!urgent&&noOccupant(room,body)){
                if(refugeClosed(b,w)){
                    if(night&&!refugeHolding)refugeNights++;
                    refugeHolding=true;state="sheltering inside sealed starter refuge";return true;
                }
                if(refugeSeal(body,nav,bag,b)){state="closing starter refuge from inside";return true;}
            }
            refugeHolding=false;
            for(Location p:List.of(b.roomEntry(w).add(0,1,0),b.roomEntry(w))){
                if(!air(p)){
                    if(refugeDig(body,nav,bag,p)){state="reopening starter refuge exit";return true;}
                    state="starter refuge exit obstructed";clear();return false;
                }
            }
            exiting=true;approached=true;
        }
        if(exiting||urgent){
            if(approached&&body.getLocation().distanceSquared(entry)>.12&&approach(body,nav,entry))return true;
            if(approached&&body.getLocation().distanceSquared(entry)<=.12&&refugeComplete(b,w)){
                coverRefuge(body,nav,bag,b);
                if(cacheVisit){
                    if(secured(b,w))expansionSecuredVisits++;
                    else deferExpansion(nav);
                }
            }
            else if(!refugeComplete(b,w)){refugeDeferred.put(b.entry(),System.currentTimeMillis()+120000);}
            clear();refugeRetry=System.currentTimeMillis()+15000;return false;
        }
        if(!approached){
            if(body.getLocation().distanceSquared(entry)>.12){
                if(approach(body,nav,entry))return true;
                long retryAt=System.currentTimeMillis();
                refugeDeferred.put(b.entry(),retryAt+120000L);
                clear();
                refugeRetry=retryAt+15000L;
                state="starter refuge approach unavailable; retry deferred";
                return false;
            }
            approached=true;
        }
        if(!stairsReady&&prepareStairs(body,nav,bag))return true;
        Location stand=b.roomEntry(w);
        Location roof=b.at(w,1,0,2);
        if(!refugeRoof(roof.getBlock().getType())){
            if(body.getLocation().distanceSquared(stand)>.12){if(approach(body,nav,stand))return true;}
            else if(stabilizeRefugeRoof(body,nav,bag,b))return true;
            exiting=true;state="starter refuge roof requires stable material";return true;
        }
        for(Location p:List.of(room.clone().add(0,1,0),room)){
            if(air(p))continue;
            if(body.getLocation().distanceSquared(stand)>.12){
                if(approach(body,nav,stand))return true;
                exiting=true;return true;
            }
            if(refugeDig(body,nav,bag,p)){state="excavating starter refuge room";return true;}
            exiting=true;return true;
        }
        if(!night&&!cacheWork){exiting=true;state="starter refuge excavated; returning to surface";return true;}
        if(approach(body,nav,room))return true;
        exiting=true;return true;
    }

    private boolean dig(Mannequin body,WanderController nav,Backpack bag,Location p){
        if(active.refuge())return refugeDig(body,nav,bag,p);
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
        Location a=b.bedFoot(w),h=b.bedHead(w);
        return loaded(a)&&loaded(h)&&a.getBlock().getBlockData() instanceof Bed foot&&h.getBlock().getBlockData() instanceof Bed head&&foot.getPart()==Bed.Part.FOOT&&head.getPart()==Bed.Part.HEAD&&foot.getFacing().getModX()==b.cacheDx()&&foot.getFacing().getModZ()==b.cacheDz()&&head.getFacing()==foot.getFacing()&&a.getBlock().getType()==h.getBlock().getType();
    }
    private boolean furnish(Mannequin body,WanderController nav,Backpack bag){
        World w=body.getWorld();Base b=active;
        Location chest=b.chest(w),foot=b.bedFoot(w),head=b.bedHead(w),torch=b.torch(w);
        if(!chestAt(chest)&&air(chest)&&(!b.expanded()||nav.privateEditAllowed(chest.getBlock()))&&noOccupant(chest,body)&&bag.consumePlain(Material.CHEST,1)){
            chest.getBlock().setType(Material.CHEST,false);state="installed private chest";return true;
        }
        Material bed=PirateLedger.bedItem(bag);
        if(!bedAt(b,w)&&bed!=null&&air(foot)&&air(head)&&(!b.expanded()||nav.privateEditAllowed(foot.getBlock())&&nav.privateEditAllowed(head.getBlock()))&&noOccupant(foot,body)&&noOccupant(head,body)&&bag.consumePlain(bed,1)){
            BlockFace facing=b.cacheDx()==1?BlockFace.EAST:b.cacheDx()==-1?BlockFace.WEST:b.cacheDz()==1?BlockFace.SOUTH:BlockFace.NORTH;
            Bed a=(Bed)bed.createBlockData(),h=(Bed)bed.createBlockData();a.setFacing(facing);a.setPart(Bed.Part.FOOT);h.setFacing(facing);h.setPart(Bed.Part.HEAD);
            foot.getBlock().setBlockData(a,false);head.getBlock().setBlockData(h,false);state="installed private bed";return true;
        }
        if(air(torch)&&(!b.expanded()||nav.privateEditAllowed(torch.getBlock()))&&noOccupant(torch,body)&&bag.consumePlain(Material.TORCH,1)){torch.getBlock().setType(Material.TORCH,true);state="lit underground room";return true;}
        return false;
    }
    private void snapshot(Base b,Chest chest){
        Map<String,Integer> items=new LinkedHashMap<>();
        for(ItemStack i:chest.getBlockInventory().getStorageContents())if(i!=null&&!i.getType().isAir())items.merge(i.getType().name(),i.getAmount(),Integer::sum);
        if(!items.equals(stock.get(b.entry()))){stock.put(b.entry(),items);save();}
    }
    private boolean cache(Mannequin body,Backpack bag){
        Location p=active.chest(body.getWorld());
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
        if(active.refuge())return;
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
        for(int i=1;i<=active.steps();i++){
            Location stand=active.stair(w,i-1),target=active.stair(w,i);
            for(int up=2;up>=0;up--){
                Location cut=target.clone().add(0,up,0);
                if(air(cut))continue;
                if(!nav.canStand(stand)){exiting=true;state="private stair stand obstructed";return true;}
                if(body.getLocation().distanceSquared(stand)>.12){
                    if(approach(body,nav,stand))return true;
                    exiting=true;state="private stair approach unavailable";return true;
                }
                int before=edits;
                if(dig(body,nav,bag,cut)){if(edits>before&&!active.refuge())flatStairCuts++;state=active.refuge()?"excavating starter refuge stairs":"excavating concealed stairs";return true;}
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
        if(active.refuge())return refugeStep(body,nav,bag,urgent);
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
        if(furnish(body,nav,bag)||cache(body,bag))return true;
        if(bedAt(active,w)&&chestAt(active.at(w,4,1,0)))finished++;
        exiting=true;return true;
    }
    void clear(){cacheWork=false;cacheVisit=false;refugeHolding=false;handCutTarget=null;handCutAt=0;active=null;approached=false;exiting=false;homeWork=false;stairsReady=false;requestedMaterial=null;requestedTarget=0;}
    Location respawn(Location death,Location home,WanderController nav){
        if(death==null||!death.getWorld().equals(home.getWorld())||death.distanceSquared(home)<256)return null;
        World w=death.getWorld();
        return bases.stream().filter(b->!b.refuge()&&b.entry().at(w)!=null&&bedAt(b,w)&&chestAt(b.at(w,4,1,0))&&shell(b,w))
                .map(b->b.entry().at(w)).filter(p->loaded(p)&&privateArea(p)&&nav.canStand(p)&&p.distanceSquared(death)<=32*32&&p.distanceSquared(home)>=12*12)
                .min(java.util.Comparator.comparingDouble(p->p.distanceSquared(death))).orElse(null);
    }
}
