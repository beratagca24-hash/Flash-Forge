import { sql } from './database';

const UUID = /^[\da-f]{8}(-[\da-f]{4}){3}-[\da-f]{12}$/;

/**
 * Lets the simulated provider decide a payment that it has held back (HOLD), as its test-only operation "resolve"
 * does; no endpoint can do this. The application does not know the result until it asks the provider again.
 */
export async function decideHeldPayment(paymentAttemptId: string, status: 'SUCCEEDED' | 'FAILED') {
  if (!UUID.test(paymentAttemptId)) {
    throw new Error(`Not a payment ID: ${paymentAttemptId}`);
  }
  const failureCode = status === 'FAILED' ? "'CARD_DECLINED'" : 'NULL';
  const answer = await sql(
    `UPDATE payment_simulator.simulated_payments SET status = '${status}', failure_code = ${failureCode}
      WHERE payment_attempt_id = '${paymentAttemptId}' AND status = 'PENDING'`,
  );
  if (!answer.includes('UPDATE 1')) {
    throw new Error(`The provider does not hold payment ${paymentAttemptId}`);
  }
}
