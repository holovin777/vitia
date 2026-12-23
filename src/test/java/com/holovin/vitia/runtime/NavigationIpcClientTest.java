package com.holovin.vitia.runtime;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class NavigationIpcClientTest {
    @TempDir Path root;
    private NavigationCommand command(long deadline){
        return new NavigationCommand(BridgeContract.VERSION,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,2,100,
                IntelligenceIntent.Goal.CRAFT,"a".repeat(64),"b".repeat(64),"c".repeat(64),deadline);
    }
    @Test void sendsWithoutClaimingExecution()throws Exception{
        Path dir=Files.createDirectory(root.resolve("ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        Path socket=dir.resolve("nav.sock");
        var c=command(System.currentTimeMillis()+3000);
        assertEquals(NavigationIpcClient.Result.UNAVAILABLE,NavigationIpcClient.send(socket,c,500));
        try(var server=new NavigationIpcServer(socket)){
            assertEquals(NavigationIpcClient.Result.SENT_UNCONFIRMED,NavigationIpcClient.send(socket,c,500));
            NavigationCommand received=null;
            for(int i=0;i<100&&received==null;i++){received=server.poll();if(received==null)Thread.sleep(10);}
            assertEquals(c,received);
            assertEquals(NavigationIpcClient.Result.EXPIRED,NavigationIpcClient.send(socket,command(1),500));
        }finally{Files.deleteIfExists(socket);}
    }
}
