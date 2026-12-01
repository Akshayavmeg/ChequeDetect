package com.massmutual.cheque.validation;

/** The inputs a rule may depend on. Each rule declares its own set; the independence test mutates every other one. */
public enum Input { CHEQUE_NUMBER, ACCOUNT, DATE, PAYEE, EXPECTED_PAYEE, IFSC, BANK_NAME, FILE_SHA256, BANKING_DATA }
