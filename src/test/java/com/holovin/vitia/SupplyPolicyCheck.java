package com.holovin.vitia;

// Run after verify with java -ea -cp target/classes:target/test-classes com.holovin.vitia.SupplyPolicyCheck
public final class SupplyPolicyCheck {
    public static void main(String[] args) {
        if (!SupplyPolicyCheck.class.desiredAssertionStatus()) throw new IllegalStateException("Use -ea");
        assert SupplyPolicy.ironGoal(0,0,false)==3;
        assert SupplyPolicy.ironGoal(1,1,false)==2;
        assert SupplyPolicy.ironGoal(1,2,false)==1;
        assert SupplyPolicy.ironGoal(0,0,true)==0;
        assert SupplyPolicy.needsLogs(0,16,5,12,0);
        assert !SupplyPolicy.needsLogs(0,16,5,12,1);
        assert !SupplyPolicy.needsLogs(2,0,0,12,0);
        assert SupplyPolicy.needsLogs(0,4,12,12,1);
        assert !SupplyPolicy.retryScan(5999,31000,1000,100);
        assert !SupplyPolicy.retryScan(6000,31000,1000,63);
        assert SupplyPolicy.retryScan(6000,31000,1000,64);
        assert SupplyPolicy.retryScan(31000,31000,1000,0);
    }
}
