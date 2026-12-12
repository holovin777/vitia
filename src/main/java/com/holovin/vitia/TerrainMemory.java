package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import java.nio.file.*;
import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.logging.Logger;

/** Bounded, persistent graph of actual successful movement, not an omniscient world map. */
final class TerrainMemory {
    private static final int LIMIT=2048, SEARCH=256;
    private record Point(UUID world,int x,int y,int z){
        static Point of(Location p){return new Point(p.getWorld().getUID(),p.getBlockX(),p.getBlockY(),p.getBlockZ());}
        Location at(World w){return new Location(w,x+.5,y,z+.5);}
        String encode(){return world+","+x+","+y+","+z;}
        static Point read(String s){
            String[] a=s.split(",");
            if(a.length!=4)throw new IllegalArgumentException("point");
            Point p=new Point(UUID.fromString(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]));
            if(Math.abs((long)p.x)>30000000||Math.abs((long)p.z)>30000000||Math.abs((long)p.y)>4096)throw new IllegalArgumentException("coordinates");
            return p;
        }
    }
    private record Edge(Point a,Point b){}
    private record Failed(Point point,boolean wood){}
    private final LinkedHashMap<Failed,Long> failures=new LinkedHashMap<>();
    private static final int FAILURE_LIMIT=128;
    private static final long RETRY_MS=120_000L;
    private final LinkedHashMap<Point,Long> waterTraps=new LinkedHashMap<>();
    private final LinkedHashMap<Point,Long> dryTraps=new LinkedHashMap<>();
    private final ArrayDeque<String> incidents=new ArrayDeque<>();
    private long totalDeaths;
    private static final long TRAP_RETRY=24*60*60_000L;
    boolean waterTrap(Location p){return waterTraps.getOrDefault(Point.of(p),0L)>System.currentTimeMillis();}
    void markWaterTrap(Location p){
        Point point=Point.of(p);
        if(waterTrap(p))return;
        waterTraps.put(point,System.currentTimeMillis()+TRAP_RETRY);
        while(waterTraps.size()>128)waterTraps.remove(waterTraps.keySet().iterator().next());
        incident("water trap "+point.encode());
    }
    boolean dryTrap(Location p){return dryTraps.getOrDefault(Point.of(p),0L)>System.currentTimeMillis();}
    void markDryTrap(Location p){
        Point point=Point.of(p);
        if(dryTrap(p))return;
        dryTraps.put(point,System.currentTimeMillis()+TRAP_RETRY);
        while(dryTraps.size()>128)dryTraps.remove(dryTraps.keySet().iterator().next());
        incident("dry trap "+point.encode());
    }
    void incident(String description){
        if(incidents.size()>=64)incidents.removeFirst();
        incidents.addLast(java.time.Instant.now()+" "+description);dirty=true;
    }
    void death(Location p,String cause){totalDeaths++;incident("death "+cause+" at "+Point.of(p).encode());save();}
    String incidentReport(){return "Persistent deaths: "+totalDeaths+" | Remembered water traps: "+waterTraps.values().stream().filter(t->t>System.currentTimeMillis()).count()+" | Remembered dry traps: "+dryTraps.values().stream().filter(v->v>System.currentTimeMillis()).count()+" | Last incident: "+(incidents.isEmpty()?"none":incidents.peekLast());}
    private final Map<Point,Set<Point>> links=new HashMap<>();
    private final LinkedHashMap<Point,Integer> visits=new LinkedHashMap<>(16,.75f,true);
    private final Path file;
    private final Logger logger;
    private boolean dirty,readable=true;
    TerrainMemory(Path file,Logger logger){this.file=file;this.logger=logger;load();}
    int size(){return visits.size();}
    boolean deferred(Location p,boolean wood){
        return failures.getOrDefault(new Failed(Point.of(p),wood),0L)>System.currentTimeMillis();
    }
    void defer(Location p,boolean wood){
        pruneFailures();
        Failed key=new Failed(Point.of(p),wood);
        failures.remove(key);
        failures.put(key,System.currentTimeMillis()+RETRY_MS);
        while(failures.size()>FAILURE_LIMIT)failures.remove(failures.keySet().iterator().next());
        dirty=true;
    }
    private void pruneFailures(){
        if(failures.values().removeIf(until->until<=System.currentTimeMillis()))dirty=true;
    }
    int failedTargets(){pruneFailures();return failures.size();}
    int visits(Location p){return visits.getOrDefault(Point.of(p),0);}
    String describe(){return "Terrain: "+size()+"/"+LIMIT+" mapped cells | "+(links.values().stream().mapToInt(Set::size).sum()/2)+" proven connections | Deferred targets: "+failedTargets()+(readable?"":" | session only");}
    void record(Location a,Location b){
        Point x=Point.of(a),y=Point.of(b);
        if(!adjacent(x,y))return;
        visits.putIfAbsent(x,1);
        visits.merge(y,1,(v,n)->Math.min(1000,v+n));
        links.computeIfAbsent(x,k->new HashSet<>()).add(y);
        links.computeIfAbsent(y,k->new HashSet<>()).add(x);
        while(visits.size()>LIMIT){
            Point old=visits.keySet().iterator().next();visits.remove(old);
            Set<Point> neighbors=links.remove(old);
            if(neighbors!=null)for(Point p:neighbors){Set<Point> l=links.get(p);if(l!=null)l.remove(old);}
        }
        dirty=true;
    }
    private static boolean adjacent(Point a,Point b){
        int horizontal=Math.abs(a.x-b.x)+Math.abs(a.z-b.z),vertical=Math.abs(a.y-b.y);
        return a.world.equals(b.world)&&((horizontal==1&&vertical<=1)||(horizontal==0&&vertical==1));
    }
    // Search previously traversed connections, rechecking current terrain at every edge.
    // For exploration, prefer an actual reachable unvisited neighboring cell.
    List<Location> route(Location start,Location target,BiPredicate<Location,Location> legal,Predicate<Location> land){
        World w=start.getWorld();Point root=Point.of(start);
        if(!links.containsKey(root))return List.of();
        ArrayDeque<Point> queue=new ArrayDeque<>();Map<Point,Point> parent=new HashMap<>();Map<Point,Integer> depth=new HashMap<>();
        queue.add(root);parent.put(root,null);depth.put(root,0);
        Point best=null,frontier=null;double score=Double.POSITIVE_INFINITY;
        int scanned=0;
        while(!queue.isEmpty()&&scanned++<SEARCH){
            Point p=queue.removeFirst();Location here=p.at(w);int d=depth.get(p);
            if(target!=null&&d>0){
                double remaining=here.distanceSquared(target);
                double s=remaining+d*.35;
                if(remaining+1<start.distanceSquared(target)&&s<score){score=s;best=p;}
            }else if(target==null){
                for(int[] dir:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})for(int dy:new int[]{0,1,-1}){
                    Point next=new Point(p.world,p.x+dir[0],p.y+dy,p.z+dir[1]);
                    if(visits.containsKey(next))continue;
                    Location q=next.at(w);
                    if(!land.test(q)||!legal.test(here,q))continue;
                    double s=d+Math.min(12,visits.getOrDefault(p,0))*.25;
                    if(s<score){score=s;best=p;frontier=next;}
                }
            }
            if(target==null){
                for(int dy:new int[]{1,-1}){
                    Point next=new Point(p.world,p.x,p.y+dy,p.z);
                    if(visits.containsKey(next))continue;
                    Location q=next.at(w);
                    if(!land.test(q)||!legal.test(here,q))continue;
                    double s=d+Math.min(12,visits.getOrDefault(p,0))*.25;
                    if(s<score){score=s;best=p;frontier=next;}
                }
            }
            if(d>=48)continue;
            for(Point next:links.getOrDefault(p,Set.of())){
                if(parent.containsKey(next)||!legal.test(here,next.at(w)))continue;
                parent.put(next,p);depth.put(next,d+1);queue.addLast(next);
            }
            if(target==null&&best!=null&&d>score+2)break;
        }
        if(best==null)return List.of();
        ArrayList<Location> out=new ArrayList<>();
        for(Point p=best;!p.equals(root);p=parent.get(p))out.add(p.at(w));
        Collections.reverse(out);
        if(frontier!=null)out.add(frontier.at(w));
        return out;
    }
    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration y=new YamlConfiguration();y.load(file.toFile());
            if(y.getInt("format")!=1)throw new IllegalArgumentException("format");
            var nodes=y.getStringList("cells");var edges=y.getStringList("edges");
            if(nodes.size()>LIMIT||edges.size()>LIMIT*6)throw new IllegalArgumentException("capacity");
            for(String s:nodes){
                String[] a=s.split(";",-1);if(a.length!=2)throw new IllegalArgumentException("cell");
                int n=Integer.parseInt(a[1]);if(n<1||n>1000)throw new IllegalArgumentException("visits");
                visits.put(Point.read(a[0]),n);
            }
            var savedFailures=y.getStringList("failed-targets");
            if(savedFailures.size()>FAILURE_LIMIT)throw new IllegalArgumentException("failure capacity");
            long now=System.currentTimeMillis();
            for(String s:savedFailures){
                String[] a=s.split(";",-1);
                if(a.length!=3||(!a[1].equals("true")&&!a[1].equals("false")))throw new IllegalArgumentException("failure");
                long until=Long.parseLong(a[2]);
                if(until>now&&until<=now+RETRY_MS)failures.put(new Failed(Point.read(a[0]),Boolean.parseBoolean(a[1])),until);
            }
            totalDeaths=Math.max(0,y.getLong("total-deaths",0));
            for(String row:y.getStringList("water-traps")){
                if(waterTraps.size()>=128)break;
                String[] parts=row.split(";",-1);if(parts.length!=2)continue;
                long until=Long.parseLong(parts[1]);
                if(until>now&&until<=now+TRAP_RETRY)waterTraps.put(Point.read(parts[0]),until);
            }
            for(String row:y.getStringList("dry-traps")){
                if(dryTraps.size()>=128)break;
                String[] parts=row.split(";",-1);if(parts.length!=2)continue;
                long until=Long.parseLong(parts[1]);
                if(until>now&&until<=now+TRAP_RETRY)dryTraps.put(Point.read(parts[0]),until);
            }
            for(String event:y.getStringList("incidents")){if(incidents.size()>=64)incidents.removeFirst();incidents.addLast(event);}
            for(String s:edges){
                String[] a=s.split(";",-1);if(a.length!=2)throw new IllegalArgumentException("edge");
                Point x=Point.read(a[0]),z=Point.read(a[1]);
                if(!adjacent(x,z)||!visits.containsKey(x)||!visits.containsKey(z))throw new IllegalArgumentException("connection");
                links.computeIfAbsent(x,k->new HashSet<>()).add(z);
                links.computeIfAbsent(z,k->new HashSet<>()).add(x);
            }
        }catch(Exception e){visits.clear();links.clear();failures.clear();readable=false;logger.warning("Terrain memory preserved; cannot load: "+e);}
    }
    void save(){
        pruneFailures();
        if(!dirty||!readable)return;
        Path tmp=null;
        try{
            Files.createDirectories(file.getParent());tmp=Files.createTempFile(file.getParent(),"terrain-",".tmp");
            List<String> nodes=new ArrayList<>(),edges=new ArrayList<>();
            Set<Edge> seen=new HashSet<>();
            for(var e:visits.entrySet())nodes.add(e.getKey().encode()+";"+e.getValue());
            for(var e:links.entrySet())for(Point p:e.getValue()){
                if(seen.contains(new Edge(p,e.getKey())))continue;
                seen.add(new Edge(e.getKey(),p));edges.add(e.getKey().encode()+";"+p.encode());
            }
            YamlConfiguration y=new YamlConfiguration();y.set("format",1);y.set("cells",nodes);y.set("edges",edges);
            List<String> failed=new ArrayList<>();
            for(var e:failures.entrySet())failed.add(e.getKey().point().encode()+";"+e.getKey().wood()+";"+e.getValue());
            y.set("failed-targets",failed);
            waterTraps.values().removeIf(t->t<=System.currentTimeMillis());
            List<String> traps=new ArrayList<>();
            for(var e:waterTraps.entrySet())traps.add(e.getKey().encode()+";"+e.getValue());
            dryTraps.values().removeIf(until->until<=System.currentTimeMillis());
            List<String> dry=new ArrayList<>();
            for(var e:dryTraps.entrySet())dry.add(e.getKey().encode()+";"+e.getValue());
            y.set("dry-traps",dry);
            y.set("water-traps",traps);y.set("total-deaths",totalDeaths);y.set("incidents",new ArrayList<>(incidents));
            Files.writeString(tmp,y.saveToString());
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);dirty=false;
        }catch(Exception e){logger.warning("Cannot save terrain: "+e);}
        finally{if(tmp!=null)try{Files.deleteIfExists(tmp);}catch(Exception ignored){}}
    }
}
