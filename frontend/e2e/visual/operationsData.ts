import type { AdminApi } from '../support/admin';
import { ApiClient } from '../support/api';
import { sql, waitForRow, withLockedTable } from '../support/database';
import { order, reserve, waitForPayment } from './adminData';
import { prepareProducts } from './demoData';

const HOUR = 3_600_000;
/** One per width, because a reconciled payment cannot be reconciled again. */
const WIDTHS = 3;

export interface OperationsData {
  /** Orders whose OrderCreated event failed for good, or is tried again in some minutes. */
  deadOrder: string;
  retriedOrder: string;
  /** The provider holds the payment: every question about it stays without a definite answer. */
  heldOrder: string;
  overdueOrder: string;
  /** Decided by the provider meanwhile; the application still has to ask. */
  succeededOrders: string[];
  failedOrders: string[];
  /** Past their deadline, so asking voids them. */
  voidedOrders: string[];
}

/** A campaign without a limit per customer, and payments and events that need an administrator. */
export async function prepareOperationsData(admin: AdminApi): Promise<OperationsData> {
  const products = await prepareProducts(admin);
  const [watch, monitor] = [products['FF-GYM-110'], products['FF-BLG-122']];
  await admin.addStock(watch, 30);
  await admin.addStock(monitor, 30);
  const now = Date.now();
  const campaign = await admin.publishCampaign({
    name: 'Operasyon Örnekleri',
    startsAt: new Date(now - HOUR),
    endsAt: new Date(now + 7 * HOUR),
    offers: [
      { productId: watch, salePrice: '4239.00' },
      { productId: monitor, salePrice: '9999.00' },
    ],
  });
  const customer = await ApiClient.login('CUSTOMER');
  const buy = async (count: number, status: string) => {
    const orders: string[] = [];
    for (let index = 0; index < count; index += 1) {
      const product = index % 2 === 0 ? watch : monitor;
      orders.push(await order(customer, await reserve(customer, campaign, product)));
    }
    await Promise.all(orders.map((orderId) => waitForPayment(admin, orderId, status)));
    return orders;
  };
  try {
    await admin.setPaymentScenario('SUCCEED');
    const [deadOrder = '', retriedOrder = ''] = await buy(2, 'SUCCEEDED');
    await admin.setPaymentScenario('HOLD');
    const held = await buy(2 + 3 * WIDTHS, 'UNKNOWN');
    const [heldOrder = '', overdueOrder = ''] = held;
    const succeededOrders = held.slice(2, 2 + WIDTHS);
    const failedOrders = held.slice(2 + WIDTHS, 2 + 2 * WIDTHS);
    const voidedOrders = held.slice(2 + 2 * WIDTHS);

    await decide(succeededOrders, "status = 'SUCCEEDED'");
    await decide(failedOrders, "status = 'FAILED', failure_code = 'CARD_DECLINED'");
    await letDeadlinePass([overdueOrder, ...voidedOrders]);
    await failEvents(deadOrder, retriedOrder);
    return {
      deadOrder,
      retriedOrder,
      heldOrder,
      overdueOrder,
      succeededOrders,
      failedOrders,
      voidedOrders,
    };
  } finally {
    await admin.setPaymentScenario('SUCCEED');
    await customer.close();
  }
}

const list = (ids: string[]) => ids.map((id) => `'${id}'`).join(', ');

/** What the simulator does when a held payment is resolved (PaymentSimulator.resolve). */
async function decide(orders: string[], values: string): Promise<void> {
  await sql(
    `UPDATE payment_simulator.simulated_payments SET ${values}
      WHERE status = 'PENDING' AND payment_attempt_id IN
            (SELECT id FROM payment_attempts WHERE order_id IN (${list(orders)}))`,
  );
}

/** Moves the payments back by the 15 minutes and more that one would have to wait. */
async function letDeadlinePass(orders: string[]): Promise<void> {
  await sql(
    `UPDATE payment_attempts
        SET created_at = created_at - interval '40 minutes',
            authorization_started_at = authorization_started_at - interval '40 minutes',
            next_reconcile_at = next_reconcile_at - interval '40 minutes',
            reconcile_deadline_at = reconcile_deadline_at - interval '40 minutes'
      WHERE order_id IN (${list(orders)})`,
  );
}

/**
 * The dispatcher itself fails, because the table it needs is locked. The events of two finished
 * orders are put back into the queue shortly before their last attempt, which would otherwise come
 * after more than half an hour.
 */
async function failEvents(lastAttempt: string, earlierAttempt: string): Promise<void> {
  await withLockedTable('payment_attempts', async () => {
    await sql(
      `UPDATE outbox_events
          SET status = 'PENDING', processed_at = NULL, next_attempt_at = clock_timestamp(),
              attempt_count = CASE WHEN aggregate_id = '${lastAttempt}' THEN 9 ELSE 7 END
        WHERE event_type = 'OrderCreated'
          AND aggregate_id IN (${list([lastAttempt, earlierAttempt])})`,
    );
    await waitForRow(
      `SELECT 1 FROM outbox_events WHERE status = 'DEAD_LETTER' AND aggregate_id = '${lastAttempt}'`,
    );
    await waitForRow(
      `SELECT 1 FROM outbox_events
        WHERE status = 'RETRY_SCHEDULED' AND aggregate_id = '${earlierAttempt}'`,
    );
  });
}

/** Gives a replayed event the failed state back that it had, for the next capture. */
export async function restoreDeadEvent(orderId: string): Promise<void> {
  await waitForRow(
    `SELECT 1 FROM outbox_events WHERE event_type = 'OrderCreated'
        AND aggregate_id = '${orderId}' AND status IN ('PROCESSED', 'DEAD_LETTER')`,
  );
  await sql(
    `UPDATE outbox_events
        SET status = 'DEAD_LETTER', attempt_count = 10, processed_at = NULL,
            last_error = 'UncategorizedSQLException (SQLSTATE 55P03)'
      WHERE event_type = 'OrderCreated' AND aggregate_id = '${orderId}'`,
  );
}

/** What a second reconciliation finds while the first one is running. */
export async function lease(orderId: string, isTaken: boolean): Promise<void> {
  await sql(
    `UPDATE payment_attempts
        SET locked_by = ${isTaken ? "'visual:other'" : 'NULL'},
            locked_at = ${isTaken ? 'clock_timestamp()' : 'NULL'},
            locked_until = ${isTaken ? "clock_timestamp() + interval '30 seconds'" : 'NULL'}
      WHERE order_id = '${orderId}'`,
  );
}
