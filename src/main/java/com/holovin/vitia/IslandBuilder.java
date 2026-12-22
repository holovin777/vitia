package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Independent settlement. Construction fills empty blocks only.
 * A 4x4 wooden shelter has a 2x2 interior, two-high doorway and flat roof.
 */
final class IslandBuilder {
    private static final int TOTAL = 38;
    private static final Material[] LOGS = {
        Material.OAK_LOG, Material.SPRUCE_LOG, Material.BIRCH_LOG, Material.JUNGLE_LOG,
        Material.ACACIA_LOG, Material.DARK_OAK_LOG, Material.MANGROVE_LOG,
        Material.CHERRY_LOG, Material.PALE_OAK_LOG
    };
    private static final Material[] PLANKS = {
        Material.OAK_PLANKS, Material.SPRUCE_PLANKS, Material.BIRCH_PLANKS, Material.JUNGLE_PLANKS,
        Material.ACACIA_PLANKS, Material.DARK_OAK_PLANKS, Material.MANGROVE_PLANKS,
        Material.CHERRY_PLANKS, Material.PALE_OAK_PLANKS
    };
    private Location site;
    private int cooldown;
    private int built;
    private String inspectionIssue="not inspected", roomIssue="not checked";
    private record RoomCell(int x,int z){}
    private record Room(java.util.Set<RoomCell> cells,Location door){}
    private Room room;
    private boolean adaptedRoom;
    private boolean defensiveMode;
    private long nextFortify;
    private int fortifiedBlocks;
    private boolean fortifyNeedsStone;
    boolean fortifyNeedsStone(){return defensiveMode&&fortifyNeedsStone;}
    void defensiveMode(boolean active){defensiveMode=active;}
    String fortificationDescription(){return "Defensive construction: "+(defensiveMode?"active":"standby")+" | Reinforced shell blocks: "+fortifiedBlocks;}
    private static final int[][] ROOM_SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private static boolean roomSolid(Block b){
        return b.getType().isOccluding()&&!b.getType().hasGravity()&&!b.isLiquid()&&b.getType()!=Material.MAGMA_BLOCK
                ||b.getType()==Material.GLASS||b.getType().name().endsWith("_STAINED_GLASS");
    }
    private static boolean roomFloor(Block b){
        if(!b.getType().isOccluding()||b.getType()==Material.MAGMA_BLOCK||b.isLiquid())return false;
        // A natural sand floor is valid if the gravity block has real support.
        if(!b.getType().hasGravity())return true;
        for(int n=1;n<12&&b.getY()-n>=b.getWorld().getMinHeight();n++){
            Block under=b.getRelative(0,-n,0);
            if(!under.getType().isOccluding()||under.getType()==Material.MAGMA_BLOCK)return false;
            if(!under.getType().hasGravity())return true;
        }
        return false;
    }
    private static boolean roomAir(Block b){
        return b.getType().isAir()||b.getType()==Material.TORCH||b.getType()==Material.WALL_TORCH
                ||b.getType()==Material.SOUL_TORCH||b.getType()==Material.SOUL_WALL_TORCH;
    }
    private static boolean roomFurniture(Block b){
        if(b.getType().name().endsWith("_BED"))return true;
        return switch(b.getType()){
            case CRAFTING_TABLE,CHEST,TRAPPED_CHEST,BARREL,FURNACE,BLAST_FURNACE,SMOKER->true;
            default->false;
        };
    }
    private static boolean pairedDoor(Block low,Block high){
        return validDoor(low,0)&&validDoor(high,1)&&low.getType()==high.getType()
                &&((Door)low.getBlockData()).getFacing()==((Door)high.getBlockData()).getFacing()
                &&((Door)low.getBlockData()).getHinge()==((Door)high.getBlockData()).getHinge();
    }
    private Room rejectRoom(String reason){roomIssue=reason;return null;}
    // Recognize a small actual enclosure around the original work cell.
    // Roof and floor must be full blocks. Furniture is allowed inside; a
    // separate walking flood verifies access to the one managed door.
    private Room inspectRoom(){return inspectRoom(false);}
    // A read-only simulation of removing exactly the two planned passage blocks.
    // Never use the simulated room as proof of actual shelter safety.
    private Room inspectRoom(boolean plannedPassage){return inspectRoom(plannedPassage,null);}
    private Room inspectRoom(boolean plannedPassage,RoomCell remodelOpening){
        if(site==null)return rejectRoom("no home");
        World w=site.getWorld();int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        if(y<=w.getMinHeight()||y+2>=w.getMaxHeight()||!loaded(w,x-7,z-7,x+7,z+9))return rejectRoom("room area not loaded");
        RoomCell start=new RoomCell(x,z);
        if(!roomAir(w.getBlockAt(x,y,z))||!roomAir(w.getBlockAt(x,y+1,z)))return rejectRoom("home work cell obstructed");
        java.util.Set<RoomCell> seen=new java.util.HashSet<>(),walkable=new java.util.HashSet<>();
        java.util.ArrayDeque<RoomCell> queue=new java.util.ArrayDeque<>();
        java.util.Map<RoomCell,Location> entrances=new java.util.HashMap<>();
        seen.add(start);queue.add(start);
        Location entrance=null;
        while(!queue.isEmpty()){
            RoomCell p=queue.removeFirst();
            if(Math.abs(p.x-x)>6||p.z<z-6||p.z>z+8||seen.size()>96)return rejectRoom("room open beyond survey");
            Block low=w.getBlockAt(p.x,y,p.z),high=w.getBlockAt(p.x,y+1,p.z);
            if(!roomFloor(w.getBlockAt(p.x,y-1,p.z)))return rejectRoom("floor gap at "+p.x+","+(y-1)+","+p.z);
            if(!roomSolid(w.getBlockAt(p.x,y+2,p.z)))return rejectRoom("roof gap at "+p.x+","+(y+2)+","+p.z);
            if(p.equals(remodelOpening)||plannedPassage&&p.x==x&&p.z==z+2||roomAir(low)&&roomAir(high))walkable.add(p);
            else if(!(roomFurniture(low)&&roomAir(high)))return rejectRoom("interior obstruction at "+p.x+","+y+","+p.z);
            for(int[] d:ROOM_SIDES){
                RoomCell q=new RoomCell(p.x+d[0],p.z+d[1]);
                Block a=w.getBlockAt(q.x,y,q.z),b=w.getBlockAt(q.x,y+1,q.z);
                if(pairedDoor(a,b)){
                    Location doorPos=new Location(w,q.x+.5,y,q.z+.5);
                    if(entrance!=null&&!entrance.equals(doorPos))return rejectRoom("multiple doors; use original plan");
                    if(!roomFloor(w.getBlockAt(q.x,y-1,q.z))||!roomSolid(w.getBlockAt(q.x,y+2,q.z)))return rejectRoom("door foundation or lintel missing");
                    entrance=doorPos;entrances.put(p,doorPos);continue;
                }
                if(!q.equals(remodelOpening)&&!(plannedPassage&&q.x==x&&q.z==z+2)&&roomSolid(a)&&roomSolid(b))continue;
                if(seen.add(q))queue.addLast(q);
            }
        }
        if(entrance==null)return rejectRoom("no complete wooden door");
        java.util.Set<RoomCell> reachable=new java.util.HashSet<>();queue.add(start);reachable.add(start);
        boolean access=false;
        while(!queue.isEmpty()){
            RoomCell p=queue.removeFirst();
            if(entrances.containsKey(p))access=true;
            for(int[] d:ROOM_SIDES){RoomCell q=new RoomCell(p.x+d[0],p.z+d[1]);if(walkable.contains(q)&&reachable.add(q))queue.addLast(q);}
        }
        if(!access)return rejectRoom("door inaccessible from home work cell");
        roomIssue="enclosed room; "+seen.size()+" interior cells";
        return new Room(java.util.Set.copyOf(seen),entrance);
    }
    private boolean complete;
    private int inspectionClock, upgradeRetry, glassWork;
    private int floors, windows;
    private boolean lit, workbench, chest, door;
    private long nextExpansion,nextExpansionEdit;
    private int annexBlocks,passagesCompleted;
    private long nextPassageRetry;
    private String passageState="not started";
    private static final int ANNEX_TOTAL=28;
    private String expansionState="waiting for space demand";
    private int charcoalWork;
    private Location sandTarget;
    private long nextRepairSupplySearch;
    private boolean repairGather;
    private String repairSupplyState="idle";
    String repairSupplyDescription(){return "Repair supplies: "+repairSupplyState+(sandTarget==null?"":" | Target: "+sandTarget.getBlockX()+","+sandTarget.getBlockY()+","+sandTarget.getBlockZ());}
    private String renovation = "waiting for shelter";
    private String state = "searching for a home";

    IslandBuilder(Location site) { this.site = site == null ? null : site.clone(); }
    boolean complete() { return complete; }
    boolean installedWorkbench(){
        if(site==null)return false;
        World w=site.getWorld();int x=site.getBlockX()+1,y=site.getBlockY(),z=site.getBlockZ();
        return w.isChunkLoaded(x>>4,z>>4)&&w.getBlockAt(x,y,z).getType()==Material.CRAFTING_TABLE;
    }
    boolean installWorkbench(Mannequin body,WanderController nav,Backpack bag){
        if(!complete||site==null||installedWorkbench()||!bag.has(Material.CRAFTING_TABLE))return false;
        if(!nav.canStand(site))return false;
        if(body.getLocation().distanceSquared(site)>.12){
            if(nav.approach(body,site)){nav.setWorkState("returning to install workbench");return true;}
            return false;
        }
        return placeFurnishing(body,nav,bag,Material.CRAFTING_TABLE,1,0);
    }
    boolean installStorage(Mannequin body,WanderController nav,Backpack bag){
        return complete&&site!=null&&adaptedFurnishingSlot(1,1)&&bag.has(Material.CHEST)&&placeFurnishing(body,nav,bag,Material.CHEST,1,1);
    }
    Location site() { return site == null ? null : site.clone(); }

    String describe() {
        String coordinates = site == null ? "not chosen" :
                site.getBlockX() + "," + site.getBlockY() + "," + site.getBlockZ();
        return "Island: " + state + " | House: " + coordinates + " | " + built + "/" + TOTAL
                + " | Living cells: "+(room==null?0:room.cells.size())+" | Resize: "+resizeState+" | Resize blocks/reclaimed/completed: "+resizeBuilt+"/"+resizeReclaimed+"/"+resizeCompleted
                + " | Floor: " + floors + "/4 | Windows: " + windows + "/2"
                + " | Light: " + lit + " | Workbench: " + workbench + " | Chest: " + chest + " | Door: " + door + " | " + renovation + " | Annex: "+annexBlocks+"/"+ANNEX_TOTAL+" | "+expansionState+" | Passage: "+passageState+" | Passages completed: "+passagesCompleted+" | Inspection: "+inspectionIssue+" | Safety: "+roomIssue+" | Adapted: "+adaptedRoom+" | Upper floor: "+upperState+" | Upper blocks: "+upperPlaced+" | Upper supply withdrawals: "+upperSupplyWithdrawals+" | Upper doorway cleared: "+upperAccessCleared+" | Upper scaffold requests/blocks: "+upperScaffoldRequests+"/"+upperScaffoldBlocks;
    }

    boolean tick(Mannequin body, WanderController wander, Backpack bag,
                 Woodwork woodwork, Predicate<Location> saveSite) {
        if (complete) return false;
        if (cooldown > 0) { cooldown--; return false; }
        Location here = body.getLocation();
        if (site == null) {
            Location candidate = chooseSite(here, wander);
            cooldown = 20;
            if (candidate == null || !saveSite.test(candidate)) {
                state = "searching for a home";
                return false;
            }
            site = candidate;
            state = "home site chosen";
        }
        // Return as soon as we have building materials, even if the site is far away.
        if (!loaded(site.getWorld(), site.getBlockX() - 2, site.getBlockZ() - 2,
                site.getBlockX() + 3, site.getBlockZ() + 3)) {
            if (plankCount(bag) == 0) {
                cooldown = 20;
                return gather(here, wander, bag, woodwork);
            }
            state = "returning to home area";
            if (wander.approach(body, site)) { wander.setWorkState(state); return true; }
            cooldown = 20;
            return false;
        }
        List<Block> missing = new ArrayList<>();
        if (!inspect(missing)) {
            complete = false;
            state = "site obstructed; no existing blocks will be replaced";
            cooldown = 30;
            return false;
        }
        built = TOTAL - missing.size();
        if (missing.isEmpty()) {
            complete = true;
            state = "shelter complete";
            cooldown = 30;
            return false;
        }
        complete = false;
        // Build incrementally. The permanent open doorway permits further resource trips.
        if (plankCount(bag) == 0) {
            cooldown = 20;
            return gather(here, wander, bag, woodwork);
        }
        // Keep the full tree job; building supplies no longer discard unfinished logs.
        // Keep the doorway open; from this interior position all planned blocks are in reach.
        if (here.distanceSquared(site) > 0.12) {
            state = "walking to build site";
            if (wander.approach(body, site)) { wander.setWorkState(state); return true; }
            cooldown = 20;
            return false;
        }
        Block block = missing.getFirst();
        BoundingBox box = new BoundingBox(block.getX(), block.getY(), block.getZ(),
                block.getX() + 1, block.getY() + 1, block.getZ() + 1);
        for (var entity : body.getNearbyEntities(5, 5, 5)) {
            if (entity instanceof LivingEntity && entity.getBoundingBox().overlaps(box)) {
                state = "waiting for clear building space";
                // Hold position until the obstruction leaves.
                wander.setWorkState(state);
                return true;
            }
        }
        if (body.getBoundingBox().overlaps(box) || !block.getType().isAir()) return true;
        for (Material plank : PLANKS) {
            if (bag.count(plank) == 0) continue;
            if (bag.consumePlain(plank, 1)) {
                block.setType(plank, false);
                built++;
                state = built == TOTAL ? "shelter complete" : "building shelter";
                complete = built == TOTAL;
                wander.setWorkState(state);
            } else {
                state = "backpack unavailable";
            }
            break;
        }
        // Place at most one block per 10 controller steps; hold position between placements.
        cooldown = 9;
        return true;
    }

