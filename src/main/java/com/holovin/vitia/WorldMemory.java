package com.holovin.vitia;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Mannequin;
import org.bukkit.block.data.Ageable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** Bounded spatial memory, independent of the current entity and loaded chunks. */
final class WorldMemory {
    private static final int CAPACITY=256, WATER_LIMIT=32;
    private static final long DAY=86_400_000L;
    enum Kind { WOOD,WATER,FOOD,ANIMAL,DANGER,HOME,COAST,STRUCTURE }
    private record Key(Kind kind, UUID world,int x,int y,int z) {}
    private record Seen(Key key,int sx,int sy,int sz,long time) {
        Location stand(World w){return new Location(w,sx+.5,sy,sz+.5);}
    }
    private final Path file;
    private final Logger logger;
    private final Map<Key,Seen> entries=new LinkedHashMap<>();
    private final Map<Key,Long> retryAfter=new HashMap<>();
    private record Avoid(Kind kind,Location stand,long until) {}
    private final java.util.ArrayDeque<Avoid> avoided=new java.util.ArrayDeque<>();
    private boolean readable=true,dirty;
    private Seen destination;
    private int retry,journey;
    private String state="observing";

    WorldMemory(Path file,Logger logger){
        this.file=file;this.logger=logger;load();compactWater();
    }

    private static long lifetime(Kind kind){
        return switch(kind){
            case DANGER -> 180_000L;
            case ANIMAL -> 600_000L;
            case WOOD,FOOD -> 7*DAY;
            case WATER,COAST,STRUCTURE -> 30*DAY;
            case HOME -> Long.MAX_VALUE;
        };
    }

    private static boolean fresh(Seen s,long now){
        return s.time()>0 && s.time()<=now && now-s.time()<=lifetime(s.key().kind());
    }

    private void load(){
        if(!Files.exists(file))return;
        try{
            YamlConfiguration yaml=new YamlConfiguration();
            yaml.load(file.toFile());
            if(!yaml.isList("observations"))throw new IllegalArgumentException("missing observations");
            var list=yaml.getStringList("observations");
            if(list.size()>CAPACITY)throw new IllegalArgumentException("memory capacity exceeded");
            for(String line:list){
                String[] p=line.split(",",-1);
                if(p.length!=9)throw new IllegalArgumentException("invalid observation");
                Key key=new Key(Kind.valueOf(p[0]),UUID.fromString(p[1]),Integer.parseInt(p[2]),
                        Integer.parseInt(p[3]),Integer.parseInt(p[4]));
                Seen s=new Seen(key,Integer.parseInt(p[5]),Integer.parseInt(p[6]),Integer.parseInt(p[7]),Long.parseLong(p[8]));
                if(!bounded(key.x(),key.y(),key.z())||!bounded(s.sx(),s.sy(),s.sz()))
                    throw new IllegalArgumentException("invalid coordinates");
                if(fresh(s,System.currentTimeMillis()))entries.put(key,s);
                else dirty=true;
            }
        }catch(Exception e){
            entries.clear();readable=false;
            logger.warning("Cannot load Vitia memory; original file preserved: "+e);
        }
    }

    private static boolean bounded(int x,int y,int z){
        return Math.abs((long)x)<=30_000_000L && Math.abs((long)z)<=30_000_000L && Math.abs((long)y)<=4096;
    }

    void save(){
        if(!readable||!dirty)return;
        Path temp=null;
        try{
            prune();
            var lines=new ArrayList<String>();
            for(Seen s:entries.values()){
                Key k=s.key();
                lines.add(k.kind()+","+k.world()+","+k.x()+","+k.y()+","+k.z()+","
                        +s.sx()+","+s.sy()+","+s.sz()+","+s.time());
            }
            Files.createDirectories(file.getParent());
            temp=Files.createTempFile(file.getParent(),"memory-",".tmp");
            YamlConfiguration yaml=new YamlConfiguration();
            yaml.set("observations",lines);
            Files.writeString(temp,yaml.saveToString(),StandardCharsets.UTF_8);
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            dirty=false;
        }catch(Exception e){logger.warning("Cannot save Vitia memory: "+e);}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }

    private void prune(){
        avoided.removeIf(a->a.until()<=System.currentTimeMillis());
        long now=System.currentTimeMillis();
        if(entries.values().removeIf(s->!fresh(s,now)))dirty=true;
        retryAfter.entrySet().removeIf(e->e.getValue()<=now || !entries.containsKey(e.getKey()));
    }

    // Retain distinct shore areas rather than dozens of nearly identical water cells.
    private static boolean sameShore(Key a,Key b){
        return a.world().equals(b.world())&&Math.abs(a.y()-b.y())<=2
                &&Math.abs(a.x()-b.x())<=4&&Math.abs(a.z()-b.z())<=4;
    }

