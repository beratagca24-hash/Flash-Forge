package com.flashforge.order.application;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.flashforge.identity.application.CurrentUser;
import com.flashforge.order.domain.OrderNotFoundException;
import com.flashforge.order.domain.OrderStatus;
import com.flashforge.order.infrastructure.OrderListRepository;
import com.flashforge.order.infrastructure.OrderListRepository.Filter;
import com.flashforge.order.infrastructure.OrderListRepository.ListedOrder;
import com.flashforge.order.infrastructure.OrderRepository;
import com.flashforge.order.infrastructure.OrderRepository.StoredOrder;
import com.flashforge.payment.application.PaymentAttempts;
import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.shared.query.ListDefinition;
import com.flashforge.shared.query.ListParameters;
import com.flashforge.shared.query.PageView;
import com.flashforge.shared.query.SortOrder;

/**
 * Reading the logged-in customer's orders (ORD-002, {@code ApiSpecification.md} §4.8, §4.9). No lock is taken.
 */
@Service
public class OrderQueries {

    static final String STATUS = "status";

    /**
     * Filter, sort fields and default order of {@code GET /orders}. There is no customer filter: the customer is always
     * the logged-in user.
     */
    static final ListDefinition LIST = new ListDefinition(Set.of(STATUS), OrderListRepository.SORT_COLUMNS.keySet(),
            SortOrder.descending("createdAt"));

    private final CurrentUser currentUser;
    private final OrderRepository orders;
    private final OrderListRepository orderList;
    private final PaymentAttempts paymentAttempts;

    public OrderQueries(CurrentUser currentUser, OrderRepository orders, OrderListRepository orderList,
            PaymentAttempts paymentAttempts) {
        this.currentUser = currentUser;
        this.orders = orders;
        this.orderList = orderList;
        this.paymentAttempts = paymentAttempts;
    }

    /**
     * One page of the logged-in customer's orders. The page and the total are two reads of one snapshot (ADR-011,
     * 22.12.2026 addendum).
     *
     * @param query the request's query parameters
     * @throws com.flashforge.shared.error.InvalidRequestException if a parameter breaks a rule
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<OrderListItemView> list(Map<String, List<String>> query) {
        ListParameters parameters = ListParameters.parse(query, LIST);
        Filter filter = new Filter(parameters.enumValue(STATUS, OrderStatus.class).orElse(null),
                currentUser.require().id(), null, null, null);
        List<OrderListItemView> items = orderList
                .findPage(filter, parameters.sort(), parameters.size(), parameters.offset()).stream()
                .map(OrderQueries::listItem)
                .toList();
        return PageView.of(items, parameters, orderList.count(filter));
    }

    private static OrderListItemView listItem(ListedOrder row) {
        return new OrderListItemView(row.id(), row.orderNumber(), row.reservationId(), row.status(),
                row.totalAmount(), row.currency(), row.createdAt(), row.updatedAt());
    }

    /**
     * The logged-in customer's order with its items and the current status of its payment attempt
     * ({@code paymentStatus}, {@code VOIDED} included).
     *
     * <p>The order and its attempt are two reads in two modules; a read-only REPEATABLE READ transaction makes
     * them see one snapshot, so the response never mixes the state before a payment transition with the state
     * after it (e.g. {@code CONFIRMED} with a {@code PENDING} payment). A read-only snapshot never waits for locks
     * and never fails with a serialization error; commands stay READ COMMITTED (ADR-011).
     *
     * @throws OrderNotFoundException if the order does not exist or belongs to another customer
     * @throws IllegalStateException if the order has no payment attempt (every T2 creates one)
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OrderDetailsView find(UUID orderId) {
        UUID customerId = currentUser.require().id();
        StoredOrder stored = orders.findOwned(orderId, customerId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        PaymentAttemptStatus paymentStatus = paymentAttempts.currentStatus(stored.id())
                .orElseThrow(() -> new IllegalStateException("Order " + stored.id() + " has no payment attempt"));
        return new OrderDetailsView(stored.id(), stored.orderNumber(), stored.reservationId(), stored.status(),
                paymentStatus, stored.totalAmount(), stored.currency(),
                stored.items().stream()
                        .map(item -> new OrderDetailsView.Item(item.productId(), item.quantity(), item.unitPrice(),
                                item.lineTotal()))
                        .toList());
    }
}
