package com.flashforge.shared.transaction;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transaction boundary for command use cases (ADR-011, ProjectRules §3).
 *
 * <ul>
 *   <li>READ COMMITTED is explicit: the conditional-UPDATE design relies on PostgreSQL re-evaluating
 *       the WHERE clause against the latest committed row version after a lock wait. Raising the level
 *       would turn those waits into serialization failures ({@code 40001}).</li>
 *   <li>{@code rollbackFor = Exception.class}: checked exceptions roll back as well, so a failed command
 *       never leaves a partial write behind.</li>
 * </ul>
 *
 * Must be placed on public methods of Spring beans; self-invocation bypasses the proxy.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
public @interface CommandTransaction {
}
