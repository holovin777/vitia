package com.holovin.vitia;

import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Locale;
import java.util.logging.Logger;

/** Durable statistics only; no goal selection or mailbox access. */
final class ExperienceStore {
private static final long LIMIT=1_000_000_000_000L;
private static final class Experience {
    long probes,activeTicks,changes;
}
private final EnumMap<LifePlanner.Goal,Experience> experience=new EnumMap<>(LifePlanner.Goal.class);
private final Path file;
private final Logger logger;
private boolean readable=true,dirty;
    ExperienceStore(Path file,Logger logger){
        this.file=file;this.logger=logger;
        for(LifePlanner.Goal g:LifePlanner.Goal.values())experience.put(g,new Experience());
        load();
    }
    void observe(LifePlanner.Goal goal,boolean handled,long inventoryChanges){
    Experience e=experience.get(goal);
    e.probes=Math.min(LIMIT,e.probes+1);
    if(handled){
        e.activeTicks=Math.min(LIMIT,e.activeTicks+1);
    }
    if(inventoryChanges>0)e.changes+=Math.min(LIMIT-e.changes,inventoryChanges);
    dirty=true;
}

    void describeInto(StringBuilder s){
    s.append("\nExperience (active seconds / inventory transactions):");
    for(LifePlanner.Goal g:LifePlanner.Goal.values()){
        Experience e=experience.get(g);
        if(e.probes>0)s.append("\n").append(g).append(": ")
                .append(String.format(Locale.ROOT,"%.1f",e.activeTicks/10.0))
                .append(" s / ").append(e.changes);
    }
    if(!readable)s.append("\nExperience file unavailable; session only.");
    }
private void load(){
    if(!Files.exists(file))return;
    try{
        YamlConfiguration yaml=new YamlConfiguration();
        yaml.load(file.toFile());
        if(yaml.getInt("format",-1)!=1)throw new IllegalArgumentException("unknown experience format");
        for(LifePlanner.Goal g:LifePlanner.Goal.values()){
            String key="goals."+g.name();
            Experience e=experience.get(g);
            if((g==LifePlanner.Goal.SUPPLY||g==LifePlanner.Goal.REPAIR||g==LifePlanner.Goal.LANDSCAPE||g==LifePlanner.Goal.WORKSHOP||g==LifePlanner.Goal.STORAGE||g==LifePlanner.Goal.MINE||g==LifePlanner.Goal.PEN||g==LifePlanner.Goal.EXPAND||g==LifePlanner.Goal.HERD||g==LifePlanner.Goal.ESTATE)&&!yaml.contains(key))continue; // migrate v1.0.x experience
            e.probes=number(yaml,key+".probes");
            e.activeTicks=number(yaml,key+".activeTicks");
            e.changes=number(yaml,key+".changes");
            if(e.activeTicks>e.probes)throw new IllegalArgumentException("invalid activity counts");
        }
    }catch(Exception e){
        for(LifePlanner.Goal g:LifePlanner.Goal.values())experience.put(g,new Experience());
        readable=false;logger.warning("Cannot load Vitia experience; original file preserved: "+e);
    }
}

private static long number(YamlConfiguration yaml,String key){
    Object raw=yaml.get(key);
    if(!(raw instanceof Number n))throw new IllegalArgumentException("missing "+key);
    double d=n.doubleValue();
    if(!Double.isFinite(d)||d<0||d>LIMIT||d!=Math.floor(d))throw new IllegalArgumentException("invalid "+key);
    return n.longValue();
}

void save(){
    if(!readable||!dirty)return;
    Path temp=null;
    try{
        YamlConfiguration yaml=new YamlConfiguration();
        yaml.set("format",1);
        for(LifePlanner.Goal g:LifePlanner.Goal.values()){
            String key="goals."+g.name();Experience e=experience.get(g);
            yaml.set(key+".probes",e.probes);
            yaml.set(key+".activeTicks",e.activeTicks);
            yaml.set(key+".changes",e.changes);
        }
        Files.createDirectories(file.getParent());
        temp=Files.createTempFile(file.getParent(),"experience-",".tmp");
        Files.writeString(temp,yaml.saveToString(),StandardCharsets.UTF_8);
        Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        dirty=false;
    }catch(Exception e){logger.warning("Cannot save Vitia experience: "+e);}
    finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
}
}
