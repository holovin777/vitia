package com.holovin.vitia.runtime;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.io.*;

/** Durable single outstanding craft per character. Unknown delivery is never replayed. */
public final class CraftJournal implements AutoCloseable {
    private final Connection db;
    public CraftJournal(Path path)throws SQLException{
        db=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath());
        try(var s=db.createStatement()){
            s.execute("PRAGMA busy_timeout=3000");
            int version,app;
            try(var r=s.executeQuery("PRAGMA user_version")){r.next();version=r.getInt(1);}
            try(var r=s.executeQuery("PRAGMA application_id")){r.next();app=r.getInt(1);}
            if(version==0&&app==0){
                try(var r=s.executeQuery("SELECT count(*) FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'")){r.next();if(r.getInt(1)!=0)throw new SQLException("foreign database");}
                db.setAutoCommit(false);
                s.execute("CREATE TABLE craft(id TEXT PRIMARY KEY,character TEXT NOT NULL,frame BLOB NOT NULL,outcome TEXT)");
                s.execute("CREATE UNIQUE INDEX craft_pending ON craft(character) WHERE outcome IS NULL");
                s.execute("PRAGMA application_id=1447646294");s.execute("PRAGMA user_version=1");
                db.commit();db.setAutoCommit(true);
            }else if(version!=1||app!=1447646294)throw new SQLException("foreign or unsupported database");
        }catch(SQLException e){db.close();throw e;}
    }
    public synchronized boolean reserve(BridgeContract.Request request,long now)throws SQLException,IOException{
        var c=request.command();
        if(request.protocol()!=BridgeContract.VERSION||now>=c.deadline()||c.deadline()-now>InventorySkills.executionWindow(c.skill())
            ||!InventorySkills.executableSkills().contains(c.skill()))return false;
        var bytes=new ByteArrayOutputStream();BridgeTransport.write(bytes,BridgeCodec.encode(request));
        try(var p=db.prepareStatement("INSERT INTO craft VALUES(?,?,?,NULL) ON CONFLICT DO NOTHING")){
            p.setString(1,c.id().toString());p.setString(2,c.character());p.setBytes(3,bytes.toByteArray());
            return p.executeUpdate()==1;
        }
    }
    public synchronized Optional<BridgeContract.Request> pending(String character)throws SQLException,IOException{
        try(var p=db.prepareStatement("SELECT id,frame FROM craft WHERE character=? AND outcome IS NULL")){
            p.setString(1,character);try(var r=p.executeQuery()){
                if(!r.next())return Optional.empty();
                var in=new ByteArrayInputStream(r.getBytes(2));
                var request=BridgeCodec.request(BridgeTransport.read(in));
                if(in.available()!=0||!character.equals(request.command().character())||!r.getString(1).equals(request.command().id().toString()))throw new IOException("invalid craft journal");
                return Optional.of(request);
            }
        }
    }
    public synchronized boolean resolve(CraftFeedback feedback,long now)throws SQLException,IOException{
        var request=pending(feedback.character());
        if(request.isEmpty()||!feedback.matches(request.get())||feedback.observedAt()>now)return false;
        try(var p=db.prepareStatement("UPDATE craft SET outcome=? WHERE id=? AND outcome IS NULL")){
            p.setString(1,feedback.result().name());p.setString(2,feedback.id().toString());
            return p.executeUpdate()==1;
        }
    }
    /** Only use for transport outcomes that prove no write was attempted. */
    public synchronized boolean resolveUnsent(BridgeContract.Request request, NavigationIpcClient.Result result)throws SQLException,IOException{
        if(result!=NavigationIpcClient.Result.UNAVAILABLE&&result!=NavigationIpcClient.Result.EXPIRED)return false;
        if(!pending(request.command().character()).filter(request::equals).isPresent())return false;
        try(var p=db.prepareStatement("UPDATE craft SET outcome='NOT_SENT' WHERE id=? AND outcome IS NULL")){
            p.setString(1,request.command().id().toString());return p.executeUpdate()==1;
        }
    }
    /** Expired requests cannot execute; a fresh newer same-session idle fence is also required.
     * Keep an unknown outcome (never replay or award learning). */
    public synchronized boolean reconcileSession(BridgeContract.Snapshot snapshot,long now)throws SQLException,IOException{
        if(snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()||now-snapshot.sampledAt()>=3000)return false;
        var request=pending(snapshot.world().character());
        if(request.isEmpty()||snapshot.sampledAt()<request.get().command().deadline())return false;
        var pending=request.get();
        boolean same=pending.session().equals(snapshot.session());
        if(same&&(snapshot.world().revision()<=pending.command().revision()
                ||snapshot.world().truth("craft.external.idle",now)!=WorldModel.Truth.PRESENT))return false;
        try(var p=db.prepareStatement("UPDATE craft SET outcome=? WHERE id=? AND outcome IS NULL")){
            p.setString(1,same?"DELIVERY_UNKNOWN":"SESSION_LOST_UNKNOWN");
            p.setString(2,pending.command().id().toString());return p.executeUpdate()==1;
        }
    }
    /** Recent durable outcomes, bounded to avoid unbounded work on each planning cycle. */
    public synchronized SkillLibrary learnedSkills(String character)throws SQLException,IOException{
        var skills=new SkillLibrary(character,InventorySkills.catalog());
        try(var p=db.prepareStatement("SELECT frame,outcome FROM craft WHERE character=? AND outcome IN ('VERIFIED','REFUSED') ORDER BY rowid DESC LIMIT 128")){
            p.setString(1,character);
            try(var r=p.executeQuery()){
                while(r.next()){
                    var in=new ByteArrayInputStream(r.getBytes(1));
                    var request=BridgeCodec.request(BridgeTransport.read(in));
                    if(in.available()!=0||!character.equals(request.command().character()))throw new IOException("invalid craft evidence");
                    skills=skills.record(request.command().skill(),r.getString(2).equals("VERIFIED")?SkillLibrary.Outcome.VERIFIED_SUCCESS:SkillLibrary.Outcome.UNAVAILABLE);
                }
            }
        }
        return skills;
    }
    @Override public synchronized void close()throws SQLException{db.close();}
}
