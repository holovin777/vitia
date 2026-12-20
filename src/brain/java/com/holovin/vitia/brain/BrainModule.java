package com.holovin.vitia.brain;

import com.holovin.vitia.api.BrainPolicy;
import com.holovin.vitia.api.BrainPlan;
import com.holovin.vitia.api.BrainSituation;
import com.holovin.vitia.api.BrainWorkPlan;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.holovin.vitia.api.BrainSituation.Band.*;

/** Favor productive, prepared work over blocked optional projects. */
public final class BrainModule implements BrainPolicy {
    @Override public int apiVersion() { return API_VERSION; }
    @Override public Map<String, Double> goalOffsets() {
        return Map.of("MINE", 4.0, "ESTATE", 3.0, "PEN", 2.0);
    }
    private static boolean healthyDay(BrainSituation s) {
        return s.health()==HIGH && s.hunger()==HIGH && s.reserve()==HIGH && !s.night();
    }

    @Override public BrainWorkPlan workPlan(BrainSituation s) {
        boolean prepared = s.health()==HIGH && s.hunger()==HIGH && s.reserve()==HIGH
                && !s.inventoryPressure() && !s.lowLight();
        boolean recoveryDay = healthyDay(s);
        boolean timberSearch = recoveryDay && s.lowTimber() && !s.inventoryPressure();
        // An inventory-full but healthy body still needs its first refuge and
        // concealed reserve. Keep the existing maximum work per probe, without
        // increasing the core's night budget or bypassing actual access checks.
        // Explore for timber only after packing pressure clears.
        return new BrainWorkPlan(s.night() || prepared || recoveryDay ? 48 : 24,
                s.night() || recoveryDay ? 10000 : 15000,
                recoveryDay && s.lowTimber() ? 120000 : prepared || recoveryDay ? 45000 : 90000,
                prepared ? 36 : 18, prepared ? 150 : 300,
                prepared ? 30000 : 60000, prepared ? 1 : 2, 2,
                timberSearch ? 10 : 8, prepared || timberSearch ? 40 : 80,
                timberSearch ? 0 : 1);
    }

    @Override public BrainPlan plan(BrainSituation s) {
        boolean ready = healthyDay(s);
        boolean shortSupplies = s.lowLight() || s.lowTimber();
        boolean logisticsPressure = s.inventoryPressure() && shortSupplies;
        Map<String, Integer> p = new HashMap<>();
        // Core still checks the actual boat, hidden base, tools, food and route.
        // A missing log or low torch count alone need not block all coastal work.
        p.put("COAST_RESERVE", s.inventoryPressure() ? 60 : ready ? 45 : 55);
        p.put("RAIL_RESERVE", s.inventoryPressure() ? 60 : 40);
        // Keep a useful deep-trip reserve without making an inventory-full
        // or torch-poor body stockpile more food before the core can prepare tools.
        p.put("DEEP_MINE_RESERVE", ready ? 55 : 60);
        p.put("MINE_SUPPLY_RETRY_TICKS", s.lowLight() || ready && s.lowTimber() && !s.inventoryPressure() ? 10 : 20);
        p.put("PURSUIT_HEALTH", ready ? 16 : 18);
        p.put("PURSUIT_FOOD", s.night() ? 16 : 13);
        p.put("LOCAL_PROJECT_RESERVE", s.reserve()==LOW ? 30 : 15);
        p.put("COMPLETION_RESERVE", s.reserve()==LOW ? 40 : 30);
        p.put("EQUIPMENT_RETRY_TICKS", shortSupplies || s.inventoryPressure() ? 60 : 100);
        p.put("WAREHOUSE_RETRY_TICKS", logisticsPressure && !ready ? 80 : s.inventoryPressure() ? 40 : 100);
        p.put("RENEWAL_RETRY_TICKS", s.lowTimber() ? 40 : 120);
        // The core verifies actual project progress; give blocked projects a
        // shorter window to yield without changing the existing stall backoff.
        p.put("PROJECT_STALL_SECONDS", shortSupplies || s.inventoryPressure() ? 30 : 45);
        p.put("PROJECT_SHIFT_SECONDS", logisticsPressure ? 60 : ready && !shortSupplies ? 100 : 75);
        p.put("LOCAL_RETRY_MILLIS", logisticsPressure ? 4000 : 2000);
        p.put("STANDBY_RETRY_MILLIS", logisticsPressure ? 2500 : 1000);
        Map<String, Double> goals = new HashMap<>(goalOffsets());
        if(s.inventoryPressure()) {
            goals.put("ESTATE", logisticsPressure ? -4.0 : 8.0);
            goals.put("STORAGE", 8.0); goals.put("MINE", logisticsPressure ? -8.0 : -4.0);
        } else if(s.lowLight()) {
            goals.put("MINE", 6.0); goals.put("WORKSHOP", 8.0);
        } else if(ready) {
            goals.put("MINE", 8.0);
        }
        if(s.lowTimber()) { goals.put("WOOD", ready && s.inventoryPressure() ? -8.0 : 8.0); goals.put("RENEW", 8.0); }
        if(s.lowLight()) goals.put("WORKSHOP", 8.0);
        if(logisticsPressure) {
            // Avoid competing construction when the inventory and materials
            // already block travel. Eligible grading can obtain real soil;
            // the API has no dedicated soil or cache-readiness observation.
            goals.put("EXPAND", -6.0); goals.put("PEN", -4.0);
            if(ready) goals.put("LANDSCAPE", 6.0);
        }
        if(s.reserve()!=HIGH) goals.put("FARM", 6.0);
        // Keep mandatory food/build actions untouched (the host ignores
        // offsets at score >= 100). With a full pack and ample rations,
        // prefer freeing slots over another optional harvest or building turn.
        if(ready && s.inventoryPressure()) {
            goals.put("FARM", -4.0);
            goals.put("STORAGE", 8.0);
            goals.put("BUILD", -8.0);
            goals.put("PEN", -8.0);
            goals.put("EXPAND", -8.0);
        }
        List<String> projects;
        if(s.reserve()!=HIGH) projects=List.of("GARDEN","MINE_ACCESS","PEN","UPPER_FLOOR","HOMESTEAD","TREE_CLEANUP");
        else if(logisticsPressure)
            projects=ready ? List.of("MINE_ACCESS","GARDEN","TREE_CLEANUP","HOMESTEAD","PEN","UPPER_FLOOR")
                    : List.of("HOMESTEAD","GARDEN","MINE_ACCESS","PEN","UPPER_FLOOR","TREE_CLEANUP");
        else if(shortSupplies || s.inventoryPressure())
            projects=List.of("MINE_ACCESS","GARDEN","HOMESTEAD","PEN","UPPER_FLOOR","TREE_CLEANUP");
        else projects=List.of("MINE_ACCESS","PEN","UPPER_FLOOR","GARDEN","HOMESTEAD","TREE_CLEANUP");
        return new BrainPlan(goals,p,projects);
    }
}
