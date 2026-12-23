package com.holovin.vitia.runtime;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.*;

/** Ingress only. Queue acceptance is not command admission or movement success. */
public final class NavigationIpcServer implements AutoCloseable {
    private final ServerSocketChannel server;
    private final ArrayBlockingQueue<NavigationCommand> queue=new ArrayBlockingQueue<>(1);
    private final ScheduledExecutorService deadlines=Executors.newSingleThreadScheduledExecutor(r->{
        var t=new Thread(r,"vitia-navigation-deadline");t.setDaemon(true);return t;
    });
    private final Thread worker;
    private volatile boolean closed;
    public NavigationIpcServer(Path socket)throws IOException{
        Path path=socket.toAbsolutePath().normalize(),parent=path.getParent();
        if(parent==null||!Files.isDirectory(parent,LinkOption.NOFOLLOW_LINKS)
                ||!Files.getPosixFilePermissions(parent,LinkOption.NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rwx------")))
            throw new IOException("private socket directory required");
        server=BridgeTransport.listen(path);
        worker=new Thread(this::receive,"vitia-navigation-ingress");worker.setDaemon(true);worker.start();
    }
    private void receive(){
        while(!closed){
            try(var client=server.accept()){
                var timeout=deadlines.schedule(()->{try{client.close();}catch(IOException ignored){}},2,TimeUnit.SECONDS);
                try{
                    var command=BridgeCodec.navigation(BridgeTransport.read(Channels.newInputStream(client)));
                    if(!closed&&command.deadline()>System.currentTimeMillis())queue.offer(command);
                }catch(IOException|IllegalArgumentException ignored){
                    // Malformed or timed-out client cannot reach the tick thread.
                }finally{timeout.cancel(false);}
            }catch(IOException e){break;}
            catch(RejectedExecutionException e){break;}
        }
    }
    /** Nonblocking; caller must perform authoritative admission and live safety checks. */
    public NavigationCommand poll(){return closed?null:queue.poll();}
    @Override public void close()throws IOException{
        closed=true;
        try{server.close();}finally{
            // Keep deadline executor alive until an accepted client has been closed.
            try{worker.join(2500);}catch(InterruptedException e){Thread.currentThread().interrupt();}
            finally{deadlines.shutdown();queue.clear();}
        }
        // Never unlink a socket path that may have been replaced by another process.
    }
}
