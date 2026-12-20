package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.Rail;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.inventory.ItemStack;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/** First real surface rail project: a reversible straight dry corridor between public facilities. */
final class PublicRailway {
    static final int MIN_LENGTH=5,MAX_LENGTH=16;
    private static final int[][] DIR={{1,0},{-1,0},{0,1},{0,-1}};
    private final Path file;
    private final Logger logger;
    private final List<PirateLedger.Cell> route=new ArrayList<>();
    private boolean readable=true;
    private long nextProbe;
    private List<PirateLedger.Cell> retired=List.of();
    private int surveys,plans,placed,verified,deferrals,invalidChecks,replans;
    private String state="awaiting a public mine and warehouse corridor";
    PublicRailway(Path file,Logger logger){
        this.file=file;this.logger=logger;
        if(Files.exists(file))try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            for(String raw:y.getStringList("route"))route.add(PirateLedger.Cell.decode(raw));
            if(!route.isEmpty()&&!valid(route))throw new IllegalArgumentException("Invalid route");
        }catch(Exception e){route.clear();readable=false;logger.warning("Public railway plan preserved after read error");}
    }
    static boolean valid(List<PirateLedger.Cell> cells){
        if(cells.size()<MIN_LENGTH||cells.size()>MAX_LENGTH)return false;
        var a=cells.get(0);var b=cells.get(1);int dx=b.x()-a.x(),dz=b.z()-a.z();
        if(Math.abs(dx)+Math.abs(dz)!=1)return false;
        for(int i=0;i<cells.size();i++){var c=cells.get(i);if(!a.world().equals(c.world())||c.y()!=a.y()||c.x()!=a.x()+dx*i||c.z()!=a.z()+dz*i)return false;}
        return true;
    }
    private boolean save(){
        Path temp=null;
        try{
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"railway-",".tmp");
            YamlConfiguration y=new YamlConfiguration();y.set("route",route.stream().map(PirateLedger.Cell::encode).toList());
            Files.writeString(temp,y.saveToString());Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return true;
        }catch(Exception e){logger.warning("Public railway plan could not be saved");return false;}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
    String describe(){return "Railway: "+state+" | Rail surveys: "+surveys+" | Rail plans: "+plans+" | Rail blocks placed: "+placed+" | Verified rail blocks: "+verified+" | Planned rail blocks: "+route.size()+" | Rail deferrals: "+deferrals+" | Rail replans: "+replans;}
    private boolean plan(Mannequin body,WanderController nav,Location mine,List<Location> stores){
        if(mine==null||stores.isEmpty())return false;
        surveys++;World w=body.getWorld();if(!w.equals(mine.getWorld()))return false;
        for(Location chest:stores){
            if(!w.equals(chest.getWorld())||chest.distanceSquared(mine)>28*28)continue;
            for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++)for(int dy=-1;dy<=4;dy++){
                Location first=new Location(w,mine.getBlockX()+.5+dx,mine.getBlockY()+dy,mine.getBlockZ()+.5+dz);
                if(!nav.publicRailCell(first)||first.distanceSquared(mine)>49)continue;
                for(int[] d:DIR){
                    // Reject directions which cannot approach this owned facility.
                    Location far=first.clone().add((MAX_LENGTH-1)*d[0],0,(MAX_LENGTH-1)*d[1]);
                    double perpendicular=d[0]==0?Math.abs(chest.getX()-first.getX()):Math.abs(chest.getZ()-first.getZ());
                    double dot=(chest.getX()-first.getX())*d[0]+(chest.getZ()-first.getZ())*d[1];
                    if(perpendicular>6||dot<0||dot>MAX_LENGTH+6||Math.abs(chest.getY()-far.getY())>6)continue;
                    List<PirateLedger.Cell> cells=new ArrayList<>();
                    for(int i=0;i<MAX_LENGTH;i++){
                        Location next=first.clone().add(i*d[0],0,i*d[1]);
                        if(!nav.publicRailCell(next))break;
                        cells.add(PirateLedger.Cell.of(next));
                        if(cells.size()>=MIN_LENGTH&&next.distanceSquared(chest)<=36&&nav.dryVisitReachable(body.getLocation(),first)){
                            if(cells.equals(retired))continue;
                            route.addAll(cells);if(!save()){route.clear();return false;}plans++;return true;
                        }
                    }
                }
            }
        }
        return false;
    }
    boolean tick(Mannequin body,WanderController nav,Backpack bag,Location mine,List<Location> stores,boolean craft){
        long now=System.currentTimeMillis();if(!readable||now<nextProbe)return false;
        if(route.isEmpty()){
            if(!plan(body,nav,mine,stores)){nextProbe=now+120000;deferrals++;state="no verified flat public corridor";return false;}
        }
        World w=body.getWorld();verified=0;Location missing=null;
        for(var cell:route){
            Location p=cell.at(w);
            if(p==null||!w.isChunkLoaded(p.getBlockX()>>4,p.getBlockZ()>>4)){
                nextProbe=now+90000;state="waiting for loaded railway corridor";return false;
            }
            if(!nav.publicRailCell(p)){
                nextProbe=now+90000;deferrals++;state="public corridor changed or protected";
                if(++invalidChecks>=3){
                    // Retire only the plan, never remove physical rails or alter protected terrain.
                    var previous=List.copyOf(route);route.clear();
                    if(save()){retired=previous;replans++;invalidChecks=0;verified=0;state="retired obsolete corridor; seeking alternative";}
                    else route.addAll(previous);
                }
                return false;
            }
            if(p.getBlock().getType()==Material.RAIL){verified++;continue;}
            if(missing==null)missing=p;
        }
        invalidChecks=0;
        if(missing==null){nextProbe=now+120000;state="verified track complete; cart operation not yet implemented";return false;}
        if(bag.count(Material.RAIL)==0){
            if(!craft){nextProbe=now+60000;return false;}
            if(nav.visibleStoredSupply(Material.RAIL)>0&&nav.fetchSupply(body,bag,Material.RAIL,16))return true;
            if(bag.count(Material.IRON_INGOT)<14){
                if(nav.visibleStoredSupply(Material.IRON_INGOT)>=22&&nav.fetchSupply(body,bag,Material.IRON_INGOT,14))return true;
                nextProbe=now+90000;state="waiting for surplus iron; working stock protected";return false;
            }
            if(bag.count(Material.STICK)<1){nextProbe=now+60000;state="waiting for rail sticks";return false;}
            if(!bag.has(Material.CRAFTING_TABLE)){int access=nav.workshopAccess(body,bag);if(access!=2){nextProbe=access==1?0:now+60000;return access==1;}}
            if(bag.craft(Map.of(Material.IRON_INGOT,6,Material.STICK,1),new ItemStack(Material.RAIL,16))){state="crafted sixteen real rails";return true;}
            nextProbe=now+90000;return false;
        }
        if(body.getLocation().distanceSquared(missing)>0.12){
            if(nav.visitWalk(body,missing)){state="walking to public track work cell";return true;}
            nextProbe=now+90000;deferrals++;return false;
        }
        if(missing.getWorld().getNearbyEntities(missing.clone().add(0,.5,0),.7,1,.7).stream().anyMatch(x->x instanceof LivingEntity&&x!=body)){nextProbe=now+30000;return false;}
        if(!bag.consumePlain(Material.RAIL,1))return false;
        Rail data=(Rail)Material.RAIL.createBlockData();
        data.setShape(route.get(0).x()==route.get(1).x()?Rail.Shape.NORTH_SOUTH:Rail.Shape.EAST_WEST);
        missing.getBlock().setBlockData(data,false);placed++;verified++;body.swingMainHand();state="laying real public rails";return true;
    }
}
