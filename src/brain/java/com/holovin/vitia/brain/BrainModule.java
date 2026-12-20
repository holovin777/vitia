package com.holovin.vitia.brain;

import com.holovin.vitia.api.BrainPolicy;
import com.holovin.vitia.api.BrainPlan;
import com.holovin.vitia.api.BrainSituation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.holovin.vitia.api.BrainSituation.Band.*;

/** Contextual strategy compiled and validated before the active brain is swapped. */
public final class BrainModule implements BrainPolicy {
    @Override public int apiVersion() { return API_VERSION; }
    @Override public Map<String, Double> goalOffsets() {
        return Map.of("MINE", 4.0, "ESTATE", 3.0, "PEN", 2.0);
    }
    @Override public BrainPlan plan(BrainSituation s) {
        Map<String, Integer> p = new HashMap<>();
        p.put("COAST_RESERVE", s.lowLight() || s.lowTimber() || s.inventoryPressure() ? 65 : 45);
        p.put("RAIL_RESERVE", s.inventoryPressure() ? 60 : 40);
        p.put("DEEP_MINE_RESERVE", s.lowLight() || s.inventoryPressure() ? 75 : 60);
        p.put("MINE_SUPPLY_RETRY_TICKS", s.lowLight() ? 10 : 20);
        p.put("PURSUIT_HEALTH", s.hunger()==HIGH && s.reserve()==HIGH && !s.night() ? 16 : 18);
        p.put("PURSUIT_FOOD", s.night() ? 16 : 13);
        p.put("LOCAL_PROJECT_RESERVE", s.reserve()==LOW ? 30 : 15);
        p.put("COMPLETION_RESERVE", s.reserve()==HIGH ? 30 : 40);
        p.put("EQUIPMENT_RETRY_TICKS", s.inventoryPressure() ? 80 : 100);
        p.put("WAREHOUSE_RETRY_TICKS", s.inventoryPressure() ? 40 : 100);
        p.put("RENEWAL_RETRY_TICKS", s.lowTimber() ? 40 : 120);
        p.put("PROJECT_SHIFT_SECONDS", s.reserve()==HIGH && s.health()==HIGH ? 100 : 90);
        Map<String, Double> goals = new HashMap<>(goalOffsets());
        if(s.inventoryPressure()) { goals.put("ESTATE", 8.0); goals.put("STORAGE", 8.0); goals.put("MINE", -4.0); }
        else if(s.lowLight()) { goals.put("MINE", 6.0); goals.put("WORKSHOP", 6.0); }
        if(s.lowTimber()) { goals.put("WOOD", 8.0); goals.put("RENEW", 6.0); }
        if(s.reserve()!=HIGH) goals.put("FARM", 6.0);
        List<String> projects;
        if(s.reserve()!=HIGH) projects=List.of("GARDEN","MINE_ACCESS","PEN","UPPER_FLOOR","TREE_CLEANUP","HOMESTEAD");
        else if(s.lowTimber()) projects=List.of("TREE_CLEANUP","MINE_ACCESS","GARDEN","PEN","UPPER_FLOOR","HOMESTEAD");
        else projects=List.of("MINE_ACCESS","GARDEN","PEN","UPPER_FLOOR","TREE_CLEANUP","HOMESTEAD");
        return new BrainPlan(goals,p,projects);
    }
}
