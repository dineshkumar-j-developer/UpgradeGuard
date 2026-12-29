package com.upgradeguard.common.response;

import java.util.List;

public record ErrorEnvelope(
        ErrorBody error
) {
    public static ErrorEnvelope of(String code, String message, List<ErrorDetail> details) {
        return new ErrorEnvelope(new ErrorBody(
                code,
                message,
                details == null ? List.of() : details,
                ApiEnvelope.currentRequestId()
        ));
    }

    public record ErrorBody(
            String code,
            String message,
            List<ErrorDetail> details,
            String requestId
    ) {
    }

    public record ErrorDetail(
            String field,
            String reason
    ) {
    }
}
