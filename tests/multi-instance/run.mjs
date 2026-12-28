// ADV-003: three application instances on one PostgreSQL. Two of them are killed (SIGKILL) while they own a record.
// Checks that sessions and idempotency keys work across instances, that nothing is oversold, and that every event,
// expiry and payment has its effect once.
//
//   node tests/multi-instance/run.mjs      needs Docker and Node.js 26; no packages. KEEP_STACK=1 keeps the stack.
//
// Exit code 1 if a check fails. Passwords are generated for each run and only passed on as environment variables.
import { execFile, spawn } from 'node:child_process';
import { randomBytes, randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';

const path = (name) => fileURLToPath(new URL(name, import.meta.url));
const secret = () => randomBytes(24).toString('hex');
const PASSWORD = secret();
const ENVIRONMENT = { ...process.env, MULTI_DB_PASSWORD: secret(), MULTI_PASSWORD: PASSWORD };
const COMPOSE = ['compose', '-p', 'flashforge-multi', '-f', path('compose.multi.yaml')];
const INSTANCES = ['app-1', 'app-2', 'app-3'];
const URLS = INSTANCES.map((_, i) => `http://127.0.0.1:${18091 + i}/api/v1`);

const CUSTOMERS = 300;
const BURST_STOCK = 100;
const EXPIRING = 60;
const HELD = 24;

// --- Docker and the database -----------------------------------------------------------------------------------------

async function compose(...args) {
  const { stdout } = await promisify(execFile)('docker', [...COMPOSE, ...args], {
    env: ENVIRONMENT,
    maxBuffer: 256 * 1024 * 1024,
  });
  return stdout;
}

/** Runs SQL from standard input, so that no password is on a command line. */
function psql(sql, variables = {}) {
  const options = Object.entries(variables).flatMap(([name, value]) => ['-v', `${name}=${value}`]);
  const command = ['exec', '-T', 'postgres', 'psql', '-X', '-q', '-At', '-v', 'ON_ERROR_STOP=1', '-U', 'flashforge'];
  return new Promise((resolve, reject) => {
    const child = spawn('docker', [...COMPOSE, ...command, '-d', 'flashforge', ...options], { env: ENVIRONMENT });
    let output = '';
    let errors = '';
    child.stdout.on('data', (data) => (output += data));
    child.stderr.on('data', (data) => (errors += data));
    child.on('error', reject);
    child.on('close', (code) =>
      // An error message can quote the statement, and that of the seed holds passwords.
      code === 0
        ? resolve(output.trim())
        : reject(new Error(`psql ended with ${code}: ${errors.replace(/[0-9a-f]{48}/g, '***')}`)),
    );
    child.stdin.end(sql);
  });
}

const rows = async (sql) => (await psql(sql)).split('\n').filter(Boolean);
const number = async (sql) => Number(await psql(sql));

async function waitFor(what, seconds, condition) {
  const end = Date.now() + seconds * 1000;
  while (!(await condition())) {
    if (Date.now() > end) throw new Error(`Not reached within ${seconds} s: ${what}`);
    await sleep(200);
  }
}

// --- HTTP ------------------------------------------------------------------------------------------------------------

/** One request to one instance. The session is a map of cookies, which every instance accepts. */
async function request(instance, session, method, route, body, key) {
  const headers = { cookie: [...session].map(([name, value]) => `${name}=${value}`).join('; ') };
  if (method !== 'GET') headers['X-XSRF-TOKEN'] = session.get('XSRF-TOKEN') ?? '';
  if (body !== undefined) headers['content-type'] = 'application/json';
  if (key !== undefined) headers['idempotency-key'] = key;
  const response = await fetch(URLS[instance] + route, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(15_000),
  });
  for (const cookie of response.headers.getSetCookie()) {
    const [, name, value] = /^([^=]+)=([^;]*)/.exec(cookie);
    session.set(name, value);
  }
  const text = await response.text();
  return {
    status: response.status,
    isReplay: response.headers.get('idempotent-replayed') === 'true',
    body: text === '' ? {} : JSON.parse(text),
  };
}

let failovers = 0;

/** As a client behind a load balancer: no answer or 503 is repeated on the next instance with the same key. */
async function send(first, session, method, route, body, key) {
  for (let attempt = 0; attempt < 40; attempt++) {
    try {
      const answer = await request((first + attempt) % INSTANCES.length, session, method, route, body, key);
      if (answer.status !== 503) return answer;
    } catch (error) {
      // fetch reports a refused or broken connection as TypeError; everything else is a mistake of this script.
      if (!(error instanceof TypeError) && error.name !== 'TimeoutError') throw error;
      failovers++;
    }
    await sleep(250);
  }
  throw new Error(`${method} ${route}: no instance answered`);
}

