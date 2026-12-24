package com.flashforge.shared.openapi;

/** Who may call an endpoint, as the security filter chain decides it (SEC-002). */
enum Access {

    /** No session needed. */
    PUBLIC("No session needed."),
    /** Any logged-in user, whatever the role. */
    AUTHENTICATED("Session required (any role)."),
    /** Only a logged-in user with the {@code CUSTOMER} role. */
    CUSTOMER("Session required; role CUSTOMER only."),
    /** Only a logged-in user with the {@code ADMIN} role. */
    ADMIN("Session required; role ADMIN only.");

    private final String description;

    Access(String description) {
        this.description = description;
    }

    String description() {
        return description;
    }

    /** From whether an anonymous caller, a customer and an Admin may call the endpoint. */
    static Access of(boolean anonymous, boolean customer, boolean admin) {
        if (anonymous) {
            return PUBLIC;
        }
        if (customer && admin) {
            return AUTHENTICATED;
        }
        if (admin) {
            return ADMIN;
        }
        if (customer) {
            return CUSTOMER;
        }
        throw new IllegalStateException("An endpoint nobody may call");
    }
}
