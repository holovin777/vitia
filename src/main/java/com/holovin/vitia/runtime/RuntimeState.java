package com.holovin.vitia.runtime;

import java.nio.file.Path;
import java.sql.*;
import java.util.Optional;
import java.util.UUID;

/** Separate runtime database; never open the Intelligence memory database. */
public final class RuntimeState implements AutoCloseable {
    private final Connection db;
    public record Checkpoint(String character,UUID session,long revision,long sampledAt,String status,String goal){}
    public RuntimeState(Path path) throws SQLException {
        db=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath());
        try(var s=db.createStatement()){
            s.execute("PRAGMA busy_timeout=3000");
            int version;
            try(var r=s.executeQuery("PRAGMA user_version")){r.next();version=r.getInt(1);}
            if(version==0){
                try(var r=s.executeQuery("SELECT count(*) FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'")){
                    r.next();if(r.getInt(1)!=0)throw new SQLException("not an empty runtime database");
                }
                db.setAutoCommit(false);
                s.execute("CREATE TABLE runtime_checkpoint(character TEXT PRIMARY KEY, session TEXT NOT NULL, revision INTEGER NOT NULL, sampled_at INTEGER NOT NULL, status TEXT NOT NULL, goal TEXT NOT NULL)");
                s.execute("PRAGMA application_id=1447646290");
                s.execute("PRAGMA user_version=1");db.commit();db.setAutoCommit(true);
            }else if(version!=1)throw new SQLException("unsupported runtime schema");
            try(var r=s.executeQuery("PRAGMA application_id")){r.next();if(r.getInt(1)!=1447646290)throw new SQLException("wrong database identity");}
        }catch(SQLException e){db.close();throw e;}
    }
    public void save(Checkpoint c) throws SQLException {
        if(c.revision()<0||c.sampledAt()<0)throw new IllegalArgumentException("negative checkpoint");
        try(var p=db.prepareStatement("INSERT INTO runtime_checkpoint VALUES(?,?,?,?,?,?) ON CONFLICT(character) DO UPDATE SET session=excluded.session,revision=excluded.revision,sampled_at=excluded.sampled_at,status=excluded.status,goal=excluded.goal WHERE excluded.sampled_at>=runtime_checkpoint.sampled_at AND (excluded.session<>runtime_checkpoint.session OR excluded.revision>runtime_checkpoint.revision)")){
            p.setString(1,c.character());p.setString(2,c.session().toString());p.setLong(3,c.revision());p.setLong(4,c.sampledAt());p.setString(5,c.status());p.setString(6,c.goal());p.executeUpdate();
        }
    }
    public Optional<Checkpoint> load(String character) throws SQLException {
        try(var p=db.prepareStatement("SELECT session,revision,sampled_at,status,goal FROM runtime_checkpoint WHERE character=?")){
            p.setString(1,character);try(var r=p.executeQuery()){
                return r.next()?Optional.of(new Checkpoint(character,UUID.fromString(r.getString(1)),r.getLong(2),r.getLong(3),r.getString(4),r.getString(5))):Optional.empty();
            }
        }
    }
    public void close() throws SQLException {db.close();}
}
