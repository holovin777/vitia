package com.holovin.vitia;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;

/** Local opt-in, expiring intent mailbox. All disk operations run off the tick thread. */
final class GoalInbox {
    static final long TTL=15_000;
    enum Intent { RECOVER,EAT,KEEP_DISTANCE,INVESTIGATE,REVISIT,CONNECT,EXPLORE,OBSERVE }
    record Request(long cursor,long issued,Intent intent) {
        boolean fresh(long now){return now>=issued&&now-issued<TTL;}
    }
    record Feedback(Request request,String status,double foodDelta,int reserveDelta){}
    private record State(Request request,Feedback feedback){}
    private final Path directory;
    private final AtomicReference<State> state=new AtomicReference<>();
    private volatile boolean enabled;
    private volatile String status="NOT_POLLED";
    private long lastCursor;
    GoalInbox(Path directory){this.directory=directory;}
    String status(){return status;}
    static Request parse(String value){
        String[] f=value.split("\\t",-1);
        if(f.length!=5||!f[0].equals("VITIA-GOAL")||!f[1].equals("1")||!f[4].endsWith("\n"))
            throw new IllegalArgumentException("Invalid goal");
        long cursor=Long.parseLong(f[2]),issued=Long.parseLong(f[3]);
        if(cursor<1||issued<1)throw new IllegalArgumentException("Invalid goal sequence");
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
    void poll(){
        try{
            enabled=Files.isRegularFile(directory.resolve("enabled"),LinkOption.NOFOLLOW_LINKS)
                &&Files.isRegularFile(directory.resolve("goals-enabled"),LinkOption.NOFOLLOW_LINKS);
            State s=state.get();
            Path result=directory.resolve("goal-result.tsv");
            if(s!=null&&s.feedback()!=null){
                var f=s.feedback();var r=f.request();
                write(result,"VITIA-GOAL-RESULT\t1\t"+r.cursor()+"\t"+r.issued()+"\t"+r.intent()+"\t"+f.status()+"\t"+f.foodDelta()+"\t"+f.reserveDelta()+"\n");
                lastCursor=Math.max(lastCursor,r.cursor());state.compareAndSet(s,null);
                status=f.status();return;
            }
            if(!enabled){
                if(s!=null)state.compareAndSet(s,null);
                status="DISABLED";return;
            }
            long now=System.currentTimeMillis();
            if(s!=null){
                if(!s.request().fresh(now))finish(s.request(),"EXPIRED",0,0);
                return;
            }
            if(Files.exists(result,LinkOption.NOFOLLOW_LINKS)){
                String[] f=read(result).strip().split("\\t",-1);
                if(f.length!=8||!f[0].equals("VITIA-GOAL-RESULT")||!f[1].equals("1"))throw new IOException("Invalid prior result");
                long n=Long.parseLong(f[2]);if(n<1)throw new IOException("Invalid prior sequence");
                lastCursor=Math.max(lastCursor,n);
            }
            Path file=directory.resolve("goal.tsv");
            if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS)){status="WAITING";return;}
            Request r=parse(read(file));
            if(r.cursor()<=lastCursor)return;
            long ack=Long.parseLong(read(directory.resolve("ack.txt")).strip());
            if(ack<r.cursor()||ack-r.cursor()>128){status="CURSOR_MISMATCH";return;}
            state.set(new State(r,null));status="PENDING";
            if(!r.fresh(now))finish(r,"EXPIRED",0,0);
            else if(r.intent()!=Intent.EAT)finish(r,"UNSUPPORTED",0,0);
        }catch(IOException|RuntimeException ex){enabled=false;status="ERROR";}
    }
    Request eligible(boolean settled,boolean night,double food,double health,boolean shortage){
        State s=state.get();
        if(!enabled||s==null||s.feedback()!=null||!s.request().fresh(System.currentTimeMillis())
                ||s.request().intent()!=Intent.EAT||!settled||night||!shortage||food<=8||food>12||health<14)return null;
        return s.request();
    }
    boolean isPending(Request r){
        State s=state.get();
        return enabled&&s!=null&&s.feedback()==null&&s.request().equals(r)&&r.fresh(System.currentTimeMillis());
    }
    void finish(Request r,String result,double foodDelta,int reserveDelta){
        State s=state.get();
        if(s==null||s.feedback()!=null||!s.request().equals(r))return;
        if(!Double.isFinite(foodDelta)||Math.abs(foodDelta)>20||Math.abs((long)reserveDelta)>10000)return;
        state.compareAndSet(s,new State(r,new Feedback(r,result,foodDelta,reserveDelta)));
    }
}
