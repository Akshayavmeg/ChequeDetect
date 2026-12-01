package com.massmutual.cheque.validation.banking;

import java.util.List;
import java.util.Optional;

/** Null-safe wrapper: with no provider configured every call reports "unavailable" instead of failing the run. */
public final class BankingAccess {
    private final BankingDataProvider provider;

    public BankingAccess(BankingDataProvider provider) { this.provider = provider; }

    public static BankingAccess none() { return new BankingAccess(null); }

    public String sourceId() { return provider == null ? "NONE" : provider.sourceId(); }

    private BankingDataProvider p() {
        if (provider == null) throw new BankingDataUnavailableException("no banking provider configured");
        return provider;
    }

    public List<AccountRecord> findAccountsByNumber(String n) { return p().findAccountsByNumber(n); }
    public List<String> permittedPayees(String ref) { return p().permittedPayees(ref); }
    public List<ChequeBook> chequeBooks(String ref) { return p().chequeBooks(ref); }
    public Optional<IfscRecord> ifscRecord(String ifsc) { return p().ifscRecord(ifsc); }
}
