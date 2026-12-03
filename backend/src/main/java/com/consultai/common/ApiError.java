package com.consultai.common;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/**
 * Standard API error payload returned on non-2xx responses.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String code, String message, Map<String, String> fields) {

    public static ApiError of(String code, String message) {
        return new ApiError(code, message, null);
    }

    public static ApiError validation(String message, Map<String, String> fields) {
        return new ApiError("VALIDATION_ERROR", message, fields);
    }
}
