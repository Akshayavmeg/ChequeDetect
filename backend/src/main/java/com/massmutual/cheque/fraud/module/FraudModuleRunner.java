package com.massmutual.cheque.fraud.module;

import com.massmutual.cheque.fraud.FraudData;
import com.massmutual.cheque.fraud.FraudModule;
import com.massmutual.cheque.fraud.ModuleResult;
import java.util.UUID;

/** One independent fraud module. It never sees another module's result. */
public interface FraudModuleRunner {
    FraudModule id();

    String version();

    ModuleResult run(UUID chequeId, FraudData data);
}
