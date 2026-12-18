package com.holovin.vitia;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GallerySearchTest {
    @Test void intactTipIsSeparateFromTheEarlierStands(){
        GallerySearch search=GallerySearch.inspect(5,32,i->true);
        assertEquals(5,search.tip());
        assertEquals(4,search.spur(0,0));
        assertEquals(3,search.spur(0,1));
        assertEquals(-1,search.spur(0,2));
        assertEquals(2,search.spur(2,0));
        assertEquals(1,search.spur(2,1));
        assertEquals(4,search.spur(3,1));
    }

    @Test void anInvalidEdgeStopsVerificationAndNeverGrantsAccessBeyondIt(){
        var checked=new ArrayList<Integer>();
        GallerySearch search=GallerySearch.inspect(20,32,i->{checked.add(i);return i!=3;});
        assertEquals(List.of(0,1,2,3),checked);
        assertEquals(-1,search.tip());
        assertEquals(2,search.spur(0,0));
        for(int blocked=0;blocked<=1;blocked++){
            int stop=blocked;
            var unsafe=GallerySearch.inspect(8,32,i->i!=stop);
            assertEquals(-1,unsafe.tip());
            assertEquals(-1,unsafe.spur(0,0));
        }
    }

    @Test void aLongRouteCannotExpandTheProjectOrTheProbeBudget(){
        var checked=new ArrayList<Integer>();
        var search=GallerySearch.inspect(160,32,i->{checked.add(i);return true;});
        assertEquals(32,checked.size());
        assertEquals(-1,search.tip());
        assertEquals(31,search.spur(0,0));
        assertEquals(32,SupplyPolicy.galleryExtensionLimit(search.spur(0,0),6,32));
        assertEquals(-1,GallerySearch.inspect(1,32,i->true).spur(0,0));
        assertEquals(-1,GallerySearch.inspect(2,32,i->true).spur(0,1));
    }

    @Test void preserveTheOriginalPassageEvenIfAForkIsLonger(){
        var main=List.of("stair","turn","tip");
        assertFalse(GallerySearch.extendsRoute(main,List.of("stair","turn","fork","new")));
        assertFalse(GallerySearch.extendsRoute(main,main));
        assertFalse(GallerySearch.extendsRoute(main,List.of("stair","turn")));
        assertTrue(GallerySearch.extendsRoute(main,List.of("stair","turn","tip","new")));
        assertTrue(GallerySearch.extendsRoute(List.of(),main));
    }
}
