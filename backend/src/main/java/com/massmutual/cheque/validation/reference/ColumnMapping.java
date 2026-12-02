package com.massmutual.cheque.validation.reference;

/**
 * Maps a spreadsheet's header names to reference-record fields. A new verified source (account-holder master, issued-series list ...) is added by
 * declaring another mapping (and provenance) - the import and comparison code does not change. A null header means the source has no such column.
 */
public record ColumnMapping(String filename, String split, String holder, String account, String payee, String figures, String words, String date,
        String chequeNumber, String bank, String ifsc, String status, String accountStatus, String balance) {

    /** Headers of validation-dataset/Cheque_Extracted_Attributes.xlsx, sheet "All Cheques". */
    public static final ColumnMapping VISUAL_112 = new ColumnMapping("Source Filename", "Dataset Split", "Account Holder Name", "Account Number", "Payee Name",
            "Amount in Figures", "Amount in Words", "Cheque Date", "Cheque Number", "Bank Name", "IFSC Code", "Extraction Status", "Account Status", "balance");
}
