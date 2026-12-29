package com.holovin.vitia.runtime;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.stream.Collectors;

/** Separate, coordinate-free mailbox; Paper continues to own all physical permissions. */
final class CoreAffordanceMailbox {
    static final String FILE="core-affordances.tsv";
    private CoreAffordanceMailbox(){}

    static boolean publish(Path snapshotFile,Path intentFile,BridgeContract.Snapshot snapshot,long now)throws IOException{
        if(intentFile==null||!CoreAffordances.fresh(snapshot,now))return false;
        Path intent=intentFile.toAbsolutePath().normalize();
        if(!intent.getFileName().toString().equals("goal.tsv"))return false;
        Path bridge=intent.getParent();
        Path directory=snapshotFile.toAbsolutePath().normalize().getParent();
        if(!Files.isDirectory(bridge,LinkOption.NOFOLLOW_LINKS)||!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS))return false;
        for(String marker:List.of("enabled","goals-enabled","director-enabled"))
            if(!Files.isRegularFile(bridge.resolve(marker),LinkOption.NOFOLLOW_LINKS))return false;
        Path file=directory.resolve(FILE);
        if(Files.exists(file,LinkOption.NOFOLLOW_LINKS)&&!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("invalid Core affordance mailbox");
        var goals=CoreAffordances.evaluate(snapshot,now);
        String encoded=goals.isEmpty()?"-":goals.stream().map(Enum::name).sorted().collect(Collectors.joining(","));
        // Preserve the sensor timestamp rather than extending the lifetime of an old reading.
        String packet="VITIA-AFFORDANCES\t1\t"+snapshot.sampledAt()+"\t"+encoded+"\n";
        Path tmp=Files.createTempFile(directory,".core-affordances-",".tmp");
        try{
            Files.writeString(tmp,packet,StandardCharsets.US_ASCII);
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
        return true;
    }
}
