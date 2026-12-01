package com.massmutual.cheque.fraud;

/** The independent analysis modules (M6: four; M7 adds ANOMALY). All ship disabled (app.fraud.modules.*). */
public enum FraudModule { TAMPERING, DUPLICATE, SIGNATURE, PATTERNS, ANOMALY }
