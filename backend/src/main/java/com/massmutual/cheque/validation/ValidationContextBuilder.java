package com.massmutual.cheque.validation;

import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.validation.banking.BankingAccess;
import com.massmutual.cheque.validation.banking.BankingDataProvider;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Assembles the shared read-only context: current confirmations, the account resolution (confirmed value only), clock, config. */
@Component
public class ValidationContextBuilder {

    private final ChequeFieldConfirmationRepository confirmations;
    private final ObjectProvider<BankingDataProvider> provider;
    private final DuplicateLookup duplicates;
    private final ValidationProperties props;
    private final Clock clock;

    public ValidationContextBuilder(ChequeFieldConfirmationRepository confirmations, ObjectProvider<BankingDataProvider> provider,
            DuplicateLookup duplicates, ValidationProperties props, Clock clock) {
        this.confirmations = confirmations;
        this.provider = provider;
        this.duplicates = duplicates;
        this.props = props;
        this.clock = clock;
    }

    public ValidationContext build(OcrSource.Loaded l) {
        BankingAccess banking = new BankingAccess(provider.getIfAvailable());
        ValidationContext.Builder b = ValidationContext.builder()
                .chequeId(l.cheque().getId())
                .fileSha256(l.cheque().getFileSha256())
                .ocr(l.view())
                .businessDate(LocalDate.now(clock))
                .props(props)
                .banking(banking)
                .duplicates(duplicates);
        List<ChequeFieldConfirmation> current = confirmations.findByChequeIdAndCurrentTrue(l.cheque().getId());
        for (ChequeFieldConfirmation c : current) {
            b.confirm(ConfirmField.valueOf(c.getField()),
                    new ValidationContext.Confirmed(ConfirmationStatus.valueOf(c.getConfirmationStatus()), c.getConfirmedValue(), c.getVersion()));
        }
        b.account(AccountResolver.resolve(b.build(), banking));
        return b.build();
    }
}
