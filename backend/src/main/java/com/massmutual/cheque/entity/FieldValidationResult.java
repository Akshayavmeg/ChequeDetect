package com.massmutual.cheque.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** One row of an eight-field validation run: what was extracted, what it was compared with, the result and why. */
@Entity
@Table(name = "field_validation_results")
public class FieldValidationResult {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;
    @Column(name = "run_id", nullable = false, updatable = false) private UUID runId;
    @Column(nullable = false, updatable = false) private int ord;
    @Column(nullable = false, updatable = false) private String code;
    @Column(name = "group_code", nullable = false, updatable = false) private String groupCode;
    @Column(nullable = false, updatable = false) private String priority;
    @Column(nullable = false, updatable = false) private String label;
    @Column(name = "extracted_value", updatable = false, columnDefinition = "TEXT") private String extractedValue;
    @Column(name = "extracted_basis", updatable = false) private String extractedBasis;
    @Column(name = "reference_value", updatable = false, columnDefinition = "TEXT") private String referenceValue;
    @Column(name = "normalized_value", updatable = false, columnDefinition = "TEXT") private String normalizedValue;
    @Column(name = "reference_source", updatable = false) private String referenceSource;
    @Column(name = "reference_provenance", nullable = false, updatable = false) private String referenceProvenance;
    @Column(nullable = false, updatable = false) private String result;
    @Column(nullable = false, updatable = false, columnDefinition = "TEXT") private String explanation;
    @Column(name = "match_type", updatable = false) private String matchType;

    protected FieldValidationResult() {}

    public FieldValidationResult(UUID runId, int ord, String code, String groupCode, String priority, String label, String extractedValue, String extractedBasis, String referenceValue,
            String normalizedValue, String referenceSource, String referenceProvenance, String result, String explanation, String matchType) {
        this.runId = runId; this.ord = ord; this.code = code; this.groupCode = groupCode; this.priority = priority; this.label = label; this.extractedValue = extractedValue;
        this.extractedBasis = extractedBasis; this.referenceValue = referenceValue; this.normalizedValue = normalizedValue; this.referenceSource = referenceSource;
        this.referenceProvenance = referenceProvenance; this.result = result; this.explanation = explanation; this.matchType = matchType;
    }

    public UUID getRunId() { return runId; }
    public int getOrd() { return ord; }
    public String getCode() { return code; }
    public String getGroupCode() { return groupCode; }
    public String getPriority() { return priority; }
    public String getLabel() { return label; }
    public String getExtractedValue() { return extractedValue; }
    public String getExtractedBasis() { return extractedBasis; }
    public String getReferenceValue() { return referenceValue; }
    public String getNormalizedValue() { return normalizedValue; }
    public String getReferenceSource() { return referenceSource; }
    public String getReferenceProvenance() { return referenceProvenance; }
    public String getResult() { return result; }
    public String getExplanation() { return explanation; }
    public String getMatchType() { return matchType; }
}
