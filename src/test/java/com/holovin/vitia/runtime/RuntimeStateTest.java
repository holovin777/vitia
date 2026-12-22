package com.holovin.vitia.runtime;
import java.nio.file.Path;
import java.sql.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class RuntimeStateTest {
    @TempDir Path dir;
    @Test void survivesReopenAndRejectsOlderRevision() throws SQLException {
        var path=dir.resolve("runtime.db");var session=UUID.randomUUID();
        var c=new RuntimeState.Checkpoint("vitia",session,2,100,"BLOCKED","inventory.free6");
        try(var state=new RuntimeState(path)){state.save(c);state.save(new RuntimeState.Checkpoint("vitia",session,1,101,"READY","other"));}
        try(var state=new RuntimeState(path)){assertEquals(c,state.load("vitia").orElseThrow());assertTrue(state.load("mira").isEmpty());}
    }
    @Test void rejectsForeignDatabase() throws SQLException {
        var path=dir.resolve("foreign.db");
        try(var db=DriverManager.getConnection("jdbc:sqlite:"+path);var s=db.createStatement()){s.execute("CREATE TABLE memory(id INTEGER)");}
        assertThrows(SQLException.class,()->new RuntimeState(path));
    }
    @Test void newSessionCanResetRevision() throws SQLException {
        try(var state=new RuntimeState(dir.resolve("runtime.db"))){
            state.save(new RuntimeState.Checkpoint("vitia",UUID.randomUUID(),20,100,"READY","a"));
            var c=new RuntimeState.Checkpoint("vitia",UUID.randomUUID(),1,101,"BLOCKED","b");
            state.save(c);assertEquals(c,state.load("vitia").orElseThrow());
        }
    }
}
