package com.holovin.vitia.runtime;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class CommandJournalTest {
    @TempDir Path dir;
    private ActionExecutor.Command command(){return new ActionExecutor.Command(UUID.randomUUID(),"vitia",1,"craft",100);}
    @Test void pendingSurvivesRestartAndBlocksNewCommand() throws SQLException {
        var path=dir.resolve("commands.db");var session=UUID.randomUUID();var c=command();
        try(var j=new CommandJournal(path)){assertTrue(j.reserve(session,c));}
        try(var j=new CommandJournal(path)){
            assertEquals(new CommandJournal.Pending(session,c),j.pending("vitia").orElseThrow());
            assertFalse(j.reserve(UUID.randomUUID(),command()));
            var receipt=new ActionExecutor.Receipt(c.id(),"vitia",SkillLibrary.Outcome.VERIFIED_SUCCESS);
            assertFalse(j.resolve(UUID.randomUUID(),receipt));
            assertTrue(j.resolve(session,receipt));assertFalse(j.resolve(session,receipt));
            assertFalse(j.reserve(session,c));assertTrue(j.reserve(session,command()));
        }
    }
    @Test void rejectsCheckpointDatabase() throws SQLException {
        var path=dir.resolve("runtime.db");
        try(var state=new RuntimeState(path)){assertThrows(SQLException.class,()->new CommandJournal(path));}
    }
    @Test void separateCharactersCanReserve() throws SQLException {
        try(var j=new CommandJournal(dir.resolve("commands.db"))){
            var session=UUID.randomUUID();assertTrue(j.reserve(session,command()));
            assertTrue(j.reserve(session,new ActionExecutor.Command(UUID.randomUUID(),"mira",1,"craft",100)));
        }
    }
}
