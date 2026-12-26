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
             }else if((version!=1&&version!=2&&version!=3&&version!=4)||id!=1447646292)throw new SQLException("wrong route database identity or version");
            if(version<2){
                db.setAutoCommit(false);
                s.execute("CREATE TABLE route_event(session TEXT NOT NULL, character TEXT NOT NULL, world TEXT NOT NULL, a TEXT NOT NULL, b TEXT NOT NULL, cursor INTEGER NOT NULL, issued INTEGER NOT NULL, observed INTEGER NOT NULL, direction TEXT NOT NULL, PRIMARY KEY(session,character,world,a,b,cursor,issued,observed,direction))");
                s.execute("PRAGMA user_version=2");db.commit();db.setAutoCommit(true);
            }
            if(version<3){
                db.setAutoCommit(false);
                s.execute("CREATE TABLE route_topology(character TEXT NOT NULL,world TEXT NOT NULL,a TEXT NOT NULL,b TEXT NOT NULL,observed INTEGER NOT NULL CHECK(observed>=0),PRIMARY KEY(character,world,a,b))");
                s.execute("PRAGMA user_version=3");db.commit();db.setAutoCommit(true);
            }
            if(version<4){
                db.setAutoCommit(false);
                s.execute("CREATE TABLE route_landmark(character TEXT NOT NULL,world TEXT NOT NULL,place TEXT NOT NULL,cell TEXT NOT NULL,observed INTEGER NOT NULL,PRIMARY KEY(character,world,place))");
                s.execute("PRAGMA user_version=4");db.commit();db.setAutoCommit(true);
            }
            // Optional additive extension to v4: older Core binaries can still read
            // all existing tables when rolling back, without losing route history.
            s.execute("CREATE TABLE IF NOT EXISTS route_visit(character TEXT NOT NULL,world TEXT NOT NULL,cell TEXT NOT NULL,observed INTEGER NOT NULL CHECK(observed>=0),PRIMARY KEY(character,world,cell))");
            s.execute("CREATE INDEX IF NOT EXISTS route_visit_recency ON route_visit(character,world,observed DESC,cell)");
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
    /** Single writer; deduplication and failure update commit together. */
    public synchronized boolean record(RouteFailureIngestion.Evidence e,long now,int capacity)throws SQLException{
        if(!e.event().fresh(now))return false;
        scope(e.character(),e.world());
        var edge=e.edge().from().compareTo(e.edge().to())<=0?e.edge():e.edge().reverse();
        db.setAutoCommit(false);
        try{
            try(var p=db.prepareStatement("DELETE FROM route_event WHERE observed<=?")){
                p.setLong(1,now-5000);p.executeUpdate();
            }
            try(var p=db.prepareStatement("INSERT OR IGNORE INTO route_event VALUES(?,?,?,?,?,?,?,?,?)")){
                p.setString(1,e.session().toString());p.setString(2,e.character());p.setString(3,e.world());
                p.setString(4,edge.from());p.setString(5,edge.to());p.setLong(6,e.event().cursor());p.setLong(7,e.event().issued());
                p.setLong(8,e.event().observedAt());p.setString(9,e.event().direction());
                if(p.executeUpdate()==0){db.commit();return false;}
            }
            var memory=load(e.character(),e.world(),capacity);
            memory.failed(edge,e.event().observedAt());
            var entry=memory.snapshot().stream().filter(x->x.edge().equals(edge)).findFirst().orElseThrow();
            try(var p=db.prepareStatement("INSERT INTO route_failure VALUES(?,?,?,?,?,?) ON CONFLICT(character,world,a,b) DO UPDATE SET count=excluded.count,retry_at=excluded.retry_at")){
                p.setString(1,e.character());p.setString(2,e.world());p.setString(3,edge.from());p.setString(4,edge.to());p.setInt(5,entry.count());p.setLong(6,entry.retryAt());p.executeUpdate();
            }
            db.commit();return true;
        }catch(SQLException|RuntimeException ex){db.rollback();throw ex;}finally{db.setAutoCommit(true);}
    }
    /** Only fresh reversible observations may release a deferred edge. */
    public synchronized boolean revalidate(RouteRevalidation.Evidence evidence,long now)throws SQLException{
        if(!evidence.fresh(now))return false;
        scope(evidence.character(),evidence.world());
        var edge=evidence.edge().from().compareTo(evidence.edge().to())<=0?evidence.edge():evidence.edge().reverse();
        try(var p=db.prepareStatement("DELETE FROM route_failure WHERE character=? AND world=? AND a=? AND b=? AND retry_at<=?")){
            p.setString(1,evidence.character());p.setString(2,evidence.world());p.setString(3,edge.from());p.setString(4,edge.to());
            p.setLong(5,evidence.observedAt());return p.executeUpdate()==1;
        }
    }
    /** Incremental bounded topology learning; avoids rewriting the full graph per sample. */
    public synchronized boolean observeTopology(RouteRevalidation.Evidence e,long now)throws SQLException{
        if(!e.fresh(now))return false;
        scope(e.character(),e.world());
        var edge=e.edge().from().compareTo(e.edge().to())<=0?e.edge():e.edge().reverse();
        db.setAutoCommit(false);
        try{
            int changed;
            try(var p=db.prepareStatement("INSERT INTO route_topology VALUES(?,?,?,?,?) ON CONFLICT(character,world,a,b) DO UPDATE SET observed=excluded.observed WHERE excluded.observed>route_topology.observed")){
                p.setString(1,e.character());p.setString(2,e.world());p.setString(3,edge.from());p.setString(4,edge.to());p.setLong(5,e.observedAt());changed=p.executeUpdate();
            }
            if(changed>0){
                try(var p=db.prepareStatement("DELETE FROM route_topology WHERE character=? AND world=? AND (a,b) IN (SELECT a,b FROM route_topology WHERE character=? AND world=? ORDER BY observed DESC,a,b LIMIT -1 OFFSET 10000)")){
                    p.setString(1,e.character());p.setString(2,e.world());p.setString(3,e.character());p.setString(4,e.world());p.executeUpdate();
                }
            }
            db.commit();return changed>0;
        }catch(SQLException|RuntimeException ex){db.rollback();throw ex;}finally{db.setAutoCommit(true);}
    }
    public synchronized void saveTopology(String character,String world,VerifiedRouteGraph graph)throws SQLException{
        scope(character,world);var entries=graph.snapshot();
        db.setAutoCommit(false);
        try{
            try(var p=db.prepareStatement("DELETE FROM route_topology WHERE character=? AND world=?")){
                p.setString(1,character);p.setString(2,world);p.executeUpdate();
            }
            try(var p=db.prepareStatement("INSERT INTO route_topology VALUES(?,?,?,?,?)")){
                for(var e:entries){
                    p.setString(1,character);p.setString(2,world);p.setString(3,e.edge().from());p.setString(4,e.edge().to());p.setLong(5,e.observedAt());p.addBatch();
                }
                p.executeBatch();
            }
            db.commit();
        }catch(SQLException|RuntimeException e){db.rollback();throw e;}finally{db.setAutoCommit(true);}
    }
    public synchronized VerifiedRouteGraph loadTopology(String character,String world,int capacity)throws SQLException{
        scope(character,world);
        if(capacity<1||capacity>10000)throw new IllegalArgumentException("capacity");
        var entries=new ArrayList<VerifiedRouteGraph.Entry>();
        try(var p=db.prepareStatement("SELECT a,b,observed FROM route_topology WHERE character=? AND world=? LIMIT ?")){
            p.setString(1,character);p.setString(2,world);p.setInt(3,capacity+1);
            try(var r=p.executeQuery()){while(r.next())entries.add(new VerifiedRouteGraph.Entry(new RoutePlanner.Edge(r.getString(1),r.getString(2)),r.getLong(3)));}
        }
        return VerifiedRouteGraph.restore(character,world,capacity,entries);
    }
    public synchronized boolean rememberLandmark(LandmarkMemory.Entry e)throws SQLException{
        try(var p=db.prepareStatement("INSERT INTO route_landmark VALUES(?,?,?,?,?) ON CONFLICT(character,world,place) DO UPDATE SET cell=excluded.cell,observed=excluded.observed WHERE excluded.observed>route_landmark.observed")){
            p.setString(1,e.character());p.setString(2,e.world());p.setString(3,e.place().name());p.setString(4,e.cell());p.setLong(5,e.observedAt());return p.executeUpdate()>0;
        }
    }
    public synchronized Optional<LandmarkMemory.Entry> landmark(String character,String world,SpatialGoalBinding.Place place)throws SQLException{
        scope(character,world);
        try(var p=db.prepareStatement("SELECT cell,observed FROM route_landmark WHERE character=? AND world=? AND place=?")){
            p.setString(1,character);p.setString(2,world);p.setString(3,place.name());
            try(var r=p.executeQuery()){return r.next()?Optional.of(new LandmarkMemory.Entry(character,world,place,r.getString(1),r.getLong(2))):Optional.empty();}
        }
    }
    /** Record the observed body origin, never an unvisited neighboring cell.
     * Return recency only for the current candidate destinations (at most four). */
    public synchronized Map<String,Long> explorationVisits(String character,String world,String origin,long observed,Collection<String> candidates)throws SQLException{
        scope(character,world);
        if(origin==null||!origin.matches("[0-9a-f]{64}")||observed<0||candidates.size()>4
                ||candidates.stream().anyMatch(c->c==null||!c.matches("[0-9a-f]{64}")))throw new IllegalArgumentException("visit");
        db.setAutoCommit(false);
        try{
            int changed;
            try(var p=db.prepareStatement("INSERT INTO route_visit VALUES(?,?,?,?) ON CONFLICT(character,world,cell) DO UPDATE SET observed=excluded.observed WHERE excluded.observed>route_visit.observed")){
                p.setString(1,character);p.setString(2,world);p.setString(3,origin);p.setLong(4,observed);changed=p.executeUpdate();
            }
            if(changed>0){
                try(var p=db.prepareStatement("DELETE FROM route_visit WHERE character=? AND world=? AND cell IN (SELECT cell FROM route_visit WHERE character=? AND world=? ORDER BY observed DESC,cell LIMIT -1 OFFSET 10000)")){
                    p.setString(1,character);p.setString(2,world);p.setString(3,character);p.setString(4,world);p.executeUpdate();
                }
            }
            var visits=new HashMap<String,Long>();
            try(var p=db.prepareStatement("SELECT observed FROM route_visit WHERE character=? AND world=? AND cell=?")){
                p.setString(1,character);p.setString(2,world);
                for(String cell:candidates){
                    p.setString(3,cell);
                    try(var rows=p.executeQuery()){if(rows.next())visits.put(cell,rows.getLong(1));}
                }
            }
            db.commit();return Map.copyOf(visits);
        }catch(SQLException|RuntimeException e){db.rollback();throw e;}finally{db.setAutoCommit(true);}
    }
    public synchronized void close()throws SQLException{db.close();}
}
