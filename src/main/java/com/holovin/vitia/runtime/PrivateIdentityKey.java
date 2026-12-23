package com.holovin.vitia.runtime;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.*;

/** Linux private key storage. Requires an existing trusted owner-only directory. */
public final class PrivateIdentityKey {
    private PrivateIdentityKey(){}
    private static final Set<java.nio.file.attribute.PosixFilePermission> DIR=PosixFilePermissions.fromString("rwx------");
    private static final Set<java.nio.file.attribute.PosixFilePermission> FILE=PosixFilePermissions.fromString("rw-------");
    public static PrivateCellIdentity loadOrCreate(Path directory)throws IOException{
        if(!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS)||!Files.getPosixFilePermissions(directory,LinkOption.NOFOLLOW_LINKS).equals(DIR))
            throw new IOException("private identity directory required");
        Path key=directory.resolve("cell-identity.key");
        if(!Files.exists(key,LinkOption.NOFOLLOW_LINKS)){
            byte[] secret=new byte[32];new SecureRandom().nextBytes(secret);
            Path tmp=Files.createTempFile(directory,".identity-",".tmp",PosixFilePermissions.asFileAttribute(FILE));
            try{
                try(var channel=java.nio.channels.FileChannel.open(tmp,StandardOpenOption.WRITE)){
                    var data=java.nio.ByteBuffer.wrap(secret);
                    while(data.hasRemaining())channel.write(data);
                    channel.force(true);
                }
                // Atomic no-replace publication on the same filesystem.
                try{Files.createLink(key,tmp);}catch(FileAlreadyExistsException ignored){}
            }finally{Arrays.fill(secret,(byte)0);Files.deleteIfExists(tmp);}
        }
        if(!Files.isRegularFile(key,LinkOption.NOFOLLOW_LINKS)||!Files.getPosixFilePermissions(key,LinkOption.NOFOLLOW_LINKS).equals(FILE)
                ||!Files.getOwner(key,LinkOption.NOFOLLOW_LINKS).equals(Files.getOwner(directory,LinkOption.NOFOLLOW_LINKS)))
            throw new IOException("invalid identity key permissions");
        try(var in=Files.newInputStream(key,LinkOption.NOFOLLOW_LINKS)){
            byte[] secret=in.readNBytes(33);
            try{
                if(secret.length!=32)throw new IOException("invalid identity key length");
                return new PrivateCellIdentity(secret);
            }finally{Arrays.fill(secret,(byte)0);}
        }
    }
}