    private void compactWater(){
        var water=entries.values().stream().filter(s->s.key().kind()==Kind.WATER)
                .sorted(Comparator.comparingLong(Seen::time).reversed()).toList();
        var kept=new ArrayList<Key>();
        for(Seen s:water){
            Key k=s.key();
            if(kept.size()>=WATER_LIMIT||kept.stream().anyMatch(a->sameShore(a,k))){
                entries.remove(k);retryAfter.remove(k);dirty=true;
                if(destination!=null&&destination.key().equals(k))interrupt();
            }else kept.add(k);
        }
    }

    private void remember(Kind kind,Location target,Location stand){
        if(target==null||stand==null||!target.getWorld().equals(stand.getWorld()))return;
        Key key=new Key(kind,target.getWorld().getUID(),target.getBlockX(),target.getBlockY(),target.getBlockZ());
        if(!bounded(key.x(),key.y(),key.z()))return;
        long now=System.currentTimeMillis();
        if(kind==Kind.WATER){
            for(Seen s:entries.values()){
                if(s.key().kind()==Kind.WATER&&sameShore(s.key(),key)&&now-s.time()<30_000L)return;
            }
        }
        Seen old=entries.get(key);
        if(old!=null && now-old.time()<30_000L)return;
        // Keep only the newest home in each world.
        if(kind==Kind.HOME)entries.keySet().removeIf(k->k.kind()==Kind.HOME&&k.world().equals(key.world())&&!k.equals(key));
        entries.remove(key);
        entries.put(key,new Seen(key,stand.getBlockX(),stand.getBlockY(),stand.getBlockZ(),now));
        if(kind==Kind.WATER)compactWater();
        if(entries.size()>CAPACITY){
            Key victim=entries.keySet().stream().filter(k->k.kind()!=Kind.HOME).findFirst().orElse(entries.keySet().iterator().next());
            entries.remove(victim);retryAfter.remove(victim);
        }
        dirty=true;
    }

    void rememberCoast(Location p,boolean structure){remember(structure?Kind.STRUCTURE:Kind.COAST,p,p);}

