package com.massmutual.cheque.validation.banking;

import java.time.LocalDate;

public record AccountRecord(String accountRef, String accountNumber, String ifsc, String holderName, String status, LocalDate openedOn, LocalDate closedOn) {
    public String bankCode() { return ifsc == null || ifsc.length() < 4 ? null : ifsc.substring(0, 4); }
}
