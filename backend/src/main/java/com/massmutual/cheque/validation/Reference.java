package com.massmutual.cheque.validation;

/** Pointer to the matching record of a duplicate finding (a cheque id). */
public record Reference(String type, String id, String matchedOn) {}
