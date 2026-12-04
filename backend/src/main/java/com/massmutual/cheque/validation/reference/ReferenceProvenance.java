package com.massmutual.cheque.validation.reference;

/** How trustworthy a reference value is. Only BANK_VERIFIED may ever be presented as authoritative. */
public enum ReferenceProvenance {
    BANK_VERIFIED, OPERATOR_CONFIRMED, VISUAL_TRANSCRIPTION, OCR_UNVERIFIED
}
