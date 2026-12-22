package com.holovin.vitia.runtime;

import java.nio.file.Path;
import java.sql.*;
import java.util.*;

/** One unresolved command per character. Expiry never authorizes replay. */
public final class CommandJournal implements AutoCloseable {
    private final Connection db;
    public record Pending(UUID session,ActionExecutor.Command command){}
    public CommandJournal(Path path) throws SQLException {
        db=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath());
        try(var s=db.createStatement()){
            s.execute("PRAGMA busy_timeout=3000");
            int version;
            try(var r=s.executeQuery("PRAGMA user_version")){r.next();version=r.getInt(1);}
            if(version==0){
                try(var r=s.executeQuery("SELECT count(*) FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'")){r.next();if(r.getInt(1)!=0)throw new SQLException("foreign database");}
                db.setAutoCommit(false);
                s.execute("CREATE TABLE commands(id TEXT PRIMARY KEY,character TEXT NOT NULL,session TEXT NOT NULL,revision INTEGER NOT NULL,skill TEXT NOT NULL,deadline INTEGER NOT NULL,outcome TEXT)");
                s.execute("CREATE UNIQUE INDEX one_pending ON commands(character) WHERE outcome IS NULL");
                s.execute("PRAGMA application_id=1447646291");s.execute("PRAGMA user_version=1");db.commit();db.setAutoCommit(true);
            }else if(version!=1)throw new SQLException("unsupported journal schema");
            try(var r=s.executeQuery("PRAGMA application_id")){r.next();if(r.getInt(1)!=1447646291)throw new SQLException("foreign database");}
        }catch(SQLException e){db.close();throw e;}
    }
    public boolean reserve(UUID session,ActionExecutor.Command c) throws SQLException {
        Objects.requireNonNull(session);Objects.requireNonNull(c);
        if(c.revision()<0||c.deadline()<0||c.character().isBlank()||c.skill().isBlank())throw new IllegalArgumentException("invalid command");
        try(var p=db.prepareStatement("INSERT INTO commands VALUES(?,?,?,?,?,?,NULL) ON CONFLICT DO NOTHING")){
            p.setString(1,c.id().toString());p.setString(2,c.character());p.setString(3,session.toString());p.setLong(4,c.revision());p.setString(5,c.skill());p.setLong(6,c.deadline());return p.executeUpdate()==1;
        }
    }
    public Optional<Pending> pending(String character) throws SQLException {
        try(var p=db.prepareStatement("SELECT id,session,revision,skill,deadline FROM commands WHERE character=? AND outcome IS NULL")){
            p.setString(1,character);try(var r=p.executeQuery()){
                return r.next()?Optional.of(new Pending(UUID.fromString(r.getString(2)),new ActionExecutor.Command(UUID.fromString(r.getString(1)),character,r.getLong(3),r.getString(4),r.getLong(5)))):Optional.empty();
            }
        }
    }
    /** Caller must reconcile against authoritative bridge evidence before resolving. */
    public boolean resolve(UUID session,ActionExecutor.Receipt receipt) throws SQLException {
        try(var p=db.prepareStatement("UPDATE commands SET outcome=? WHERE id=? AND character=? AND session=? AND outcome IS NULL")){
            p.setString(1,receipt.outcome().name());p.setString(2,receipt.id().toString());p.setString(3,receipt.character());p.setString(4,session.toString());return p.executeUpdate()==1;
        }
    }
    public void close() throws SQLException {db.close();}
}
