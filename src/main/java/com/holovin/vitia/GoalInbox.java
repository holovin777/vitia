package com.holovin.vitia;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;

/** Local opt-in, expiring intent mailbox. All disk operations run off the tick thread. */
final class GoalInbox {
    static final long TTL=15_000;
    static final int EXPLORE_STEPS=4;
    static final long EXPLORE_SOFT_LIMIT=12_000;
    enum Intent { RECOVER,EAT,KEEP_DISTANCE,INVESTIGATE,REVISIT,CONNECT,EXPLORE,OBSERVE,GATHER,MAINTAIN,MINE,BUILD,CRAFT,STORE;
        boolean work(){return this==BUILD||this==CRAFT||this==STORE;}
    }
    record Request(long cursor,long issued,Intent intent) {
        boolean fresh(long now){return now>=issued&&now-issued<(intent==Intent.MINE?180_000:intent==Intent.EAT||intent.work()?60_000:TTL);}
    }
    record Feedback(Request request,String status,double foodDelta,int reserveDelta,int woodDelta,int minedDelta){}
    record Capabilities(long sampledMillis,java.util.Set<Intent> available,PhysicalCapabilities physical){}
    private volatile Capabilities capabilities;
    private long writtenSample;
    private record State(Request request,Feedback feedback,java.util.Set<java.util.UUID> arrivals){
        State(Request request,Feedback feedback){this(request,feedback,java.util.Set.of());}
    }
    private final Path directory;
    private final AtomicReference<State> state=new AtomicReference<>();
    private volatile boolean enabled;
    private volatile boolean director;
    boolean directorEnabled(){return enabled&&director;}
    private volatile String status="NOT_POLLED";
    private long lastCursor;
    GoalInbox(Path directory){this.directory=directory;}
    String status(){return status;}
    void capabilities(java.util.Set<Intent> available){capabilities(available,null);}
    void capabilities(java.util.Set<Intent> available,PhysicalCapabilities physical){
        capabilities=new Capabilities(System.currentTimeMillis(),java.util.Set.copyOf(available),physical);
    }
    String physicalStatus(){
        var c=capabilities;
        return c==null||!freshCapabilities(c,System.currentTimeMillis())||c.physical()==null?"STALE":c.physical().summary();
    }
    String capabilitiesStatus(){var c=capabilities;return c==null||!freshCapabilities(c,System.currentTimeMillis())?"STALE":encode(c.available());}
    private static boolean freshCapabilities(Capabilities c,long now){return c!=null&&now>=c.sampledMillis()&&now-c.sampledMillis()<8000;}
    private static String encode(java.util.Set<Intent> available){return available.isEmpty()?"-":available.stream().map(Enum::name).sorted().collect(java.util.stream.Collectors.joining(","));}
    static Request parse(String value){
        String[] f=value.split("\\t",-1);
        if(f.length!=5||!f[0].equals("VITIA-GOAL")||!f[1].equals("1")||!f[4].endsWith("\n"))
            throw new IllegalArgumentException("Invalid goal");
        long cursor=Long.parseLong(f[2]),issued=Long.parseLong(f[3]);
        if(cursor<1||cursor>=com.holovin.vitia.runtime.HomeReturn.CURSOR||issued<1)throw new IllegalArgumentException("Invalid goal sequence");
        return new Request(cursor,issued,Intent.valueOf(f[4].substring(0,f[4].length()-1)));
    }
    private static String read(Path p)throws IOException{
        if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.size(p)>512)throw new IOException("Invalid mailbox");
        try(var in=Files.newInputStream(p)){
            byte[] data=in.readNBytes(513);
            if(data.length>512)throw new IOException("Invalid mailbox");
            return new String(data,java.nio.charset.StandardCharsets.US_ASCII);
        }
    }
    private static void write(Path file,String text)throws IOException{
        Path tmp=Files.createTempFile(file.getParent(),".goal-",".tmp");
        try{Files.writeString(tmp,text);Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        finally{Files.deleteIfExists(tmp);}
    }
    private final java.util.concurrent.atomic.AtomicBoolean polling=new java.util.concurrent.atomic.AtomicBoolean();
    void poll(){
        // A slow filesystem must not accumulate queued asynchronous poll invocations.
        if(!polling.compareAndSet(false,true))return;
        try{
            boolean sensor=Files.isRegularFile(directory.resolve("enabled"),LinkOption.NOFOLLOW_LINKS);
            enabled=sensor&&Files.isRegularFile(directory.resolve("goals-enabled"),LinkOption.NOFOLLOW_LINKS);
            director=enabled&&Files.isRegularFile(directory.resolve("director-enabled"),LinkOption.NOFOLLOW_LINKS);
            var c=capabilities;long sampledNow=System.currentTimeMillis();
            if(sensor&&freshCapabilities(c,sampledNow)&&c.sampledMillis()!=writtenSample&&sampledNow-writtenSample>=1000){
                write(directory.resolve("affordances.tsv"),"VITIA-AFFORDANCES\t1\t"+c.sampledMillis()+"\t"+encode(c.available())+"\n");
                writtenSample=c.sampledMillis();
                // Advisory side channel. A failed optional write must not disable v1.
                if(c.physical()!=null&&Files.isRegularFile(directory.resolve("capabilities-v2-enabled"),LinkOption.NOFOLLOW_LINKS)){
                    try{
                        write(directory.resolve("capabilities-v2.tsv"),"VITIA-CAPABILITIES\t2\t"+writtenSample
                            +"\t"+encode(c.available())+"\t"+c.physical().summary()+"\n");
                    }catch(IOException ignored){/* v2 readers expire the prior sample after eight seconds. */}
                }
            }
            // Explicitly withdraw expired offers; never renew an old planner sample.
            if(sensor&&!freshCapabilities(c,sampledNow)&&writtenSample>0){
                write(directory.resolve("affordances.tsv"),"VITIA-AFFORDANCES\t1\t"+sampledNow+"\t-\n");
                writtenSample=0;
            }
            State s=state.get();
            Path result=directory.resolve("goal-result.tsv");
            if(s!=null&&s.feedback()!=null){
                var f=s.feedback();var r=f.request();
                boolean maintenance=r.intent()==Intent.MAINTAIN&&f.minedDelta()>0&&Files.isRegularFile(directory.resolve("maintenance-v5-enabled"),LinkOption.NOFOLLOW_LINKS);
                boolean extended=r.intent()==Intent.GATHER||r.intent()==Intent.MAINTAIN;
                write(result,"VITIA-GOAL-RESULT\t"+(r.intent()==Intent.MINE?"3":r.intent().work()?"4":maintenance?"5":extended?"2":"1")+"\t"+r.cursor()+"\t"+r.issued()+"\t"+r.intent()+"\t"+f.status()+"\t"+f.foodDelta()+"\t"+f.reserveDelta()+((r.intent()==Intent.MINE||r.intent().work()||maintenance)?"\t"+f.minedDelta():extended?"\t"+f.woodDelta():"")+"\n");
                lastCursor=Math.max(lastCursor,r.cursor());state.compareAndSet(s,null);
                status=enabled?f.status():"DISABLED";return;
            }
            if(!enabled){
                if(s!=null)state.compareAndSet(s,null);
                status="DISABLED";return;
            }
            long now=System.currentTimeMillis();
            if(s!=null){
                if(s.request().intent()==Intent.EXPLORE&&freshCapabilities(c,now)&&c.available().contains(Intent.MINE)){
                    if(!s.arrivals().isEmpty())completeExplore(s);
                    else finish(s.request(),"PROBED",0,0);
                }else if(s.request().intent()==Intent.EXPLORE&&!s.arrivals().isEmpty()
                        &&now>=s.request().issued()&&now-s.request().issued()>=EXPLORE_SOFT_LIMIT){
                    // Report only already verified arrivals. A blocked or expired
                    // remaining step cannot erase them or invent a new arrival.
                    completeExplore(s);
                }else if(!s.request().fresh(now))finish(s.request(),"EXPIRED",0,0);
                status="PENDING";return;
            }
            if(Files.exists(result,LinkOption.NOFOLLOW_LINKS)){
                String[] f=read(result).strip().split("\\t",-1);
                if(!f[0].equals("VITIA-GOAL-RESULT")||!((f.length==8&&f[1].equals("1"))||(f.length==9&&f[1].equals("2"))||(f.length==9&&(f[1].equals("3")||f[1].equals("4")||f[1].equals("5")))))throw new IOException("Invalid prior result");
                long n=Long.parseLong(f[2]);if(n<1)throw new IOException("Invalid prior sequence");
                lastCursor=Math.max(lastCursor,n);
            }
            Path file=directory.resolve("goal.tsv");
            if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS)){status="WAITING";return;}
            Request r=parse(read(file));
            // An already acknowledged request is not pending. In particular,
            // a deploy may have toggled the marker while this file remained.
            if(r.cursor()<=lastCursor){status="WAITING";return;}
            long ack=Long.parseLong(read(directory.resolve("ack.txt")).strip());
            if(ack<r.cursor()||ack-r.cursor()>128){status="CURSOR_MISMATCH";return;}
            state.set(new State(r,null));status="PENDING";
            if(!r.fresh(now))finish(r,"EXPIRED",0,0);
            else if(r.intent()!=Intent.EAT&&r.intent()!=Intent.GATHER&&r.intent()!=Intent.MAINTAIN
                    &&!((r.intent()==Intent.EXPLORE||r.intent()==Intent.MINE||r.intent().work())&&directorEnabled()))finish(r,"UNSUPPORTED",0,0);
        }catch(IOException|RuntimeException ex){enabled=false;status="ERROR";}
        finally{polling.set(false);}
    }
    Request eligible(boolean settled,boolean night,double food,double health,boolean shortage){
        State s=state.get();
        if(!enabled||s==null||s.feedback()!=null||!s.request().fresh(System.currentTimeMillis())
                ||!settled||night||health<14)return null;
        return switch(s.request().intent()){
            case EAT -> shortage&&food>8&&food<=12?s.request():null;
            case GATHER,MAINTAIN -> !shortage&&food>=16?s.request():null;
            case EXPLORE -> directorEnabled()&&!shortage&&food>=16?s.request():null;
            default -> null;
        };
    }
    // Intelligence-only orders are authorized by the current physical sample,
    // not by the legacy near-tie hunger window. The body still owns safety.
    Request eligiblePhysical(java.util.Set<Intent> available,double food,double health){
        State s=state.get();
        if(!directorEnabled()||s==null||s.feedback()!=null||!s.request().fresh(System.currentTimeMillis())
                ||health<14||!available.contains(s.request().intent()))return null;
        return switch(s.request().intent()){
            case EAT -> food>8?s.request():null;
            case GATHER,MAINTAIN,EXPLORE,MINE,BUILD,CRAFT,STORE -> food>=16?s.request():null;
            default -> null;
        };
    }
    java.util.Optional<com.holovin.vitia.runtime.IntelligenceIntent> navigationIntent(long now){
        State s=state.get();
        if(!directorEnabled()||s==null||s.feedback()!=null||!s.request().fresh(now))return java.util.Optional.empty();
        var r=s.request();
        try{return java.util.Optional.of(new com.holovin.vitia.runtime.IntelligenceIntent(r.cursor(),r.issued(),
                com.holovin.vitia.runtime.IntelligenceIntent.Goal.valueOf(r.intent().name())));}
        catch(IllegalArgumentException e){return java.util.Optional.empty();}
    }
    /** Bind only a compatible, live strategic order before a physical transaction. */
    Request pendingCoreWork(String skill){
        var s=state.get();
        return s!=null&&directorEnabled()&&isPending(s.request())&&workSkill(s.request().intent(),skill)?s.request():null;
    }
    private static boolean workSkill(Intent goal,String skill){
        return switch(goal){
            case GATHER -> skill.equals("resource.timber");
            case MAINTAIN -> skill.equals("farm.harvest_wheat")||skill.equals("farm.plant_wheat");
            case MINE -> skill.equals("resource.mine");
            case BUILD -> skill.equals("build.place_recorded")||skill.equals("build.seal_refuge")||skill.equals("build.excavate_refuge")||skill.equals("build.register_refuge");
            case CRAFT -> skill.equals("craft.iron_pickaxe")||skill.equals("craft.oak_planks")||skill.equals("craft.sticks")||skill.equals("craft.bread")||skill.equals("craft.bread.portable");
            case STORE -> skill.equals("storage.stow_surplus");
            default -> false;
        };
    }
    // One verified transaction is one unit. Prerequisite movement, excavation
    // and refused or uncertain receipts never count as completed work.
    void measuredCoreWork(Request request,String skill,boolean verified){
        if(!verified||request==null||!directorEnabled()||!isPending(request)||!workSkill(request.intent(),skill))return;
        switch(request.intent()){
            case GATHER -> finish(request,"HANDLED",0,0,1);
            case MAINTAIN -> finishMaintenance(request,true);
            case MINE -> finishMine(request,1);
            case BUILD,CRAFT,STORE -> finishWork(request,1);
            default -> {}
        }
    }
    // One strategic survey can contain several separately admitted, measured
    // cardinal steps. No action authorization or new feedback protocol here.
    void measuredCoreArrival(long cursor,long issued,java.util.UUID command,boolean arrived,long now){
        var s=state.get();
        if(command==null||s==null||!directorEnabled()||s.feedback()!=null||s.request().intent()!=Intent.EXPLORE
                ||s.request().cursor()!=cursor||s.request().issued()!=issued||!s.request().fresh(now))return;
        if(!arrived){
            if(!s.arrivals().isEmpty())completeExplore(s);
            return;
        }
        if(s.arrivals().contains(command))return;
        var arrivals=new java.util.HashSet<>(s.arrivals());
        arrivals.add(command);
        boolean done=arrivals.size()>=EXPLORE_STEPS||now-issued>=EXPLORE_SOFT_LIMIT;
        var feedback=done?new Feedback(s.request(),"HANDLED",0,0,0,0):null;
        state.compareAndSet(s,new State(s.request(),feedback,java.util.Set.copyOf(arrivals)));
    }
    private void completeExplore(State s){
        if(!s.arrivals().isEmpty())state.compareAndSet(s,new State(s.request(),
                new Feedback(s.request(),"HANDLED",0,0,0,0),s.arrivals()));
    }
    String explorationStatus(long now){
        var s=state.get();
        return s!=null&&s.request().intent()==Intent.EXPLORE
            ?s.arrivals().size()+"/"+EXPLORE_STEPS+" | goal age ms="+Math.max(0,now-s.request().issued())
            +" | goal terminal="+(s.feedback()!=null):"NONE";
    }
    /** Capture the current EAT binding before a physical transaction. */
    Request pendingFood(){
        State s=state.get();
        return s!=null&&s.request().intent()==Intent.EAT&&directorEnabled()&&isPending(s.request())?s.request():null;
    }
    /** Only a verified, positive body/reserve delta may close this binding. */
    void measuredFood(Request request,double foodDelta,int reserveDelta){
        if(request==null||request.intent()!=Intent.EAT||!directorEnabled()||!isPending(request))return;
        if(!Double.isFinite(foodDelta)||foodDelta<=0&&reserveDelta<=0)return;
        finish(request,"HANDLED",foodDelta,reserveDelta);
    }
    boolean isPending(Request r){
        State s=state.get();
        return enabled&&s!=null&&s.feedback()==null&&s.request().equals(r)&&r.fresh(System.currentTimeMillis());
    }
    void finish(Request r,String result,double foodDelta,int reserveDelta){finish(r,result,foodDelta,reserveDelta,0);}
    void finish(Request r,String result,double foodDelta,int reserveDelta,int woodDelta){
        finish(r,result,foodDelta,reserveDelta,woodDelta,0);
    }
    /** A physically exhausted idle shift is terminal, but not a resource gain.
     * Adapter supplies fresh observation time after a stable no-work window. */
    boolean completeMiningProbe(long observedAt){
        var s=state.get();long now=System.currentTimeMillis();
        if(!directorEnabled()||s==null||s.feedback()!=null||s.request().intent()!=Intent.MINE
                ||!s.request().fresh(now)||observedAt<s.request().issued()||now<observedAt||now-observedAt>=3000)return false;
        return state.compareAndSet(s,new State(s.request(),new Feedback(s.request(),"PROBED",0,0,0,0)));
    }
    void finishMine(Request r,int mined){finish(r,mined>0?"HANDLED":"PROBED",0,0,0,mined);}
    void finishMaintenance(Request r,boolean changed){if(r.intent()==Intent.MAINTAIN)finish(r,changed?"HANDLED":"PROBED",0,0,0,changed?1:0);}
    void finishWork(Request r,int units){if(r.intent().work())finish(r,units>0?"HANDLED":"PROBED",0,0,0,units);}
    private void finish(Request r,String result,double foodDelta,int reserveDelta,int woodDelta,int minedDelta){
        State s=state.get();
        if(s==null||s.feedback()!=null||!s.request().equals(r))return;
        if(minedDelta<0||minedDelta>256||r.intent()!=Intent.MINE&&r.intent()!=Intent.MAINTAIN&&!r.intent().work()&&minedDelta!=0)return;
        if(!Double.isFinite(foodDelta)||Math.abs(foodDelta)>20||Math.abs((long)reserveDelta)>10000||Math.abs((long)woodDelta)>10000)return;
        state.compareAndSet(s,new State(r,new Feedback(r,result,foodDelta,reserveDelta,woodDelta,minedDelta)));
    }
}


