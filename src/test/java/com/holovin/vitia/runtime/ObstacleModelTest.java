package com.holovin.vitia.runtime;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ObstacleModelTest {
    @Test void preservesMultipleCauses(){
        var s=new ObstacleModel.Sample(true,false,false,true,false,false,false,-3,false,100);
        assertEquals(Set.of(ObstacleModel.Cause.WATER,ObstacleModel.Cause.UNSUPPORTED_FLOOR,ObstacleModel.Cause.STEEP_DROP,ObstacleModel.Cause.NO_RETURN),ObstacleModel.assess(s,101,3000).causes());
    }
    @Test void staleEvidenceIsUnknown(){
        var s=new ObstacleModel.Sample(true,false,false,false,false,false,true,0,true,100);
        assertEquals(Set.of(ObstacleModel.Cause.UNKNOWN),ObstacleModel.assess(s,3100,3000).causes());
        assertTrue(ObstacleModel.assess(s,101,3000).clear());
    }
    @Test void protectionIsNotClearEvenWithSafeFooting(){
        var s=new ObstacleModel.Sample(true,true,false,false,false,false,true,0,true,100);
        assertEquals(Set.of(ObstacleModel.Cause.PROTECTED),ObstacleModel.assess(s,101,3000).causes());
    }
}
