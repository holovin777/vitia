package com.holovin.vitia;

import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/** Utility AI: explicit needs, small learned preferences, and durable activity statistics. */
final class LifePlanner {
    enum Goal { FOOD, HUNT, COOK, FARM, BUILD, WOOD, RENEW, MEMORY, REST, EXPLORE, EVADE, SUPPLY, REPAIR, LANDSCAPE, WORKSHOP, STORAGE, MINE, PEN, EXPAND, HERD, ESTATE }
    record Candidate(Goal goal,double score) {}
    private static final long LIMIT=1_000_000_000_000L;
    private static final class Experience {
        long probes,activeTicks,changes;
    }
    private final EnumMap<Goal,Experience> experience=new EnumMap<>(Goal.class);
    private final Path file;
    private final Logger logger;
    private boolean readable=true,dirty;
    private Goal active=Goal.EXPLORE;
    private List<Candidate> ranked=List.of();
    private BrainHost brain;
    private GoalInbox goalInbox;
    private ActionLearning actionLearning;
    void attachActionLearning(ActionLearning learning){actionLearning=learning;}
    boolean measureOrdinary(Goal goal){return actionLearning!=null&&actionLearning.enabled()&&ActionLearning.supports(goal);}
    void ordinaryOutcome(Goal goal,boolean handled,double food,int reserve,int wood){if(actionLearning!=null)actionLearning.ordinary(goal,handled,food,reserve,wood);}
    private GoalInbox.Request intelligenceHint;
    private Goal intelligenceHintGoal;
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
        if(intelligenceOnly)blocked(PhysicalCapabilities.Reason.SAFETY);
    }
    GoalInbox.Request physicalOrder(PhysicalCapabilities sample,double food,double health){
        if(!intelligenceOnly||!directorEnabled()){blocked(PhysicalCapabilities.Reason.MAILBOX_OFF);return null;}
        physical=sample;
        var choices=sample.offers();
        offer(choices);
        return goalInbox.eligiblePhysical(choices,food,health);
    }
    void endTick(){
        if(goalInbox!=null&&tickOffers!=null)goalInbox.capabilities(tickOffers,intelligenceOnly?physical:null);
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
    boolean intelligenceProbe(Goal goal){return goal==intelligenceHintGoal&&intelligenceHint!=null&&goalInbox.isPending(intelligenceHint);}
    boolean intelligenceWoodProbe(){return intelligenceHint!=null&&intelligenceHint.intent()==GoalInbox.Intent.GATHER;}
    void intelligenceResult(boolean handled,double foodDelta,int reserveDelta){intelligenceResult(handled,foodDelta,reserveDelta,0);}
    void intelligenceResult(boolean handled,double foodDelta,int reserveDelta,int woodDelta){
        if(intelligenceHint!=null){goalInbox.finish(intelligenceHint,handled?"HANDLED":"PROBED",handled?foodDelta:0,handled?reserveDelta:0,handled?woodDelta:0);intelligenceHint=null;}
    }
    private boolean intelligenceOnly;
    void useIntelligenceOnly(){
        if(brain!=null)throw new IllegalStateException("Brain already attached");
        intelligenceOnly=true;
    }
    boolean intelligenceOnly(){return intelligenceOnly;}
    void attachBrain(BrainHost brain){
        if(intelligenceOnly)throw new IllegalStateException("Brain disabled");
        this.brain=brain;
    }

    boolean authorized(GoalInbox.Request request){
        return intelligenceOnly&&directorEnabled()&&goalInbox.isPending(request);
    }
    void completeMaintenance(GoalInbox.Request request,boolean changed){if(authorized(request))goalInbox.finishMaintenance(request,changed);}
    void completeWork(GoalInbox.Request request,int units){if(authorized(request))goalInbox.finishWork(request,units);}
    void completeMine(GoalInbox.Request request,int mined){if(authorized(request))goalInbox.finishMine(request,mined);}
    void completeOrder(GoalInbox.Request request,boolean handled,double food,int reserve,int logs){
        goalInbox.finish(request,handled?"HANDLED":"PROBED",handled?food:0,handled?reserve:0,handled?logs:0);
    }
    void updateSituation(com.holovin.vitia.api.BrainSituation situation){if(brain!=null)brain.select(situation);}
    com.holovin.vitia.api.BrainWorkPlan workPolicy(){return brain==null?com.holovin.vitia.api.BrainWorkPlan.DEFAULT:brain.work();}
    BrainDecisions operational(){return brain==null?BrainDecisions.DEFAULT:brain.decisions();}
    private int restRetry;
    private String phase="unknown";
    void observeWorldTime(long time){phase=time<0?"unknown":time>=12000&&time<23000?"night":"day";}

    LifePlanner(Path file,Logger logger){
        this.file=file;this.logger=logger;
        for(Goal g:Goal.values())experience.put(g,new Experience());
        load();
    }

    Goal active(){return active;}
    void resetSession(){active=Goal.EXPLORE;ranked=List.of();restRetry=0;}
    void deferRest(){restRetry=100;}

    List<Candidate> rank(double food,double health,int reserve,boolean settled,boolean site,
                         boolean queuedWood,boolean finishingTree,boolean furnace,boolean rawFood,long time,boolean renovation,boolean needRod,boolean needBed,boolean needSeeds,boolean repairPending,boolean rodReady,boolean workshopPending,int storagePriority,int minePriority,boolean needsDoor,boolean expansion,boolean pen,int herdPriority,int estatePriority){
        observeWorldTime(time);
        if(intelligenceOnly)return ranked=List.of();
        intelligenceHint=null;intelligenceHintGoal=null;
        if(restRetry>0)restRetry--;
        boolean night=time>=12000 && time<23000;
        boolean shortage=SurvivalNeeds.wantsFood(reserve);
        boolean urgent=food<=12;
        ArrayList<Candidate> list=new ArrayList<>(10);
        if(shortage){
            // Food is the primary objective even when the hunger bar is full.
            if(site)add(list,Goal.FARM,urgent?200:145);
            add(list,Goal.FOOD,urgent?175:140);
            add(list,Goal.HUNT,urgent?155:130);
            add(list,Goal.MEMORY,urgent?150:120);
            if(site&&needSeeds&&food>6)add(list,Goal.RENEW,urgent?145:125);
            if(needRod)add(list,Goal.SUPPLY,rodReady?185:urgent?135:115);
        }else if(needRod)add(list,Goal.SUPPLY,100);
        else if(needBed&&food>12&&!night)add(list,Goal.SUPPLY,68);
        // Cooking already-collected food outranks searching for more. Do not
        // gate a usable furnace behind smithing or a nearly full hunger bar.
        if(settled && rawFood && furnace)add(list,Goal.COOK,urgent?190:165);
        else if(settled && food>12 && !urgent)add(list,Goal.COOK,shortage?95:58);
        if(!urgent){
            if(!settled)add(list,Goal.BUILD,site?78:85);
            if(renovation&&!shortage&&!night)add(list,Goal.BUILD,66);
            if(site&&!shortage)add(list,Goal.FARM,80);
            if(settled&&!shortage){
                add(list,Goal.HUNT,food>14?72:40);add(list,Goal.RENEW,52);
            }
            if(queuedWood&&!shortage)add(list,Goal.WOOD,finishingTree?132:90);
            if(!settled&&!shortage)add(list,Goal.MEMORY,36);
            // Shelter timing is owned by WanderController's adaptive dusk policy.
            // A second time-based REST candidate would send the body home early.
        }
        // A modest reserve shortage must not permanently prevent the tools,
        // planks and shelter improvements that make renewable food possible.
        if(shortage&&food>=10&&health>=10&&!night){
            if(queuedWood)add(list,Goal.WOOD,finishingTree?158:142);
            if(settled&&renovation)add(list,Goal.BUILD,143);
        }
        if(needsDoor&&food>8&&health>=8){list.removeIf(c->c.goal()==Goal.BUILD);add(list,Goal.BUILD,shortage?110:145);}
        if(expansion&&!night&&food>=16&&health>=14)add(list,Goal.EXPAND,shortage?138:110);
        if(pen&&!shortage&&!night)add(list,Goal.PEN,74);
        if(herdPriority>0&&!night&&!shortage&&food>13&&health>=12)add(list,Goal.HERD,herdPriority);
        if(estatePriority>0&&!night&&!shortage)add(list,Goal.ESTATE,estatePriority);
        if(repairPending&&food>=12&&health>=12)add(list,Goal.REPAIR,!settled&&site?138:85);
        if(settled&&site&&food>8&&health>=10&&workshopPending)add(list,Goal.WORKSHOP,urgent?75:shortage?105:126);
        if(settled&&site&&!night&&food>=14&&health>=12)add(list,Goal.LANDSCAPE,shortage?(food>=16&&health>=14?118:25):76);
        if(settled&&site&&storagePriority>0)add(list,Goal.STORAGE,storagePriority);
        if(settled&&site&&minePriority>0)add(list,Goal.MINE,minePriority);
        // Exploration is always a fallback, even when starving.
        // Only optional, low-priority work in a healthy, settled daytime life is tunable.
        if(brain!=null&&settled&&!night&&!shortage&&food>=16&&health>=14){
            list.replaceAll(c->new Candidate(c.goal(),brain.adjust(c.goal().name(),c.score())));
        }
        // In the default mode, keep the legacy bounded near-tie hint.
        // Director mode delegates the choice of ordinary optional work only.
        // Safety, food, repairs, workshop, construction, storage and mining
        // retain their original ranking positions; committed work and runtime
        // checks are still enforced by WanderController.
        boolean director=goalInbox!=null&&goalInbox.directorEnabled()
                &&settled&&!night&&!shortage&&food>=16&&health>=14;
        if(goalInbox!=null){
            var choices=new EnumMap<GoalInbox.Intent,Candidate>(GoalInbox.Intent.class);
            double best=list.stream().mapToDouble(Candidate::score).max().orElse(0);
            if(settled&&!night&&health>=14){
                for(var c:list){
                    if(!director&&c.score()<best-8)continue;
                    GoalInbox.Intent intent=null;
                    if(shortage&&food>8&&food<=12&&(c.goal()==Goal.FOOD||c.goal()==Goal.FARM||c.goal()==Goal.COOK))intent=GoalInbox.Intent.EAT;
                    else if(!shortage&&food>=16){
                        if(c.goal()==Goal.WOOD)intent=GoalInbox.Intent.GATHER;
                        else if(c.goal()==Goal.LANDSCAPE||!director&&(c.goal()==Goal.REPAIR||c.goal()==Goal.WORKSHOP))intent=GoalInbox.Intent.MAINTAIN;
                    }
                    if(intent!=null)choices.merge(intent,c,(x,y)->x.score()>=y.score()?x:y);
                }
            }
            offer(choices.keySet());
            var hint=goalInbox.eligible(settled,night,food,health,shortage);
            if(hint!=null&&choices.containsKey(hint.intent())){
                intelligenceHint=hint;intelligenceHintGoal=choices.get(hint.intent()).goal();
                if(director){
                    list.sort(Comparator.comparingDouble(Candidate::score).reversed());
                    promoteOptional(list,intelligenceHintGoal);
                }else{
                    list.replaceAll(c->c.goal()==intelligenceHintGoal?new Candidate(c.goal(),c.score()+8):c);
                }
            }
        }
        if(!director||intelligenceHint==null)list.sort(Comparator.comparingDouble(Candidate::score).reversed());
        ranked=List.copyOf(list);
        return ranked;
    }

    private static boolean directorOptional(Goal goal){
        return switch(goal){
            case WOOD,LANDSCAPE,RENEW,EXPAND,PEN,HERD,ESTATE -> true;
            default -> false;
        };
    }

    /** Rotate only the optional rank slots; never move a protected candidate
     * or change its score (mandatory mining/storage thresholds use scores).
     * Keep each goal's original score as diagnostic utility, not a reward. */
    static void promoteOptional(List<Candidate> ordered,Goal selected){
        var slots=new ArrayList<Integer>();
        for(int i=0;i<ordered.size();i++){
            var c=ordered.get(i);
            if(!directorOptional(c.goal()))continue;
            slots.add(i);
            if(c.goal()!=selected)continue;
            for(int j=slots.size()-1;j>0;j--)
                ordered.set(slots.get(j),ordered.get(slots.get(j-1)));
            ordered.set(slots.getFirst(),c);
            return;
        }
    }

    private void add(List<Candidate> list,Goal goal,double base){
        Experience e=experience.get(goal);
        // Observed successful inventory transactions per active tick, capped at
        // eight points so experience cannot override emergency priorities.
        double learned=Math.min(8,80.0*e.changes/Math.max(1,e.activeTicks));
        double continuity=goal==active?6:0;
        list.add(new Candidate(goal,base+learned+continuity));
    }

    void observe(Goal goal,boolean handled,long inventoryChanges){
        Experience e=experience.get(goal);
        e.probes=Math.min(LIMIT,e.probes+1);
        if(handled){
            e.activeTicks=Math.min(LIMIT,e.activeTicks+1);
            active=goal;
        }
        if(inventoryChanges>0)e.changes=Math.min(LIMIT,e.changes+inventoryChanges);
        dirty=true;
    }

    String describe(){
        StringBuilder s=new StringBuilder("Plan: ").append(active).append(" | ").append(phase);
        for(Candidate c:ranked)s.append("\n").append(c.goal()).append(": ")
                .append(String.format(Locale.ROOT,"%.1f",c.score()));
        if(intelligenceOnly)s.append("\nPhysical capabilities: ").append(physical.summary());
        if(goalInbox!=null)s.append("\nIntelligence director: ").append(intelligenceOnly?(directorEnabled()?"INTELLIGENCE ONLY":"INTELLIGENCE ONLY (waiting)"):goalInbox.directorEnabled()?"ENABLED (optional work)":"OFF (near-tie hints)").append(" | Survey arrivals: ").append(directorSurveyArrivals).append(" | Survey interrupted: ").append(directorSurveyFailures);
        s.append("\nExperience (active seconds / inventory transactions):");
        for(Goal g:Goal.values()){
            Experience e=experience.get(g);
            if(e.probes>0)s.append("\n").append(g).append(": ")
                    .append(String.format(Locale.ROOT,"%.1f",e.activeTicks/10.0))
                    .append(" s / ").append(e.changes);
        }
        if(!readable)s.append("\nExperience file unavailable; session only.");
        return s.toString();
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

