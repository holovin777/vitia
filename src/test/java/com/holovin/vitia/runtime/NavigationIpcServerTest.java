package com.holovin.vitia.runtime;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.channels.Channels;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class NavigationIpcServerTest {
    @TempDir Path root;
    @Test void receivesOneCommandWithoutExecutingIt()throws Exception{
        Path dir=Files.createDirectory(root.resolve("ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        Path socket=dir.resolve("nav.sock");
        long now=System.currentTimeMillis();
        var c=new NavigationCommand(BridgeContract.VERSION,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,2,now,
                IntelligenceIntent.Goal.CRAFT,"a".repeat(64),"b".repeat(64),"c".repeat(64),now+3000);
        try(var server=new NavigationIpcServer(socket)){
            try(var client=BridgeTransport.connect(socket)){BridgeTransport.write(Channels.newOutputStream(client),BridgeCodec.encode(c));}
            NavigationCommand received=null;
            for(int i=0;i<100&&received==null;i++){received=server.poll();if(received==null)Thread.sleep(10);}
            assertEquals(c,received);assertNull(server.poll());
        }finally{Files.deleteIfExists(socket);}
    }
    @Test void routesLongTimberRequestSeparatelyFromCraft()throws Exception{
        Path dir=Files.createDirectory(root.resolve("tasks"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        Path socket=dir.resolve("nav.sock");
        long now=System.currentTimeMillis();
        var request=new BridgeContract.Request(BridgeContract.VERSION,UUID.randomUUID(),
                new ActionExecutor.Command(UUID.randomUUID(),"vitia",1,InventorySkills.TIMBER,now+60000));
        try(var server=new NavigationIpcServer(socket)){
            assertEquals(NavigationIpcClient.Result.SENT_UNCONFIRMED,NavigationIpcClient.send(socket,request,1000));
            BridgeContract.Request received=null;
            for(int i=0;i<100&&received==null;i++){received=server.pollTask();if(received==null)Thread.sleep(10);}
            assertEquals(request,received);assertNull(server.pollCraft());assertNull(server.poll());assertNull(server.pollTask());
        }finally{Files.deleteIfExists(socket);}
    }
    @Test void rejectsNonPrivateDirectory()throws Exception{
        Path dir=Files.createDirectory(root.resolve("public"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxr-xr-x")));
        assertThrows(java.io.IOException.class,()->new NavigationIpcServer(dir.resolve("nav.sock")));
    }
}
