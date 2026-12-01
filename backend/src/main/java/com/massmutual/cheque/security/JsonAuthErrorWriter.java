package com.massmutual.cheque.security;

import com.massmutual.cheque.dto.ErrorResponse;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.OffsetDateTime;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/**
 * Writes the same ErrorResponse envelope (docs/api-design.md §1) for 401/403 responses that
 * Spring Security rejects before the request reaches a controller (so GlobalExceptionHandler
 * never sees them).
 */
@Component
public class JsonAuthErrorWriter {

    private final ObjectMapper objectMapper;

    public JsonAuthErrorWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void write(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String errorCode,
            String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ErrorResponse body =
                new ErrorResponse(OffsetDateTime.now(), status.value(), errorCode, message, request.getRequestURI());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
