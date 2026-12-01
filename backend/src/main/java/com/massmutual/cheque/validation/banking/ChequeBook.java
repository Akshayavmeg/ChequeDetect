package com.massmutual.cheque.validation.banking;

/** Inclusive 6-digit range. status: ISSUED | CANCELLED. */
public record ChequeBook(String accountRef, String seriesStart, String seriesEnd, String status) {
    public boolean contains(String chequeNumber) {
        return seriesStart.compareTo(chequeNumber) <= 0 && chequeNumber.compareTo(seriesEnd) <= 0;
    }
}
