package com.berthline.auth;

/** What other modules may ask the auth module about an account. */
public interface AccountApi {

    /** Whether an administrator has marked the account as allowed to book Tatkal when that is required. */
    boolean isTatkalVerified(long userId);

    /** The account's email address, for (simulated) notification emails. */
    java.util.Optional<String> email(long userId);
}