    // Called during the cooldown so the body does not wander out of a partly built shelter.
    boolean holding() {
        return !complete && site != null &&
                (state.equals("building shelter") || state.equals("waiting for clear building space"));
    }

    boolean gather(Location here, WanderController wander, Backpack bag, Woodwork woodwork) {
        if(!complete)state = "gathering building materials";
        for (int i=0; i<LOGS.length; i++) {
            if (bag.count(LOGS[i])>0 && bag.craft(Map.of(LOGS[i],1),new ItemStack(PLANKS[i],4))) {
                if(!complete)state = "crafted building planks";
                wander.setWorkState("crafted building planks");
                return true;
            }
        }
        if (woodwork.count()==0) {
            Block tree=findTree(here,wander,woodwork);
            if ((tree!=null && woodwork.mark(tree,wander)) || wander.queueRememberedWood(here,woodwork)) { if(!complete)state = "wood source queued"; }
            else if(!complete)state = "no nearby accessible logs; exploring";
        } else if(!complete)state = "waiting for queued woodwork";
        return false;
    }

    static int plankCount(Backpack bag) {
        int count = 0;
        for (Material plank : PLANKS) count += bag.count(plank);
        return count;
    }

    private static boolean plank(Material m) {
        for (Material p : PLANKS) if (p == m) return true;
        return false;
    }

    private static boolean floor(Material m) {
        if (shellMaterial(m)) return true;
        return switch (m.name()) {
            case "GRASS_BLOCK", "DIRT", "COARSE_DIRT", "PODZOL", "SAND", "RED_SAND",
                 "STONE", "ANDESITE", "GRANITE", "DIORITE", "GRAVEL", "MOSS_BLOCK", "COBBLESTONE", "COBBLED_DEEPSLATE", "DEEPSLATE", "TUFF", "SANDSTONE", "RED_SANDSTONE", "ROOTED_DIRT" -> true;
            default -> false;
        };
    }

    private static boolean loaded(World w, int x1, int z1, int x2, int z2) {
        for (int x = x1 >> 4; x <= x2 >> 4; x++)
            for (int z = z1 >> 4; z <= z2 >> 4; z++)
                if (!w.isChunkLoaded(x, z)) return false;
        return true;
    }

