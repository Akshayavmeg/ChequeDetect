package com.massmutual.cheque.validation.reference;

import com.massmutual.cheque.entity.ReferenceChequeRecord;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.repository.ReferenceChequeRecordRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Loads historical cheque references into reference_cheque_records. Idempotent (a source file name is imported once per dataset) and append-only.
 * Values that the source marked UNCERTAIN / NOT_VISIBLE or annotated in [brackets] are NOT stored as values: they become null and are listed in
 * uncertain_fields, so they can never act as a confirmed reference. The original cells are kept verbatim in source_row. The source file is only read.
 */
@Service
public class ReferenceDataImporter {

    public static final String VISUAL_DATASET = "VISUAL_TRANSCRIPTION_112";
    private static final Pattern NORMALIZED_DATE = Pattern.compile("\\[normalized:\\s*(\\d{4}-\\d{2}-\\d{2})]");
    private static final Pattern ISO_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    public record ImportResult(String dataset, int rowsRead, int inserted, int alreadyPresent, int development, int sealedTest) {}

    private final ReferenceChequeRecordRepository repo;
    private final ObjectMapper mapper;

    public ReferenceDataImporter(ReferenceChequeRecordRepository repo, ObjectMapper mapper) {
        this.repo = repo;
        this.mapper = mapper;
    }

    /** The 112-cheque visual-transcription workbook (sheet "All Cheques"; the Development / Sealed Test sheets are subsets of it and are not re-read). */
    @Transactional
    public ImportResult importVisualTranscription(Path workbook) {
        if (workbook == null || !Files.isReadable(workbook)) throw new ApiException(HttpStatus.NOT_FOUND, "REFERENCE_WORKBOOK_NOT_FOUND", "The reference workbook is not available at the configured location.");
        List<Map<String, String>> rows;
        try {
            rows = XlsxReader.readSheet(workbook, "All Cheques");
        } catch (IOException e) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REFERENCE_WORKBOOK_UNREADABLE", "The reference workbook could not be read. If it is open in Excel, close it or import a copy of it.");
        }
        return importRows(VISUAL_DATASET, ReferenceProvenance.VISUAL_TRANSCRIPTION, ColumnMapping.VISUAL_112, rows);
    }

    @Transactional
    public ImportResult importRows(String dataset, ReferenceProvenance provenance, ColumnMapping m, List<Map<String, String>> rows) {
        int inserted = 0, present = 0, dev = 0, sealed = 0;
        for (Map<String, String> r : rows) {
            String file = text(r, m.filename());
            if (file == null) continue;
            String split = split(text(r, m.split()));
            if ("DEVELOPMENT".equals(split)) dev++;
            if ("SEALED_TEST".equals(split)) sealed++;
            String acctStatus = accountStatus(text(r, m.accountStatus()));
            java.math.BigDecimal balance = balance(text(r, m.balance()));
            if (repo.existsBySourceDatasetAndSourceFilename(dataset, file)) {
                // already imported: only the account status and the mock balance may be filled in / refreshed (nothing else of a historical record is ever changed); repeating the import adds no rows
                repo.findBySourceDatasetAndSourceFilename(dataset, file).ifPresent(e -> {
                    boolean changed = false;
                    if (acctStatus != null && !acctStatus.equals(e.getAccountStatus())) { e.setAccountStatus(acctStatus); changed = true; }
                    if (balance != null && (e.getBalance() == null || e.getBalance().compareTo(balance) != 0)) { e.setBalance(balance); changed = true; }
                    if (changed) repo.save(e);
                });
                present++;
                continue;
            }
            List<String> unc = new ArrayList<>(), nv = new ArrayList<>();
            String date = date(r, m.date(), unc);
            ReferenceChequeRecord rec = new ReferenceChequeRecord(dataset, file, split, provenance.name(),
                    clean(r, m.holder(), unc, nv), clean(r, m.account(), unc, nv), clean(r, m.payee(), unc, nv), clean(r, m.figures(), unc, nv),
                    clean(r, m.words(), unc, nv), date, clean(r, m.chequeNumber(), unc, nv), clean(r, m.bank(), unc, nv), upper(clean(r, m.ifsc(), unc, nv)),
                    text(r, m.status()), flags(unc, nv), mapper.writeValueAsString(new LinkedHashMap<>(r)));
            rec.setAccountStatus(acctStatus);
            rec.setBalance(balance);
            repo.save(rec);
            inserted++;
        }
        return new ImportResult(dataset, rows.size(), inserted, present, dev, sealed);
    }

    // ---- cell handling -----------------------------------------------------------------------------------------------------
    private static String text(Map<String, String> r, String header) {
        if (header == null) return null;
        String v = r.get(header);
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** null when the source said NOT_VISIBLE / UNCERTAIN or annotated the reading in [brackets]. */
    private static String clean(Map<String, String> r, String header, List<String> unc, List<String> nv) {
        String v = text(r, header);
        if (v == null) return null;
        if ("NOT_VISIBLE".equals(v)) { nv.add(header); return null; }
        if (v.contains("UNCERTAIN") || v.contains("[")) { unc.add(header); return null; }
        return v;
    }

    private static String date(Map<String, String> r, String header, List<String> unc) {
        String v = text(r, header);
        if (v == null) return null;
        Matcher n = NORMALIZED_DATE.matcher(v);
        if (n.find()) return n.group(1);
        if (ISO_DATE.matcher(v).matches()) return v;
        unc.add(header);
        return null; // only an unambiguous, normalized date is kept
    }

    private static String split(String v) {
        if (v == null) return "NOT_APPLICABLE";
        return switch (v.trim().toLowerCase(java.util.Locale.ROOT)) { case "development" -> "DEVELOPMENT"; case "sealed test" -> "SEALED_TEST"; default -> "NOT_APPLICABLE"; };
    }

    /** Only ACTIVE / INACTIVE / CLOSED / BLOCKED are accepted; anything else is not a usable status. */
    private static String accountStatus(String v) {
        if (v == null) return null;
        String u = v.trim().toUpperCase(java.util.Locale.ROOT);
        return u.equals("ACTIVE") || u.equals("CLOSED") || u.equals("BLOCKED") || u.equals("INACTIVE") ? u : null;
    }

    /** A plain non-negative rupee amount (thousands separators tolerated); anything else is not a usable balance. */
    private static java.math.BigDecimal balance(String v) {
        if (v == null) return null;
        try {
            java.math.BigDecimal b = new java.math.BigDecimal(v.trim().replace(",", ""));
            return b.signum() < 0 ? null : b.setScale(2, java.math.RoundingMode.HALF_UP);
        } catch (NumberFormatException e) { return null; }
    }

    private static String upper(String v) { return v == null ? null : v.toUpperCase(java.util.Locale.ROOT); }

    private static String flags(List<String> unc, List<String> nv) {
        List<String> parts = new ArrayList<>();
        if (!unc.isEmpty()) parts.add("UNCERTAIN: " + String.join(", ", unc));
        if (!nv.isEmpty()) parts.add("NOT_VISIBLE: " + String.join(", ", nv));
        return parts.isEmpty() ? null : String.join("; ", parts);
    }
}
