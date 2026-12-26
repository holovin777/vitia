package com.holovin.vitia;

import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Locale;
import java.util.logging.Logger;

/** Physical capability reporting, Intelligence request authorization and durable activity statistics. */
final class LifePlanner {
    enum Goal { FOOD, HUNT, COOK, FARM, BUILD, WOOD, RENEW, MEMORY, REST, EXPLORE, EVADE, SUPPLY, REPAIR, LANDSCAPE, WORKSHOP, STORAGE, MINE, PEN, EXPAND, HERD, ESTATE }
    private final ExperienceStore experience;
    private Goal active=Goal.EXPLORE;
    private final IntelligenceGateway gateway=new IntelligenceGateway();
    void attachGoalInbox(GoalInbox inbox){gateway.attachGoalInbox(inbox);}
    void blocked(PhysicalCapabilities.Reason reason){gateway.blocked(reason);}
    void beginTick(){gateway.beginTick();}
    GoalInbox.Request physicalOrder(PhysicalCapabilities sample,double food,double health){return gateway.physicalOrder(sample,food,health);}
    void endTick(){gateway.endTick();}
    boolean directorEnabled(){return gateway.directorEnabled();}
    GoalInbox.Request explorationOffer(boolean available,double food,double health){return gateway.explorationOffer(available,food,health);}
    boolean explorationPending(GoalInbox.Request request){return gateway.explorationPending(request);}
    void explorationResult(GoalInbox.Request request,boolean arrived){gateway.explorationResult(request,arrived);}
    boolean authorized(GoalInbox.Request request){return gateway.authorized(request);}
    void completeMaintenance(GoalInbox.Request request,boolean changed){gateway.completeMaintenance(request,changed);}
    void completeWork(GoalInbox.Request request,int units){gateway.completeWork(request,units);}
    void completeMine(GoalInbox.Request request,int mined){gateway.completeMine(request,mined);}
    void completeOrder(GoalInbox.Request request,boolean handled,double food,int reserve,int logs){gateway.completeOrder(request,handled,food,reserve,logs);}
    private String phase="unknown";
    void observeWorldTime(long time){phase=time<0?"unknown":time>=12000&&time<23000?"night":"day";}

    LifePlanner(Path file,Logger logger){
        experience=new ExperienceStore(file,logger);
    }

    Goal active(){return active;}
    void resetSession(){active=Goal.EXPLORE;}

    void observe(Goal goal,boolean handled,long inventoryChanges){
        experience.observe(goal,handled,inventoryChanges);
        if(handled)active=goal;
    }

    String describe(){
        StringBuilder s=new StringBuilder("Plan: ").append(active).append(" | ").append(phase);
        gateway.describeInto(s);
        experience.describeInto(s);
        return s.toString();
    }

    void save(){experience.save();}

