package com.holovin.vitia.runtime;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.Objects;

/** One in-flight receipt. Caller retains it until publication is confirmed. */
public final class NavigationFeedbackPublisher {
    public enum Status {IDLE,WRITING,PUBLISHED,FAILED}
    private final Path directory;
    private NavigationFeedback pending;
    private CompletableFuture<Boolean> task;
    public NavigationFeedbackPublisher(Path directory){this.directory=Objects.requireNonNull(directory);}
    public synchronized boolean submit(NavigationFeedback feedback){
        Objects.requireNonNull(feedback);
        if(task!=null)return false;
        pending=feedback;
        task=CompletableFuture.supplyAsync(()->{
            try{return new NavigationFeedbackMailbox(directory).publishConfirmed(feedback);}
            catch(java.io.IOException|RuntimeException e){return false;}
        });
        return true;
    }
    public synchronized Status status(){
        if(task==null)return Status.IDLE;
        if(!task.isDone())return Status.WRITING;
        try{return Boolean.TRUE.equals(task.join())?Status.PUBLISHED:Status.FAILED;}
        catch(CompletionException|CancellationException e){return Status.FAILED;}
    }
    public synchronized boolean clear(NavigationFeedback feedback){
        if(!Objects.equals(pending,feedback)||task==null||!task.isDone())return false;
        pending=null;task=null;return true;
    }
}
