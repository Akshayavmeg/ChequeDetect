package com.massmutual.cheque.validation.banking;

/** The banking data source cannot answer. Rules map it to INCONCLUSIVE BANKING_DATA_UNAVAILABLE - never to FAIL. */
public class BankingDataUnavailableException extends RuntimeException {
    public BankingDataUnavailableException(String message) { super(message); }
}