    /** Mailbox authorization and physical feedback only. */
    private static final class IntelligenceGateway {
        private GoalInbox goalInbox;
        void attachGoalInbox(GoalInbox inbox){goalInbox=inbox;}
        private java.util.Set<GoalInbox.Intent> tickOffers;
        private int directorSurveyArrivals,directorSurveyFailures;
        private PhysicalCapabilities physical=new PhysicalCapabilities(PhysicalCapabilities.Reason.CONTROLLER_BUSY);
        void blocked(PhysicalCapabilities.Reason reason){
            physical=new PhysicalCapabilities(reason);
            if(tickOffers!=null)tickOffers=java.util.Set.of();
        }
        void beginTick(){
            tickOffers=java.util.Set.of();
            blocked(PhysicalCapabilities.Reason.SAFETY);
        }
        GoalInbox.Request physicalOrder(PhysicalCapabilities sample,double food,double health){
            if(!directorEnabled()){blocked(PhysicalCapabilities.Reason.MAILBOX_OFF);return null;}
            physical=sample;
            var choices=sample.offers();
            offer(choices);
            return goalInbox.eligiblePhysical(choices,food,health);
        }
        void endTick(){
            if(goalInbox!=null&&tickOffers!=null)goalInbox.capabilities(tickOffers,physical);
            tickOffers=null;
        }
        private void offer(java.util.Set<GoalInbox.Intent> choices){
            if(tickOffers!=null)tickOffers=java.util.Set.copyOf(choices);
            else if(goalInbox!=null)goalInbox.capabilities(choices);
        }
        boolean directorEnabled(){return goalInbox!=null&&goalInbox.directorEnabled();}
        GoalInbox.Request explorationOffer(boolean available,double food,double health){
            // This is a separate, verified idle/standby opportunity, not a rank hint.
            offer(available&&directorEnabled()?java.util.Set.of(GoalInbox.Intent.EXPLORE):java.util.Set.of());
            if(!available||!directorEnabled())return null;
            var r=goalInbox.eligible(true,false,food,health,false);
            return r!=null&&r.intent()==GoalInbox.Intent.EXPLORE?r:null;
        }
        boolean explorationPending(GoalInbox.Request request){
            return directorEnabled()&&goalInbox.isPending(request);
        }
        void explorationResult(GoalInbox.Request request,boolean arrived){
            if(!explorationPending(request))return;
            goalInbox.finish(request,arrived?"HANDLED":"PROBED",0,0);
            if(arrived)directorSurveyArrivals++;else directorSurveyFailures++;
        }
        boolean authorized(GoalInbox.Request request){
            return directorEnabled()&&goalInbox.isPending(request);
        }
        void completeMaintenance(GoalInbox.Request request,boolean changed){if(authorized(request))goalInbox.finishMaintenance(request,changed);}
        void completeWork(GoalInbox.Request request,int units){if(authorized(request))goalInbox.finishWork(request,units);}
        void completeMine(GoalInbox.Request request,int mined){if(authorized(request))goalInbox.finishMine(request,mined);}
        void completeOrder(GoalInbox.Request request,boolean handled,double food,int reserve,int logs){
            goalInbox.finish(request,handled?"HANDLED":"PROBED",handled?food:0,handled?reserve:0,handled?logs:0);
        }
        void describeInto(StringBuilder s){
            s.append("\nPhysical capabilities: ").append(physical.summary());
            if(goalInbox!=null)s.append("\nIntelligence director: ").append(directorEnabled()?"INTELLIGENCE ONLY":"INTELLIGENCE ONLY (waiting)").append(" | Survey arrivals: ").append(directorSurveyArrivals).append(" | Survey interrupted: ").append(directorSurveyFailures);
        }
    }

    /** Durable statistics only; no goal selection or mailbox access. */
    private static final class ExperienceStore {
    private static final long LIMIT=1_000_000_000_000L;
    private static final class Experience {
        long probes,activeTicks,changes;
    }
    private final EnumMap<Goal,Experience> experience=new EnumMap<>(Goal.class);
    private final Path file;
    private final Logger logger;
    private boolean readable=true,dirty;
        ExperienceStore(Path file,Logger logger){
            this.file=file;this.logger=logger;
            for(Goal g:Goal.values())experience.put(g,new Experience());
            load();
        }
        void observe(Goal goal,boolean handled,long inventoryChanges){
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
        for(Goal g:Goal.values()){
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
            for(Goal g:Goal.values()){
                String key="goals."+g.name();
                Experience e=experience.get(g);
                if((g==Goal.SUPPLY||g==Goal.REPAIR||g==Goal.LANDSCAPE||g==Goal.WORKSHOP||g==Goal.STORAGE||g==Goal.MINE||g==Goal.PEN||g==Goal.EXPAND||g==Goal.HERD||g==Goal.ESTATE)&&!yaml.contains(key))continue; // migrate v1.0.x experience
                e.probes=number(yaml,key+".probes");
                e.activeTicks=number(yaml,key+".activeTicks");
                e.changes=number(yaml,key+".changes");
                if(e.activeTicks>e.probes)throw new IllegalArgumentException("invalid activity counts");
            }
        }catch(Exception e){
            for(Goal g:Goal.values())experience.put(g,new Experience());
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
            for(Goal g:Goal.values()){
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
}