    private static Location chooseSite(Location here, WanderController wander) {
        World w = here.getWorld();
        int y = here.getBlockY();
        if (y <= w.getMinHeight() || y + 2 >= w.getMaxHeight()) return null;
        // Choose among nearby clear plots, preferring a site slightly away from the arrival point.
        for (int radius = 3; radius <= 6; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    int x = here.getBlockX() + dx, z = here.getBlockZ() + dz;
                    Location candidate = new Location(w, x + 0.5, y, z + 0.5);
                    if (!wander.contains(candidate) || !loaded(w, x - 2, z - 2, x + 3, z + 3)) continue;
                    boolean clear = true;
                    for (int a = -2; a <= 3 && clear; a++)
                        for (int b = -2; b <= 3 && clear; b++) {
                            Location cell = new Location(w, x + a + 0.5, y, z + b + 0.5);
                            if (!wander.contains(cell) || !w.getWorldBorder().isInside(cell)
                                    || !floor(w.getBlockAt(x+a,y-1,z+b).getType())) { clear = false; break; }
                            for (int h = 0; h <= 2; h++)
                                if (!w.getBlockAt(x+a,y+h,z+b).getType().isAir()) { clear = false; break; }
                        }
                    if (!clear) continue;
                    // A straight, safe approach at this stage avoids selecting an isolated plot.
                    double distance = here.distance(candidate);
                    int steps = Math.max(1, (int) Math.ceil(distance / 0.25));
                    for (int i = 1; i <= steps; i++) {
                        Location step = here.clone().add(candidate.toVector().subtract(here.toVector()).multiply((double)i / steps));
                        if (!wander.canStand(step)) { clear = false; break; }
                    }
                    if (clear) return candidate;
                }
            }
        }
        return null;
    }

    static boolean shellMaterial(Material m){
        return plank(m)||switch(m){
            case COBBLESTONE,COBBLED_DEEPSLATE,STONE,ANDESITE,DIORITE,GRANITE,DEEPSLATE,TUFF,SANDSTONE,RED_SANDSTONE,STONE_BRICKS,BRICKS->true;
            default->false;
        };
    }
    private boolean inspect(List<Block> missing) {
        World w=site.getWorld();int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        if(y<=w.getMinHeight()||y+2>=w.getMaxHeight()||!loaded(w,x-1,z-1,x+2,z+2))return false;
        int valid=0;String issue=null;
        for(int a=-1;a<=2;a++)for(int b=-1;b<=2;b++){
            Block foundation=w.getBlockAt(x+a,y-1,z+b);
            if(!floor(foundation.getType())&& !shellMaterial(foundation.getType())&&issue==null)
                issue="foundation "+foundation.getType()+" at "+foundation.getX()+","+foundation.getY()+","+foundation.getZ();
            for(int h=0;h<=2;h++){
                Block block=w.getBlockAt(x+a,y+h,z+b);
                boolean wall=a==-1||a==2||b==-1||b==2,doorway=a==0&&b==-1;
                boolean annexPassage=a==0&&b==2&&h<2&&annexBlocks>0&&block.getType().isAir();
                boolean planned=h==2||wall&&!doorway&&!annexPassage;
                Material m=block.getType();
                if(annexPassage)valid++;
                if(planned){
                    if(m.isAir())missing.add(block);
                    else if(shellMaterial(m)||(wall&&!doorway&&h==1&&windowGlass(m)))valid++;
                    else if(issue==null)issue="shell obstruction "+m+" at "+block.getX()+","+block.getY()+","+block.getZ();
                }else if(!m.isAir()&&!furnishing(a,b,h,m)&&!(doorway&&h<2&&validDoor(block,h))&&issue==null)
                    issue="interior obstruction "+m+" at "+block.getX()+","+block.getY()+","+block.getZ();
            }
        }
        // Count actual blocks even when a different cell is obstructed.
        built=valid;inspectionIssue=issue==null?"missing shell blocks="+missing.size():issue;
        return issue==null;
    }
    String repairBlocker(){return inspectionIssue+" | "+roomIssue;}
    List<Block> missingShell(){
        // A verified functional room supersedes the original blueprint.
        if(adaptedRoom&&room!=null)return new ArrayList<>();
        List<Block> missing=new ArrayList<>();
        if(site!=null)inspect(missing);
        return missing;
    }

    // Windows are restricted to two known wall cells, preserving the doorway.
    private static boolean windowGlass(Material m){return m==Material.GLASS||m.name().endsWith("_STAINED_GLASS");}
    private static boolean window(int a,int b,int h) {
        return h==1 && ((a==-1 && b==0) || (a==2 && b==1));
    }

    // Keep the doorway (0,-1), central work/rest cell (0,0) and rear
    // walkway (0,1) clear at body height. A torch is passable.
    private static boolean furnishing(int a,int b,int h,Material m){
        return h==0 && ((m.name().endsWith("_BED")&&!(a==0&&b==0)&&a>=0&&a<=1&&b>=0&&b<=1)|| (a==0&&b==1&&m==Material.TORCH)
                || (a==1&&b==0&&m==Material.CRAFTING_TABLE)
                || (a==1&&b==1&&m==Material.CHEST));
    }

    /** Inspect loaded shelter periodically, including after a restart. No chunk generation. */
    void refresh() {
        if(upgradeRetry>0)upgradeRetry--;
        if(site==null || inspectionClock++%50!=0)return;
        World w=site.getWorld();int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        if(y<=w.getMinHeight()||y+2>=w.getMaxHeight()||!loaded(w,x-2,z-2,x+3,z+3))return;
        annexBlocks=countAnnex();
        List<Block> missing=new ArrayList<>();
        boolean wasComplete=complete;
        boolean compatible=inspect(missing);
        room=inspectRoom();
        if(room!=null&&annexBlocks==ANNEX_TOTAL&&passageLoaded()&&site.clone().add(0,0,2).getBlock().getType().isAir()&&site.clone().add(0,1,2).getBlock().getType().isAir())passageState="complete";
        adaptedRoom=room!=null&&(!compatible||!missing.isEmpty());
        complete=compatible&&missing.isEmpty()||room!=null;
        if(adaptedRoom)renovation="functional shelter accepted";
        else if(!compatible)renovation="shelter obstructed; "+inspectionIssue;
        if(wasComplete&&!complete){
            state="damage detected; repairing shelter";cooldown=0;
        }else if(complete)state="shelter complete";
        floors=0;windows=0;
        for(int a=0;a<2;a++)for(int c=0;c<2;c++)
            if(shellMaterial(w.getBlockAt(x+a,y-1,z+c).getType()))floors++;
        java.util.Set<Block> actualGlass=new java.util.HashSet<>();
        if(room!=null){
            for(RoomCell cell:room.cells)for(int[] d:ROOM_SIDES){
                int xx=cell.x+d[0],zz=cell.z+d[1];
                if(!room.cells.contains(new RoomCell(xx,zz))&&w.isChunkLoaded(xx>>4,zz>>4)){
                    Block b=w.getBlockAt(xx,y+1,zz);if(windowGlass(b.getType()))actualGlass.add(b);
                }
            }
        }else for(int a=-1;a<=2;a++)for(int b=-1;b<=2;b++){
            if((a==-1||a==2||b==-1||b==2)&&!(a==0&&b==-1)){
                Block glass=w.getBlockAt(x+a,y+1,z+b);if(windowGlass(glass.getType()))actualGlass.add(glass);
            }
        }
        windows=actualGlass.size();
        door=room!=null||validDoor(w.getBlockAt(x,y,z-1),0) && validDoor(w.getBlockAt(x,y+1,z-1),1)
                && w.getBlockAt(x,y,z-1).getType()==w.getBlockAt(x,y+1,z-1).getType();
        lit=w.getBlockAt(x,y,z+1).getType()==Material.TORCH;
        workbench=w.getBlockAt(x+1,y,z).getType()==Material.CRAFTING_TABLE;
        chest=w.getBlockAt(x+1,y,z+1).getType()==Material.CHEST;
        if(complete&&floors==4&&windows>=2&&lit&&workbench&&chest&&door)renovation="upgrades complete";
    }

    void damageDetected(){inspectionClock=0;cooldown=0;upgradeRetry=0;}
    boolean needsDoor(){return complete&&site!=null&&!door;}
    boolean annexReserved(Location p){
        if(site==null||!site.getWorld().equals(p.getWorld()))return false;
        int a=p.getBlockX()-site.getBlockX(),b=p.getBlockZ()-site.getBlockZ();
        return a>=-1&&a<=2&&b>=3&&b<=5;
    }
    boolean inside(Location p){
        if(site==null||!site.getWorld().equals(p.getWorld())||p.getBlockY()!=site.getBlockY())return false;
        if(room!=null)return room.cells.contains(new RoomCell(p.getBlockX(),p.getBlockZ()));
        int a=p.getBlockX()-site.getBlockX(),b=p.getBlockZ()-site.getBlockZ();
        return a>=0&&a<=1&&(b>=0&&b<=1||annexBlocks==ANNEX_TOTAL&&b>=2&&b<=4);
    }
    boolean defensiveTerritory(Location p){
        if(site==null||!site.getWorld().equals(p.getWorld())||p.getBlockY()<site.getBlockY()-1||p.getBlockY()>site.getBlockY()+5)return false;
        int a=p.getBlockX()-site.getBlockX(),b=p.getBlockZ()-site.getBlockZ();
        Location base=p.clone();base.setY(site.getBlockY());
        return inside(base)||a>=-1&&a<=2&&b>=-1&&b<=(annexBlocks==ANNEX_TOTAL?5:2);
    }
    boolean safeBedPair(Location a,Location b){
        if(room==null||!inside(a)||!inside(b)||!a.getBlock().getType().isAir()||!b.getBlock().getType().isAir())return false;
        RoomCell start=new RoomCell(site.getBlockX(),site.getBlockZ()),first=new RoomCell(a.getBlockX(),a.getBlockZ()),second=new RoomCell(b.getBlockX(),b.getBlockZ());
        if(start.equals(first)||start.equals(second))return false;
        World w=site.getWorld();int y=site.getBlockY();
        java.util.Set<RoomCell> reached=new java.util.HashSet<>();java.util.ArrayDeque<RoomCell> queue=new java.util.ArrayDeque<>();reached.add(start);queue.add(start);
        while(!queue.isEmpty()){
            RoomCell c=queue.removeFirst();
            if(Math.abs(c.x-room.door.getBlockX())+Math.abs(c.z-room.door.getBlockZ())==1)return true;
            for(int[] d:ROOM_SIDES){RoomCell q=new RoomCell(c.x+d[0],c.z+d[1]);
                if(q.equals(first)||q.equals(second)||!room.cells.contains(q)||!roomAir(w.getBlockAt(q.x,y,q.z))||!roomAir(w.getBlockAt(q.x,y+1,q.z)))continue;
                if(reached.add(q))queue.add(q);
            }
        }
        return false;
    }
    boolean secureShelter(){
        room=inspectRoom();
        if(room!=null){
            List<Block> missing=new ArrayList<>();
            adaptedRoom=!inspect(missing)||!missing.isEmpty();
            complete=true;door=true;
        }
        return room!=null;
    }
    boolean secureInterior(Location p){
        return secureShelter()&&inside(p)&&!((Door)doorway().getBlock().getBlockData()).isOpen()
                &&!((Door)doorway().getBlock().getRelative(0,1,0).getBlockData()).isOpen();
    }
    boolean preserveRoomOpening(Block block){
        if(site!=null&&site.getWorld().equals(block.getWorld())&&block.getX()==site.getBlockX()&&block.getZ()==site.getBlockZ()+2
                &&block.getY()>=site.getBlockY()&&block.getY()<=site.getBlockY()+1&&block.getType().isAir()&&halfOpenPassage()&&verifiedPassage())return true;
        if(!adaptedRoom||room==null||site==null||!site.getWorld().equals(block.getWorld())
                ||block.getY()<site.getBlockY()||block.getY()>site.getBlockY()+1)return false;
        if(room.cells.contains(new RoomCell(block.getX(),block.getZ())))return true;
        // Do not fill the newly accepted entrance or the adjacent access cell.
        Location d=room.door;
        return Math.abs(block.getX()-d.getBlockX())+Math.abs(block.getZ()-d.getBlockZ())<=1;
    }
    private static boolean annexWall(int a,int b){return a==-1||a==2||b==5;}
    private int countAnnex(){
        if(site==null)return 0;
        World w=site.getWorld();int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        if(!loaded(w,x-1,z+3,x+2,z+5))return 0;
        int n=0;
        for(int a=-1;a<=2;a++)for(int b=3;b<=5;b++)for(int h=0;h<=2;h++)
            if((h==2||annexWall(a,b))&&(shellMaterial(w.getBlockAt(x+a,y+h,z+b).getType())||h==1&&annexWall(a,b)&&windowGlass(w.getBlockAt(x+a,y+h,z+b).getType())))n++;
        return n;
    }
    // Recover a half-open planned doorway from actual blocks, including
    // after a restart. No journal or old in-memory completion flag required.
    private boolean halfOpenPassage(){
        if(!passageLoaded()||countAnnex()!=ANNEX_TOTAL)return false;
        Block a=site.clone().add(0,0,2).getBlock(),b=a.getRelative(0,1,0);
        return a.getType().isAir()&&shellMaterial(b.getType())||b.getType().isAir()&&shellMaterial(a.getType());
    }
    private boolean passageLoaded(){
        return site!=null&&loaded(site.getWorld(),site.getBlockX()-1,site.getBlockZ()+2,site.getBlockX()+2,site.getBlockZ()+5);
    }
    private boolean verifiedPassage(){
        if(!passageLoaded()||countAnnex()!=ANNEX_TOTAL)return false;
        Block a=site.clone().add(0,0,2).getBlock(),b=a.getRelative(0,1,0);
        if(!(a.getType().isAir()||shellMaterial(a.getType()))||!(b.getType().isAir()||shellMaterial(b.getType())))return false;
        String actualIssue=roomIssue;
        Room proposed=inspectRoom(true);
        String simulatedIssue=roomIssue;roomIssue=actualIssue;
        if(proposed==null||!proposed.door.equals(site.clone().add(0,0,-1))){
            passageState="unsafe planned passage: "+simulatedIssue;return false;
        }
        // Confirm both rooms and connecting cell belong to the enclosed room.
        for(int dx=0;dx<=1;dx++)for(int dz=3;dz<=4;dz++)
            if(!proposed.cells.contains(new RoomCell(site.getBlockX()+dx,site.getBlockZ()+dz)))return false;
        return proposed.cells.contains(new RoomCell(site.getBlockX(),site.getBlockZ()+2));
    }
    boolean pendingPassageRecovery(){return halfOpenPassage()&&verifiedPassage();}
    boolean finishPassage(Mannequin body,WanderController nav,Backpack bag){
        if(site==null||!body.getWorld().equals(site.getWorld())||!verifiedPassage())return false;
        Block lower=site.clone().add(0,0,2).getBlock(),upper=lower.getRelative(0,1,0);
        if(lower.getType().isAir()&&upper.getType().isAir()){passageState="complete";return false;}
        long now=System.currentTimeMillis();
        if(now<nextPassageRetry||now<nextExpansionEdit)return false;
        Block target=upper.getType().isAir()?lower:upper;
        if(!annexPlace(body,nav,bag,target,true,false)){
            passageState="waiting for reachable passage stand, tool or free slot";nextPassageRetry=now+1200;return false;
        }
        if(lower.getType().isAir()&&upper.getType().isAir()){
            nav.gardenEdited(lower);nav.gardenEdited(upper);
            passagesCompleted++;passageState="complete";expansionState="annex complete";
            secureShelter();
        }else passageState="finishing planned internal passage";
        return true;
    }
    boolean wantsExpansion(Backpack bag){return System.currentTimeMillis()>=Math.max(nextExpansion,nextExpansionEdit)&&expansionPending(bag);}
    boolean expansionPending(Backpack bag){
        return legacyExpansionPending(bag)||resizeNeeded(bag);
    }
    private boolean legacyExpansionPending(Backpack bag){
        if(!complete||site==null||!door)return false;
        if(adaptedRoom){
            if(room==null||!room.door.equals(site.clone().add(0,0,-1)))return false;
            for(RoomCell cell:room.cells)if(cell.x<site.getBlockX()||cell.x>site.getBlockX()+1
                    ||cell.z<site.getBlockZ()||cell.z>site.getBlockZ()+4)return false;
            World w=site.getWorld();int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
            if(!loaded(w,x-1,z+2,x+2,z+5))return false;
            for(int h=0;h<2;h++)if(!shellMaterial(w.getBlockAt(x,y+h,z+2).getType())
                    &&!(annexBlocks==ANNEX_TOTAL&&w.getBlockAt(x,y+h,z+2).getType().isAir()))return false;
        }
        if(annexBlocks==ANNEX_TOTAL&&loaded(site.getWorld(),site.getBlockX(),site.getBlockZ()+2,site.getBlockX(),site.getBlockZ()+2)
                &&site.clone().add(0,0,2).getBlock().getType().isAir()&&site.clone().add(0,1,2).getBlock().getType().isAir())return false;
        // The original 2x2 room loses half its floor to furniture; expand when
        // equipped, crowded, or already under construction.
        return annexBlocks>0||workbench&&chest||bag.usedSlots()>=18;
    }
    // A purpose-driven extension: choose a side of the actual enclosed
    // room, build the new enclosure, then reclaim the obsolete wall.
    // The original owned shell is the only demolition target in this phase.
    private record ResizePlan(RoomCell wall,RoomCell pocket,int dx,int dz){}
    private ResizePlan resizePlan;
    private long nextResizeProbe;
    private int resizeBuilt,resizeReclaimed,resizeCompleted;
    private String resizeState="evaluating living space";
    private int desiredLivingCells(Backpack bag){
        int furnishings=0;
        if(room!=null&&site!=null)for(RoomCell c:room.cells)
            if(roomFurniture(site.getWorld().getBlockAt(c.x,site.getBlockY(),c.z)))furnishings++;
        return HomeResizePolicy.desiredCells(furnishings,bag.usedSlots());
    }
    private boolean resizeNeeded(Backpack bag){
        return complete&&door&&room!=null&&site!=null
                &&(resizePlan!=null||room.cells.size()<desiredLivingCells(bag));
    }
    private boolean originalResizeWall(RoomCell wall){
        int a=wall.x-site.getBlockX(),b=wall.z-site.getBlockZ();
        // Keep the doorway, lintel and installed furniture. Only original
        // house/finished annex wall geometry is eligible for reclamation.
        if(a==0&&b==-1)return false;
        if(a>=-1&&a<=2&&b>=-1&&b<=2&&(a==-1||a==2||b==-1||b==2))return true;
        return annexBlocks==ANNEX_TOTAL&&a>=-1&&a<=2&&b>=3&&b<=5&&annexWall(a,b);
    }
    private List<Block> resizeShell(ResizePlan plan){
        World w=site.getWorld();int y=site.getBlockY();
        int x=plan.pocket.x,z=plan.pocket.z;
        var blocks=new ArrayList<Block>();
        // Roof first. The three outer edges close the extension; the old
        // wall remains intact until every new block has been verified.
        blocks.add(w.getBlockAt(x,y+2,z));
        for(int[] d:ROOM_SIDES){
            if(d[0]==-plan.dx&&d[1]==-plan.dz)continue;
            for(int h=0;h<=1;h++)blocks.add(w.getBlockAt(x+d[0],y+h,z+d[1]));
        }
        return blocks;
    }
    private boolean resizeValid(ResizePlan plan,WanderController nav){
        World w=site.getWorld();int y=site.getBlockY();
        int x=plan.pocket.x,z=plan.pocket.z,wx=plan.wall.x,wz=plan.wall.z;
        if(!originalResizeWall(plan.wall)||!loaded(w,x-2,z-2,x+2,z+2))return false;
        if(room==null||room.cells.contains(plan.pocket)||room.cells.contains(plan.wall))return false;
        if(!room.cells.contains(new RoomCell(wx-plan.dx,wz-plan.dz)))return false;
        Block low=w.getBlockAt(wx,y,wz),high=w.getBlockAt(wx,y+1,wz);
        if(!shellMaterial(low.getType())||!shellMaterial(high.getType())||plank(low.getType())!=plank(high.getType()))return false;
        if(!roomFloor(low.getRelative(0,-1,0))||!roomSolid(low.getRelative(0,2,0)))return false;
        if(!roomFloor(w.getBlockAt(x,y-1,z))||!w.getBlockAt(x,y,z).getType().isAir()
                ||!w.getBlockAt(x,y+1,z).getType().isAir()||!nav.homeResizeExteriorAllowed(w.getBlockAt(x,y,z)))return false;
        for(Block b:resizeShell(plan)){
            if(!nav.homeResizeExteriorAllowed(b)||!roomFloor(b.getWorld().getBlockAt(b.getX(),y-1,b.getZ())))return false;
            if(!b.getType().isAir()&&!shellMaterial(b.getType()))return false;
            if(room.cells.contains(new RoomCell(b.getX(),b.getZ())))return false;
        }
        return true;
    }
    private ResizePlan chooseResize(Mannequin body,WanderController nav){
        ResizePlan best=null;double score=Double.POSITIVE_INFINITY;
        for(RoomCell interior:room.cells)for(int[] d:ROOM_SIDES){
            RoomCell wall=new RoomCell(interior.x+d[0],interior.z+d[1]);
            RoomCell pocket=new RoomCell(wall.x+d[0],wall.z+d[1]);
            ResizePlan candidate=new ResizePlan(wall,pocket,d[0],d[1]);
            if(!resizeValid(candidate,nav))continue;
            long missing=resizeShell(candidate).stream().filter(b->b.getType().isAir()).count();
            double cost=missing*4+body.getLocation().distanceSquared(new Location(site.getWorld(),pocket.x+.5,site.getBlockY(),pocket.z+.5))*.1;
            if(cost<score){score=cost;best=candidate;}
        }
        return best;
    }
    private Material resizeMaterial(Backpack bag){
        for(Material m:PLANKS)if(bag.count(m)>0)return m;
        for(Material m:MaterialEconomy.STONE)if(shellMaterial(m)&&m.isOccluding()&&!m.hasGravity()&&bag.count(m)>0)return m;
        return null;
    }
    private boolean resizeOccupied(Mannequin body,Block b){
        BoundingBox box=new BoundingBox(b.getX(),b.getY(),b.getZ(),b.getX()+1,b.getY()+1,b.getZ()+1);
        return body.getBoundingBox().overlaps(box)||b.getWorld().getNearbyEntities(box).stream().anyMatch(e->e instanceof LivingEntity);
    }
    private Location resizeStand(Mannequin body,WanderController nav,Block b,boolean removal,Block second){
        Location here=body.getLocation();World w=b.getWorld();Location best=null;int distance=Integer.MAX_VALUE;
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-2;dy<=1;dy++){
            if(dx==0&&dz==0)continue;
            Location stand=new Location(w,b.getX()+dx+.5,b.getY()+dy,b.getZ()+dz+.5);
            if(!nav.repairStandSafe(stand,b)||!annexVisible(stand.clone().add(0,1.62,0),b,removal))continue;
            if(second!=null&&!annexVisible(stand.clone().add(0,1.62,0),second,true))continue;
            int n=nav.stockDistance(here,stand);
            if(n<distance){distance=n;best=stand;}
        }
        return best;
    }
    private boolean resizeHome(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork){
        long now=System.currentTimeMillis();
        if(!resizeNeeded(bag)||now<nextResizeProbe||now<nextExpansionEdit)return false;
        if(resizePlan!=null&&!resizeValid(resizePlan,nav))resizePlan=null;
        if(resizePlan==null)resizePlan=chooseResize(body,nav);
        if(resizePlan==null){resizeState="no suitable owned-wall extension; reassess later";nextResizeProbe=now+30000;return false;}
        List<Block> shell=resizeShell(resizePlan);
        var missing=shell.stream().filter(b->b.getType().isAir()).toList();
        if(!missing.isEmpty()){
            Material material=resizeMaterial(bag);
            if(material==null){
                resizeState="gathering extension supplies";
                if(nav.fetchBoards(body,bag,7)||nav.fetchBuildingStone(body,bag,7)||gather(body.getLocation(),nav,bag,woodwork))return true;
                nextResizeProbe=now+5000;return false;
            }
            // Never replace an unrelated block. Each new wall uses a real item.
            for(Block b:missing){
                Location stand=resizeStand(body,nav,b,false,null);
                if(stand==null)continue;
                if(body.getLocation().distanceSquared(stand)>.12){
                    if(nav.approachStock(body,stand)){resizeState="walking to remodel work stand";nav.setWorkState(resizeState);return true;}
                    continue;
                }
                if(!b.getType().isAir()||!nav.homeResizeExteriorAllowed(b)||!annexVisible(body.getEyeLocation(),b,false)||resizeOccupied(body,b))continue;
                if(!nav.mineBudgetAvailable()){resizeState="waiting for edit budget";return true;}
                if(!bag.consumePlain(material,1))return false;
                b.setType(material,false);if(b.getType()==material)directedChanges++;resizeBuilt++;nav.countMineEdit();nav.groundsEdited(b);body.swingMainHand();
                resizeState="building chosen extension before removing old wall";nav.setWorkState(resizeState);nextExpansionEdit=now+800;return true;
            }
            resizeState="extension has no reachable building stand";nextResizeProbe=now+8000;return false;
        }
        // Simulate the opening using actual blocks around it. No speculative
        // removal and no need to keep an obsolete wall once the new room works.
        String oldIssue=roomIssue;
        Room proposed=inspectRoom(false,resizePlan.wall);
        String simulatedIssue=roomIssue;roomIssue=oldIssue;
        if(proposed==null||!proposed.door.equals(room.door)||!proposed.cells.contains(resizePlan.pocket)
                ||proposed.cells.size()<=room.cells.size()){
            resizeState="proposed room rejected: "+simulatedIssue;nextResizeProbe=now+15000;return false;
        }
        Block low=site.getWorld().getBlockAt(resizePlan.wall.x,site.getBlockY(),resizePlan.wall.z),high=low.getRelative(0,1,0);
        Location stand=resizeStand(body,nav,low,true,high);
        if(stand==null){resizeState="no reachable stand for old wall";nextResizeProbe=now+8000;return false;}
        if(body.getLocation().distanceSquared(stand)>.12){
            if(nav.approachStock(body,stand)){resizeState="walking to reclaim old wall";nav.setWorkState(resizeState);return true;}
            nextResizeProbe=now+4000;return false;
        }
        if(!annexVisible(body.getEyeLocation(),low,true)||!annexVisible(body.getEyeLocation(),high,true)
                ||resizeOccupied(body,low)||resizeOccupied(body,high)||!resizeValid(resizePlan,nav))return false;
        if(!nav.mineBudgetAvailable(2))return true;
        Material tool=CraftingBrain.bestTool(bag,plank(low.getType())?"AXE":"PICKAXE");
        if(tool==null&&!plank(low.getType())){resizeState="need tool to reclaim wall";nextResizeProbe=now+5000;return false;}
        var drops=new ArrayList<ItemStack>(tool==null?low.getDrops():low.getDrops(bag.tool(tool)));
        var upperDrops=tool==null?high.getDrops():high.getDrops(bag.tool(tool));
        if(drops.isEmpty()||upperDrops.isEmpty())return false;
        drops.addAll(upperDrops);
        if(!(tool==null?bag.addAll(drops):bag.useToolAll(tool,drops))){resizeState="need room for reclaimed wall";nextResizeProbe=now+5000;return false;}
        // Both blocks form one deliberate opening. Commit the geometry and
        // forget their obsolete repair entries in the same controller step.
        low.setType(Material.AIR,false);high.setType(Material.AIR,true);
        if(low.getType().isAir())directedChanges++;if(high.getType().isAir())directedChanges++;
        nav.countMineEdit();nav.countMineEdit();nav.groundsEdited(low);nav.groundsEdited(high);
        resizeReclaimed+=2;resizeCompleted++;resizePlan=null;
        room=inspectRoom();adaptedRoom=room!=null;inspectionClock=0;
        resizeState="accepted larger functional room";nav.setWorkState(resizeState);body.swingMainHand();nextResizeProbe=now+30000;return true;
    }

    private static boolean annexVisible(Location eye,Block block,boolean remove){
        var delta=block.getLocation().add(.5,.5,.5).toVector().subtract(eye.toVector());
        if(delta.lengthSquared()<.001||delta.lengthSquared()>9)return false;
        World w=block.getWorld();
        for(int x=Math.min(eye.getBlockX(),block.getX())>>4;x<=Math.max(eye.getBlockX(),block.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),block.getZ())>>4;z<=Math.max(eye.getBlockZ(),block.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        var hit=w.rayTraceBlocks(eye,delta.clone().normalize(),delta.length(),FluidCollisionMode.NEVER,true);
        return remove?hit!=null&&block.equals(hit.getHitBlock()):hit==null;
    }
    private boolean annexPlace(Mannequin body,WanderController nav,Backpack bag,Block block,boolean opening,boolean roof){
        World w=site.getWorld();Location here=body.getLocation();
        List<Location> stands=new ArrayList<>();
        if(opening){
            stands.add(site.clone().add(0,0,1));stands.add(site.clone().add(0,0,3));stands.add(site.clone());
            // A half-open doorway may be reached from the old room only.
        }else{
            int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
            for(int a=-2;a<=3;a++)for(int b=3;b<=6;b++)for(int dy=-2;dy<=1;dy++){
                if(!roof&&a>=-1&&a<=2&&b<=5)continue;
                Location p=new Location(w,x+a+.5,y+dy,z+b+.5);
                if(p.distanceSquared(block.getLocation().add(.5,.5,.5))<=9)stands.add(p);
            }
        }
        stands.sort(java.util.Comparator.comparingDouble(here::distanceSquared));
        for(Location stand:stands){
            if(!nav.repairStandSafe(stand,block)||nav.targetDeferred(stand,false)||!annexVisible(stand.clone().add(0,1.62,0),block,opening))continue;
            if(here.distanceSquared(stand)>.12){
                if(nav.approach(body,stand)){expansionState="walking to expand house";nav.setWorkState(expansionState);return true;}
                continue;
            }
            if(!annexVisible(body.getEyeLocation(),block,opening))continue;
            BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+1,block.getZ()+1);
            if(body.getBoundingBox().overlaps(box))continue;
            boolean occupied=false;
            for(var entity:w.getNearbyEntities(block.getLocation().add(.5,.5,.5),1,2,1))
                if(entity instanceof LivingEntity&&entity.getBoundingBox().overlaps(box)){occupied=true;break;}
            if(occupied)continue;
            if(opening){
                if(!shellMaterial(block.getType())||countAnnex()!=ANNEX_TOTAL)return false;
                Material tool=plank(block.getType())?CraftingBrain.bestTool(bag,"AXE"):CraftingBrain.bestTool(bag,"PICKAXE");
                if(!plank(block.getType())&&tool==null)return false;
                var drops=new ArrayList<>(tool==null?block.getDrops():block.getDrops(bag.tool(tool)));
                if(drops.isEmpty()||!(tool==null?bag.addAll(drops):bag.useToolAll(tool,drops)))return false;
                block.setType(Material.AIR,true);if(block.getType().isAir())directedChanges++;nav.gardenEdited(block);expansionState="opening internal passage";
            }else{
                if(!block.getType().isAir())return false;
                Material m=null;for(Material p:PLANKS)if(bag.count(p)>0){m=p;break;}
                if(m==null&&bag.count(Material.SANDSTONE)>0)m=Material.SANDSTONE;
                if(m==null&&bag.count(Material.COBBLESTONE)>0)m=Material.COBBLESTONE;
                if(m==null||!bag.consumePlain(m,1))return false;
                block.setType(m,false);if(block.getType()==m)directedChanges++;annexBlocks=countAnnex();expansionState="building house annex";
            }
            body.swingMainHand();nav.penTerrainChanged();nextExpansionEdit=System.currentTimeMillis()+800;
            nav.setWorkState(expansionState);return true;
        }
        return false;
    }
    boolean expand(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork){
        if(!wantsExpansion(bag)||!body.getWorld().equals(site.getWorld()))return false;
        if(!legacyExpansionPending(bag))return resizeHome(body,nav,bag,woodwork);
        long now=System.currentTimeMillis();
        if(now<nextExpansionEdit)return false;
        World w=site.getWorld();int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        if(!loaded(w,x-2,z+2,x+3,z+6)){expansionState="annex chunks unloaded";nextExpansion=now+5000;return false;}
        int earth=nav.prepareAnnexTerrain(body,bag,site);
        if(earth!=0){
            expansionState=earth>0?"preparing annex ground":"annex terrain work waiting for access or supplies";
            if(earth<0)nextExpansion=now+1200;
            return earth>0;
        }
        List<Block> roof=new ArrayList<>(),walls=new ArrayList<>();
        for(int a=-1;a<=2;a++)for(int b=3;b<=5;b++){
            Block ground=w.getBlockAt(x+a,y-1,z+b);
            if(!floor(ground.getType())||ground.getType().hasGravity()&&!ground.getRelative(0,-1,0).getType().isOccluding()){
                expansionState="annex needs level solid ground";nextExpansion=now+10000;return false;
            }
            for(int h=0;h<=2;h++){
                Block block=w.getBlockAt(x+a,y+h,z+b);
                if(!w.getWorldBorder().isInside(block.getLocation().add(.5,.5,.5))){nextExpansion=now+10000;return false;}
                if(h==2||annexWall(a,b)){
                    if(block.getType().isAir())(h==2?roof:walls).add(block);
                    else if(!shellMaterial(block.getType())&&!(h==1&&annexWall(a,b)&&windowGlass(block.getType()))){expansionState="annex obstructed; preserving existing blocks";nextExpansion=now+10000;return false;}
                }else if(!block.getType().isAir()){
                    expansionState="annex interior obstructed";nextExpansion=now+10000;return false;
                }
            }
        }
        if(!roof.isEmpty()||!walls.isEmpty()){
            if(plankCount(bag)==0&&bag.count(Material.SANDSTONE)==0&&bag.count(Material.COBBLESTONE)==0){
                expansionState="gathering wood for expansion";
                boolean ok=nav.fetchBoards(body,bag,16)||gather(body.getLocation(),nav,bag,woodwork);if(!ok)nextExpansion=now+1500;return ok;
            }
            // Roof before walls, and walls from the exterior: do not seal Vitia inside.
            List<Block> targets=roof.isEmpty()?walls:roof;
            targets.sort(java.util.Comparator.comparingDouble(b->body.getLocation().distanceSquared(b.getLocation())));
            for(Block b:targets)if(annexPlace(body,nav,bag,b,false,!roof.isEmpty()))return true;
            // Use recoverable access stairs only after ordinary access failed.
            for(Block b:targets){
                Material m=null;for(Material p:PLANKS)if(bag.count(p)>0){m=p;break;}
                if(m!=null&&nav.scaffoldPlacement(body,bag,b,m)){expansionState="temporary stairs for annex construction";return true;}
            }
            expansionState="no reachable annex work cell";nextExpansion=now+3000;return false;
        }
        annexBlocks=countAnnex();
        if(finishPassage(body,nav,bag))return true;
        if(w.getBlockAt(x,y,z+2).getType().isAir()&&w.getBlockAt(x,y+1,z+2).getType().isAir()){
            expansionState="annex complete";passageState="complete";return false;
        }
        expansionState="internal passage awaiting verified completion";nextExpansion=now+1200;return false;
    }

    private boolean adaptedFurnishingSlot(int a,int b){
        if(!adaptedRoom)return true;
        if(room==null||site==null)return false;
        int x=site.getBlockX()+a,z=site.getBlockZ()+b,y=site.getBlockY();
        World w=site.getWorld();
        RoomCell target=new RoomCell(x,z);
        if(!room.cells.contains(target)||!w.isChunkLoaded(x>>4,z>>4)
                ||!w.getBlockAt(x,y,z).getType().isAir()||!roomFloor(w.getBlockAt(x,y-1,z)))return false;
        if(a!=1||b!=1)return true; // torches remain passable
        // A chest must not cut off the only route to the adopted doorway.
        RoomCell start=new RoomCell(site.getBlockX(),site.getBlockZ());
        java.util.ArrayDeque<RoomCell> todo=new java.util.ArrayDeque<>();
        java.util.Set<RoomCell> seen=new java.util.HashSet<>();
        todo.add(start);seen.add(start);
        while(!todo.isEmpty()){
            RoomCell p=todo.removeFirst();
            if(Math.abs(p.x-room.door.getBlockX())+Math.abs(p.z-room.door.getBlockZ())==1)return true;
            for(int[] d:ROOM_SIDES){
                RoomCell q=new RoomCell(p.x+d[0],p.z+d[1]);
                if(q.equals(target)||!room.cells.contains(q)||!seen.add(q))continue;
                if(roomAir(w.getBlockAt(q.x,y,q.z))&&roomAir(w.getBlockAt(q.x,y+1,q.z)))todo.addLast(q);
            }
        }
        return false;
    }
    private long nextShelterImprovement,nextUpperProbe;
    private int upperPlaced,upperSupplyWithdrawals,upperAccessCleared,upperJobCursor;
    boolean upperCooling(long now){return now<nextUpperProbe;}
    private long upperWorkSince,upperLandingSince;
    private double upperBestDistance=Double.POSITIVE_INFINITY;
    private Location upperLandingCell;
    private Location upperWorkTarget,upperWorkCell;
    private boolean upperNeedsMaterials;
    private String upperState="not planned";
    int upperProgress(){return upperPlaced+upperAccessCleared+upperScaffoldBlocks;}
    String upperPhase(){return upperState;}
    boolean upperFinished(){return upperState.equals("upper floor built with exterior access");}
    private double upperLandingBest=Double.POSITIVE_INFINITY;
    private long upperLandingRetry;
    private Location blockedUpperTarget,upperScaffoldTarget;
    private long nextUpperScaffold;
    private int upperScaffoldRequests,upperScaffoldBlocks;
    void upperScaffoldDone(Block b){
        if(upperScaffoldTarget!=null&&upperScaffoldTarget.equals(b.getLocation())){
            upperScaffoldBlocks++;upperScaffoldTarget=null;upperState="built upper block from temporary stairs";
        }
    }
    private boolean upperVisible(Location eye,Block b){
        World w=b.getWorld();if(!w.equals(eye.getWorld()))return false;
        if(!b.getType().isAir())return annexVisible(eye,b,false);
        if(annexVisible(eye,b,false))return true;
        for(int x=Math.min(eye.getBlockX(),b.getX())>>4;x<=Math.max(eye.getBlockX(),b.getX())>>4;x++)
            for(int z=Math.min(eye.getBlockZ(),b.getZ())>>4;z<=Math.max(eye.getBlockZ(),b.getZ())>>4;z++)
                if(!w.isChunkLoaded(x,z))return false;
        for(double h:new double[]{.15,.85})for(double a:new double[]{.2,.8})for(double c:new double[]{.2,.8}){
            var delta=b.getLocation().add(a,h,c).toVector().subtract(eye.toVector());double len=delta.length();
            if(len>.01&&len<=3.5&&w.rayTraceBlocks(eye,delta.clone().normalize(),len,FluidCollisionMode.NEVER,true)==null)return true;
        }
        return false;
    }
    private boolean upperScaffold(Mannequin body,WanderController nav,Backpack bag,List<Block> jobs){
        long now=System.currentTimeMillis();if(now<nextUpperScaffold)return false;nextUpperScaffold=now+8000;
        Material m=MaterialEconomy.support(bag,12);
        if(m==null)for(Material p:PLANKS)if(bag.count(p)>12){m=p;break;}
        if(m==null)return false;
        for(Block b:jobs.stream().limit(8).toList())if(b.getType().isAir()&&nav.upperBuildAllowed(b.getLocation())&&nav.scaffoldPlacement(body,bag,b,m)){
            upperScaffoldTarget=b.getLocation();upperScaffoldRequests++;upperState="engineering temporary access to upper floor";return true;
        }
        return false;
    }
    private record UpperAccess(int side,int row){}
    private UpperAccess upperAccess;
    boolean upperReserved(Location p){
        if(site==null||!site.getWorld().equals(p.getWorld()))return false;
        int x=p.getBlockX()-site.getBlockX(),z=p.getBlockZ()-site.getBlockZ();
        if(upperAccess!=null)return z==upperAccess.row()&&(upperAccess.side()<0?x>=-5&&x<=-1:x>=2&&x<=6);
        if(z<0||z>1||x>=-1&&x<=2||x< -5||x>6)return false;
        int side=x<0?-1:1;UpperAccess candidate=new UpperAccess(side,z);
        // Protect existing stair material across a server restart, before the next construction probe.
        for(int n=2;n<=3;n++){Block b=upperBlock(candidate,n,n-1);if(b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4)&&shellMaterial(b.getType()))return true;}
        return false;
    }
    private int upperX(UpperAccess a,int n){return site.getBlockX()+(a.side()<0?-5+n:6-n);}
    private Block upperBlock(UpperAccess a,int n,int h){
        return site.getWorld().getBlockAt(upperX(a,n),site.getBlockY()+h,site.getBlockZ()+a.row());
    }
    private boolean upperCandidate(UpperAccess a,WanderController nav){
        World w=site.getWorld();int y=site.getBlockY(),z=site.getBlockZ()+a.row();
        Location start=new Location(w,upperX(a,0)+.5,y,z+.5);
        if(!nav.canStand(start))return false;
        for(int n=1;n<=3;n++){
            Block floor=upperBlock(a,n,-1);
            if(!roomFloor(floor)&&floor.getType()!=Material.WATER&&!floor.getType().isAir())return false;
            for(int h=-1;h<n+2;h++){
                Block b=upperBlock(a,n,h);
                if(!nav.upperBuildAllowed(b.getLocation()))return false;
                Material m=b.getType();
                if(h< n){if(h==-1&&roomFloor(b))continue;if(!m.isAir()&&m!=Material.WATER&&!shellMaterial(m))return false;}
                else if(!m.isAir())return false;
            }
        }
        for(int h=3;h<=4;h++){
            Block b=upperBlock(a,4,h);
            if(!b.getType().isAir()&&(!shellMaterial(b.getType())||!nav.upperBuildAllowed(b.getLocation())))return false;
        }
        return true;
    }
    // Lower bound on eye distance to the placement volume. The actual
    // ray to an inset point and independent exit are checked separately.
    static boolean upperWithinReach(int dx,int dy,int dz){
        if(dx==0&&dz==0&&(dy==0||dy==-1))return false;
        double x=Math.max(0,Math.abs(dx)-.5),z=Math.max(0,Math.abs(dz)-.5);
        double y=Math.max(0,Math.abs(dy+1.12)-.5);
        return x*x+y*y+z*z<=3.5*3.5;
    }
    private boolean placeUpper(Mannequin body,WanderController nav,Backpack bag,Block target,List<Location> stands){
        if(!nav.upperBuildAllowed(target.getLocation())||!target.getType().isAir()&&target.getType()!=Material.WATER)return false;
        Location here=body.getLocation(),best=null;int bestDistance=Integer.MAX_VALUE;
        for(Location stand:stands){
            if(!upperWithinReach(stand.getBlockX()-target.getX(),stand.getBlockY()-target.getY(),
                    stand.getBlockZ()-target.getZ()))continue;
            if(!nav.repairStandSafe(stand,target)||!upperVisible(stand.clone().add(0,1.62,0),target))continue;
            int distance=here.distanceSquared(stand)<=.12?0:nav.timberDistance(here,stand);
            if(distance<bestDistance){best=stand;bestDistance=distance;}
        }
        if(best==null){blockedUpperTarget=target.getLocation();return false;}
        Material material=null;
        material=MaterialEconomy.support(bag,8);
        if(material==null)for(Material m:PLANKS)if(bag.count(m)>4){material=m;break;}
        if(material==null){
            long before=bag.revision();
            if(nav.fetchBuildingStone(body,bag,20)){
                if(bag.revision()!=before)upperSupplyWithdrawals++;
                nextUpperProbe=System.currentTimeMillis()+100;upperState="fetching owned upper floor stone";return true;
            }
            if(nav.fetchBoards(body,bag,20)){if(bag.revision()!=before)upperSupplyWithdrawals++;nextUpperProbe=System.currentTimeMillis()+100;upperState="fetching upper floor boards";return true;}
            upperNeedsMaterials=true;upperState="waiting for building materials";return false;
        }
        if(here.distanceSquared(best)>.12){
            long now=System.currentTimeMillis();
            double distance=here.distanceSquared(best);
            if(upperWorkTarget==null||!upperWorkTarget.equals(target.getLocation())||upperWorkCell==null||!upperWorkCell.equals(best)){
                upperWorkTarget=target.getLocation();upperWorkCell=best.clone();upperWorkSince=now;upperBestDistance=distance;
            }else if(distance+1<upperBestDistance){upperWorkSince=now;upperBestDistance=distance;}
            if(now-upperWorkSince>12000){upperWorkTarget=null;nextUpperProbe=now+10000;upperState="upper work approach deferred";return false;}
            if(nav.approachProject(body,best)){upperState="walking to upper construction";nextUpperProbe=System.currentTimeMillis();nav.setWorkState(upperState);return true;}
            return false;
        }
        upperWorkTarget=null;
        if(!upperVisible(body.getEyeLocation(),target)){blockedUpperTarget=target.getLocation();return false;}
        BoundingBox box=new BoundingBox(target.getX(),target.getY(),target.getZ(),target.getX()+1,target.getY()+1,target.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var e:body.getWorld().getNearbyEntities(box))if(e instanceof LivingEntity)return false;
        if(!bag.consumePlain(material,1))return false;
        target.setType(material,false);nav.groundsEdited(target);body.swingMainHand();upperPlaced++;
        blockedUpperTarget=null;upperState="building second level";nav.setWorkState(upperState);nextUpperProbe=System.currentTimeMillis()+650;return true;
    }
    boolean developUpper(Mannequin body,WanderController nav,Backpack bag){
        if(site==null||!complete||!site.getWorld().equals(body.getWorld())||!secureShelter())return false;
        long now=System.currentTimeMillis();if(now<nextUpperProbe)return false;
        nextUpperProbe=now+2000;
        World w=site.getWorld();int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        if(y+7>=w.getMaxHeight()||!loaded(w,x-6,z-2,x+7,z+6))return false;
        // Reuse the existing roof as the next floor. Select the extent from
        // verified annex roof blocks, not from a guessed building height.
        int end=2;boolean annexRoof=true;
        for(int a=-1;a<=2;a++)for(int b=3;b<=5;b++)if(!roomFloor(w.getBlockAt(x+a,y+2,z+b)))annexRoof=false;
        if(annexRoof)end=5;
        for(int a=-1;a<=2;a++)for(int b=-1;b<=end;b++)if(!roomFloor(w.getBlockAt(x+a,y+2,z+b))){upperState="existing roof needs repair";return false;}
        if(upperAccess==null){
            int best=-1;
            for(int side:new int[]{-1,1})for(int row:new int[]{0,1}){
                UpperAccess candidate=new UpperAccess(side,row);if(!upperCandidate(candidate,nav))continue;
                int score=0;for(int n=1;n<=3;n++)for(int h=0;h<n;h++)if(shellMaterial(upperBlock(candidate,n,h).getType()))score++;
                if(score>best){best=score;upperAccess=candidate;}
            }
        }
        if(upperAccess!=null&&!upperCandidate(upperAccess,nav))upperAccess=null;
        if(upperAccess==null){upperState="no suitable reversible exterior stair";return false;}
        for(int n=1;n<=3;n++)for(int h=-1;h<n;h++){
            Block b=upperBlock(upperAccess,n,h);
            if(h==-1?roomFloor(b):shellMaterial(b.getType()))continue;
            // Each permanent stair column grows from its bank-facing
            // neighbour or a solid base, including above shallow water.
            if(!roomFloor(b.getRelative(0,-1,0))&&!roomFloor(b.getRelative(-upperAccess.side(),0,0))&&!roomFloor(b.getRelative(upperAccess.side(),0,0))){
                upperState="stair base needs support";return false;
            }
            return placeUpper(body,nav,bag,b,nav.projectStands(body.getLocation()));
        }
        // A previous upper wall may occupy the stair's planned doorway.
        // Cut only the two designated upper wall cells, from the finished
        // exterior staircase. Keep the lower roof/floor and all glazing.
        Location stairTop=upperBlock(upperAccess,3,3).getLocation().add(.5,0,.5);
        for(int h=4;h>=3;h--){
            Block obstruction=upperBlock(upperAccess,4,h);
            if(obstruction.getType().isAir())continue;
            if(!shellMaterial(obstruction.getType())||!nav.upperBuildAllowed(obstruction.getLocation())||!nav.canStand(stairTop)){
                upperState="upper doorway obstructed; preserving structure";return false;
            }
            if(body.getLocation().distanceSquared(stairTop)>.12){
                if(nav.approachProject(body,stairTop)){nextUpperProbe=now+100;upperState="approaching upper doorway";return true;}
                upperState="upper stair top unreachable";return false;
            }
            if(!annexVisible(body.getEyeLocation(),obstruction,true))return false;
            BoundingBox area=new BoundingBox(obstruction.getX(),obstruction.getY(),obstruction.getZ(),obstruction.getX()+1,obstruction.getY()+1,obstruction.getZ()+1);
            if(body.getBoundingBox().overlaps(area)||!w.getNearbyEntities(area).isEmpty())return false;
            Material t=CraftingBrain.bestTool(bag,plank(obstruction.getType())?"AXE":"PICKAXE");
            if(t==null||!bag.useToolAll(t,new ArrayList<>(obstruction.getDrops(bag.tool(t)))))return false;
            obstruction.setType(Material.AIR,true);nav.groundsEdited(obstruction);body.swingMainHand();upperAccessCleared++;
            upperState="opened upper stair doorway";nav.setWorkState(upperState);return true;
        }
        Location landing=upperBlock(upperAccess,4,3).getLocation().add(.5,0,.5);
        List<Block> ceiling=new ArrayList<>(),walls=new ArrayList<>();
        int entryX=upperAccess.side()<0?-1:2;
        for(int a=-1;a<=2;a++)for(int b=-1;b<=end;b++){
            Block top=w.getBlockAt(x+a,y+5,z+b);
            if(top.getType().isAir())ceiling.add(top);else if(!roomFloor(top)){upperState="roof obstruction";return false;}
            boolean edge=a==-1||a==2||b==-1||b==end;
            boolean door=a==entryX&&b==upperAccess.row();
            for(int j=3;j<=4;j++){
                Block block=w.getBlockAt(x+a,y+j,z+b);
                if(edge&&!door){
                    if(block.getType().isAir())walls.add(block);else if(!roomSolid(block)){upperState="upper wall obstruction";return false;}
                }else if(!block.getType().isAir()&&!(end==5&&b==2&&a>=0&&a<=1&&shellMaterial(block.getType()))){
                    upperState="upper interior obstruction";return false;
                }
            }
        }
        List<Block> jobs=new ArrayList<>(walls);jobs.addAll(ceiling);
        Location origin=body.getLocation();
        jobs.sort(java.util.Comparator.<Block>comparingInt(b->b.getY()==y+5?1:0).thenComparingDouble(b->origin.distanceSquared(b.getLocation())));
        upperNeedsMaterials=false;
        // A reachable edit from a stair takes precedence over another walk
        // to the landing. Never place into the worker or close its only exit.
        if(origin.getBlockY()<y+3&&nav.canStand(origin)){
            for(Block b:jobs){
                if(!upperWithinReach(origin.getBlockX()-b.getX(),origin.getBlockY()-b.getY(),origin.getBlockZ()-b.getZ())
                        ||!upperVisible(body.getEyeLocation(),b))continue;
                if(placeUpper(body,nav,bag,b,List.of(origin)))return true;
                if(upperNeedsMaterials)return false;
            }
        }
        if(body.getLocation().getBlockY()<y+3&&(!nav.canStand(landing)||nav.timberDistance(body.getLocation(),landing)==Integer.MAX_VALUE)){
            Location base=upperBlock(upperAccess,0,0).getLocation().add(.5,0,.5);
            if(body.getLocation().distanceSquared(base)>.12&&nav.approachProject(body,base)){upperState="returning to permanent stair base";nextUpperProbe=now;return true;}
            upperState="waiting for verified roof access";return false;
        }
        if(body.getLocation().getBlockY()<y+3){
            Location here=body.getLocation();
            double distance=here.distanceSquared(landing);
            if(upperLandingCell==null||!upperLandingCell.equals(landing)){
                upperLandingCell=landing.clone();upperLandingSince=now;upperLandingBest=distance;
            }else if(distance+1<upperLandingBest){upperLandingBest=distance;upperLandingSince=now;}
            if(now>=upperLandingRetry&&now-upperLandingSince<20000&&nav.approachProject(body,landing)){
                upperState="walking to verified second-floor landing";nextUpperProbe=now+100;return true;
            }
            if(now>=upperLandingRetry){upperLandingRetry=now+30000;upperLandingSince=now;upperLandingBest=distance;}
            upperState="landing approach deferred; working from reachable stair";
        }else {upperLandingCell=null;upperLandingRetry=0;}
        // Share one route graph across all candidates. Limit expensive
        // placement probes and rotate past inaccessible cells.
        List<Location> stands=nav.projectStands(origin);
        if(!jobs.isEmpty()){
            java.util.Collections.rotate(jobs,-(upperJobCursor%jobs.size()));
            if(upperWorkTarget!=null)jobs.sort(java.util.Comparator.comparing(b->!upperWorkTarget.equals(b.getLocation())));
            int probes=Math.min(8,jobs.size());
            for(int i=0;i<probes;i++){
                if(placeUpper(body,nav,bag,jobs.get(i),stands))return true;
                if(upperNeedsMaterials)return false;
            }
            upperWorkTarget=null;
            upperJobCursor=(upperJobCursor+probes)%jobs.size();
        }
        if(!jobs.isEmpty()&&upperScaffold(body,nav,bag,jobs))return true;
        if(!jobs.isEmpty()){upperState="upper shell awaits reachable work or materials"+(blockedUpperTarget==null?"":" at "+blockedUpperTarget.getBlockX()+","+blockedUpperTarget.getBlockY()+","+blockedUpperTarget.getBlockZ());return false;}
        // When the lower annex extends the roof, connect the upper rooms
        // only after the new exterior shell is in place.
        if(end==5){
            for(int j=3;j<=4;j++){
                Block seam=w.getBlockAt(x,y+j,z+2);
                if(!shellMaterial(seam.getType()))continue;
                Location here=body.getLocation(),stand=null;double score=Double.POSITIVE_INFINITY;
                for(Location q:stands){
                    double d=here.distanceSquared(q);
                    if(d<score&&nav.repairStandSafe(q,seam)&&annexVisible(q.clone().add(0,1.62,0),seam,true)){score=d;stand=q;}
                }
                if(stand==null)continue;
                if(here.distanceSquared(stand)>.12){if(nav.approachSupply(body,stand)){nextUpperProbe=now;return true;}continue;}
                if(!annexVisible(body.getEyeLocation(),seam,true)||!nav.upperBuildAllowed(seam.getLocation()))continue;
                BoundingBox box=new BoundingBox(seam.getX(),seam.getY(),seam.getZ(),seam.getX()+1,seam.getY()+1,seam.getZ()+1);
                if(body.getBoundingBox().overlaps(box)||!w.getNearbyEntities(box).isEmpty())continue;
                Material tool=CraftingBrain.bestTool(bag,plank(seam.getType())?"AXE":"PICKAXE");
                if(tool==null||!bag.useToolAll(tool,new ArrayList<>(seam.getDrops(bag.tool(tool)))))continue;
                seam.setType(Material.AIR,true);nav.groundsEdited(seam);upperAccessCleared++;upperState="connecting expanded upper rooms";return true;
            }
            for(int j=3;j<=4;j++){
                if(!w.getBlockAt(x,y+j,z+2).getType().isAir()){
                    upperState="upper room connection still blocked";return false;
                }
            }
        }
        upperState="upper floor built with exterior access";return false;
    }
    boolean fortifyShelter(Mannequin body,WanderController nav,Backpack bag,boolean fetch){
        if(!defensiveMode||site==null||!site.getWorld().equals(body.getWorld())||!secureShelter())return false;
        long now=System.currentTimeMillis();if(now<nextFortify)return false;nextFortify=now+1000;
        Material replacement=null;
        for(Material m:new Material[]{Material.COBBLED_DEEPSLATE,Material.COBBLESTONE,Material.STONE_BRICKS,Material.STONE})if(bag.count(m)>0){replacement=m;break;}
        var reachable=nav.gardenReachable(body.getLocation());World w=site.getWorld();int y=site.getBlockY();
        Block target=null;Location work=null;double best=Double.POSITIVE_INFINITY;
        for(RoomCell cell:room.cells)for(int[] d:ROOM_SIDES){
            int x=cell.x+d[0],z=cell.z+d[1];if(room.cells.contains(new RoomCell(x,z))||!w.isChunkLoaded(x>>4,z>>4)||x==room.door.getBlockX()&&z==room.door.getBlockZ())continue;
            for(int h=0;h<=1;h++){
                Block block=w.getBlockAt(x,y+h,z);Material old=block.getType();
                if(!plank(old)&&!windowGlass(old)&&old!=Material.DIRT&&old!=Material.GRASS_BLOCK&&old!=Material.COARSE_DIRT)continue;
                for(Location stand:reachable){double score=body.getLocation().distanceSquared(stand);
                    if(score>=best||!nav.repairStandSafe(stand,block)||!annexVisible(stand.clone().add(0,1.62,0),block,true))continue;
                    best=score;target=block;work=stand;
                }
            }
        }
        fortifyNeedsStone=target!=null&&replacement==null;
        if(target==null)return false;
        if(replacement==null){if(fetch)for(Material m:new Material[]{Material.COBBLED_DEEPSLATE,Material.COBBLESTONE,Material.STONE_BRICKS,Material.STONE})if(nav.storedSupply(m)>0&&nav.fetchSupply(body,bag,m,4)){nextFortify=now+100;return true;}return false;}
        if(body.getLocation().distanceSquared(work)>.12){if(nav.approachSupply(body,work)){nextFortify=now+100;nav.setWorkState("walking to reinforce shelter");return true;}return false;}
        if(!annexVisible(body.getEyeLocation(),target,true))return false;
        BoundingBox box=new BoundingBox(target.getX(),target.getY(),target.getZ(),target.getX()+1,target.getY()+1,target.getZ()+1);
        if(body.getBoundingBox().overlaps(box)||w.getNearbyEntities(box).stream().anyMatch(e->e instanceof org.bukkit.entity.LivingEntity))return false;
        Material old=target.getType();String family=plank(old)?"AXE":windowGlass(old)?"PICKAXE":"SHOVEL";
        Material tool=CraftingBrain.bestTool(bag,family);if(tool==null||!bag.useToolAll(tool,new ArrayList<>(target.getDrops(bag.tool(tool))),replacement))return false;
        target.setType(replacement,false);nav.groundsEdited(target);body.swingMainHand();fortifiedBlocks++;nav.setWorkState("reinforced shelter with "+replacement.name());return true;
    }
    boolean improveShelter(Mannequin body,WanderController nav,Backpack bag){
        if(site==null||!complete||!site.getWorld().equals(body.getWorld())||!secureShelter())return false;
        long now=System.currentTimeMillis();if(now<nextShelterImprovement)return false;
        nextShelterImprovement=now+1000;
        Material plank=null;for(Material m:PLANKS)if(bag.count(m)>4){plank=m;break;}
        World w=site.getWorld();int y=site.getBlockY();
        Block target=null;Location work=null;Material replacement=null;
        double best=Double.POSITIVE_INFINITY;
        var reachable=nav.gardenReachable(body.getLocation());
        java.util.Set<Block> actualWindows=new java.util.HashSet<>();
        for(RoomCell cell:room.cells)for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){int x=cell.x+d[0],z=cell.z+d[1];if(!room.cells.contains(new RoomCell(x,z))&&w.isChunkLoaded(x>>4,z>>4)){Block b=w.getBlockAt(x,y+1,z);if(windowGlass(b.getType()))actualWindows.add(b);}}
        for(RoomCell cell:room.cells)for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            int x=cell.x+d[0],z=cell.z+d[1];
            if(room.cells.contains(new RoomCell(x,z))||!w.isChunkLoaded(x>>4,z>>4))continue;
            for(int dy=0;dy<=1;dy++){
                Block b=w.getBlockAt(x,y+dy,z);
                if(b.getX()==room.door.getBlockX()&&b.getZ()==room.door.getBlockZ())continue;
                Material old=b.getType(),mat=null;
                if((old==Material.DIRT||old==Material.GRASS_BLOCK||old==Material.COARSE_DIRT)&&plank!=null)mat=plank;
                else if(!defensiveMode&&dy==1&&actualWindows.size()<2&&plank(old)&&bag.count(Material.GLASS)>0)mat=Material.GLASS;
                if(mat==null||!b.getRelative(0,1,0).getType().isOccluding())continue;
                for(Location stand:reachable){
                    double score=body.getLocation().distanceSquared(stand);
                    if(score>=best||!nav.repairStandSafe(stand,b)||!annexVisible(stand.clone().add(0,1.62,0),b,true))continue;
                    best=score;target=b;work=stand;replacement=mat;
                }
            }
        }
        if(target==null){
            if(defensiveMode)return false;
            if(actualWindows.size()<2&&bag.count(Material.GLASS)==0&&nav.furnacePending())return nav.collectFurnace(body,bag);
            if(actualWindows.size()<2&&bag.count(Material.GLASS)==0&&bag.count(Material.SAND)>0&&plank!=null&&nav.installedFurnace())return nav.smelt(body,bag,Material.SAND,plank,Material.GLASS);
            return false;
        }
        if(body.getLocation().distanceSquared(work)>.12){
            if(nav.approachSupply(body,work)){nextShelterImprovement=now+100;renovation="walking to improve shelter wall";nav.setWorkState(renovation);return true;}
            return false;
        }
        if(!annexVisible(body.getEyeLocation(),target,true))return false;
        BoundingBox box=new BoundingBox(target.getX(),target.getY(),target.getZ(),target.getX()+1,target.getY()+1,target.getZ()+1);
        if(body.getBoundingBox().overlaps(box))return false;
        for(var entity:w.getNearbyEntities(box))if(entity instanceof org.bukkit.entity.LivingEntity)return false;
        Material old=target.getType()==Material.GRASS_BLOCK?Material.DIRT:target.getType();
        if(!bag.craft(Map.of(replacement,1),new ItemStack(old,1)))return false;
        target.setType(replacement,false);nav.groundsEdited(target);body.swingMainHand();
        renovation=replacement==Material.GLASS?"installed shelter window":"replaced earthen wall with wooden wall";
        nav.setWorkState(renovation);return true;
    }
    private int directedChanges;
    int directedChanges(){return directedChanges;}
    boolean directedBuildOpportunity(Backpack bag){
        boolean shellMaterial=plankCount(bag)>0||bag.count(Material.COBBLESTONE)>0||bag.count(Material.SANDSTONE)>0;
        boolean renovationInputs=!door&&plankCount(bag)>=6
            ||!lit&&(bag.count(Material.TORCH)>0||bag.count(Material.COAL)>0||bag.count(Material.CHARCOAL)>0)
            ||floors<4&&plankCount(bag)>0
            ||!workbench&&(bag.has(Material.CRAFTING_TABLE)||plankCount(bag)>=4)
            ||!defensiveMode&&windows<2&&(bag.count(Material.GLASS)>0||plankCount(bag)>0);
        return renovationInputs&&wantsRenovation(bag)||shellMaterial&&wantsExpansion(bag);
    }
    boolean wantsRenovation(Backpack bag) {
        if(adaptedRoom){
            return complete&&site!=null&&upgradeRetry==0&&(
                !chest&&adaptedFurnishingSlot(1,1)&&!bag.has(Material.CHEST)&&plankCount(bag)<8
                ||!lit&&adaptedFurnishingSlot(0,1)&&(bag.count(Material.TORCH)>0||bag.count(Material.COAL)>0
                    ||bag.count(Material.CHARCOAL)>0||FurnaceStation.installed(site)));
        }
        return complete && site!=null && upgradeRetry==0 &&
                (!lit && (bag.count(Material.TORCH)>0 || bag.count(Material.COAL)>0 || bag.count(Material.CHARCOAL)>0 || (bag.has(Material.FURNACE)||FurnaceStation.installed(site)))
                || !door || floors<4 || !workbench || !chest
                || (!defensiveMode&&windows<2 && (bag.count(Material.GLASS)>0 || (bag.has(Material.FURNACE)||FurnaceStation.installed(site)))));
    }

    boolean renovate(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork) {
        if(!wantsRenovation(bag))return false;
        Location here=body.getLocation();
        if(!here.getWorld().equals(site.getWorld()))return false;
        World w=site.getWorld();int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        // A door is useful before cosmetic improvements; the navigation controller handles it.
        if(!door)return installDoor(body,nav,bag,woodwork);
        // Gather chest wood before decorative upgrades. The STORAGE goal crafts it at the real table.
        if(!chest&&adaptedFurnishingSlot(1,1)&&loaded(w,x+1,z+1,x+1,z+1)&&w.getBlockAt(x+1,y,z+1).getType().isAir()
                &&!bag.has(Material.CHEST)&&plankCount(bag)<8){
            renovation="collecting wood for home chest";
            return furnishSupplies(here,nav,bag,woodwork);
        }
        // Lighting first when its inputs are available; then floor.
        if(!lit && adaptedFurnishingSlot(0,1) && (bag.count(Material.TORCH)>0 || bag.count(Material.COAL)>0
                || bag.count(Material.CHARCOAL)>0 || (bag.has(Material.FURNACE)||FurnaceStation.installed(site)))){
            if(bag.count(Material.TORCH)>0)return placeFurnishing(body,nav,bag,Material.TORCH,0,1);
            Material fuel=bag.count(Material.COAL)>0?Material.COAL:
                    bag.count(Material.CHARCOAL)>0?Material.CHARCOAL:null;
            if(fuel!=null){
                if(bag.count(Material.STICK)==0)return woodenRecipe(here,nav,bag,woodwork,2,Material.STICK,4);
                return furnishRecipe(nav,bag,Map.of(fuel,1,Material.STICK,1),Material.TORCH,4);
            }
            if(plankCount(bag)==0)return furnishSupplies(here,nav,bag,woodwork);
            Material log=null,plank=null;
            for(Material m:LOGS)if(bag.count(m)>0){log=m;break;}
            for(Material m:PLANKS)if(bag.count(m)>0){plank=m;break;}
            if(log==null){
                renovation="collecting wood for charcoal";
                if(woodwork.count()==0){
                    Block tree=findTree(here,nav,woodwork);
                    if(tree!=null)woodwork.mark(tree,nav);
                }
                upgradeRetry=20;return false;
            }
            if(plank==null)return false;
            renovation="bringing logs to physical furnace";
            return nav.smelt(body,bag,log,plank,Material.CHARCOAL);
        }
        if(adaptedRoom)return false; // no cosmetic edits to an accepted alternate layout
        if(floors<4 && plankCount(bag)==0){
            renovation="collecting floor materials";
            boolean crafted=gather(here,nav,bag,woodwork);
            if(!crafted)upgradeRetry=15;
            return crafted;
        }
        if(floors==4&&!workbench){
            // A single real workbench is sufficient.
            if(bag.count(Material.CRAFTING_TABLE)<1)return woodenRecipe(here,nav,bag,woodwork,4,Material.CRAFTING_TABLE,1);
            return placeFurnishing(body,nav,bag,Material.CRAFTING_TABLE,1,0);
        }
        // Chest crafting/placement is exclusively handled by StorageBrain at the workshop.
        // Produce glass only after the floor, and only with a real inventory furnace.
        if(floors==4 && windows<2 && bag.count(Material.GLASS)==0){
            if(!(bag.has(Material.FURNACE)||FurnaceStation.installed(site)))return false;
            if(plankCount(bag)==0){
                renovation="collecting glass fuel";
                boolean crafted=gather(here,nav,bag,woodwork);
                if(!crafted)upgradeRetry=15;
                return crafted;
            }
            if(bag.count(Material.SAND)==0)return gatherSand(body,nav,bag);
            Material fuel=null;
            for(Material p:PLANKS)if(bag.count(p)>0){fuel=p;break;}
            if(fuel==null)return false;
            renovation="bringing sand to physical furnace";
            return nav.smelt(body,bag,Material.SAND,fuel,Material.GLASS);
        }
        if(!loaded(w,x-2,z-2,x+3,z+3)||here.distanceSquared(site)>.12){
            renovation="returning to renovate";
            if(nav.approach(body,site)){nav.setWorkState(renovation);return true;}
            upgradeRetry=30;return false;
        }
        if(floors<4){
            for(int a=0;a<2;a++)for(int c=0;c<2;c++){
                Block floor=w.getBlockAt(x+a,y-1,z+c);
                if(plank(floor.getType())||!floor(floor.getType()))continue;
                for(Material p:PLANKS)if(bag.count(p)>0 && bag.consumePlain(p,1)){
                    // Swap solid support for solid support, without creating an open hole.
                    floor.setType(p,false);if(floor.getType()==p)directedChanges++;floors++;
                    renovation="renovating wooden floor";nav.setWorkState(renovation);
                    upgradeRetry=10;return true;
                }
            }
        }
        if(!defensiveMode&&windows<2 && bag.count(Material.GLASS)>0){
            for(int a:new int[]{-1,2}){
                Block wall=w.getBlockAt(x+a,y+1,z+(a==-1?0:1));
                if(!plank(wall.getType()))continue;
                // Reuse the displaced plank: glass input and recovered wood are one bag transaction.
                if(bag.craft(Map.of(Material.GLASS,1),new ItemStack(wall.getType(),1))){
                    wall.setType(Material.GLASS,false);if(wall.getType()==Material.GLASS)directedChanges++;windows++;
                    renovation="replacing wall with window";nav.setWorkState(renovation);
                    upgradeRetry=10;return true;
                }
            }
        }
        upgradeRetry=30;return false;
    }

    private static final Material[] DOORS = {
        Material.OAK_DOOR, Material.SPRUCE_DOOR, Material.BIRCH_DOOR, Material.JUNGLE_DOOR,
        Material.ACACIA_DOOR, Material.DARK_OAK_DOOR, Material.MANGROVE_DOOR,
        Material.CHERRY_DOOR, Material.PALE_OAK_DOOR
    };

    static boolean woodenDoor(Material m){
        for(Material d:DOORS)if(d==m)return true;
        return false;
    }

    private static boolean validDoor(Block block,int half){
        return woodenDoor(block.getType()) && block.getBlockData() instanceof Door d
                && d.getHalf()==(half==0?Bisected.Half.BOTTOM:Bisected.Half.TOP);
    }

    Location doorway(){
        return site==null?null:room!=null?room.door.clone():site.clone().add(0,0,-1);
    }

    boolean emergencyDoor(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork){
        if(site==null||upgradeRetry>0)return false;
        Location planned=site.clone().add(0,0,-1);
        if(!loaded(site.getWorld(),planned.getBlockX(),planned.getBlockZ(),planned.getBlockX(),planned.getBlockZ()))return false;
        if(door&&pairedDoor(planned.getBlock(),planned.getBlock().getRelative(0,1,0)))return false;
        if(room!=null&&pairedDoor(room.door.getBlock(),room.door.getBlock().getRelative(0,1,0)))return false;
        boolean ready=false;for(Material m:DOORS)if(bag.count(m)>0){ready=true;break;}
        return ready&&installDoor(body,nav,bag,woodwork);
    }
    private boolean installDoor(Mannequin body,WanderController nav,Backpack bag,Woodwork woodwork){
        Location here=body.getLocation();
        Material material=null;
        for(Material m:DOORS)if(bag.count(m)>0){material=m;break;}
        if(material==null){
            for(int j=0;j<PLANKS.length;j++){
                if(bag.count(PLANKS[j])>=6)
                    return furnishRecipe(nav,bag,Map.of(PLANKS[j],6),DOORS[j],3);
            }
            return furnishSupplies(here,nav,bag,woodwork);
        }
        World w=site.getWorld();int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        if(!loaded(w,x-2,z-2,x+3,z+3)){upgradeRetry=30;return false;}
        Block bottom=w.getBlockAt(x,y,z-1),top=w.getBlockAt(x,y+1,z-1);
        // Repair only a mismatched surviving wooden half, never overwrite another block.
        if((!bottom.getType().isAir()&&!validDoor(bottom,0))||
                (!top.getType().isAir()&&!validDoor(top,1))||
                !floor(w.getBlockAt(x,y-1,z-1).getType())){
            renovation="doorway obstructed";upgradeRetry=50;return false;
        }
        if(validDoor(bottom,0)&&validDoor(top,1)&&bottom.getType()==top.getType()){
            door=true;return false;
        }
        BoundingBox box=new BoundingBox(x,y,z-1,x+1,y+2,z);
        if(body.getBoundingBox().overlaps(box)||!annexVisible(body.getEyeLocation(),bottom,false)){
            List<Location> stands=new ArrayList<>();
            for(int a=-2;a<=2;a++)for(int zoff=-3;zoff<=1;zoff++){
                Location stand=site.clone().add(a,0,zoff);
                if(a==0&&zoff==-1||!nav.canStand(stand)||!annexVisible(stand.clone().add(0,1.62,0),bottom,false))continue;
                stands.add(stand);
            }
            stands.sort(java.util.Comparator.comparingDouble(here::distanceSquared));
            for(Location stand:stands)if(nav.approach(body,stand)){renovation="walking to clear door placement";nav.setWorkState(renovation);return true;}
            renovation="door work position blocked";upgradeRetry=20;return false;
        }
        for(var e:body.getNearbyEntities(4,4,4))
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){upgradeRetry=20;return false;}
        if(!bag.consumePlain(material,1)){upgradeRetry=30;return false;}
        Door lower=(Door)material.createBlockData();
        lower.setHalf(Bisected.Half.BOTTOM);lower.setFacing(BlockFace.NORTH);
        lower.setHinge(Door.Hinge.LEFT);lower.setOpen(false);lower.setPowered(false);
        Door upper=(Door)lower.clone();upper.setHalf(Bisected.Half.TOP);
        bottom.setBlockData(lower,false);top.setBlockData(upper,false);
        if(bottom.getType()==material&&top.getType()==material)directedChanges+=2;
        door=true;inspectionClock=0;renovation="installed wooden door";nav.setWorkState(renovation);upgradeRetry=10;
        return true;
    }

    private boolean furnishSupplies(Location here,WanderController nav,Backpack bag,Woodwork woodwork){
        renovation="collecting furnishing materials";
        boolean made=gather(here,nav,bag,woodwork);
        if(!made)upgradeRetry=15;
        return made;
    }

    private boolean woodenRecipe(Location here,WanderController nav,Backpack bag,Woodwork woodwork,
                                 int count,Material output,int amount){
        // Chest and sticks can mix wood types, as can the crafting table.
        Map<Material,Integer> ingredients=new EnumMap<>(Material.class);
        int remaining=count;
        for(Material p:PLANKS){
            int n=Math.min(remaining,bag.count(p));
            if(n>0)ingredients.put(p,n);
            remaining-=n;
            if(remaining==0)break;
        }
        if(remaining>0)return furnishSupplies(here,nav,bag,woodwork);
        return furnishRecipe(nav,bag,ingredients,output,amount);
    }

    private boolean furnishRecipe(WanderController nav,Backpack bag,Map<Material,Integer> ingredients,
                                  Material output,int amount){
        boolean ok=bag.craft(ingredients,new ItemStack(output,amount));
        renovation=ok?"crafted "+output.name():"furnishing recipe unavailable";
        nav.setWorkState(renovation);upgradeRetry=ok?10:30;return ok;
    }

    private boolean placeFurnishing(Mannequin body,WanderController nav,Backpack bag,Material material,int a,int b){
        Location here=body.getLocation();World w=site.getWorld();
        int x=site.getBlockX(),y=site.getBlockY(),z=site.getBlockZ();
        if(!loaded(w,x-2,z-2,x+3,z+3)||here.distanceSquared(site)>.12){
            renovation="returning to furnish home";
            if(nav.approach(body,site)){nav.setWorkState(renovation);return true;}
            upgradeRetry=30;return false;
        }
        Block block=w.getBlockAt(x+a,y,z+b);
        if(!block.getType().isAir()||!floor(w.getBlockAt(x+a,y-1,z+b).getType())){
            renovation="furnishing position blocked";upgradeRetry=50;return false;
        }
        BoundingBox box=new BoundingBox(block.getX(),block.getY(),block.getZ(),
                block.getX()+1,block.getY()+1,block.getZ()+1);
        if(body.getBoundingBox().overlaps(box)){upgradeRetry=20;return false;}
        for(var e:body.getNearbyEntities(4,4,4))
            if(e instanceof LivingEntity&&e.getBoundingBox().overlaps(box)){upgradeRetry=20;return false;}
        if(!bag.consumePlain(material,1)){upgradeRetry=30;return false;}
        block.setType(material,false);
        if(block.getType()==material)directedChanges++;
        if(material==Material.TORCH)lit=true;
        if(material==Material.CRAFTING_TABLE)workbench=true;
        if(material==Material.CHEST){chest=true;StorageBrain.markNew(block);}
        renovation="installed "+material.name();nav.setWorkState(renovation);upgradeRetry=10;
        return true;
    }

    private boolean soilGather;
    boolean gatherGardenSoil(Mannequin body,WanderController nav,Backpack bag){
        if(site==null||body.getLocation().distanceSquared(site)>24*24||bag.count(Material.DIRT)>=12||!nav.mineBudgetAvailable())return false;
        if(System.currentTimeMillis()<nextRepairSupplySearch)return false;
        soilGather=true;repairGather=true;long before=bag.revision();
        try{boolean ok=gatherSand(body,nav,bag);if(ok&&bag.revision()!=before)nav.countMineEdit();if(!ok)nextRepairSupplySearch=System.currentTimeMillis()+3000;return ok;}
        finally{soilGather=false;repairGather=false;}
    }
    boolean gatherRepairSand(Mannequin body,WanderController nav,Backpack bag){
        if(site==null||body.getLocation().distanceSquared(site)>12*12||bag.usedSlots()>=26)return false;
        if(System.currentTimeMillis()<nextRepairSupplySearch)return false;
        repairGather=true;
        try{boolean ok=gatherSand(body,nav,bag);repairSupplyState=renovation;if(!ok)nextRepairSupplySearch=System.currentTimeMillis()+3000;return ok;}finally{repairGather=false;}
    }
    private boolean gatherSand(Mannequin body,WanderController nav,Backpack bag){
        Location here=body.getLocation();World w=here.getWorld();
        if(sandTarget==null||!sandAllowed(sandTarget,here)||!nav.mineEditAllowed(sandTarget.getBlock())){
            sandTarget=null;double best=Double.POSITIVE_INFINITY;
            int radius=repairGather?10:5;
            for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
                int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
                if(!w.isChunkLoaded(x>>4,z>>4))continue;
                for(int h=-1;h<=1;h++){
                    Location candidate=new Location(w,x,here.getBlockY()+h,z);
                    if(!sandAllowed(candidate,here)||!nav.mineEditAllowed(candidate.getBlock())||nav.targetDeferred(candidate.clone().add(.5,.5,.5),true))continue;
                    double d=here.distanceSquared(candidate.clone().add(.5,.5,.5));
                    if(d<best){best=d;sandTarget=candidate;}
                }
            }
        }
        if(sandTarget==null){
            renovation="searching for sand";upgradeRetry=40;return false;
        }
        Location center=sandTarget.clone().add(.5,.5,.5);
        var delta=center.toVector().subtract(body.getEyeLocation().toVector());
        double d=delta.length();
        boolean reach=false;
        if(d>.01&&d<=2.65){
            Location eye=body.getEyeLocation();
            boolean chunks=true;
            for(int cx=Math.min(eye.getBlockX(),sandTarget.getBlockX())>>4;cx<=Math.max(eye.getBlockX(),sandTarget.getBlockX())>>4;cx++)
                for(int cz=Math.min(eye.getBlockZ(),sandTarget.getBlockZ())>>4;cz<=Math.max(eye.getBlockZ(),sandTarget.getBlockZ())>>4;cz++)
                    if(!w.isChunkLoaded(cx,cz))chunks=false;
            if(chunks){
                var hit=w.rayTraceBlocks(eye,delta.normalize(),d,FluidCollisionMode.NEVER,true);
                reach=hit!=null&&hit.getHitBlock()!=null&&hit.getHitBlock().getLocation().equals(sandTarget);
            }
        }
        if(!reach){
            renovation="walking to repair or glass material";
            if(nav.approachWood(body,center)){nav.setWorkState(renovation);return true;}
            renovation="material route unavailable";sandTarget=null;upgradeRetry=40;return false;
        }
        Block block=sandTarget.getBlock();
        for(var e:body.getNearbyEntities(4,4,4)){
            Location feet=e.getLocation();
            if(e instanceof LivingEntity&&feet.getBlockX()==block.getX()&&feet.getBlockZ()==block.getZ()
                    &&Math.abs(feet.getY()-block.getY()-1)<.25){sandTarget=null;upgradeRetry=30;return false;}
        }
        boolean soft=block.getType()==Material.SAND||block.getType()==Material.DIRT||block.getType()==Material.GRASS_BLOCK;
        Material shovel=CraftingBrain.bestTool(bag,soft?"SHOVEL":"PICKAXE");
        if(!soft&&shovel==null){sandTarget=null;return false;}
        var drops=new ArrayList<>(shovel==null?block.getDrops():block.getDrops(bag.tool(shovel)));
        if(!drops.isEmpty()&&(shovel==null?bag.addAll(drops):bag.useToolAll(shovel,drops))){
            block.setType(Material.AIR,true);sandTarget=null;body.swingMainHand();nav.penTerrainChanged();
            renovation="collected repair or glass material";nav.setWorkState(renovation);return true;
        }
        sandTarget=null;upgradeRetry=30;return false;
    }

    private boolean sandAllowed(Location p,Location here){
        World w=p.getWorld();int x=p.getBlockX(),y=p.getBlockY(),z=p.getBlockZ();
        if(y<=w.getMinHeight()||y+1>=w.getMaxHeight()||!w.isChunkLoaded(x>>4,z>>4)
                ||!w.getWorldBorder().isInside(p.clone().add(.5,.5,.5)))return false;
        if(Math.abs(x-site.getBlockX())<=4&&Math.abs(z-site.getBlockZ())<=4)return false;
        if(x==here.getBlockX()&&z==here.getBlockZ()&&y<=here.getBlockY())return false;
        Material m=p.getBlock().getType();
        if(repairGather&&p.distanceSquared(site)>(soilGather?24*24:11*11))return false;
        if(soilGather){
            if(m!=Material.DIRT&&m!=Material.GRASS_BLOCK)return false;
            if(Math.max(Math.abs(x-site.getBlockX()),Math.abs(z-site.getBlockZ()))<=12)return false;
            // Borrow only raised soil outside the home courtyard, not the
            // normal walking surface or the bottom of a new pit.
            // A shallow, supported borrow terrace outside the courtyard is
            // also useful when no raised hill exists; never deepen it below
            // one block under the planned settlement ground.
            if(y<site.getBlockY()-1)return false;
            int exits=0;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
                int a=x+d[0],c=z+d[1];if(!w.isChunkLoaded(a>>4,c>>4))return false;
                if(w.getBlockAt(a,y-1,c).getType().isOccluding()&&w.getBlockAt(a,y,c).getType().isAir()&&w.getBlockAt(a,y+1,c).getType().isAir())exits++;
            }
            if(y<site.getBlockY()&&exits==0)return false;
            if(!w.getBlockAt(x,y+1,z).getType().isAir()||!w.getBlockAt(x,y-1,z).getType().isOccluding())return false;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
                int a=x+d[0],c=z+d[1];if(!w.isChunkLoaded(a>>4,c>>4))return false;
                for(int h=-1;h<=1;h++){Block b=w.getBlockAt(a,y+h,c);if(b.isLiquid()||b.getType()==Material.FARMLAND||b.getType()==Material.WHEAT||b.getType()==Material.CARROTS||b.getType()==Material.SWEET_BERRY_BUSH||b.getBlockData() instanceof org.bukkit.block.data.Waterlogged wet&&wet.isWaterlogged())return false;}
            }
        }
        return (m==Material.SAND||repairGather&&(m==Material.STONE||m==Material.COBBLESTONE||m==Material.SANDSTONE||m==Material.DIRT||m==Material.GRASS_BLOCK))&&w.getBlockAt(x,y+1,z).getType().isAir();
    }

    private static Block findTree(Location here, WanderController wander, Woodwork woodwork) {
        World w = here.getWorld();
        int y = here.getBlockY();
        Block best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (int dx = -6; dx <= 6; dx++)
            for (int dz = -6; dz <= 6; dz++) {
                int x = here.getBlockX() + dx, z = here.getBlockZ() + dz;
                if (!w.isChunkLoaded(x>>4,z>>4)) continue;
                for (int h = -1; h <= 3; h++) {
                    if (y+h < w.getMinHeight() || y+h >= w.getMaxHeight()) continue;
                    Block block = w.getBlockAt(x,y+h,z);
                    boolean log = false;
                    for (Material m : LOGS) if (block.getType() == m) { log = true; break; }
                    if (!log || !wander.inWorkArea(block.getLocation()) || woodwork.isDeferred(block)) continue;
                    if (h == -1 && x == here.getBlockX() && z == here.getBlockZ()) continue;
                    double d = here.distanceSquared(block.getLocation().add(.5,.5,.5));
                    if (d >= distance) continue;
                    best = block; distance = d;
                }
            }
        return best;
    }

}
