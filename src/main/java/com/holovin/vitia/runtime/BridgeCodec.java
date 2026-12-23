package com.holovin.vitia.runtime;

import java.io.*;
import java.util.*;

/** Version 1 payload codec. No Java object deserialization. */
public final class BridgeCodec {
    private static final int MAX_ENTRIES=1024, MAX_TEXT=512;
    private BridgeCodec() {}
    @FunctionalInterface private interface Writer { void write(DataOutputStream out) throws IOException; }
    private static BridgeTransport.Frame frame(BridgeTransport.Kind kind,Writer writer) throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)){writer.write(out);}
        if(bytes.size()>BridgeTransport.MAX_PAYLOAD) throw new IOException("payload too large");
        return new BridgeTransport.Frame(kind,bytes.toByteArray());
    }
    private static DataInputStream input(BridgeTransport.Frame f,BridgeTransport.Kind kind) throws IOException {
        if(f.kind()!=kind) throw new IOException("wrong message kind");
        return new DataInputStream(new ByteArrayInputStream(f.payload()));
    }
    private static void end(DataInputStream in) throws IOException {if(in.read()!=-1) throw new IOException("trailing data");}
    private static void text(DataOutputStream out,String s) throws IOException {
        if(s==null||s.isBlank()||s.length()>MAX_TEXT) throw new IOException("invalid text");
        out.writeUTF(s);
    }
    private static String text(DataInputStream in) throws IOException {
        String s=in.readUTF();if(s.isBlank()||s.length()>MAX_TEXT) throw new IOException("invalid text");return s;
    }
    private static void uuid(DataOutputStream out,UUID id) throws IOException {out.writeLong(id.getMostSignificantBits());out.writeLong(id.getLeastSignificantBits());}
    private static UUID uuid(DataInputStream in) throws IOException {return new UUID(in.readLong(),in.readLong());}
    private static void count(DataOutputStream out,int n) throws IOException {if(n<0||n>MAX_ENTRIES) throw new IOException("entry limit");out.writeInt(n);}
    private static int count(DataInputStream in) throws IOException {int n=in.readInt();if(n<0||n>MAX_ENTRIES) throw new IOException("entry limit");return n;}
    private static <E extends Enum<E>> E enumeration(DataInputStream in,Class<E> type) throws IOException {
        try{return Enum.valueOf(type,text(in));}catch(IllegalArgumentException e){throw new IOException("unknown enum",e);}
    }
    public static BridgeTransport.Frame encode(BridgeContract.Snapshot s) throws IOException {
        return frame(BridgeTransport.Kind.SNAPSHOT,out->{
            out.writeInt(s.protocol());uuid(out,s.session());out.writeLong(s.sampledAt());
            var w=s.world();text(out,w.character());out.writeLong(w.revision());
            count(out,w.observations().size());
            for(var e:new TreeMap<>(w.observations()).entrySet()){
                text(out,e.getKey());var o=e.getValue();text(out,o.truth().name());out.writeLong(o.observedAt());out.writeLong(o.validForMillis());
            }
            count(out,s.permitted().size());for(var p:new TreeSet<>(s.permitted()))text(out,p);
        });
    }
    public static BridgeContract.Snapshot snapshot(BridgeTransport.Frame f) throws IOException {
        try(var in=input(f,BridgeTransport.Kind.SNAPSHOT)){
            int protocol=in.readInt();UUID session=uuid(in);long sampled=in.readLong();
            String character=text(in);long revision=in.readLong();
            var observations=new HashMap<String,WorldModel.Observation>();
            for(int n=count(in);n>0;n--){
                String key=text(in);var o=new WorldModel.Observation(enumeration(in,WorldModel.Truth.class),in.readLong(),in.readLong());
                if(observations.putIfAbsent(key,o)!=null)throw new IOException("duplicate fact");
            }
            var permitted=new HashSet<String>();
            for(int n=count(in);n>0;n--)if(!permitted.add(text(in)))throw new IOException("duplicate permission");
            end(in);return new BridgeContract.Snapshot(protocol,session,new WorldModel(character,revision,observations),permitted,sampled);
        }catch(IllegalArgumentException e){throw new IOException("invalid snapshot",e);}
    }
    public static BridgeTransport.Frame encode(BridgeContract.Request r) throws IOException {
        return frame(BridgeTransport.Kind.REQUEST,out->{out.writeInt(r.protocol());uuid(out,r.session());var c=r.command();
            uuid(out,c.id());text(out,c.character());out.writeLong(c.revision());text(out,c.skill());out.writeLong(c.deadline());});
    }
    public static BridgeContract.Request request(BridgeTransport.Frame f) throws IOException {
        try(var in=input(f,BridgeTransport.Kind.REQUEST)){
            int protocol=in.readInt();UUID session=uuid(in);
            var c=new ActionExecutor.Command(uuid(in),text(in),in.readLong(),text(in),in.readLong());
            if(c.revision()<0||c.deadline()<0)throw new IOException("invalid command");
            end(in);return new BridgeContract.Request(protocol,session,c);
        }
    }
    public static BridgeTransport.Frame encode(ActionExecutor.Receipt r) throws IOException {
        return frame(BridgeTransport.Kind.RECEIPT,out->{uuid(out,r.id());text(out,r.character());text(out,r.outcome().name());});
    }
    public static ActionExecutor.Receipt receipt(BridgeTransport.Frame f) throws IOException {
        try(var in=input(f,BridgeTransport.Kind.RECEIPT)){
            var r=new ActionExecutor.Receipt(uuid(in),text(in),enumeration(in,SkillLibrary.Outcome.class));end(in);return r;
        }
    }
    public static BridgeTransport.Frame encode(NavigationCommand c)throws IOException{
        if(c.protocol()!=BridgeContract.VERSION)throw new IOException("unsupported navigation protocol");
        return frame(BridgeTransport.Kind.NAVIGATION_REQUEST,out->{
            out.writeInt(c.protocol());uuid(out,c.id());uuid(out,c.session());text(out,c.character());
            out.writeLong(c.revision());out.writeLong(c.cursor());out.writeLong(c.issued());text(out,c.goal().name());
            text(out,c.world());text(out,c.from());text(out,c.to());out.writeLong(c.deadline());
        });
    }
    public static NavigationCommand navigation(BridgeTransport.Frame f)throws IOException{
        try(var in=input(f,BridgeTransport.Kind.NAVIGATION_REQUEST)){
            int protocol=in.readInt();
            if(protocol!=BridgeContract.VERSION)throw new IOException("unsupported navigation protocol");
            var c=new NavigationCommand(protocol,uuid(in),uuid(in),text(in),in.readLong(),in.readLong(),in.readLong(),
                    enumeration(in,IntelligenceIntent.Goal.class),text(in),text(in),text(in),in.readLong());
            end(in);return c;
        }catch(IllegalArgumentException e){throw new IOException("invalid navigation command",e);}
    }
    public static BridgeTransport.Frame encode(NavigationFeedback r)throws IOException{
        if(r.protocol()!=BridgeContract.VERSION)throw new IOException("unsupported feedback protocol");
        return frame(BridgeTransport.Kind.NAVIGATION_FEEDBACK,out->{
            out.writeInt(r.protocol());uuid(out,r.session());uuid(out,r.id());text(out,r.character());
            out.writeLong(r.revision());out.writeLong(r.observedAt());text(out,r.outcome().name());
        });
    }
    public static NavigationFeedback navigationFeedback(BridgeTransport.Frame f)throws IOException{
        try(var in=input(f,BridgeTransport.Kind.NAVIGATION_FEEDBACK)){
            int protocol=in.readInt();if(protocol!=BridgeContract.VERSION)throw new IOException("unsupported feedback protocol");
            var r=new NavigationFeedback(protocol,uuid(in),uuid(in),text(in),in.readLong(),in.readLong(),enumeration(in,NavigationFeedback.Outcome.class));
            end(in);return r;
        }catch(IllegalArgumentException e){throw new IOException("invalid feedback",e);}
    }
    public static BridgeTransport.Frame encode(CraftFeedback r)throws IOException{
        if(r.protocol()!=BridgeContract.VERSION)throw new IOException("unsupported craft feedback protocol");
        return frame(BridgeTransport.Kind.CRAFT_FEEDBACK,out->{
            out.writeInt(r.protocol());uuid(out,r.session());uuid(out,r.id());text(out,r.character());
            out.writeLong(r.revision());out.writeLong(r.observedAt());text(out,r.result().name());
        });
    }
    public static CraftFeedback craftFeedback(BridgeTransport.Frame f)throws IOException{
        try(var in=input(f,BridgeTransport.Kind.CRAFT_FEEDBACK)){
            int protocol=in.readInt();
            if(protocol!=BridgeContract.VERSION)throw new IOException("unsupported craft feedback protocol");
            var r=new CraftFeedback(protocol,uuid(in),uuid(in),text(in),in.readLong(),in.readLong(),enumeration(in,BreadExecution.Result.class));
            end(in);return r;
        }catch(IllegalArgumentException ex){throw new IOException("invalid craft feedback",ex);}
    }
}
