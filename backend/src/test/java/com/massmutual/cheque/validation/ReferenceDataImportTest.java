package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.massmutual.cheque.entity.ReferenceChequeRecord;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.repository.ReferenceChequeRecordRepository;
import com.massmutual.cheque.validation.reference.ReferenceDataImporter;
import com.massmutual.cheque.validation.reference.ReferenceDataImporter.ImportResult;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** The workbook import keeps provenance, never stores uncertain values as values, is idempotent and never writes the source file. Uses a tiny hand-built .xlsx (no real cheque data). */
@SpringBootTest
@ActiveProfiles("test")
class ReferenceDataImportTest {

    @Autowired ReferenceDataImporter importer;
    @Autowired ReferenceChequeRecordRepository repo;

    @TempDir Path dir;

    @AfterEach
    void clean() { repo.deleteAll(); }

    private static String cell(String ref, String text) {
        return "<c r=\"" + ref + "\" t=\"inlineStr\"><is><t>" + text.replace("&", "&amp;") + "</t></is></c>";
    }

    /** Header row + data rows (each a String[] in the order of HEADERS), written as a minimal valid .xlsx. */
    private Path workbook(List<String[]> rows) throws IOException {
        String[] headers = {"Serial Number", "Source Filename", "Dataset Split", "Account Holder Name", "Account Number", "Payee Name", "Amount in Figures", "Amount in Words", "Cheque Date",
                "Cheque Number", "Bank Name", "IFSC Code", "Extraction Status", "Uncertainty Notes"};
        StringBuilder sheet = new StringBuilder("<?xml version=\"1.0\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        int r = 1;
        sheet.append("<row r=\"1\">");
        for (int c = 0; c < headers.length; c++) sheet.append(cell((char) ('A' + c) + "1", headers[c]));
        sheet.append("</row>");
        for (String[] row : rows) {
            r++;
            sheet.append("<row r=\"").append(r).append("\">");
            for (int c = 0; c < row.length; c++) sheet.append(cell((char) ('A' + c) + "" + r, row[c]));
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");
        Path p = dir.resolve("ref.xlsx");
        try (OutputStream o = Files.newOutputStream(p); ZipOutputStream z = new ZipOutputStream(o)) {
            put(z, "xl/workbook.xml", "<?xml version=\"1.0\"?><workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>"
                    + "<sheet name=\"All Cheques\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            put(z, "xl/_rels/workbook.xml.rels", "<?xml version=\"1.0\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Target=\"worksheets/sheet1.xml\" Type=\"worksheet\"/></Relationships>");
            put(z, "xl/worksheets/sheet1.xml", sheet.toString());
        }
        return p;
    }

    private static void put(ZipOutputStream z, String name, String body) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        z.closeEntry();
    }

    private static String sha(Path p) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))); }

    @Test
    void importKeepsSplitAndProvenanceAndNeverStoresUncertainValues() throws Exception {
        Path wb = workbook(List.<String[]>of(
                new String[] {"1", "Cheque 000001.tif", "Development", "NOT_VISIBLE", "0123456789", "Asha Rao", "25,000/-", "Twenty Five Thousand", "27 02 2016 (boxes)  [normalized: 2016-02-27]", "000123", "Test Bank", "TEST0000001", "INSPECTED", "None."},
                new String[] {"2", "Cheque 000002.tif", "Sealed Test", "NOT_VISIBLE", "0123456789", "Ravi [last word UNCERTAIN]", "UNCERTAIN: unclear", "Ten thousand", "UNCERTAIN: overwritten  [normalized: UNCERTAIN]", "000124", "Test Bank", "TEST0000001", "INSPECTED - UNCERTAIN FIELDS", "x"}));
        String before = sha(wb);
        ImportResult res = importer.importVisualTranscription(wb);
        assertThat(res.rowsRead()).isEqualTo(2);
        assertThat(res.inserted()).isEqualTo(2);
        assertThat(res.development()).isEqualTo(1);
        assertThat(res.sealedTest()).isEqualTo(1);
        ReferenceChequeRecord a = repo.findByAccountNumberAndChequeNumber("0123456789", "000123").get(0);
        assertThat(a.getAccountNumber()).isEqualTo("0123456789"); // leading zeros preserved
        assertThat(a.getChequeNumber()).isEqualTo("000123");
        assertThat(a.getProvenance()).isEqualTo("VISUAL_TRANSCRIPTION"); // never BANK_VERIFIED
        assertThat(a.getDatasetSplit()).isEqualTo("DEVELOPMENT");
        assertThat(a.getSourceFilename()).isEqualTo("Cheque 000001.tif");
        assertThat(a.getChequeDate()).isEqualTo("2016-02-27");
        assertThat(a.getAccountHolder()).isNull(); // NOT_VISIBLE is not a value
        assertThat(a.getUncertainFields()).contains("NOT_VISIBLE: Account Holder Name");
        ReferenceChequeRecord b = repo.findByChequeNumber("000124").get(0);
        assertThat(b.getDatasetSplit()).isEqualTo("SEALED_TEST"); // the two groups stay separate
        assertThat(b.getPayeeName()).isNull();
        assertThat(b.getAmountFigures()).isNull();
        assertThat(b.getChequeDate()).isNull(); // an ambiguous date is not kept
        assertThat(b.getAmountWords()).isEqualTo("Ten thousand");
        assertThat(b.getUncertainFields()).contains("UNCERTAIN").contains("Payee Name").contains("Amount in Figures").contains("Cheque Date");
        assertThat(b.getSourceRow()).contains("Ravi [last word UNCERTAIN]"); // the original cell is kept verbatim
        assertThat(sha(wb)).isEqualTo(before); // the source workbook is read only
    }

    @Test
    void importIsIdempotentAndAMissingWorkbookIsAClearError() throws Exception {
        Path wb = workbook(List.<String[]>of(new String[] {"1", "Cheque 000001.tif", "Development", "NOT_VISIBLE", "0123456789", "Asha Rao", "1,000", "One thousand", "x  [normalized: 2016-02-27]", "000123", "Test Bank", "TEST0000001", "INSPECTED", "None."}));
        assertThat(importer.importVisualTranscription(wb).inserted()).isEqualTo(1);
        ImportResult again = importer.importVisualTranscription(wb);
        assertThat(again.inserted()).isZero();
        assertThat(again.alreadyPresent()).isEqualTo(1);
        assertThat(repo.count()).isEqualTo(1);
        assertThatThrownBy(() -> importer.importVisualTranscription(dir.resolve("missing.xlsx"))).isInstanceOf(ApiException.class);
    }
}
