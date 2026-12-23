package com.holovin.vitia.runtime;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

/** Private route database, separate from Intelligence and command journal. */
public final class RouteStore implements AutoCloseable {
    private final Connection db;
    public RouteStore(Path path)throws SQLException{
        db=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath());
        try(var s=db.createStatement()){
            s.execute("PRAGMA busy_timeout=3000");
            int version,id;
            try(var r=s.executeQuery("PRAGMA user_version")){r.next();version=r.getInt(1);}
            try(var r=s.executeQuery("PRAGMA application_id")){r.next();id=r.getInt(1);}
            if(version==0&&id==0){
                try(var r=s.executeQuery("SELECT count(*) FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'")){
                    r.next();if(r.getInt(1)!=0)throw new SQLException("not an empty route database");
                }
                db.setAutoCommit(false);
                s.execute("CREATE TABLE route_failure(character TEXT NOT NULL, world TEXT NOT NULL, a TEXT NOT NULL,b TEXT NOT NULL, count INTEGER NOT NULL CHECK(count BETWEEN 1 AND 7), retry_at INTEGER NOT NULL CHECK(retry_at>=0), PRIMARY KEY(character,world,a,b))");
                s.execute("PRAGMA application_id=1447646292");s.execute("PRAGMA user_version=1");
                db.commit();db.setAutoCommit(true);
            }else if(version!=1||id!=1447646292)throw new SQLException("wrong route database identity or version");
        }catch(SQLException e){db.close();throw e;}
    }
    private static void scope(String character,String world){
        if(character==null||character.isBlank()||world==null||world.isBlank())throw new IllegalArgumentException("scope");
    }
    public synchronized void save(String character,String world,RouteMemory memory)throws SQLException{
        scope(character,world);var entries=memory.snapshot();
        db.setAutoCommit(false);
        try{
            try(var p=db.prepareStatement("DELETE FROM route_failure WHERE character=? AND world=?")){
                p.setString(1,character);p.setString(2,world);p.executeUpdate();
            }
            try(var p=db.prepareStatement("INSERT INTO route_failure VALUES(?,?,?,?,?,?)")){
                for(var e:entries){
                    p.setString(1,character);p.setString(2,world);p.setString(3,e.edge().from());p.setString(4,e.edge().to());
                    p.setInt(5,e.count());p.setLong(6,e.retryAt());p.addBatch();
                }
                p.executeBatch();
            }
            db.commit();
        }catch(SQLException|RuntimeException e){db.rollback();throw e;}finally{db.setAutoCommit(true);}
    }
    public synchronized RouteMemory load(String character,String world,int capacity)throws SQLException{
        scope(character,world);var entries=new ArrayList<RouteMemory.Entry>();
        if(capacity<1||capacity>20000)throw new IllegalArgumentException("capacity");
        try(var p=db.prepareStatement("SELECT a,b,count,retry_at FROM route_failure WHERE character=? AND world=? LIMIT ?")){
            p.setString(1,character);p.setString(2,world);p.setInt(3,capacity+1);
            try(var r=p.executeQuery()){while(r.next())entries.add(new RouteMemory.Entry(new RoutePlanner.Edge(r.getString(1),r.getString(2)),r.getInt(3),r.getLong(4)));}
        }
        return RouteMemory.restore(capacity,entries);
    }
    public synchronized void close()throws SQLException{db.close();}
}
