package com.massmutual.cheque.fraud;

/** Pointer to a related cheque record (an id). */
public record FraudRef(String type, String id, String matchedOn) {}
