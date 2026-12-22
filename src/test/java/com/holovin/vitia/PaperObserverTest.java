package com.holovin.vitia;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PaperObserverTest {
    @Test void rejectsMissingCharacter(){
        assertThrows(IllegalArgumentException.class,()->new PaperObserver(null));
        assertThrows(IllegalArgumentException.class,()->new PaperObserver(" "));
        assertDoesNotThrow(()->new PaperObserver("vitia"));
    }
}