async function expectStatus(status, answer) {
  const { status: actual, body } = await answer;
  if (actual !== status) throw new Error(`Expected ${status}, got ${actual}: ${JSON.stringify(body)}`);
  return body;
}

async function login(instance, email) {
  const session = new Map();
  await expectStatus(204, request(instance, session, 'GET', '/auth/csrf'));
  await expectStatus(200, request(instance, session, 'POST', '/auth/login', { email, password: PASSWORD }));
  await expectStatus(204, request(instance, session, 'GET', '/auth/csrf'));
  return session;
}

// --- checks ----------------------------------------------------------------------------------------------------------

let failures = 0;

function check(description, actual, expected) {
  const isGood = typeof expected === 'function' ? expected(actual) : actual === expected;
  if (!isGood) failures++;
  const wanted = isGood || typeof expected === 'function' ? '' : `, expected ${expected}`;
  console.log(`  [${isGood ? 'PASS' : 'FAIL'}] ${description}: ${actual}${wanted}`);
}

const step = (text) => console.log(`\n=== ${text}`);
const atLeast = (minimum) => (value) => value >= minimum;

// --- sample data -----------------------------------------------------------------------------------------------------

async function createSale(admin, name, stocks) {
  const minutes = (offset) => new Date(Date.now() + offset * 60_000).toISOString();
  const campaign = await expectStatus(
    201,
    request(0, admin, 'POST', '/admin/campaigns', { name, startsAt: minutes(-1), endsAt: minutes(180) }),
  );
  const products = [];
  for (const [index, stock] of stocks.entries()) {
    const product = await expectStatus(
      201,
      request(0, admin, 'POST', '/admin/products', {
        sku: `MULTI-${randomUUID().slice(0, 8)}`,
        name: `${name} ${index + 1}`,
        unitPrice: '100.00',
        currency: 'TRY',
      }),
    );
    const adjustment = { delta: stock, reason: 'ADV-003' };
    const route = `/admin/inventory/${product.id}/adjustments`;
    await expectStatus(200, request(0, admin, 'POST', route, adjustment, randomUUID()));
    const offer = `/admin/campaigns/${campaign.id}/products/${product.id}`;
    await expectStatus(200, request(0, admin, 'PUT', offer, { salePrice: '80.00', maxQuantityPerCustomer: 1 }));
    products.push(product.id);
  }
  await expectStatus(200, request(0, admin, 'POST', `/admin/campaigns/${campaign.id}/publish`));
  return { campaignId: campaign.id, products };
}

const oneOf = (campaignId, productId) => ({ campaignId, items: [{ productId, quantity: 1 }] });

const stockOf = (productId) =>
  psql(`SELECT on_hand_quantity || '/' || reserved_quantity
          FROM flashforge.inventory WHERE product_id = '${productId}'`);

/** Kills the instance while it owns records of the table (a lease that has not run out) and returns their IDs. */
async function killWhileItOwns(instance, table) {
  const owned = `SELECT id FROM flashforge.${table}
                  WHERE locked_by LIKE '${instance}-%' AND locked_until > clock_timestamp()`;
  for (let attempt = 1; attempt <= 10; attempt++) {
    await waitFor(`${instance} owns a record of ${table}`, 30, async () => (await rows(owned)).length > 0);
    // Frozen, it cannot finish the record between the question and the kill.
    await compose('pause', instance);
    const orphans = await rows(owned);
    if (orphans.length > 0) {
      await compose('kill', '-s', 'SIGKILL', instance);
      return orphans;
    }
    await compose('unpause', instance);
  }
  throw new Error(`${instance} never owned a record of ${table} when it was frozen`);
}

/** Every event is processed (none waits, is being retried or is a dead letter) and every payment has its outcome. */
const waitUntilSettled = (seconds) =>
  waitFor('all events processed and all payments decided', seconds, async () => {
    const open = `SELECT (SELECT count(*) FROM flashforge.outbox_events WHERE status <> 'PROCESSED')
                       + (SELECT count(*) FROM flashforge.payment_attempts WHERE status IN ('PENDING', 'UNKNOWN'))`;
    return (await number(open)) === 0;
  });

const list = (ids) => ids.map((id) => `'${id}'`).join(', ');

// --- the test --------------------------------------------------------------------------------------------------------

