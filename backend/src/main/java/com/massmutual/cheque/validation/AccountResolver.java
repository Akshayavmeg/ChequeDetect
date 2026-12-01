package com.massmutual.cheque.validation;

import com.massmutual.cheque.validation.AccountResolution.Status;
import com.massmutual.cheque.validation.banking.AccountRecord;
import com.massmutual.cheque.validation.banking.BankingAccess;
import com.massmutual.cheque.validation.banking.BankingDataUnavailableException;
import java.util.List;

/**
 * Only the operator-confirmed account number resolves an account (design 3.3). The OCR account reading is a suggestion:
 * it is looked up only to set {@code suggestionAvailable}, and is never used as the account.
 */
public final class AccountResolver {
    private AccountResolver() {}

    public static AccountResolution resolve(ValidationContext partial, BankingAccess banking) {
        ValidationContext.Confirmed c = partial.confirmation(ConfirmField.ACCOUNT_NUMBER);
        try {
            if (c.status() == ConfirmationStatus.MARKED_UNREADABLE) return AccountResolution.of(Status.MARKED_UNREADABLE);
            if (!c.status().hasValue()) {
                OcrView.Field o = partial.ocr().field("accountNumber");
                boolean suggestion = o.detected() && banking.findAccountsByNumber(o.value()).size() == 1;
                return new AccountResolution(Status.NOT_CONFIRMED, null, suggestion);
            }
            List<AccountRecord> m = banking.findAccountsByNumber(c.value());
            if (m.isEmpty()) return AccountResolution.of(Status.NOT_FOUND);
            if (m.size() > 1) return AccountResolution.of(Status.AMBIGUOUS);
            return new AccountResolution(Status.RESOLVED, m.get(0), false);
        } catch (BankingDataUnavailableException e) {
            return c.status().hasValue() ? AccountResolution.of(Status.BANKING_UNAVAILABLE) : AccountResolution.of(Status.NOT_CONFIRMED);
        }
    }
}
