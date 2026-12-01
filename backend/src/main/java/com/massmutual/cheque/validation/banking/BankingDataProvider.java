package com.massmutual.cheque.validation.banking;

import java.util.List;
import java.util.Optional;

/**
 * The only door through which validation rules read banking data. Implementations return immutable domain records
 * (no JPA types). Today only a MOCK implementation exists (dev/test profiles); a real provider needs MassMutual's
 * approval and must pass BankingDataProviderContract before being enabled.
 */
public interface BankingDataProvider {

    /** "MOCK" for the development provider; recorded on every run. */
    String sourceId();

    /** Exact account-number matches: empty = unknown (not an error), more than one = ambiguous. */
    List<AccountRecord> findAccountsByNumber(String accountNumber);

    List<String> permittedPayees(String accountRef);

    List<ChequeBook> chequeBooks(String accountRef);

    /** Reference record for the bank of this IFSC (matched on its first four characters), if the bank is known. */
    Optional<IfscRecord> ifscRecord(String ifsc);
}