async function test() {
  step('Three instances start at the same time on an empty database');
  await compose('build', '-q', 'app-1');
  await compose('up', '-d', '--wait');
  check(
    'Migrations that ran more than once or failed',
    await number(`SELECT count(*) - count(DISTINCT version) FILTER (WHERE success)
                    FROM flashforge.flyway_schema_history WHERE version IS NOT NULL`),
    0,
  );
  check('Demo accounts that three instances created', await number('SELECT count(*) FROM flashforge.users'), 2);
  const seed = readFileSync(path('../performance/sql/seed-users.sql'), 'utf8');
  await psql(
    `\\set customer_count ${CUSTOMERS}\n\\set customer_password ${PASSWORD}\n\\set admin_password ${secret()}\n${seed}`,
  );
  const admin = await login(0, 'admin@flashforge.local');
  const sessions = [];
  for (let from = 0; from < CUSTOMERS; from += 15) {
    const batch = Array.from({ length: Math.min(15, CUSTOMERS - from) }, (_, i) => from + i);
    const email = (i) => `perf-customer-${String(i + 1).padStart(5, '0')}@flashforge.local`;
    sessions.push(...(await Promise.all(batch.map((i) => login(i % 3, email(i))))));
  }
  const burst = await createSale(admin, 'Burst', [BURST_STOCK]);
  const other = await createSale(admin, 'Other', [10, EXPIRING, HELD]);
  const [shared, expiring, held] = other.products;

  step('One session and one idempotency key on all instances');
  const users = await Promise.all([0, 1, 2].map((i) => request(i, sessions[0], 'GET', '/auth/me')));
  check('Instances that accept the session of the first', users.filter(({ status }) => status === 200).length, 3);
  const key = randomUUID();
  const same = await Promise.all(
    [0, 1, 2].map((i) => send(i, sessions[0], 'POST', '/reservations', oneOf(other.campaignId, shared), key)),
  );
  check('Answers 201 to the same key', same.filter(({ status }) => status === 201).length, 3);
  check('Reservations behind them', new Set(same.map(({ body }) => body.reservationId)).size, 1);
  check('Answers marked as replay', same.filter(({ isReplay }) => isReplay).length, 2);
  const greedy = await Promise.all(
    [0, 1, 2].map((i) => send(i, sessions[1], 'POST', '/reservations', oneOf(other.campaignId, shared), randomUUID())),
  );
  check(
    'Reservations of one customer with three keys, limit 1',
    greedy.filter(({ status }) => status === 201).length,
    1,
  );
  check(
    'Refused: customer limit',
    greedy.filter(({ status, body }) => status === 409 && body.code === 'CUSTOMER_LIMIT_EXCEEDED').length,
    2,
  );

  step(`${CUSTOMERS} customers at the same time, ${BURST_STOCK} in stock`);
  const answers = await Promise.all(
    sessions.map((session, i) =>
      send(i, session, 'POST', '/reservations', oneOf(burst.campaignId, burst.products[0]), randomUUID()),
    ),
  );
  const winners = answers.flatMap(({ status, body }, i) =>
    status === 201 ? [{ i, reservationId: body.reservationId }] : [],
  );
  check('Reservations', winners.length, BURST_STOCK);
  check(
    'Refused: insufficient stock',
    answers.filter(({ status, body }) => status === 409 && body.code === 'INSUFFICIENT_STOCK').length,
    CUSTOMERS - BURST_STOCK,
  );
  check('Stock (on hand/reserved)', await stockOf(burst.products[0]), `${BURST_STOCK}/${BURST_STOCK}`);

  step('Orders on all instances; app-2 is killed while it processes an event');
  const ordering = Promise.all(
    winners.map(async ({ i, reservationId }, n) => {
      await sleep(n * 80);
      return send(n, sessions[i], 'POST', '/orders', { reservationId }, randomUUID());
    }),
  );
  const [orders, orphanedEvents] = await Promise.all([ordering, killWhileItOwns('app-2', 'outbox_events')]);
  check('Orders created', orders.filter(({ status }) => status === 201).length, BURST_STOCK);
  check('Requests repeated on another instance', failovers, atLeast(1));
  await waitUntilSettled(120);
  check(
    'Events of the dead instance that another one took over and processed',
    await number(`SELECT count(*) FROM flashforge.outbox_events
                   WHERE id IN (${list(orphanedEvents)}) AND status = 'PROCESSED' AND attempt_count >= 2`),
    orphanedEvents.length,
  );
  check(
    'Confirmed orders',
    await number(`SELECT count(*) FROM flashforge.orders WHERE status = 'CONFIRMED'`),
    BURST_STOCK,
  );
  check('Stock (on hand/reserved)', await stockOf(burst.products[0]), '0/0');

  step('Payments without an outcome; app-3 is killed while it reconciles one, then reservations run out');
  await compose('up', '-d', '--wait', '--no-recreate', 'app-2');
  // The scenario is a setting of each instance, and any of them may process the order.
  for (const i of [0, 1, 2]) {
    await expectStatus(200, request(i, admin, 'PUT', '/admin/simulator/default-scenario', { scenario: 'HOLD' }));
  }
  const waiting = await Promise.all(
    sessions
      .slice(0, EXPIRING)
      .map((session, i) => send(i, session, 'POST', '/reservations', oneOf(other.campaignId, expiring), randomUUID())),
  );
  check('Reservations that nobody orders', waiting.filter(({ status }) => status === 201).length, EXPIRING);
  await Promise.all(
    sessions.slice(0, HELD).map(async (session, i) => {
      const reserve = send(i, session, 'POST', '/reservations', oneOf(other.campaignId, held), randomUUID());
      const { reservationId } = await expectStatus(201, reserve);
      await expectStatus(201, send(i, session, 'POST', '/orders', { reservationId }, randomUUID()));
    }),
  );
  const orphanedPayments = await killWhileItOwns('app-3', 'payment_attempts');
  // The expiry workers of the other two run every second; after five seconds each has seen every due reservation.
  await waitFor('the time of all reservations is over', 90, async () => {
    const running = `SELECT count(*) FROM flashforge.reservations
                      WHERE status IN ('ACTIVE', 'PAYMENT_PENDING')
                        AND expires_at > clock_timestamp() - interval '5 s'`;
    return (await number(running)) === 0;
  });
  check('Stock of the expired reservations (on hand/reserved)', await stockOf(expiring), `${EXPIRING}/0`);
  check('Stock of the orders whose payment is still open', await stockOf(held), `${HELD}/${HELD}`);
  await waitUntilSettled(150);
  check('Stock of the same orders after their payments were voided', await stockOf(held), `${HELD}/0`);
  check(
    'Payments of the dead instance that another one took over and voided',
    await number(`SELECT count(*) FROM flashforge.payment_attempts
                   WHERE id IN (${list(orphanedPayments)}) AND status = 'VOIDED'`),
    orphanedPayments.length,
  );

  step('The whole database afterwards');
  check(
    'Payments without exactly one outcome event',
    await number(`SELECT count(*) FROM flashforge.payment_attempts p
                   WHERE (SELECT count(*) FROM flashforge.outbox_events e
                           WHERE e.event_type IN ('PaymentSucceeded', 'PaymentFailed', 'PaymentVoided')
                             AND e.aggregate_id = p.id) <> 1`),
    0,
  );
  check(
    'Payments that the provider does not know once with the same outcome',
    await number(`SELECT count(*) FROM flashforge.payment_attempts p
                    FULL JOIN payment_simulator.simulated_payments s ON s.payment_attempt_id = p.id
                   WHERE p.status IS DISTINCT FROM s.status`),
    0,
  );
  const invariants = await psql(readFileSync(path('../performance/sql/invariants.sql'), 'utf8'), {
    campaign_id: burst.campaignId,
    created_count: BURST_STOCK,
    created_quantity: BURST_STOCK,
    unknown_count: 0,
  });
  const results = invariants.split('\n').map((line) => line.split('|'));
  check('Invariants of the benchmark that were checked', results.length, 8);
  for (const [name, isTrue] of results) check(name, isTrue, 't');
  for (const instance of INSTANCES) {
    const log = await compose('logs', '--no-log-prefix', instance);
    check(`Payments sent by ${instance}`, log.split('Authorize of payment attempt').length - 1, atLeast(1));
  }
}

const down = () => compose('down', '--remove-orphans');
const startedAt = Date.now();
try {
  await down();
  await test();
} catch (error) {
  failures++;
  console.error(`\nFAILED: ${error.message}`);
  // Warnings only: they hold no passwords or session IDs (Architecture.md §13).
  const log = await compose('logs', '--tail', '400').catch(() => '');
  console.error(log.split('\n').filter((line) => /\b(WARN|ERROR)\b/.test(line)).slice(-40).join('\n'));
} finally {
  if (process.env.KEEP_STACK !== '1') await down();
}
const seconds = Math.round((Date.now() - startedAt) / 1000);
console.log(`\n${failures === 0 ? 'PASSED' : `FAILED (${failures})`} in ${seconds} s`);
process.exitCode = failures === 0 ? 0 : 1;
