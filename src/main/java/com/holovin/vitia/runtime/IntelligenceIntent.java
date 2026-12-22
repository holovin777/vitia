package com.holovin.vitia.runtime;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Reads existing Intelligence recommendations without consuming or acknowledging them. */
public record IntelligenceIntent(long cursor,long issued,Goal goal) {
    public enum Goal { EAT,GATHER,MAINTAIN,EXPLORE,MINE,BUILD,FARM,STORE,CRAFT,TRANSPORT }
    public IntelligenceIntent {
        if(cursor<1||issued<1)throw new IllegalArgumentException("invalid intent sequence");
        Objects.requireNonNull(goal);
    }
    public static IntelligenceIntent parse(String text){
        var f=text.split("\\t",-1);
        if(f.length!=5||!f[0].equals("VITIA-GOAL")||!f[1].equals("1")||!f[4].endsWith("\n"))
            throw new IllegalArgumentException("invalid intent");
        return new IntelligenceIntent(Long.parseLong(f[2]),Long.parseLong(f[3]),Goal.valueOf(f[4].substring(0,f[4].length()-1)));
    }
    public boolean fresh(long now){
        long ttl=switch(goal){case MINE->180000;case BUILD,FARM,STORE,CRAFT,TRANSPORT->60000;default->15000;};
        return now>=issued&&now-issued<ttl;
    }
    public static Optional<IntelligenceIntent> read(Path file,long now) throws IOException {
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return Optional.empty();
        try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){
            byte[] data=in.readNBytes(513);
            if(data.length>512)throw new IOException("oversize intent");
            try{var intent=parse(new String(data,StandardCharsets.US_ASCII));return intent.fresh(now)?Optional.of(intent):Optional.empty();}
            catch(IllegalArgumentException e){throw new IOException("invalid intent",e);}
        }
    }
}
