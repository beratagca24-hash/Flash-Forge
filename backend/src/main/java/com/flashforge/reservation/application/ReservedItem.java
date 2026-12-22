package com.flashforge.reservation.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What a reservation holds, as transition T2 hands it to the order: the product, its quantity and the price
 * snapshot taken at reservation time ({@code reservation_items}).
 *
 * @param unitPrice the campaign sale price at reservation time, never the current price
 */
public record ReservedItem(UUID productId, int quantity, BigDecimal unitPrice, String currency) {
}
