package com.holovin.vitia.runtime;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.TimeUnit;

/** Called by Core Runtime, never by Paper's tick thread. No automatic replay. */
public final class NavigationIpcClient {
    private NavigationIpcClient(){}
    public enum Result {SENT_UNCONFIRMED,EXPIRED,UNAVAILABLE,DELIVERY_UNKNOWN}
    public static Result send(Path socket,NavigationCommand command,int timeoutMillis){
        return sendFrame(socket,command.deadline(),timeoutMillis,()->BridgeCodec.encode(command));
    }
    public static Result send(Path socket,BridgeContract.Request request,int timeoutMillis){
        return sendFrame(socket,request.command().deadline(),timeoutMillis,()->BridgeCodec.encode(request));
    }
    private interface Encoder { BridgeTransport.Frame encode() throws IOException; }
    private static Result sendFrame(Path socket,long deadline,int timeoutMillis,Encoder encoder){
        if(timeoutMillis<1||timeoutMillis>2000)throw new IllegalArgumentException("timeout");
        long remaining=deadline-System.currentTimeMillis();
        if(remaining<=0)return Result.EXPIRED;
        long end=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(Math.min(remaining,timeoutMillis));
        boolean attemptedWrite=false;
        try{
            Path path=socket.toAbsolutePath().normalize(),parent=path.getParent();
            if(parent==null||!Files.isDirectory(parent,LinkOption.NOFOLLOW_LINKS)
                    ||!Files.getPosixFilePermissions(parent,LinkOption.NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rwx------"))
                    ||Files.isSymbolicLink(path))return Result.UNAVAILABLE;
            var bytes=new ByteArrayOutputStream();
            BridgeTransport.write(bytes,encoder.encode());
            var buffer=ByteBuffer.wrap(bytes.toByteArray());
            try(var channel=SocketChannel.open(StandardProtocolFamily.UNIX);var selector=Selector.open()){
                channel.configureBlocking(false);
                boolean connected=channel.connect(UnixDomainSocketAddress.of(path));
                var key=channel.register(selector,connected?SelectionKey.OP_WRITE:SelectionKey.OP_CONNECT);
                while(buffer.hasRemaining()){
                    long nanos=end-System.nanoTime();
                    if(nanos<=0||System.currentTimeMillis()>=deadline)
                        return attemptedWrite?Result.DELIVERY_UNKNOWN:Result.EXPIRED;
                    if(!connected){
                        connected=channel.finishConnect();
                        if(connected)key.interestOps(SelectionKey.OP_WRITE);
                    }
                    if(connected){
                        attemptedWrite=true;
                        channel.write(buffer);
                        if(!buffer.hasRemaining())return Result.SENT_UNCONFIRMED;
                    }
                    selector.select(Math.max(1,TimeUnit.NANOSECONDS.toMillis(nanos)));
                    selector.selectedKeys().clear();
                }
            }
        }catch(IOException|UnsupportedOperationException e){return attemptedWrite?Result.DELIVERY_UNKNOWN:Result.UNAVAILABLE;}
        return Result.DELIVERY_UNKNOWN;
    }
}
