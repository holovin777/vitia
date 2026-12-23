package com.holovin.vitia.runtime;

import java.nio.file.*;
import java.sql.*;

/** Read-only compatibility check for the deployed shadow checkpoint database. */
public final class RuntimeSchemaCheck {
    private RuntimeSchemaCheck(){}
    public static void verify(Path path)throws SQLException,java.io.IOException{
        if(Files.notExists(path,LinkOption.NOFOLLOW_LINKS))return;
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new java.io.IOException("invalid checkpoint path");
        String url="jdbc:sqlite:"+path.toAbsolutePath().toUri().toASCIIString()+"?mode=ro";
        try(var db=DriverManager.getConnection(url);var s=db.createStatement()){
            s.execute("PRAGMA busy_timeout=3000");
            try(var r=s.executeQuery("PRAGMA application_id")){if(!r.next()||r.getInt(1)!=1447646290)throw new SQLException("wrong checkpoint identity");}
            try(var r=s.executeQuery("PRAGMA user_version")){if(!r.next()||r.getInt(1)!=1)throw new SQLException("unsupported checkpoint schema");}
            try(var r=s.executeQuery("PRAGMA quick_check")){if(!r.next()||!"ok".equals(r.getString(1))||r.next())throw new SQLException("checkpoint integrity check failed");}
            try(var r=s.executeQuery("SELECT character,session,revision,sampled_at,status,goal FROM runtime_checkpoint LIMIT 0")){}
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("checkpoint path required");
        verify(Path.of(args[0]));
    }
}
