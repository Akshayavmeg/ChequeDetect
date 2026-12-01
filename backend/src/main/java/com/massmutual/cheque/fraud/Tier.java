package com.massmutual.cheque.fraud;

/**
 * VERIFIED_FINDING: a deterministic FACT about the data (it does not say fraud occurred).
 * SUSPICIOUS_INDICATOR: a heuristic signal with an ordinal, uncalibrated strength. Never proof.
 * INCONCLUSIVE: the module could not assess (or a limitation worth showing). Never evidence either way.
 */
public enum Tier { VERIFIED_FINDING, SUSPICIOUS_INDICATOR, INCONCLUSIVE }
