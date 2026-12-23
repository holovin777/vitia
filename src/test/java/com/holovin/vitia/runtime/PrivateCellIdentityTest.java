package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PrivateCellIdentityTest {
    @Test void stableAcrossInstancesAndReverseEdges(){
        byte[] key=new byte[32];var world=UUID.randomUUID();
        var a=new PrivateCellIdentity(key);var b=new PrivateCellIdentity(key);
        assertEquals(a.cell(world,-12,64,5),b.cell(world,-12,64,5));
        assertEquals(a.edge(world,1,2,3,2,2,3).reverse(),b.edge(world,2,2,3,1,2,3));
    }
    @Test void separatesWorldsCellsAndKeys(){
        byte[] key=new byte[32];var world=UUID.randomUUID();
        var a=new PrivateCellIdentity(key);
        key[0]=1;var b=new PrivateCellIdentity(key);
        String id=a.cell(world,1,2,3);
        assertNotEquals(id,b.cell(world,1,2,3));
        assertNotEquals(id,a.cell(UUID.randomUUID(),1,2,3));
        assertNotEquals(id,a.cell(world,1,3,2));
        assertNotEquals(id,a.world(world));
        assertEquals(64,id.length());
    }
    @Test void rejectsShortKey(){assertThrows(IllegalArgumentException.class,()->new PrivateCellIdentity(new byte[16]));}
}
