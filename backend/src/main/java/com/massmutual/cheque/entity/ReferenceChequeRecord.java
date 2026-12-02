package com.massmutual.cheque.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One historical cheque reference (append-only; never updated). {@code provenance} says how trustworthy the values are: the 112-cheque workbook is
 * VISUAL_TRANSCRIPTION, i.e. NOT bank-verified. Uncertain / missing source values are stored as null (see {@code uncertainFields}); {@code sourceRow} keeps the original cells.
 */
@Entity
@Table(name = "reference_cheque_records")
public class ReferenceChequeRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "source_dataset", nullable = false, updatable = false) private String sourceDataset;
    @Column(name = "source_filename", nullable = false, updatable = false) private String sourceFilename;
    @Column(name = "dataset_split", nullable = false, updatable = false) private String datasetSplit;
    @Column(nullable = false, updatable = false) private String provenance;
    @Column(name = "account_holder", updatable = false) private String accountHolder;
    @Column(name = "account_number", updatable = false) private String accountNumber;
    @Column(name = "payee_name", updatable = false) private String payeeName;
    @Column(name = "amount_figures", updatable = false) private String amountFigures;
    @Column(name = "amount_words", updatable = false) private String amountWords;
    @Column(name = "cheque_date", updatable = false) private String chequeDate;
    @Column(name = "cheque_number", updatable = false) private String chequeNumber;
    @Column(name = "bank_name", updatable = false) private String bankName;
    @Column(updatable = false) private String ifsc;
    @Column(name = "extraction_status", updatable = false) private String extractionStatus;
    @Column(name = "uncertain_fields", updatable = false) private String uncertainFields;
    @Column(name = "source_row", nullable = false, updatable = false, columnDefinition = "TEXT") private String sourceRow;
    /** ACTIVE / CLOSED / BLOCKED from the dataset's Account Status column (the only column that may be filled in after import). */
    @Column(name = "account_status") private String accountStatus;
    /** MOCK reference balance from the dataset workbook (rupees). Not a bank-confirmed balance. */
    @Column(name = "balance", precision = 18, scale = 2) private java.math.BigDecimal balance;
    @Column(name = "imported_at", nullable = false, updatable = false) private OffsetDateTime importedAt = OffsetDateTime.now();

    protected ReferenceChequeRecord() {}

    public ReferenceChequeRecord(String sourceDataset, String sourceFilename, String datasetSplit, String provenance, String accountHolder, String accountNumber, String payeeName,
            String amountFigures, String amountWords, String chequeDate, String chequeNumber, String bankName, String ifsc, String extractionStatus, String uncertainFields, String sourceRow) {
        this.sourceDataset = sourceDataset; this.sourceFilename = sourceFilename; this.datasetSplit = datasetSplit; this.provenance = provenance;
        this.accountHolder = accountHolder; this.accountNumber = accountNumber; this.payeeName = payeeName; this.amountFigures = amountFigures; this.amountWords = amountWords;
        this.chequeDate = chequeDate; this.chequeNumber = chequeNumber; this.bankName = bankName; this.ifsc = ifsc; this.extractionStatus = extractionStatus;
        this.uncertainFields = uncertainFields; this.sourceRow = sourceRow;
    }

    public UUID getId() { return id; }
    public String getSourceDataset() { return sourceDataset; }
    public String getSourceFilename() { return sourceFilename; }
    public String getDatasetSplit() { return datasetSplit; }
    public String getProvenance() { return provenance; }
    public String getAccountHolder() { return accountHolder; }
    public String getAccountNumber() { return accountNumber; }
    public String getPayeeName() { return payeeName; }
    public String getAmountFigures() { return amountFigures; }
    public String getAmountWords() { return amountWords; }
    public String getChequeDate() { return chequeDate; }
    public String getChequeNumber() { return chequeNumber; }
    public OffsetDateTime getImportedAt() { return importedAt; }
    public String getBankName() { return bankName; }
    public String getIfsc() { return ifsc; }
    public String getExtractionStatus() { return extractionStatus; }
    public String getUncertainFields() { return uncertainFields; }
    public String getAccountStatus() { return accountStatus; }
    public void setAccountStatus(String s) { this.accountStatus = s; }
    public java.math.BigDecimal getBalance() { return balance; }
    public void setBalance(java.math.BigDecimal b) { this.balance = b; }
    public String getSourceRow() { return sourceRow; }
}
