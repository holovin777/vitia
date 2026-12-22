package com.holovin.vitia;

import com.holovin.vitia.runtime.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/** Latest snapshot file, opt-in. Parent directory must be private and service-owned. */
final class ShadowSnapshotPublisher {
    private final Path target;
    private final AtomicBoolean busy=new AtomicBoolean();
    private final Logger logger=Logger.getLogger("Vitia");
    ShadowSnapshotPublisher(Path target){this.target=target.toAbsolutePath().normalize();}
    void publish(BridgeContract.Snapshot snapshot){
        if(!busy.compareAndSet(false,true))return;
        try{
            CompletableFuture.runAsync(()->{
                Path temp=null;
                try{
                    temp=Files.createTempFile(target.getParent(),".vitia-shadow-",".tmp",
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
                    try(var out=Files.newOutputStream(temp)){BridgeTransport.write(out,BridgeCodec.encode(snapshot));}
                    Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                }catch(IOException|RuntimeException e){logger.warning("Shadow snapshot publication failed: "+e.getClass().getSimpleName());}
                finally{
                    try{if(temp!=null)Files.deleteIfExists(temp);}catch(IOException ignored){}
                    busy.set(false);
                }
            });
        }catch(RuntimeException e){busy.set(false);logger.warning("Shadow snapshot scheduling failed");}
    }
}
