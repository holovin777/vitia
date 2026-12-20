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
    private int placed, cuts, fills, borrowed, pastureSoil;
    // A replacement plan is not a completed terrain or construction edit.
    int projectProgress(){return placed+cuts+fills+pastureSoil+penAccessBlocks;}
    String projectPhase(){return state;}
    private long nextPenSupply;
    private int terrainFailures,penAccessBlocks,siteChanges;
    private long firstTerrainFailure,nextRelocation;
    private boolean relocating;
    private int relocationLimit;
    private final java.util.Set<Plan> rejectedSites=new java.util.HashSet<>();
    private String earthBlocker="none";
    private long nextSoil;
    private Location soilTarget;
    private static final int DEPTH=5;
    private boolean annexEarthMode;
    private record Earth(Block block,boolean fill,boolean borrow){}
    private record EarthWork(Earth job,Location stand,double score){}
    private EarthWork activeEarth;
    private int earthCursor,siteCursor;
    private Plan bestSite;
    private double bestSiteScore=Double.POSITIVE_INFINITY;
    private Location searchHome;
    private long nextSurvey;
    private List<Earth> cachedEarth;
    PenBrain(Path file,Logger logger){this.file=file;this.logger=logger;load();}

    String describe(Location home){
        if(!readable)return "Pen: saved plan unavailable; no edits";
        if(plan==null||!plan.matches(home))return "Pen: "+state+" | Site survey: "+siteCursor+"/"+(SITES.length*HEIGHTS.length);
        int n=0;boolean loaded=true;
        World w=home.getWorld();
        for(int a=-2;a<=2;a++)for(int b=-2;b<=2;b++){
            if(!edge(a,b))continue;
            Location p=plan.cell(w,a,b);
            if(!loaded(p)){loaded=false;continue;}
            if(expected(p.getBlock(),plan.gate(a,b)))n++;
        }
        return "Pen: "+state+" | Center: "+plan.x+","+plan.y+","+plan.z+
                " | Perimeter: "+(loaded?n+"/16":"not fully loaded")+" | Placed this session: "+placed+
                " | Terrain cuts/fills: "+cuts+"/"+fills+" | Borrowed soil: "+borrowed+" | Pasture soil placed: "+pastureSoil+" | Pen access blocks: "+penAccessBlocks+" | Site changes: "+siteChanges+" | Earth blocker: "+earthBlocker;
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
    boolean insidePen(Location p,Location home){
        return plan!=null&&plan.matches(home)&&plan.world.equals(p.getWorld().getUID())
                &&Math.abs(p.getX()-plan.x-.5)<1.5&&Math.abs(p.getZ()-plan.z-.5)<1.5&&Math.abs(p.getY()-plan.y)<1.1;
    }
    Location completedCenter(Location home){
        if(plan==null||!plan.matches(home))return null;
        World w=home.getWorld();
        for(int a=-2;a<=2;a++)for(int b=-2;b<=2;b++){
            Location p=plan.cell(w,a,b);
            if(!loaded(p)||!safeFloor(p.clone().add(0,-1,0).getBlock()))return null;
            if(edge(a,b)&&!expected(p.getBlock(),plan.gate(a,b)))return null;
            if(!edge(a,b)&&!p.getBlock().getType().isAir())return null;
        }
        return plan.cell(w,0,0);
    }
    boolean managedGate(Block b,Location home){
        if(plan==null||!plan.matches(home)||!plan.world.equals(b.getWorld().getUID())
                ||b.getX()!=plan.x||b.getY()!=plan.y||b.getZ()!=plan.z-2||!expected(b,true))return false;
        Location l=plan.cell(b.getWorld(),-1,-2),r=plan.cell(b.getWorld(),1,-2);
        return loaded(l)&&loaded(r)&&fence(l.getBlock().getType())&&fence(r.getBlock().getType());
    }
    private static boolean safeFloor(Block b){
        return switch(b.getType()){
            case GRASS_BLOCK,DIRT,COARSE_DIRT,ROOTED_DIRT,PODZOL,MOSS_BLOCK,STONE,ANDESITE,DIORITE,GRANITE,SAND,RED_SAND,SANDSTONE,RED_SANDSTONE,COBBLESTONE,COBBLED_DEEPSLATE,DEEPSLATE,TUFF,GRAVEL -> true;
            default -> false;
        };
    }
    private static boolean soil(Material m){
        return switch(m){case GRASS_BLOCK,DIRT,COARSE_DIRT,ROOTED_DIRT,PODZOL,MOSS_BLOCK,SAND,RED_SAND,GRAVEL,FARMLAND->true;default->false;};
    }
    private static boolean rock(Material m){
        return switch(m){case STONE,ANDESITE,DIORITE,GRANITE,SANDSTONE,RED_SANDSTONE,DEEPSLATE,TUFF->true;default->false;};
    }
    private static boolean plant(Material m){
        return org.bukkit.Tag.LEAVES.isTagged(m)||org.bukkit.Tag.LOGS.isTagged(m)||
                switch(m){case SHORT_GRASS,TALL_GRASS,FERN,LARGE_FERN,BAMBOO,BAMBOO_SAPLING,VINE,HANGING_ROOTS,DEAD_BUSH->true;default->false;};
    }
    private static boolean cuttable(Material m){return soil(m)||rock(m)||plant(m);}
    private static boolean stable(Block b){
        return safeFloor(b)&&b.getType().isOccluding()&&!b.getType().hasGravity();
    }
    private static boolean supportedFloor(Block b){
        for(int n=0;n<12;n++){
            Block q=b.getRelative(0,-n,0);if(!loadedBlock(q)||!safeFloor(q)||!q.getType().isOccluding())return false;
            if(!q.getType().hasGravity())return stable(q);
        }return false;
    }
    private static boolean water(Block b){return b.getType()==Material.WATER;}
    private static boolean vacant(Block b){return b.getType().isAir()||water(b);}
    private static boolean loadedBlock(Block b){
        World w=b.getWorld();return b.getY()>=w.getMinHeight()&&b.getY()<w.getMaxHeight()&&
                w.isChunkLoaded(b.getX()>>4,b.getZ()>>4)&&w.getWorldBorder().isInside(b.getLocation().add(.5,.5,.5));
    }
    // Return the entire required earthwork, or null if a protected/non-natural obstruction
    // or a deep unsupported column makes this candidate unsuitable.
    private List<Earth> survey(Plan p,Location home,boolean existing,WanderController nav){
        World w=home.getWorld();List<Earth> cuts=new ArrayList<>(),fills=new ArrayList<>();
        for(int a=-3;a<=3;a++)for(int b=-3;b<=3;b++){
            Location pos=p.cell(w,a,b);
            if(!loaded(pos)||pos.getBlockY()-DEPTH-1<w.getMinHeight())return null;
            Block feet=pos.getBlock();
            for(int h=-1;h<=2;h++)if(!nav.pastureEditAllowed(pos.clone().add(0,h,0)))return null;
            if(feet.getRelative(0,-1,0).getType()==Material.FARMLAND)return null;
            boolean furnished=edge(a,b)&&existing&&expected(feet,p.gate(a,b));
            for(int h=2;h>=0;h--){
                Block block=feet.getRelative(0,h,0);
                if(block.getType().isAir()||h==0&&furnished)continue;
                if(block.getType()==Material.FARMLAND||!cuttable(block.getType()))return null;
                Block above=block.getRelative(0,1,0);
                if(h==2&&!above.getType().isAir()&&!plant(above.getType()))return null;
                cuts.add(new Earth(block,false,false));
            }
            Block floor=feet.getRelative(0,-1,0);
            if(safeFloor(floor)&&floor.getType().isOccluding()&&
                    (!floor.getType().hasGravity()||stable(floor.getRelative(0,-1,0))))continue;
            if(!vacant(floor)||furnished)return null;
            int depth=1;
            while(depth<=DEPTH&&vacant(feet.getRelative(0,-depth,0)))depth++;
            if(depth>DEPTH+1||!stable(feet.getRelative(0,-depth,0)))return null;
            for(int h=depth-1;h>=1;h--){Block target=feet.getRelative(0,-h,0);if(!nav.pastureEditAllowed(target.getLocation()))return null;fills.add(new Earth(target,true,false));}
        }
        cuts.addAll(fills);return cuts;
    }
    private boolean suitable(Plan p,Location home,WanderController nav,boolean existing){
        List<Earth> jobs=survey(p,home,existing,nav);
        if(jobs==null||!jobs.isEmpty())return false;
        World w=home.getWorld();
        for(int a=-3;a<=3;a++)for(int b=-3;b<=3;b++){
            Location pos=p.cell(w,a,b);
            if(edge(a,b)&&existing&&expected(pos.getBlock(),p.gate(a,b)))continue;
            if(!nav.canStand(pos))return false;
        }
        return true;
    }
    boolean cooling(long now){return now<retryAt||now<nextPlacement;}
    boolean available(Location home,SurvivalNeeds needs,Backpack bag){
        long now=System.currentTimeMillis();
        return readable&&home!=null&&!cooling(now)&&needs.food()>=15&&needs.health()>=14
                &&bag.foodReserve()>=15;
    }
    private static final int[][] SITES={{13,0},{-13,0},{0,13},{0,-13},{13,5},{-13,5},{5,13},{5,-13},{13,-5},{-13,-5},{-5,13},{-5,-13},{10,8},{10,-8},{-10,8},{-10,-8},{8,10},{8,-10},{-8,10},{-8,-10},{17,0},{-17,0},{0,17},{0,-17},{17,6},{17,-6},{-17,6},{-17,-6},{6,17},{6,-17},{-6,17},{-6,-17},
            {12,12},{-12,12},{12,-12},{-12,-12},{15,9},{-15,9},{15,-9},{-15,-9},
            {9,15},{-9,15},{9,-15},{-9,-15},{14,14},{14,-14},{-14,14},{-14,-14}};
    private static final int[] HEIGHTS={0,1,-1,2,-2,3,-3};
    private Plan select(Location home,Location here,WanderController nav){
        if(searchHome==null||!searchHome.equals(home)){
            searchHome=home.clone();siteCursor=0;bestSite=null;bestSiteScore=Double.POSITIVE_INFINITY;
        }
        for(int i=0;i<4&&siteCursor<SITES.length*HEIGHTS.length;i++,siteCursor++){
            // Cover every direction at home level before expensive grading.
            int[] d=SITES[siteCursor%SITES.length];int dy=HEIGHTS[siteCursor/SITES.length];
            Plan p=new Plan(home.getWorld().getUID(),home.getBlockX(),home.getBlockY(),home.getBlockZ(),
                    home.getBlockX()+d[0],home.getBlockY()+dy,home.getBlockZ()+d[1]);
            if(rejectedSites.contains(p)||relocating&&p.equals(plan))continue;
            List<Earth> jobs=survey(p,home,false,nav);
            if(jobs==null||relocating&&jobs.size()>=relocationLimit)continue;
            // Avoid choosing a new plot whose excavation already borders liquid.
            if(jobs.stream().anyMatch(j->!j.fill()&&wetCutNeighbor(j.block())))continue;
            boolean accessible=false;
            for(int a=-4;a<=4&&!accessible;a++)for(int b=-4;b<=4&&!accessible;b++)if(Math.max(Math.abs(a),Math.abs(b))>=3){
                for(int h=-1;h<=1;h++){Location stand=p.cell(home.getWorld(),a,b).add(0,h,0);if(loaded(stand)&&nav.canStand(stand)&&nav.timberDistance(here,stand)!=Integer.MAX_VALUE){accessible=true;break;}}
            }
            if(!accessible)continue;
            double n=here.distanceSquared(p.cell(home.getWorld(),0,0))*.025+Math.abs(dy)*2;
            for(Earth j:jobs)n+=j.fill()?2:rock(j.block().getType())?2:1;
            if(n<bestSiteScore){bestSiteScore=n;bestSite=p;}
        }
        if(siteCursor<SITES.length*HEIGHTS.length)return null;
        Plan result=bestSite;siteCursor=0;bestSite=null;bestSiteScore=Double.POSITIVE_INFINITY;return result;
    }
    private static boolean visible(Location eye,Block b,boolean fill){
        var delta=b.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        World w=b.getWorld();
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return hit==null||!fill&&b.equals(hit.getHitBlock());
    }
    private static boolean wetCutNeighbor(Block b){
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            Block n=b.getRelative(d[0],0,d[1]);
            if(!loadedBlock(n)||n.isLiquid()||n.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return true;
        }
        return false;
    }
    private static boolean safeCut(Block b){
        if(!loadedBlock(b)||b.getType()==Material.FARMLAND||!cuttable(b.getType()))return false;
        Block above=b.getRelative(0,1,0);
        if(!above.getType().isAir()&&!plant(above.getType()))return false;
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            Block n=b.getRelative(d[0],0,d[1]);
            if(!loadedBlock(n)||n.isLiquid()||n.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return false;
        }
        return true;
    }
    private static Material fillMaterial(Backpack bag){
        for(Material m:new Material[]{Material.DIRT,Material.COARSE_DIRT,Material.COBBLESTONE,Material.COBBLED_DEEPSLATE,Material.SANDSTONE,Material.RED_SANDSTONE,Material.ANDESITE,Material.DIORITE,Material.GRANITE,Material.TUFF})
            if(bag.count(m)>0)return m;
        return null;
    }
    private static Material tool(Backpack bag,Block b){
        Material m=b.getType();
        if(rock(m))return CraftingBrain.bestTool(bag,"PICKAXE");
        if(soil(m))return CraftingBrain.bestTool(bag,"SHOVEL");
        if(org.bukkit.Tag.LOGS.isTagged(m))return CraftingBrain.bestTool(bag,"AXE");
        if(m==Material.BAMBOO||m==Material.BAMBOO_SAPLING)return CraftingBrain.bestTool(bag,"SWORD");
        return null;
    }
    private List<Earth> borrow(Location home,Location here,WanderController nav,Backpack bag){
        List<Earth> jobs=new ArrayList<>();World w=home.getWorld();
        Location center=annexEarthMode?home.clone().add(0,0,4):plan.cell(w,0,0);
        // Prefer nearby banks; also allow accessible shallow borrow pits beyond the garden.
        for(int dx=-8;dx<=8;dx++)for(int dz=-8;dz<=8;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))<=3)continue;
            for(int h=-2;h<=3;h++){
                Location pos=center.clone().add(dx,h,dz);
                if(!loaded(pos)||Math.max(Math.abs(pos.getBlockX()-home.getBlockX()),Math.abs(pos.getBlockZ()-home.getBlockZ()))<=6)continue;
                Block b=pos.getBlock();
                if((!soil(b.getType())&&!rock(b.getType()))||rock(b.getType())&&tool(bag,b)==null||!safeCut(b)||!b.getRelative(0,1,0).getType().isAir()||
                        !stable(b.getRelative(0,-1,0))||!nav.gardenEditAllowed(pos))continue;
                // Only borrow protruding banks, not the flat floor of a path.
                boolean bank=false;
                for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})
                    if(nav.canStand(pos.clone().add(d[0],0,d[1])))bank=true;
                if(bank)jobs.add(new Earth(b,false,true));
            }
        }
        return jobs;
    }
    private boolean earthwork(Mannequin body,WanderController nav,Backpack bag,List<Earth> jobs,Location home){
        Location here=body.getLocation();World w=here.getWorld();
        Material fill=fillMaterial(bag);List<Earth> work=new ArrayList<>(jobs);
        if(fill==null&&jobs.stream().anyMatch(Earth::fill)){
            for(Material sand:new Material[]{Material.SAND,Material.RED_SAND})
                if(bag.count(sand)>=4&&bag.craft(Map.of(sand,4),new ItemStack(sand==Material.SAND?Material.SANDSTONE:Material.RED_SANDSTONE,1))){
                    state="crafted sandstone for foundation";nav.setWorkState(state);return true;
                }
            if(activeEarth==null)work.addAll(borrow(home,here,nav,bag));
        }
        List<EarthWork> candidates=new ArrayList<>();
        if(activeEarth!=null){
            Earth j=activeEarth.job();
            boolean stillNeeded=jobs.contains(j)||(j.borrow()&&fill==null&&jobs.stream().anyMatch(Earth::fill));
            if(stillNeeded&&nav.canStand(activeEarth.stand())
                    &&(j.fill()?fill!=null&&vacant(j.block())&&supportedFloor(j.block().getRelative(0,-1,0)):safeCut(j.block())
                    &&(!rock(j.block().getType())||tool(bag,j.block())!=null)))
                candidates.add(activeEarth);
            else activeEarth=null;
        }
        // Keep a travelling work target; otherwise inspect at most twelve
        // block jobs per probe. Rotate through inaccessible candidates.
        if(candidates.isEmpty()){
            work.sort(java.util.Comparator.comparingDouble(j->here.distanceSquared(j.block().getLocation())+(j.borrow()?35:j.fill()?5:0)));
            int size=work.size(),limit=Math.min(size,12);
            for(int i=0;i<limit;i++){
            Earth j=work.get(Math.floorMod(earthCursor+i,size));
            Block b=j.block();
            if(j.fill()){
                if(fill==null||!vacant(b)||!supportedFloor(b.getRelative(0,-1,0)))continue;
            }else if(!safeCut(b)||rock(b.getType())&&tool(bag,b)==null)continue;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1},{2,0},{-2,0},{0,2},{0,-2}})
                for(int h=-1;h<=2;h++){
                    Location stand=b.getLocation().add(d[0]+.5,h,d[1]+.5);
                    if(!nav.canStand(stand)||nav.timberDistance(here,stand)==Integer.MAX_VALUE||!nav.repairStandSafe(stand,b)||
                            !visible(stand.clone().add(0,1.62,0),b,j.fill()))continue;
                    double score=here.distanceSquared(stand)+(j.borrow()?35:j.fill()?5:0);
                    candidates.add(new EarthWork(j,stand,score));
                }
            }
            if(size>0)earthCursor=Math.floorMod(earthCursor+limit,size);
        }
        candidates.sort(java.util.Comparator.comparingDouble(EarthWork::score));
        for(EarthWork candidate:candidates){
            Earth j=candidate.job();Block b=j.block();
            if(here.distanceSquared(candidate.stand())>.12){
                if(nav.approachProject(body,candidate.stand())){activeEarth=candidate;state="walking to terrain work";nav.setWorkState(state);return true;}
                continue;
            }
            if(!visible(body.getEyeLocation(),b,j.fill())||j.borrow()&&!nav.gardenEditAllowed(b.getLocation())||!annexEarthMode&&!nav.pastureEditAllowed(b.getLocation()))continue;
            if(j.fill()?fill==null||!vacant(b)||!supportedFloor(b.getRelative(0,-1,0)):!safeCut(b))continue;
            BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+2,b.getZ()+1);
            if(body.getBoundingBox().overlaps(box))continue;
            boolean occupied=false;
            for(var e:w.getNearbyEntities(b.getLocation().add(.5,1,.5),1,2,1))
                if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){occupied=true;break;}
            if(occupied)continue;
            if(j.fill()){
                if(!bag.consumePlain(fill,1))continue;
                b.setType(fill,true);nav.gardenEdited(b);fills++;state=(annexEarthMode?"filled house terrain with ":"filled pen terrain with ")+fill.name();
            }else{
                Material m=b.getType(),tool=tool(bag,b);
                if(rock(m)&&tool==null)continue;
                var drops=new ArrayList<>(tool==null?b.getDrops():b.getDrops(bag.tool(tool)));
                if(j.borrow()&&drops.stream().noneMatch(s->soil(s.getType())||rock(s.getType())||s.getType()==Material.COBBLESTONE||s.getType()==Material.COBBLED_DEEPSLATE))continue;
                boolean ok=tool==null?(drops.isEmpty()||bag.addAll(drops)):bag.useToolAll(tool,drops);
                if(!ok)continue;
                b.setType(Material.AIR,true);nav.gardenEdited(b);cuts++;if(j.borrow())borrowed++;
                state=(annexEarthMode?"graded house terrain: ":"graded pen terrain: ")+m.name();
            }
            activeEarth=null;earthCursor=0;nextSurvey=0;body.swingMainHand();nav.penTerrainChanged();nextPlacement=System.currentTimeMillis()+900;nav.setWorkState(state);return true;
        }
        activeEarth=null;
        if(!annexEarthMode&&!jobs.isEmpty()){
            Earth nearest=jobs.stream().min(java.util.Comparator.comparingDouble(j->here.distanceSquared(j.block().getLocation()))).orElseThrow();
            Block b=nearest.block();
            earthBlocker=(nearest.fill()?"fill ":"cut ")+b.getType()+" at "+b.getX()+","+b.getY()+","+b.getZ();
            if(!nearest.fill()&&!safeCut(b))earthBlocker+="; unsafe cut";
            else if(nearest.fill()&&fill==null)earthBlocker+="; missing fill";
            else if(nearest.fill()&&!supportedFloor(b.getRelative(0,-1,0)))earthBlocker+="; lower support not ready";
            else earthBlocker+="; no reachable visible stand";
            if(penAccessBlocks<8&&here.distanceSquared(b.getLocation())<=144&&nav.penAccessSupport(body,b.getLocation())){
                penAccessBlocks++;state="engineering approach to pen earthwork";nav.setWorkState(state);return true;
            }
        }
        state=fill==null&&jobs.stream().anyMatch(Earth::fill)?"need soil or accessible borrow bank":"terrain work blocked or needs tools";
        retryAt=System.currentTimeMillis()+2000;return false;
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
                if(!loaded(stand)||!nav.canStand(stand)||!nav.repairStandSafe(stand,block)||nav.timberDistance(body.getLocation(),stand)==Integer.MAX_VALUE)continue;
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
        if(nav.fetchBoards(body,bag,boards+6)){state="fetching stored pen boards";return true;}
        if(nav.fetchSupply(body,bag,Material.STICK,sticks)){state="fetching stored pen sticks";return true;}
        state="gathering wood for pen";
        if(island.gather(body.getLocation(),nav,bag,woodwork))return true;
        retryAt=System.currentTimeMillis()+2000;return false;
    }
    // Same physical earthwork engine for the fixed rear extension. Return -1
    // when blocked, 0 when ready, 1 while actually preparing the foundation.
    int prepareAnnex(Mannequin body,WanderController nav,Backpack bag,Location home){
        if(!annexEarthMode){annexEarthMode=true;activeEarth=null;earthCursor=0;nextSurvey=0;}
        World w=home.getWorld();List<Earth> jobs=new ArrayList<>();
        int x=home.getBlockX(),y=home.getBlockY(),z=home.getBlockZ();
        for(int a=-1;a<=2;a++)for(int b=3;b<=5;b++){
            Location p=new Location(w,x+a+.5,y,z+b+.5);
            if(!loaded(p)||y-DEPTH-1<w.getMinHeight())return -1;
            Block feet=p.getBlock();
            boolean wall=a==-1||a==2||b==5;
            for(int h=2;h>=0;h--){
                Block block=feet.getRelative(0,h,0);Material m=block.getType();
                if(m.isAir()||((h==2||wall)&&IslandBuilder.shellMaterial(m)))continue;
                if(!cuttable(m))return -1;
                jobs.add(new Earth(block,false,false));
            }
            Block floor=feet.getRelative(0,-1,0);
            if(supportedFloor(floor))continue;
            if(floor.getType()==Material.FARMLAND&&feet.getType().isAir()&&stable(floor.getRelative(0,-1,0))){jobs.add(new Earth(floor,false,false));continue;}
            if(!vacant(floor))return -1;
            int depth=1;
            while(depth<=DEPTH&&vacant(feet.getRelative(0,-depth,0)))depth++;
            if(depth>DEPTH+1||!supportedFloor(feet.getRelative(0,-depth,0)))return -1;
            for(int h=depth-1;h>=1;h--)jobs.add(new Earth(feet.getRelative(0,-h,0),true,false));
        }
        if(jobs.isEmpty()){activeEarth=null;return 0;}
        if(System.currentTimeMillis()<Math.max(nextPlacement,retryAt))return -1;
        return earthwork(body,nav,bag,jobs,home)?1:-1;
    }
    private boolean soilFloor(Material m){return m==Material.DIRT||m==Material.GRASS_BLOCK||m==Material.COARSE_DIRT||m==Material.ROOTED_DIRT||m==Material.PODZOL;}
    private int pastureSoilWork(Mannequin body,WanderController nav,Backpack bag,Location home){
        World w=home.getWorld();Location here=body.getLocation();List<Location> needs=new ArrayList<>();
        for(int a=-1;a<=1;a++)for(int b=-1;b<=1;b++){
            Location q=plan.cell(w,a,b);if(!loaded(q))return -1;
            if(!soilFloor(q.getBlock().getRelative(0,-1,0).getType()))needs.add(q);
        }
        if(needs.isEmpty()){soilTarget=null;return 0;}
        if(System.currentTimeMillis()<nextSoil)return -1;
        nextSoil=System.currentTimeMillis()+800;
        if(bag.count(Material.DIRT)<=4){
            if(nav.fetchGroundDirt(body,bag,home)){state="fetching stored pasture soil";return 1;}
            List<Earth> supply=borrow(home,here,nav,bag).stream().filter(j->j.block().getType()==Material.DIRT||j.block().getType()==Material.GRASS_BLOCK).limit(12).toList();
            state="pasture needs dirt";
            return !supply.isEmpty()&&earthwork(body,nav,bag,supply,home)?1:-1;
        }
        needs.sort(java.util.Comparator.comparingDouble(here::distanceSquared));
        if(soilTarget!=null&&needs.remove(soilTarget))needs.addFirst(soilTarget);
        for(Location q:needs){
            Block floor=q.getBlock().getRelative(0,-1,0);
            if(!nav.pastureEditAllowed(floor.getLocation())||!nav.canStand(q)||!supportedFloor(floor)
                    ||!q.getBlock().getType().isAir()||!q.clone().add(0,1,0).getBlock().getType().isAir()
                    ||nav.timberDistance(here,q)==Integer.MAX_VALUE)continue;
            if(here.distanceSquared(q)>.12){
                if(nav.approachSupply(body,q)){soilTarget=q;nextSoil=System.currentTimeMillis()+100;state="walking to planned pasture soil";nav.setWorkState(state);return 1;}
                continue;
            }
            // The solid floor is replaced atomically by another solid block.
            // A body standing above it must not count as occupying the floor itself.
            BoundingBox area=new BoundingBox(floor.getX(),floor.getY(),floor.getZ(),floor.getX()+1,floor.getY()+1,floor.getZ()+1);
            boolean occupied=false;
            for(var entity:body.getNearbyEntities(3,3,3))if(entity instanceof LivingEntity&&entity.getBoundingBox().overlaps(area)){occupied=true;break;}
            if(occupied||!nav.mineBudgetAvailable()||!bag.craft(Map.of(Material.DIRT,1),new ItemStack(floor.getType(),1)))continue;
            floor.setType(Material.DIRT,false);nav.gardenEdited(floor);nav.countMineEdit();nav.penTerrainChanged();body.swingMainHand();pastureSoil++;soilTarget=null;state="prepared planned pasture soil";nav.setWorkState(state);return 1;
        }
        soilTarget=null;state="no reachable safe pasture soil cell";return -1;
    }
    private boolean unfenced(Plan p,Location home){
        if(p==null||placed>0)return false;World w=home.getWorld();
        for(int a=-2;a<=2;a++)for(int b=-2;b<=2;b++){
            Location q=p.cell(w,a,b);if(!loaded(q))return false;
            if(fence(q.getBlock().getType())||gate(q.getBlock().getType()))return false;
        }
        Location center=p.cell(w,0,0);
        for(var e:w.getNearbyEntities(center,3,3,3))if(e instanceof org.bukkit.entity.Animals)return false;
        return true;
    }
    private boolean reconsiderSite(Mannequin body,WanderController nav,Location home,List<Earth> jobs,long now){
        if(now<nextRelocation||siteChanges>=2)return false;
        if(!unfenced(plan,home)){earthBlocker="relocation requires loaded, empty, unfenced ground";return false;}
        if(!relocating){
            if(firstTerrainFailure==0)firstTerrainFailure=now;
            if(++terrainFailures<(jobs==null?3:12)||now-firstTerrainFailure<120000)return false;
            relocationLimit=jobs==null?Integer.MAX_VALUE:jobs.size();
            if(relocationLimit<=0)return false;
            relocating=true;siteCursor=0;bestSite=null;bestSiteScore=Double.POSITIVE_INFINITY;
            earthBlocker="checking alternative ground";
        }
        Plan replacement=select(home,body.getLocation(),nav);
        if(replacement!=null){
            List<Earth> verified=survey(replacement,home,false,nav);
            if(verified!=null&&verified.size()<relocationLimit&&verified.stream().noneMatch(j->!j.fill()&&wetCutNeighbor(j.block()))&&unfenced(plan,home)&&save(replacement)){
                rejectedSites.add(plan);plan=replacement;siteChanges++;activeEarth=null;earthCursor=0;nextSurvey=0;cachedEarth=null;
                relocating=false;terrainFailures=0;firstTerrainFailure=0;nextRelocation=now+180000;
                earthBlocker="none";state="selected easier pen site; old ground preserved";nav.penTerrainChanged();nav.setWorkState(state);return true;
            }
        }
        if(siteCursor==0){earthBlocker="no verified easier site";relocating=false;terrainFailures=0;firstTerrainFailure=0;nextRelocation=now+180000;return false;}
        state="surveying easier pen site; retaining old plan";retryAt=now+300;nav.setWorkState(state);return true;
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,IslandBuilder island,Woodwork woodwork,SurvivalNeeds needs,Location home){
        long now=System.currentTimeMillis();
        if(!readable||home==null||island==null||!body.getWorld().equals(home.getWorld())
                ||needs.food()<15||needs.health()<14||bag.foodReserve()<15
                ||now<retryAt)return false;
        World w=home.getWorld();
        if(w.getTime()>=13000&&w.getTime()<23000)return false;
        if(plan==null||!plan.matches(home)){
            if(body.getLocation().distanceSquared(home)>24*24)return false;
            Plan p=select(home,body.getLocation(),nav);
            if(p==null){state=siteCursor>0?"surveying possible pen sites":"no terraformable loaded site outside garden";retryAt=now+(siteCursor>0?300:10000);return false;}
            if(!save(p)){readable=false;return false;}
            plan=p;activeEarth=null;earthCursor=0;nextSurvey=0;
        }
        if(annexEarthMode){annexEarthMode=false;activeEarth=null;earthCursor=0;nextSurvey=0;}
        if(now<nextPlacement)return false;
        if(now>=nextSurvey){cachedEarth=survey(plan,home,true,nav);nextSurvey=now+1000;}
        List<Earth> earth=cachedEarth;
        if(earth==null){if(reconsiderSite(body,nav,home,null,now))return true;state="site obstructed, unsafe or unloaded";retryAt=now+5000;return false;}
        if(!earth.isEmpty()){
            // A missing material or tool is a dependency, not a reason to
            // wander around a blocked construction site.
            if(now>=nextPenSupply){
                nextPenSupply=now+1000;
                if(fillMaterial(bag)==null&&earth.stream().anyMatch(Earth::fill)){
                    if(nav.fetchGroundDirt(body,bag,home)||nav.fetchSupply(body,bag,Material.COBBLED_DEEPSLATE,16)||nav.fetchSupply(body,bag,Material.COBBLESTONE,16)){
                        state="fetching foundation materials";return true;
                    }
                }
                if(CraftingBrain.bestTool(bag,"PICKAXE")==null&&earth.stream().anyMatch(j->!j.fill()&&rock(j.block().getType()))){
                    if(nav.restoreStoredTool(body,bag,Material.STONE_PICKAXE,false)>0){state="fetching foundation pickaxe";return true;}
                }
            }
            if(relocating&&reconsiderSite(body,nav,home,earth,now))return true;
            int before=cuts+fills;
            if(earthwork(body,nav,bag,earth,home)){
                if(cuts+fills>before){terrainFailures=0;firstTerrainFailure=0;earthBlocker="none";}
                return true;
            }
            return reconsiderSite(body,nav,home,earth,now);
        }
        relocating=false;terrainFailures=0;firstTerrainFailure=0;earthBlocker="none";
        activeEarth=null;
        if(!suitable(plan,home,nav,true)){
            state="waiting for safe footing";retryAt=now+5000;return false;
        }
        if(completedCenter(home)==null){int soil=pastureSoilWork(body,nav,bag,home);if(soil!=0)return soil>0;}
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
                if(nav.approachProject(body,job.stand())){state="walking to pen";nav.setWorkState(state);return true;}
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
            body.swingMainHand();placed++;nextSurvey=0;nextPlacement=now+700;
            state="building livestock pen: "+item.name();nav.setWorkState(state);return true;
        }
        state="no accessible pen work position";retryAt=now+3000;return false;
    }
    // The survey and persistence validator must accept the same sites.
    private static boolean validSavedSite(Plan p){
        return validOffset((long)p.x-p.hx,(long)p.y-p.hy,(long)p.z-p.hz);
    }
    static boolean validOffset(long dx,long dy,long dz){
        if(dy < -3||dy > 3)return false;
        for(int[] offset:SITES)if(dx==offset[0]&&dz==offset[1])return true;
        return false;
    }
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            if(y.getInt("format",-1)!=1)throw new IllegalArgumentException("bad pen format");
            for(String k:new String[]{"hx","hy","hz","x","y","z"})if(!y.isInt(k))throw new IllegalArgumentException("missing "+k);
            Plan p=new Plan(UUID.fromString(y.getString("world")),y.getInt("hx"),y.getInt("hy"),y.getInt("hz"),y.getInt("x"),y.getInt("y"),y.getInt("z"));
            if(!validSavedSite(p))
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
