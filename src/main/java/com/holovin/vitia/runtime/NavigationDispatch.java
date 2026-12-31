package com.holovin.vitia.runtime;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Objects;

/** Single runtime writer. Never replays a pending command, even after restart. */
public final class NavigationDispatch {
    public enum Status {IDLE,FORBIDDEN,RESERVED,SENT_UNCONFIRMED,DELIVERY_UNKNOWN,WAITING,RECONCILE,RESOLVED}
    private final NavigationJournal journal;
    private final NavigationFeedbackMailbox mailbox;
    private final Path socket;
    private NavigationCommand resolvedCommand;
    private long resolvedAt;
    public NavigationDispatch(NavigationJournal journal,NavigationFeedbackMailbox mailbox,Path socket){
        this.journal=Objects.requireNonNull(journal);this.mailbox=Objects.requireNonNull(mailbox);this.socket=Objects.requireNonNull(socket);
    }
    public Status poll(String character,long now)throws SQLException,IOException{
        var pending=journal.pending(character);
        if(pending.isEmpty())return Status.IDLE;
        var command=pending.get();
        var receipt=mailbox.read(command);
        if(receipt.isPresent()&&journal.resolve(receipt.get(),now)){
            resolvedCommand=command;resolvedAt=receipt.get().observedAt();
            mailbox.acknowledge(command,receipt.get());
            return Status.RESOLVED;
        }
        return now>=command.deadline()?Status.RECONCILE:Status.WAITING;
    }
    public Status reconcile(BridgeContract.Snapshot snapshot,long now)throws SQLException,IOException{
        var status=poll(snapshot.world().character(),now);
        if(status==Status.RECONCILE&&journal.reconcileSession(snapshot,now))return Status.RESOLVED;
        if(status==Status.IDLE&&resolvedCommand!=null&&resolvedCommand.character().equals(snapshot.world().character())){
            // A journal receipt does not prove that the sensor has observed the new body position.
            if(!postTerminalSnapshot(snapshot,resolvedCommand,resolvedAt,now))return Status.WAITING;
            resolvedCommand=null;
        }
        return status;
    }
    static boolean postTerminalSnapshot(BridgeContract.Snapshot snapshot,NavigationCommand command,long terminal,long now){
        return snapshot.protocol()==BridgeContract.VERSION&&now>=snapshot.sampledAt()
            &&now-snapshot.sampledAt()<3000&&snapshot.sampledAt()>=terminal
            &&(!snapshot.session().equals(command.session())||snapshot.world().revision()>command.revision())
            &&snapshot.world().truth("navigation.external.idle",now)==WorldModel.Truth.PRESENT;
    }
    public Status dispatch(BridgeContract.Snapshot snapshot,IntelligenceIntent intent,
                           SpatialMissionPlanner.Decision plan,long now)throws SQLException,IOException{
        var status=reconcile(snapshot,now);
        if(status!=Status.IDLE)return status;
        // Optional operator-controlled dispatch gate; existing receipts are still reconciled above.
        String gate=System.getProperty("vitia.navigation.dispatch.gate","");
        if(!gate.isBlank()&&!java.nio.file.Files.isRegularFile(Path.of(gate),java.nio.file.LinkOption.NOFOLLOW_LINKS))
            return Status.FORBIDDEN;
        if(!snapshot.permitted().contains(intent.cursor()==HomeReturn.CURSOR?HomeReturn.SKILL:NavigationCommand.SKILL))return Status.FORBIDDEN;
        var proposed=NavigationCommand.propose(snapshot,intent,plan,now);
        if(proposed.isEmpty())return Status.IDLE;
        var command=proposed.get();
        if(command.admit(snapshot,intent,now,java.util.Set.of(),false)!=NavigationCommand.Admission.ACCEPT)return Status.FORBIDDEN;
        if(!journal.reserve(command,now))return Status.WAITING;
        return switch(NavigationIpcClient.send(socket,command,1000)){
            case SENT_UNCONFIRMED -> Status.SENT_UNCONFIRMED;
            case DELIVERY_UNKNOWN -> Status.DELIVERY_UNKNOWN;
            case EXPIRED,UNAVAILABLE -> Status.RECONCILE;
        };
    }
}
