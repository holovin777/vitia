package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProductiveWorkTest {
    @Test void galleryRequiresRepeatedEmptySurveysAndCooldown(){
        assertFalse(SupplyPolicy.productiveGalleryDue(2,1000,0));
        assertFalse(SupplyPolicy.productiveGalleryDue(3,999,1000));
        assertTrue(SupplyPolicy.productiveGalleryDue(3,1000,1000));
        assertFalse(SupplyPolicy.productiveGalleryDue(0,2000,0));
    }
    @Test void existingSurveyRestAndMaterialReserveRemainBounded(){
        var rest=new SurveyRest();
        assertFalse(rest.finished(false,true));
        assertFalse(rest.finished(false,true));
        assertTrue(rest.finished(false,true));
        rest.arrived(1000);
        assertTrue(rest.cooling(1000+SurveyRest.REST_MS-1));
        assertFalse(rest.cooling(1000+SurveyRest.REST_MS));
        assertFalse(MaterialEconomy.canSpend(16,9,8));
        assertTrue(MaterialEconomy.canSpend(16,8,8));
    }
}
