package com.homework.api.common;

import org.slf4j.MDC;

public record ApiResponse<T>(String code, String message, String traceId, T data) {
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>("OK", "", MDC.get("traceId"), data);
    }

    public static ApiResponse<Void> error(String code, String message) {
        return new ApiResponse<>(code, message, MDC.get("traceId"), null);
    }
}
