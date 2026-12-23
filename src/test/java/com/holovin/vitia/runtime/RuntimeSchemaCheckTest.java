package com.holovin.vitia.runtime;
import java.nio.file.*;
import java.sql.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class RuntimeSchemaCheckTest {
    @TempDir Path root;
    @Test void acceptsMissingAndCompatibleButRejectsFutureSchema()throws Exception{
        Path p=root.resolve("state.db");
        RuntimeSchemaCheck.verify(p);
        assertFalse(Files.exists(p));
        try(var state=new RuntimeState(p)){}
        byte[] before=Files.readAllBytes(p);
        RuntimeSchemaCheck.verify(p);
        assertArrayEquals(before,Files.readAllBytes(p));
        try(var db=DriverManager.getConnection("jdbc:sqlite:"+p);var s=db.createStatement()){s.execute("PRAGMA user_version=2");}
        assertThrows(SQLException.class,()->RuntimeSchemaCheck.verify(p));
    }
}
