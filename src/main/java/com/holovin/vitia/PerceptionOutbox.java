package com.holovin.vitia;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/** Bounded, opt-in, single-producer transport. No disk access from offer(). */
final class PerceptionOutbox {
    static final String HEADER="VITIA-PERCEPTION\t1";
    private final Path directory;
    // A pair is queued as one indivisible entry and serialized with adjacent sequence IDs.
    private record Entry(String row,String outcome) {
        int rows(){return outcome==null?1:2;}
    }
    private final ArrayBlockingQueue<Entry> queue=new ArrayBlockingQueue<>(512);
    private final List<Entry> staged=new ArrayList<>(128);
    private int stagedRows;
    private volatile boolean enabled;
    record Transport(long lastBatch,long acknowledged,int staged,String status){}
    private volatile Transport transport=new Transport(0,0,0,"NOT_POLLED");
    private final AtomicLong dropped=new AtomicLong(), published=new AtomicLong(), errors=new AtomicLong(), actionSamples=new AtomicLong();

    PerceptionOutbox(Path directory){this.directory=directory;}
    boolean enabled(){return enabled;}
    long dropped(){return dropped.get();}
    long published(){return published.get();}
    long errors(){return errors.get();}

    Transport transport(){return transport;}
    int queued(){return queue.stream().mapToInt(Entry::rows).sum();}
    long actionSamples(){return actionSamples.get();}
    boolean sight(String type){return observe("entity",type);}
    boolean observe(String category,String type){
        if(!List.of("entity","block","item","carried","body","sensor").contains(category))
            throw new IllegalArgumentException("Invalid observation category");
        return offer("SIGHT\t"+category+":"+typeToken(type));
    }
    void impact(String type,double loss){
        if(Double.isFinite(loss)&&loss>0&&loss<=20)offer("IMPACT\t"+token(type)+"\t"+(-loss)+"\t0");
    }
    void death(){offer("DEATH");}
    private static String token(String type){
        return "entity:"+typeToken(type);
    }
    private static String typeToken(String type){
        if(type==null||!type.matches("[A-Z0-9_]{1,80}"))throw new IllegalArgumentException("Invalid observation type");
        return type;
    }
    private boolean offer(String row){return offer(new Entry(row,null));}
    private boolean offer(Entry entry){
        if(!enabled)return false;
        if(queue.offer(entry))return true;
        dropped.addAndGet(entry.rows());return false;
    }
    boolean actionOutcome(String subject,String action,String goal,double foodDelta,double progress){
        boolean timber="goal:WOOD".equals(subject)&&"ordinary:WOOD".equals(action)&&"SUPPLY".equals(goal)&&foodDelta==0;
        boolean food="goal:FOOD".equals(subject)&&List.of("ordinary:FOOD","ordinary:FARM","ordinary:COOK","ordinary:HUNT","ordinary:EAT").contains(action)&&"EAT".equals(goal);
        if((!timber&&!food)||!Double.isFinite(foodDelta)||Math.abs(foodDelta)>20
                ||!Double.isFinite(progress)||progress<0||progress>1)
            throw new IllegalArgumentException("Invalid measured action");
        boolean accepted=offer(new Entry("ACTION\t"+subject+"\t"+action+"\t"+goal,
                "\t0.0\t"+foodDelta+"\t"+progress));
        if(accepted)actionSamples.incrementAndGet();
        return accepted;
    }

    /** Called asynchronously. A published batch remains intact until exact acknowledgement. */
    synchronized void poll(){
        try{
            enabled=Files.isRegularFile(directory.resolve("enabled"),LinkOption.NOFOLLOW_LINKS);
            if(!enabled){transport=new Transport(transport.lastBatch(),transport.acknowledged(),stagedRows,"DISABLED");return;}
            Path batch=directory.resolve("events.tsv"),ack=directory.resolve("ack.txt");
            long last=lastSequence(batch),acknowledged=readAck(ack);
            if(acknowledged>last)throw new IOException("Acknowledgement ahead of producer");
            if(acknowledged<last){transport=new Transport(last,acknowledged,stagedRows,"WAITING_ACK");return;}
            if(staged.isEmpty()){
                while(true){
                    Entry next=queue.peek();
                    if(next==null||stagedRows+next.rows()>128)break;
                    staged.add(queue.remove());stagedRows+=next.rows();
                }
            }
            if(staged.isEmpty()){transport=new Transport(last,acknowledged,0,"IDLE");return;}
            if(last>Long.MAX_VALUE-1-stagedRows)throw new IOException("Sequence exhausted");
            StringBuilder output=new StringBuilder(HEADER).append('\n');
            long seq=last;
            for(Entry entry:staged){
                long actionSeq=++seq;
                output.append(seq).append('\t').append(entry.row()).append('\n');
                if(entry.outcome()!=null)
                    output.append(++seq).append("\tOUTCOME\t").append(actionSeq).append(entry.outcome()).append('\n');
            }
            output.append("END\n");
            Path tmp=Files.createTempFile(directory,".events-",".tmp");
            try{
                Files.writeString(tmp,output);
                Files.move(tmp,batch,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(tmp);}
            published.addAndGet(stagedRows);
            staged.clear();stagedRows=0;
            transport=new Transport(seq,acknowledged,0,"WAITING_ACK");
        }catch(IOException|RuntimeException ex){errors.incrementAndGet();transport=new Transport(transport.lastBatch(),transport.acknowledged(),stagedRows,"ERROR");}
    }
    private static long readAck(Path file)throws IOException{
        if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS))return 0;
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>32)throw new IOException("Invalid ack");
        long n=Long.parseLong(Files.readString(file).strip());
        if(n<0)throw new IOException("Invalid ack");
        return n;
    }
    private static long lastSequence(Path file)throws IOException{
        if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS))return 0;
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>262144)throw new IOException("Invalid batch");
        String text=Files.readString(file);
        String[] lines=text.split("\n",-1);
        if(lines.length<4||!HEADER.equals(lines[0])||!"END".equals(lines[lines.length-2])||!lines[lines.length-1].isEmpty())
            throw new IOException("Invalid prior batch");
        long last=0;
        for(int i=1;i<lines.length-2;i++){
            int tab=lines[i].indexOf('\t');
            if(tab<1)throw new IOException("Invalid prior event");
            long seq=Long.parseLong(lines[i].substring(0,tab));
            if(seq<1||seq==Long.MAX_VALUE||(last>0&&seq!=last+1))throw new IOException("Invalid sequence");
            last=seq;
        }
        return last;
    }
}
