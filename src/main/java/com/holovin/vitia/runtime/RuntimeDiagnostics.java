package com.holovin.vitia.runtime;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** Diagnostic-only, bounded coordinate-free heartbeat from the running Core JVM. */
public final class RuntimeDiagnostics {
    public static final String FILE="core-runtime-status.tsv";
    static final long HEARTBEAT_TTL=25000;
    private static final String HEADER="VITIA-CORE-STATUS";
    private RuntimeDiagnostics(){}
    public enum Ipc { MISSING, INVALID, PROTOCOL_MISMATCH, FUTURE, STALE, BODY_UNAVAILABLE, FRESH }
    public static String version(){
        String v=ShadowRuntime.class.getPackage().getImplementationVersion();
        return v!=null&&v.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")?v:"UNKNOWN";
    }
    static Ipc ipc(BridgeContract.Snapshot snapshot,long now){
        if(snapshot==null)return Ipc.MISSING;
        if(snapshot.protocol()!=BridgeContract.VERSION)return Ipc.PROTOCOL_MISMATCH;
        if(now<snapshot.sampledAt())return Ipc.FUTURE;
        if(!CoreAffordances.fresh(snapshot,now))return Ipc.STALE;
        if(snapshot.world().truth("body.alive",now)!=WorldModel.Truth.PRESENT)return Ipc.BODY_UNAVAILABLE;
        return Ipc.FRESH;
    }
    static record Packet(long heartbeat,String version,int protocol,int paperProtocol,Ipc ipc,long snapshotAge,
                         String assessment,String offers,String intent,String mailbox,String navigation,String craft,String spatial,String reason){
        Packet {
            if(heartbeat<=0||!version.matches("UNKNOWN|[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")
                    ||protocol<1||snapshotAge< -1)throw new IllegalArgumentException("Invalid heartbeat");
            for(String token:List.of(assessment,intent,mailbox,navigation,craft,spatial,reason))
                if(!token.matches("[A-Z_0-9]{1,64}"))throw new IllegalArgumentException("Invalid diagnostic token");
            if(!offers.equals("-")){
                var goals=EnumSet.noneOf(IntelligenceIntent.Goal.class);
                for(String token:offers.split(",",-1))if(!goals.add(IntelligenceIntent.Goal.valueOf(token)))
                    throw new IllegalArgumentException("Duplicate goal");
            }
        }
        String encode(){
            return String.join("\t",HEADER,"1",Long.toString(heartbeat),version,Integer.toString(protocol),
                Integer.toString(paperProtocol),ipc.name(),Long.toString(snapshotAge),assessment,offers,intent,mailbox,navigation,craft,spatial,reason)+"\n";
        }
        boolean fresh(long now){return now>=heartbeat&&now-heartbeat<=HEARTBEAT_TTL;}
        String describe(long now){
            if(!fresh(now))return "Standalone Core: heartbeat=STALE | version=UNKNOWN";
            String compatibility=ipc==Ipc.PROTOCOL_MISMATCH?"MISMATCH":paperProtocol==-1?"UNKNOWN":paperProtocol==protocol?"MATCH":"MISMATCH";
            return "Standalone Core: heartbeat=FRESH | version="+version+" | protocol="+protocol
                +" | Paper protocol="+(paperProtocol==-1?"UNKNOWN":paperProtocol)+" | compatibility="+compatibility
                +" | IPC="+ipc+" | snapshot age at check ms="+snapshotAge+" | heartbeat age ms="+(now-heartbeat)
                +" | assessment="+assessment+" | offers="+offers+" | intent="+intent+" | mailbox="+mailbox
                +" | navigation="+navigation+" | craft="+craft+" | spatial="+spatial+" | reason="+reason;
        }
    }
    static Packet decode(String line){
        String[] f=line.split("\\t",-1);
        if(f.length!=16||!f[0].equals(HEADER)||!f[1].equals("1")||!f[15].endsWith("\n"))throw new IllegalArgumentException("Invalid packet");
        return new Packet(Long.parseLong(f[2]),f[3],Integer.parseInt(f[4]),Integer.parseInt(f[5]),Ipc.valueOf(f[6]),
            Long.parseLong(f[7]),f[8],f[9],f[10],f[11],f[12],f[13],f[14],f[15].substring(0,f[15].length()-1));
    }
    private static String token(String input){
        String x=input.split(":",2)[0];
        return x.matches("[A-Z_0-9]{1,64}")?x:"UNKNOWN";
    }
    static Packet sample(BridgeContract.Snapshot snapshot,int observedProtocol,Ipc ipc,long now,String assessment,String intent,
                         String mailbox,String navigation,String craft,String spatial){
        Set<IntelligenceIntent.Goal> goals=ipc==Ipc.FRESH?CoreAffordances.evaluate(snapshot,now):Set.of();
        String offers=goals.isEmpty()?"-":goals.stream().map(Enum::name).sorted().collect(Collectors.joining(","));
        String reason;
        if(ipc!=Ipc.FRESH)reason=ipc.name();
        else if(snapshot.permitted().isEmpty()){
            var world=snapshot.world();
            reason=!NavigationPermission.weatherClear(world,now)&&world.truth(world.observations().containsKey("world.thunder")?"world.thunder":"world.storm",now)==WorldModel.Truth.PRESENT?"STORM_NO_PERMISSIONS":
                world.truth("world.daylight",now)==WorldModel.Truth.ABSENT?"NIGHT_NO_PERMISSIONS":"NO_PHYSICAL_PERMISSIONS";
        }else if(intent.equals("INVALID"))reason="INVALID_INTENT";
        else if(assessment.equals("HOME_RETURN"))reason="HOME_RETURN";
        else if(assessment.equals("INTENT_ROUTE_PLANNED"))reason="ROUTE_PLANNED";
        else if(assessment.endsWith("BLOCKED")||assessment.endsWith("NEED_OBSERVATION"))reason=assessment;
        else if(assessment.startsWith("FOOD_")&&!goals.isEmpty())reason="FOOD_PLAN";
        else if(goals.isEmpty())reason="NO_VERIFIED_GOAL";
        else if(intent.equals("COMPLETED"))reason="WAITING_AFTER_COMPLETED_GOAL";
        else if(intent.equals("EXPIRED"))reason="WAITING_AFTER_EXPIRED_GOAL";
        else if(intent.equals("NON_EXECUTABLE"))reason="WAITING_AFTER_NON_EXECUTABLE_GOAL";
        else if(intent.equals("NONE")||intent.equals("DISABLED"))reason="WAITING_FOR_INTELLIGENCE";
        else reason="GOAL_AVAILABLE";
        long age=snapshot==null||now<snapshot.sampledAt()?-1:now-snapshot.sampledAt();
        return new Packet(now,version(),BridgeContract.VERSION,snapshot==null?observedProtocol:snapshot.protocol(),ipc,age,
            token(assessment),offers,token(intent),token(mailbox),token(navigation),token(craft),token(spatial),token(reason));
    }
    private static Path file(Path snapshotFile){return snapshotFile.toAbsolutePath().normalize().resolveSibling(FILE);}
    static void publish(Path snapshotFile,Packet packet)throws IOException{
        Path destination=file(snapshotFile),dir=destination.getParent();
        if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)
                ||Files.exists(destination,LinkOption.NOFOLLOW_LINKS)&&!Files.isRegularFile(destination,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid status destination");
        Path tmp=Files.createTempFile(dir,".core-status-",".tmp");
        try{
            Files.writeString(tmp,packet.encode(),StandardCharsets.US_ASCII);
            Files.move(tmp,destination,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    /** For the private Paper report only; a recent heartbeat is not a systemd state assertion. */
    public static String describe(Path snapshotFile,long now){return describe(snapshotFile,now,null);}
    public static String describe(Path snapshotFile,long now,String paperVersion){
        if(snapshotFile==null)return "Standalone Core: heartbeat=NOT_CONFIGURED | version=UNKNOWN";
        Path path=file(snapshotFile);
        try{
            if(Files.notExists(path,LinkOption.NOFOLLOW_LINKS))return "Standalone Core: heartbeat=MISSING | version=UNKNOWN";
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Invalid status file");
            try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){
                byte[] bytes=in.readNBytes(1025);
                if(bytes.length>1024)throw new IOException("Oversized status");
                var packet=decode(new String(bytes,StandardCharsets.US_ASCII));
                return packet.describe(now)+(paperVersion!=null&&paperVersion.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")
                    ?" | Paper version="+paperVersion+" | version alignment="+(packet.fresh(now)&&!packet.version().equals("UNKNOWN")
                    ?(packet.version().equals(paperVersion)?"MATCH":"MISMATCH"):"UNKNOWN"):"");
            }
        }catch(IOException|IllegalArgumentException ex){return "Standalone Core: heartbeat=INVALID | version=UNKNOWN";}
    }
}
