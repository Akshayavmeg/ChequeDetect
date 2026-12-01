package com.massmutual.cheque.validation.banking;

import java.lang.reflect.Constructor;

/** The in-memory test double (used by the rule tests) honours the same contract as the mock. */
class FakeProviderContractTest extends BankingDataProviderContract {
    private final BankingDataProvider provider = newProvider();

    private static BankingDataProvider newProvider() {
        try { // Fx is package-private in another package: load it reflectively to keep this test self-contained
            Class<?> c = Class.forName("com.massmutual.cheque.validation.Fx$Provider");
            Constructor<?> k = c.getDeclaredConstructor();
            k.setAccessible(true);
            return (BankingDataProvider) k.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override protected BankingDataProvider provider() { return provider; }
    @Override protected String knownAccountNumber() { return "999900000001"; }
    @Override protected String knownAccountRef() { return "ACC1"; }
    @Override protected String refWithChequeBooks() { return "ACC1"; }
    @Override protected String knownIfsc() { return "UTIB0MOCK01"; }
    @Override protected String unknownBankIfsc() { return "HDFC0001234"; }
}
