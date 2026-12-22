package com.flashforge.catalog.domain;

/** {@code products.status}. Products are never deleted, only deactivated or archived. */
public enum ProductStatus {
    ACTIVE, INACTIVE, ARCHIVED
}
