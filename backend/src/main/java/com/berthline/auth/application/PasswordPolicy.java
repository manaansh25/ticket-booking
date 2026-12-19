package com.berthline.auth.application;

import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import java.nio.charset.StandardCharsets;

final class PasswordPolicy {

    private PasswordPolicy() {
    }

    /** BCrypt only reads 72 bytes, and non-Latin characters take several bytes each. */
    static void requireWithinBcryptLimit(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(CommonError.VALIDATION_FAILED, "Password is too long.");
        }
    }
}
