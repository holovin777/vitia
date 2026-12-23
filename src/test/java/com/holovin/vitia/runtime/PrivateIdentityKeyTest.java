package com.holovin.vitia.runtime;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class PrivateIdentityKeyTest {
    @TempDir Path root;
    private Path directory()throws Exception{
        return Files.createDirectory(root.resolve("private"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
    }
    @Test void survivesReload()throws Exception{
        var dir=directory();var world=UUID.randomUUID();
        assertEquals(PrivateIdentityKey.loadOrCreate(dir).cell(world,1,2,3),PrivateIdentityKey.loadOrCreate(dir).cell(world,1,2,3));
        assertEquals("rw-------",PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("cell-identity.key"))));
    }
    @Test void refusesDamagedKeyWithoutReplacing()throws Exception{
        var dir=directory();var key=dir.resolve("cell-identity.key");
        Files.createFile(key,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        assertThrows(java.io.IOException.class,()->PrivateIdentityKey.loadOrCreate(dir));
        assertEquals(0,Files.size(key));
    }
    @Test void refusesPublicDirectory()throws Exception{
        var dir=directory();Files.setPosixFilePermissions(dir,PosixFilePermissions.fromString("rwxr-xr-x"));
        assertThrows(java.io.IOException.class,()->PrivateIdentityKey.loadOrCreate(dir));
    }
}
