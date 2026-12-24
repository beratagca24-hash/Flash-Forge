/**
 * List endpoints, Admin and storefront ({@code ApiSpecification.md} §6, OPS-001, CAT-002, CAM-004): offset
 * pagination, an allowlist of query parameters and sort fields, and the SQL pieces built only from fragments written
 * in code. Query parameter values are always bound, never put into SQL text.
 */
package com.flashforge.shared.query;
