package com.massmutual.cheque.validation.banking;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Contract every BankingDataProvider must satisfy before it is enabled (design 6.1): today the in-memory double and the
 * mock; any future approved provider must pass this same suite.
 */
public abstract class BankingDataProviderContract {

    protected abstract BankingDataProvider provider();
    /** An account number the provider knows exactly once, and its ref. */
    protected abstract String knownAccountNumber();
    protected abstract String knownAccountRef();
    /** The account ref that has at least one issued range. */
    protected abstract String refWithChequeBooks();
    /** A bank code that is in the reference, and one that is not. */
    protected abstract String knownIfsc();
    protected abstract String unknownBankIfsc();

    @Test
    void sourceIdIsNamed() {
        assertThat(provider().sourceId()).isNotBlank();
    }

    @Test
    void anUnknownAccountIsEmptyNotAnException() {
        assertThat(provider().findAccountsByNumber("000000000000")).isEmpty();
    }

    @Test
    void aKnownAccountIsFoundExactlyOnce() {
        assertThat(provider().findAccountsByNumber(knownAccountNumber())).hasSize(1).allSatisfy(a -> {
            assertThat(a.accountRef()).isEqualTo(knownAccountRef());
            assertThat(a.bankCode()).hasSize(4);
        });
    }

    @Test
    void lookupIsExactNotFuzzy() {
        String n = knownAccountNumber();
        assertThat(provider().findAccountsByNumber(n.substring(0, n.length() - 1))).isEmpty();
        assertThat(provider().findAccountsByNumber(n + "0")).isEmpty();
    }

    @Test
    void chequeBookRangesAreInclusive() {
        assertThat(provider().chequeBooks(refWithChequeBooks())).isNotEmpty().allSatisfy(b -> {
            assertThat(b.contains(b.seriesStart())).isTrue();
            assertThat(b.contains(b.seriesEnd())).isTrue();
            assertThat(b.seriesStart().compareTo(b.seriesEnd())).isLessThanOrEqualTo(0);
            assertThat(b.status()).isIn("ISSUED", "CANCELLED");
        });
    }

    @Test
    void unknownRefsGiveEmptyListsNotExceptions() {
        assertThat(provider().chequeBooks("NO-SUCH-REF")).isEmpty();
        assertThat(provider().permittedPayees("NO-SUCH-REF")).isEmpty();
    }

    @Test
    void ifscReferenceMatchesOnTheBankCode() {
        assertThat(provider().ifscRecord(knownIfsc())).isPresent().get().satisfies(r -> assertThat(r.bankCode()).isEqualTo(knownIfsc().substring(0, 4)));
        assertThat(provider().ifscRecord(unknownBankIfsc())).isEmpty();
        assertThat(provider().ifscRecord("AB")).isEmpty();
    }
}
