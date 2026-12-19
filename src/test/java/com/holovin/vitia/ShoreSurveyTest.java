package com.holovin.vitia;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
final class ShoreSurveyTest {
    @Test void boundedInlandRadius(){assertTrue(ShoreSurvey.withinRadius(18*18));assertFalse(ShoreSurvey.withinRadius(19*19));assertFalse(ShoreSurvey.withinRadius(Double.NaN));}
    @Test void stopsAfterProgressOrFailedAlternatives(){assertTrue(ShoreSurvey.continueSurvey(7,11));assertFalse(ShoreSurvey.continueSurvey(8,0));assertFalse(ShoreSurvey.continueSurvey(0,12));}
    @Test void onlyRipeBerryBushIsHarvested(){assertTrue(ShoreSurvey.ripeBerry(Material.SWEET_BERRY_BUSH,3,3));assertFalse(ShoreSurvey.ripeBerry(Material.SWEET_BERRY_BUSH,2,3));assertFalse(ShoreSurvey.ripeBerry(Material.WHEAT,7,7));}
}