    void observe(Mannequin body,Perception perception,Location home){
        Location here=body.getLocation();World w=here.getWorld();
        prune();
        if(perception!=null){
            remember(Kind.WOOD,perception.wood(),here);
            remember(Kind.WATER,perception.water(),here);
            remember(Kind.DANGER,perception.threatPosition(),here);
        }
        if(home!=null)remember(Kind.HOME,home,home);
        Location food=null,animal=null;
        double fd=Double.POSITIVE_INFINITY,ad=Double.POSITIVE_INFINITY;
        for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++){
            int x=here.getBlockX()+dx,z=here.getBlockZ()+dz;
            if(!w.isChunkLoaded(x>>4,z>>4))continue;
            for(int dy=-1;dy<=2;dy++){
                int y=here.getBlockY()+dy;
                if(y<w.getMinHeight()||y>=w.getMaxHeight())continue;
                var block=w.getBlockAt(x,y,z);
                Material m=block.getType();
                if(m==Material.MELON || ((m==Material.SWEET_BERRY_BUSH||m==Material.CARROTS)
                        && block.getBlockData() instanceof Ageable age && age.getAge()==age.getMaximumAge())){
                    Location p=block.getLocation();
                    double d=here.distanceSquared(p);
                    if(d<fd){food=p;fd=d;}
                }
            }
        }
        for(var e:body.getNearbyEntities(8,6,8)){
            if(!(e instanceof Animals)||!e.isValid()||e.isDead())continue;
            Location p=e.getLocation();
            double d=here.distanceSquared(p);
            if(d<ad){animal=p;ad=d;}
        }
        remember(Kind.FOOD,food,here);
        remember(Kind.ANIMAL,animal,here);
    }

    String describe(Location here){
        prune();
        var counts=new EnumMap<Kind,Integer>(Kind.class);
        for(Seen s:entries.values())counts.merge(s.key().kind(),1,Integer::sum);
        StringBuilder out=new StringBuilder("Memory: ").append(entries.size()).append("/").append(CAPACITY)
                .append(" | ").append(state);
        for(Kind kind:Kind.values()){
            out.append("\n").append(kind.name()).append(": ").append(counts.getOrDefault(kind,0));
            if(here!=null)entries.values().stream().filter(s->s.key().kind()==kind
                    && s.key().world().equals(here.getWorld().getUID()))
                    .min(Comparator.comparingDouble(s->distance(here,s.key())))
                    .ifPresent(s->out.append(" | nearest ").append(s.key().x()).append(",")
                            .append(s.key().y()).append(",").append(s.key().z()));
        }
        if(!readable)out.append("\nMemory file unavailable; observations are temporary.");
        return out.toString();
    }

    private static double distance(Location here,Key k){
        double dx=here.getX()-k.x()-.5,dy=here.getY()-k.y(),dz=here.getZ()-k.z()-.5;
        return dx*dx+dy*dy+dz*dz;
    }

    private boolean knownPresent(Seen s,World w){
        Key k=s.key();
        if(k.y()<w.getMinHeight()||k.y()>=w.getMaxHeight())return false;
        if(!w.isChunkLoaded(k.x()>>4,k.z()>>4))return true; // unknown, not absent
        Material m=w.getBlockAt(k.x(),k.y(),k.z()).getType();
        return switch(k.kind()){
            case WOOD -> m.name().endsWith("_LOG")&&!m.name().startsWith("STRIPPED_");
            case WATER -> m==Material.WATER;
            case FOOD -> m==Material.MELON || ((m==Material.CARROTS||m==Material.SWEET_BERRY_BUSH) && w.getBlockAt(k.x(),k.y(),k.z()).getBlockData() instanceof Ageable a && a.getAge()==a.getMaximumAge());
            default -> true;
        };
    }

    private boolean dangerous(Location p){
        for(Seen s:entries.values())if(s.key().kind()==Kind.DANGER
                && s.key().world().equals(p.getWorld().getUID())&&distance(p,s.key())<36)return true;
        return false;
    }

    void interrupt(){
        if(destination!=null&&journey<570){
            long until=System.currentTimeMillis()+45000;
            retryAfter.merge(destination.key(),until,Math::max);
            World w=org.bukkit.Bukkit.getWorld(destination.key().world());
            if(w!=null){if(avoided.size()>=32)avoided.removeFirst();avoided.addLast(new Avoid(destination.key().kind(),destination.stand(w),until));}
        }
        destination=null;journey=0;
    }
    void resetTrip(){interrupt();retry=0;avoided.clear();state="observing";}

    private boolean useful(Kind kind,boolean foodNeeded,boolean woodNeeded,boolean rod){
        return (foodNeeded&&(kind==Kind.FOOD||kind==Kind.ANIMAL||(rod&&kind==Kind.WATER)))
                || (woodNeeded&&kind==Kind.WOOD);
    }

    private boolean avoided(Seen s,World w){
        Location p=s.stand(w);
        for(Avoid a:avoided)if(a.kind()==s.key().kind()&&a.stand().getWorld().equals(w)&&a.stand().distanceSquared(p)<64)return true;
        return false;
    }

    // Aggregate the persisted wood observations into 16x16 forest sectors.
    // Count distinct trunk columns, not each vertical log as a separate tree.
    // Unknown unloaded observations guide exploration only, never block edits.
    Location forestHeading(Location here,Location home,int radius,java.util.function.Predicate<Location> deferredSector){
        World w=here.getWorld();
        record Sector(int x,int z){}
        record Column(int x,int z){}
        Map<Sector,java.util.Set<Column>> trunks=new HashMap<>();
        Map<Sector,Location> stands=new HashMap<>();
        long now=System.currentTimeMillis();
        for(Seen s:entries.values()){
            Key k=s.key();
            if(k.kind()!=Kind.WOOD||!k.world().equals(w.getUID())||!fresh(s,now)||!knownPresent(s,w))continue;
            // The observing position is not the tree. Guide the search toward
            // the actual trunk column, using observed ground height as a hint.
            Location stand=new Location(w,k.x()+.5,Math.min(k.y(),s.sy()),k.z()+.5);
            if(stand.distanceSquared(home)>radius*radius||stand.distanceSquared(here)<16||deferredSector.test(stand)||dangerous(stand))continue;
            Sector sector=new Sector(Math.floorDiv(k.x(),16),Math.floorDiv(k.z(),16));
            trunks.computeIfAbsent(sector,key->new java.util.HashSet<>()).add(new Column(k.x(),k.z()));
            Location old=stands.get(sector);
            if(old==null||stand.distanceSquared(here)<old.distanceSquared(here))stands.put(sector,stand);
        }
        Location best=null;double score=Double.NEGATIVE_INFINITY;
        for(var e:stands.entrySet()){
            Location stand=e.getValue();
            double value=Math.min(12,trunks.get(e.getKey()).size())*8-here.distance(stand)*.6;
            if(value>score){best=stand;score=value;}
        }
        return best;
    }
    // Recall a real, still-loaded log when the local resource search fails.
    // Read-only candidate list. Discovery never marks a tree or consumes a retry.
    List<Location> localTimber(Location here){
        World w=here.getWorld();
        long now=System.currentTimeMillis();
        return entries.values().stream().filter(s->{
            Key k=s.key();
            return k.kind()==Kind.WOOD&&k.world().equals(w.getUID())&&fresh(s,now)
                &&distance(here,k)<=24*24&&retryAfter.getOrDefault(k,0L)<=now
                &&w.isChunkLoaded(k.x()>>4,k.z()>>4)&&knownPresent(s,w);
        }).sorted(Comparator.comparingDouble(s->distance(here,s.key()))).limit(48)
            .map(s->new Location(w,s.key().x(),s.key().y(),s.key().z())).filter(p->!dangerous(p)).toList();
    }

    boolean queueWood(Location here,WanderController nav,Woodwork woodwork){return queueWood(here,nav,woodwork,false);}
    boolean queueWood(Location here,WanderController nav,Woodwork woodwork,boolean supply){
        World w=here.getWorld();
        long now=System.currentTimeMillis();
        List<Seen> candidates=new ArrayList<>();
        int radius=supply?24:48;
        for(Seen s:entries.values()){
            Key k=s.key();
            if(k.kind()!=Kind.WOOD||!k.world().equals(w.getUID())||!fresh(s,now)
                    ||k.y()<w.getMinHeight()||k.y()>=w.getMaxHeight()||!w.isChunkLoaded(k.x()>>4,k.z()>>4))continue;
            if(distance(here,k)>radius*radius||retryAfter.getOrDefault(k,0L)>now||!knownPresent(s,w))continue;
            if(k.x()==here.getBlockX()&&k.z()==here.getBlockZ()&&k.y()==here.getBlockY()-1)continue;
            candidates.add(s);
        }
        candidates.sort(Comparator.comparingDouble(s->distance(here,s.key())));
        Seen best=null;
        int checked=0;
        for(Seen s:candidates){
            Key k=s.key();
            var block=w.getBlockAt(k.x(),k.y(),k.z());
            if(!nav.inWorkArea(block.getLocation())||woodwork.isDeferred(block))continue;
            if(supply){
                if(++checked>12)break;
                if(!woodwork.supplyCandidate(block,here,nav)){
                    retryAfter.put(k,now+30000);
                    continue;
                }
            }
            best=s;break;
        }
        if(best==null)return false;
        Key k=best.key();
        boolean ok=supply?woodwork.markSupply(w.getBlockAt(k.x(),k.y(),k.z()),nav):woodwork.mark(w.getBlockAt(k.x(),k.y(),k.z()),nav);
        if(ok)state="remembered wood queued at "+k.x()+","+k.y()+","+k.z();
        return ok;
    }

    boolean revisit(Mannequin body,WanderController nav,boolean foodNeeded,boolean woodNeeded,boolean rod){
        if(!foodNeeded&&!woodNeeded){interrupt();state="observing";return false;}
        if(retry>0){retry--;return false;}
        Location here=body.getLocation();World w=here.getWorld();
        if(destination!=null && !useful(destination.key().kind(),foodNeeded,woodNeeded,rod))interrupt();
        if(destination==null){
            prune();
            double best=Double.POSITIVE_INFINITY;
            var iterator=entries.values().iterator();
            while(iterator.hasNext()){
                Seen s=iterator.next();Key k=s.key();
                if(!k.world().equals(w.getUID()))continue;
                boolean match=useful(k.kind(),foodNeeded,woodNeeded,rod);
                if(!match||retryAfter.containsKey(k)||avoided(s,w))continue;
                if(!knownPresent(s,w)){iterator.remove();dirty=true;continue;}
                Location p=s.stand(w);
                double d=here.distanceSquared(p);
                if(d<36||dangerous(p))continue;
                double score=d+(k.kind()==Kind.ANIMAL?36:0);
                if(score<best){best=score;destination=s;}
            }
            if(destination==null){state="no useful remembered destination";retry=30;return false;}
            journey=600; // re-evaluate after at most one minute of active travel
        }
        Location target=destination.stand(w);
        state="revisiting "+destination.key().kind().name().toLowerCase(Locale.ROOT);
        if(--journey<=0||here.distanceSquared(target)<.12||!knownPresent(destination,w)
                || !nav.approach(body,target)){
            long until=System.currentTimeMillis()+120_000L;
            retryAfter.put(destination.key(),until);
            if(avoided.size()>=32)avoided.removeFirst();
            avoided.addLast(new Avoid(destination.key().kind(),target,until));
            state="remembered destination exhausted or inaccessible";
            interrupt();retry=15;return false;
        }
        nav.setWorkState(state);return true;
    }
}
