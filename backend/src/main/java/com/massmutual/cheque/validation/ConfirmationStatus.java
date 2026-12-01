package com.massmutual.cheque.validation;

public enum ConfirmationStatus {
    UNCONFIRMED, CONFIRMED_AS_READ, CORRECTED, MARKED_UNREADABLE;

    public boolean hasValue() { return this == CONFIRMED_AS_READ || this == CORRECTED; }
}
