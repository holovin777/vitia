package com.holovin.vitia.runtime;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.io.*;

/** Durable reservation before dispatch. Expiry alone never clears a reservation. */
public final class NavigationJournal implements AutoCloseable {
    private final Connection db;
    public NavigationJournal(Path path)throws SQLException{
        db=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath());
        try(var s=db.createStatement()){
            s.execute("PRAGMA busy_timeout=3000");
            int version,app;
            try(var r=s.executeQuery("PRAGMA user_version")){r.next();version=r.getInt(1);}
            try(var r=s.executeQuery("PRAGMA application_id")){r.next();app=r.getInt(1);}
            if(version==0&&app==0){
                try(var r=s.executeQuery("SELECT count(*) FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'")){r.next();if(r.getInt(1)!=0)throw new SQLException("foreign database");}
                db.setAutoCommit(false);
                s.execute("CREATE TABLE navigation(id TEXT PRIMARY KEY,character TEXT NOT NULL,frame BLOB NOT NULL,outcome TEXT)");
                s.execute("CREATE UNIQUE INDEX navigation_pending ON navigation(character) WHERE outcome IS NULL");
                s.execute("PRAGMA application_id=1447646293");s.execute("PRAGMA user_version=1");
                db.commit();db.setAutoCommit(true);
            }else if(version!=1||app!=1447646293)throw new SQLException("foreign or unsupported database");
        }catch(SQLException e){db.close();throw e;}
    }
    public synchronized boolean reserve(NavigationCommand command,long now)throws SQLException,IOException{
        if(now<command.issued()||now>=command.deadline())return false;
        var bytes=new ByteArrayOutputStream();BridgeTransport.write(bytes,BridgeCodec.encode(command));
        try(var p=db.prepareStatement("INSERT INTO navigation VALUES(?,?,?,NULL) ON CONFLICT DO NOTHING")){
            p.setString(1,command.id().toString());p.setString(2,command.character());p.setBytes(3,bytes.toByteArray());
            return p.executeUpdate()==1;
        }
    }
    public synchronized Optional<NavigationCommand> pending(String character)throws SQLException,IOException{
        try(var p=db.prepareStatement("SELECT id,frame FROM navigation WHERE character=? AND outcome IS NULL")){
            p.setString(1,character);try(var r=p.executeQuery()){
                if(!r.next())return Optional.empty();
                var in=new ByteArrayInputStream(r.getBytes(2));
                var c=BridgeCodec.navigation(BridgeTransport.read(in));
                if(in.available()!=0||!character.equals(c.character())||!r.getString(1).equals(c.id().toString()))throw new IOException("invalid journal entry");
                return Optional.of(c);
            }
        }
    }
    public synchronized boolean resolve(NavigationFeedback feedback,long now)throws SQLException,IOException{
        var c=pending(feedback.character());
        if(c.isEmpty()||!feedback.matches(c.get())||feedback.observedAt()>now)return false;
        try(var p=db.prepareStatement("UPDATE navigation SET outcome=? WHERE id=? AND outcome IS NULL")){
            p.setString(1,feedback.outcome().name());p.setString(2,feedback.id().toString());return p.executeUpdate()==1;
        }
    }
    /** A fresh replacement Paper session cannot execute an expired old-session command.
     * Record uncertainty rather than inventing a physical result. */
    public synchronized boolean reconcileSession(BridgeContract.Snapshot snapshot,long now)throws SQLException,IOException{
        if(snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()
                ||now-snapshot.sampledAt()>=3000)return false;
        var pending=pending(snapshot.world().character());
        if(pending.isEmpty())return false;
        var command=pending.get();
        if(now<command.deadline()||snapshot.sampledAt()<command.deadline())return false;
        boolean same=command.session().equals(snapshot.session());
        if(same&&(snapshot.world().revision()<=command.revision()||snapshot.world().truth("navigation.external.idle",now)!=WorldModel.Truth.PRESENT))return false;
        try(var p=db.prepareStatement("UPDATE navigation SET outcome=? WHERE id=? AND outcome IS NULL")){
            p.setString(1,same?"DELIVERY_UNKNOWN":"SESSION_LOST_UNKNOWN");
            p.setString(2,command.id().toString());return p.executeUpdate()==1;
        }
    }
    @Override public synchronized void close()throws SQLException{db.close();}
}
