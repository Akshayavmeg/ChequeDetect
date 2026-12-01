package com.massmutual.cheque.validation;

import com.massmutual.cheque.validation.banking.AccountRecord;

/**
 * Only an operator-confirmed account number can resolve an account (design 3.3). The OCR account number is a suggestion
 * only: it is never used here, it merely sets {@code suggestionAvailable}.
 */
public record AccountResolution(Status status, AccountRecord account, boolean suggestionAvailable) {

    public enum Status { RESOLVED, NOT_CONFIRMED, MARKED_UNREADABLE, NOT_FOUND, AMBIGUOUS, BANKING_UNAVAILABLE }

    public boolean resolved() { return status == Status.RESOLVED; }

    /** Code explaining why the account is not resolved (null if resolved). */
    public String reasonCode() {
        return switch (status) {
            case RESOLVED -> null;
            case NOT_CONFIRMED -> "ACCOUNT_NOT_CONFIRMED";
            case MARKED_UNREADABLE -> "ACCOUNT_MARKED_UNREADABLE";
            case NOT_FOUND -> "ACCOUNT_NOT_FOUND";
            case AMBIGUOUS -> "ACCOUNT_AMBIGUOUS";
            case BANKING_UNAVAILABLE -> "BANKING_DATA_UNAVAILABLE";
        };
    }

    public static AccountResolution of(Status s) { return new AccountResolution(s, null, false); }
}
