package com.holovin.vitia.runtime;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Reads existing Intelligence recommendations without consuming or acknowledging them. */
public record IntelligenceIntent(long cursor,long issued,Goal goal) {
    public enum Goal { EAT,GATHER,MAINTAIN,EXPLORE,MINE,BUILD,STORE,CRAFT }
    public IntelligenceIntent {
        if(cursor<1||issued<1)throw new IllegalArgumentException("invalid intent sequence");
        Objects.requireNonNull(goal);
    }
    public static final long SURVIVAL_CURSOR=Long.MAX_VALUE;
    public static boolean survivalNeeded(BridgeContract.Snapshot snapshot,long now){
        return snapshot!=null&&snapshot.protocol()==BridgeContract.VERSION&&now>=snapshot.sampledAt()&&now-snapshot.sampledAt()<3000
            &&snapshot.world().truth("body.alive",now)==WorldModel.Truth.PRESENT
            &&(snapshot.world().truth("body.food.ready",now)==WorldModel.Truth.ABSENT
                ||daytimeProvisionNeeded(snapshot.world(),now));
    }
    // A satiety reading is not a food stock. Acquire the first meal while
    // healthy during safe daylight or a verified stationary shelter window.
    // Navigation still has its own daylight, weather, route and admission gates.
    public static String foodReserveTarget(WorldModel world,long now){
        return world.truth("inventory.pick.ready",now)==WorldModel.Truth.PRESENT&&world.truth("inventory.free6",now)==WorldModel.Truth.PRESENT
            &&world.truth("inventory.food.reserve55",now)!=WorldModel.Truth.UNKNOWN?"inventory.food.reserve55":"inventory.food.reserve30";
    }
    public static boolean daytimeProvisionNeeded(WorldModel world,long now){
        return world.truth("body.health.ready",now)==WorldModel.Truth.PRESENT
            &&world.truth("body.food.ready",now)==WorldModel.Truth.PRESENT
            &&world.truth(foodReserveTarget(world,now),now)==WorldModel.Truth.ABSENT
            &&world.truth("inventory.bread",now)!=WorldModel.Truth.UNKNOWN
            &&(world.truth("body.sheltered",now)==WorldModel.Truth.PRESENT
                ||world.truth("world.daylight",now)==WorldModel.Truth.PRESENT&&NavigationPermission.weatherClear(world,now));
    }
    public static Optional<IntelligenceIntent> survival(BridgeContract.Snapshot snapshot,long now){
        return survivalNeeded(snapshot,now)?Optional.of(new IntelligenceIntent(SURVIVAL_CURSOR,now,Goal.EAT)):Optional.empty();
    }
    public static Optional<IntelligenceIntent> validateSurvival(NavigationCommand command,BridgeContract.Snapshot snapshot,long now){
        if(command.cursor()!=SURVIVAL_CURSOR||command.goal()!=Goal.EAT||!survivalNeeded(snapshot,now))return Optional.empty();
        var intent=new IntelligenceIntent(command.cursor(),command.issued(),command.goal());
        return intent.fresh(now)?Optional.of(intent):Optional.empty();
    }
    public static IntelligenceIntent parse(String text){
        var f=text.split("\\t",-1);
        if(f.length!=5||!f[0].equals("VITIA-GOAL")||!f[1].equals("1")||!f[4].endsWith("\n"))
            throw new IllegalArgumentException("invalid intent");
        return new IntelligenceIntent(Long.parseLong(f[2]),Long.parseLong(f[3]),Goal.valueOf(f[4].substring(0,f[4].length()-1)));
    }
    public boolean fresh(long now){
        long ttl=cursor==SURVIVAL_CURSOR?15000:switch(goal){case MINE->180000;case EAT,BUILD,STORE,CRAFT->60000;default->15000;};
        return now>=issued&&now-issued<ttl;
    }
    // The Paper outbox is the terminal fence for the last mailbox binding.
    // Do not re-dispatch an already closed order while Intelligence is pacing the next one.
    private static boolean completed(Path file,IntelligenceIntent intent)throws IOException{
        Path result=file.resolveSibling("goal-result.tsv");
        if(!Files.exists(result,LinkOption.NOFOLLOW_LINKS))return false;
        if(!Files.isRegularFile(result,LinkOption.NOFOLLOW_LINKS))throw new IOException("invalid goal result");
        try(var in=Files.newInputStream(result,LinkOption.NOFOLLOW_LINKS)){
            byte[] data=in.readNBytes(513);
            if(data.length>512)throw new IOException("oversize goal result");
            String raw=new String(data,StandardCharsets.US_ASCII);
            var f=raw.strip().split("\\t",-1);
            if(!raw.endsWith("\n")||!f[0].equals("VITIA-GOAL-RESULT")||!((f.length==8&&f[1].equals("1"))||(f.length==9&&Set.of("2","3","4","5").contains(f[1])))
                    ||!Set.of("HANDLED","PROBED","EXPIRED","UNSUPPORTED").contains(f[5]))throw new IOException("invalid goal result");
            long cursor=Long.parseLong(f[2]),issued=Long.parseLong(f[3]);
            if(cursor<1||issued<1||cursor>=HomeReturn.CURSOR)throw new IOException("invalid goal result sequence");
            if(cursor==intent.cursor()&&(issued!=intent.issued()||!f[4].equals(intent.goal().name())))throw new IOException("unmatched goal result");
            return cursor>=intent.cursor();
        }catch(IllegalArgumentException ex){throw new IOException("invalid goal result",ex);}
    }
    public enum MailboxState { NONE,ACTIVE,COMPLETED,EXPIRED,NON_EXECUTABLE }
    public record Mailbox(MailboxState state,Optional<IntelligenceIntent> intent){}
    public static Optional<IntelligenceIntent> read(Path file,long now) throws IOException {
        return inspect(file,now).intent();
    }
    public static Mailbox inspect(Path file,long now) throws IOException {
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return new Mailbox(MailboxState.NONE,Optional.empty());
        try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){
            byte[] data=in.readNBytes(513);
            if(data.length>512)throw new IOException("oversize intent");
            try{
                String text=new String(data,StandardCharsets.US_ASCII);
                var fields=text.split("\\t",-1);
                if(fields.length==5&&fields[0].equals("VITIA-GOAL")&&fields[1].equals("1")){
                    long cursor=Long.parseLong(fields[2]),issued=Long.parseLong(fields[3]);
                    if(cursor<1||cursor>=HomeReturn.CURSOR||issued<1)throw new IllegalArgumentException("invalid mailbox sequence");
                    if(Set.of("OBSERVE\n","RECOVER\n","KEEP_DISTANCE\n","INVESTIGATE\n","REVISIT\n","CONNECT\n").contains(fields[4]))
                        return new Mailbox(MailboxState.NON_EXECUTABLE,Optional.empty());
                }
                var intent=parse(text);
                if(completed(file,intent))return new Mailbox(MailboxState.COMPLETED,Optional.empty());
                if(!intent.fresh(now))return new Mailbox(MailboxState.EXPIRED,Optional.empty());
                return new Mailbox(MailboxState.ACTIVE,Optional.of(intent));
            }
            catch(IllegalArgumentException e){throw new IOException("invalid intent",e);}
        }
    }
}
