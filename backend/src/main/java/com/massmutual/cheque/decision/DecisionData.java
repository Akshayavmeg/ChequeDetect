package com.massmutual.cheque.decision;

import java.util.UUID;

/** READ-ONLY view of stored M5, M6 and M7 results for one cheque. The decision layer never writes upstream tables and never triggers an analysis. */
public interface DecisionData {
    DecisionModel.Inputs load(UUID chequeId);
}
