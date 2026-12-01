package com.massmutual.cheque.dto;

import java.util.List;

public record ChequePage(List<ChequeResponse> content, int page, int size, long totalElements, int totalPages) {}
