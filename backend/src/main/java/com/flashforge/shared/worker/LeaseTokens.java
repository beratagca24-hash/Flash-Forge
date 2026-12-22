package com.flashforge.shared.worker;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Lease ownership tokens: {@code <instanceId>:<uuid>}, new for every claim (ADR-010 §2). The token is the fencing
 * token of the claim: a second claim of the same record, even by the same worker, writes a new one, and every
 * later write of the old owner then changes no row.
 *
 * <p>The instance ID names the running application instance in the token, for diagnosis: the host name from the
 * environment ({@code HOSTNAME}, {@code COMPUTERNAME}), restricted to 40 safe characters, plus a random suffix
 * that tells two instances on one host apart. A token is at most 86 characters ({@code locked_by} holds 100).
 */
public final class LeaseTokens {

    private static final Pattern UNSAFE = Pattern.compile("[^A-Za-z0-9._-]");

    private static final String INSTANCE_ID = instanceId();

    private LeaseTokens() {
    }

    /** A new token for one claim. */
    public static String next() {
        return INSTANCE_ID + ":" + UUID.randomUUID();
    }

    private static String instanceId() {
        String host = System.getenv("HOSTNAME");
        if (host == null || host.isBlank()) {
            host = System.getenv("COMPUTERNAME");
        }
        if (host == null || host.isBlank()) {
            host = "instance";
        }
        host = UNSAFE.matcher(host).replaceAll("");
        if (host.isEmpty()) {
            host = "instance";
        }
        if (host.length() > 40) {
            host = host.substring(0, 40);
        }
        return host + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
