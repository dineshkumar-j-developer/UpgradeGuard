package com.upgradeguard.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.slf4j.MDC;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiEnvelope<T>(
        T data,
        Meta meta
) {
    public static <T> ApiEnvelope<T> of(T data) {
        return new ApiEnvelope<>(data, new Meta(currentRequestId(), null));
    }

    public static <T> ApiEnvelope<T> of(T data, PaginationMeta pagination) {
        return new ApiEnvelope<>(data, new Meta(currentRequestId(), pagination));
    }

    public static String currentRequestId() {
        String id = MDC.get("requestId");
        return (id != null && !id.isBlank()) ? id : UUID.randomUUID().toString();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Meta(
            String requestId,
            PaginationMeta pagination
    ) {
    }

    public record PaginationMeta(
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }
}
