package com.holovin.vitia.runtime;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.channels.FileChannel;
import java.util.*;

/** Off-tick-thread transport. One immutable terminal receipt per command. */
public final class NavigationFeedbackMailbox {
    private final Path directory;
    public NavigationFeedbackMailbox(Path directory)throws IOException{
        this.directory=directory.toAbsolutePath().normalize();
        if(!Files.isDirectory(this.directory,LinkOption.NOFOLLOW_LINKS)
                ||!Files.getPosixFilePermissions(this.directory,LinkOption.NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rwx------")))
            throw new IOException("private feedback directory required");
    }
    private Path path(UUID session,UUID id){return directory.resolve(session+"-"+id+".receipt");}
    public boolean publish(NavigationFeedback feedback)throws IOException{
        Path target=path(feedback.session(),feedback.id());
        Path temp=Files.createTempFile(directory,".feedback-",".tmp",PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try{
            try(var out=Files.newOutputStream(temp)){BridgeTransport.write(out,BridgeCodec.encode(feedback));}
            try(var channel=FileChannel.open(temp,StandardOpenOption.WRITE)){channel.force(true);}
            try{Files.createLink(target,temp);return true;}
            catch(FileAlreadyExistsException e){return false;}
        }finally{Files.deleteIfExists(temp);}
    }
    /** Confirm identical existing receipt without overwriting conflicting evidence. */
    public boolean publishConfirmed(NavigationFeedback feedback)throws IOException{
        if(publish(feedback))return true;
        return readReceipt(path(feedback.session(),feedback.id())).filter(feedback::equals).isPresent();
    }
    public Optional<NavigationFeedback> read(NavigationCommand command)throws IOException{
        var receipt=readReceipt(path(command.session(),command.id()));
        if(receipt.isPresent()&&!receipt.get().matches(command))throw new IOException("invalid feedback correlation");
        return receipt;
    }
    private Optional<NavigationFeedback> readReceipt(Path target)throws IOException{
        if(!Files.exists(target,LinkOption.NOFOLLOW_LINKS))return Optional.empty();
        if(!Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS)
                ||!Files.getPosixFilePermissions(target,LinkOption.NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rw-------")))
            throw new IOException("invalid feedback file");
        try(var in=Files.newInputStream(target,LinkOption.NOFOLLOW_LINKS)){
            var feedback=BridgeCodec.navigationFeedback(BridgeTransport.read(in));
            if(in.read()!=-1)throw new IOException("invalid feedback correlation");
            return Optional.of(feedback);
        }
    }
    /** Call only after durable journal resolution. */
    public boolean acknowledge(NavigationCommand command,NavigationFeedback feedback)throws IOException{
        if(!read(command).filter(feedback::equals).isPresent())return false;
        return Files.deleteIfExists(path(command.session(),command.id()));
    }
}
