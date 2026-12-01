package com.massmutual.cheque.fraud;

/** What a finding rests on: an input name and where it came from. Never the value itself. */
public record Basis(String input, String source) {
    public static final String STORED_FILE = "STORED_FILE", M5_RESULT = "M5_RESULT", CONFIRMED_VALUE = "CONFIRMED_VALUE",
            INTERNAL_RECORD = "INTERNAL_RECORD", IMAGE_ANALYSIS = "IMAGE_ANALYSIS", CONFIGURATION = "CONFIGURATION";
}
