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
      code === 0 ? resolve(output.trim()) : reject(new Error(`psql ended with ${code}: ${errors}`)),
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
    await expectStatus(200, request(0, admin, 'PUT', offer, { salePrice: '80.00' }));
    products.push(product.id);
  }
  await expectStatus(200, request(0, admin, 'POST', `/admin/campaigns/${campaign.id}/publish`));
  return { campaignId: campaign.id, products };
}

const oneOf = (campaignId, productId) => ({ campaignId, items: [{ productId, quantity: 1 }] });

const stockOf = (productId) =>
  psql(`SELECT on_hand_quantity || '/' || reserved_quantity FROM flashforge.inventory WHERE product_id = '${productId}'`);

/** Kills the instance while it owns a record of the table; returns the records that it still owned when it was dead. */
async function killWhileItOwns(instance, table) {
  // A dead owner's lease stays in the row. Only this instance's leases that have not run out count.
  const owned = `SELECT id FROM flashforge.${table}
                  WHERE locked_by LIKE '${instance}-%' AND locked_until > clock_timestamp()`;
  for (let attempt = 1; attempt <= 5; attempt++) {
    await waitFor(`${instance} owns a record of ${table}`, 30, async () => (await rows(owned)).length > 0);
    await compose('kill', '-s', 'SIGKILL', instance);
    const orphans = await rows(owned);
    if (orphans.length > 0) return orphans;
    console.log(`  ${instance} had just finished its record; started again for another attempt`);
    await compose('up', '-d', '--wait', '--no-recreate', instance);
  }
  throw new Error(`${instance} never owned a record of ${table} when it was killed`);
}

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
  check('Demo accounts, although three instances create them', await number('SELECT count(*) FROM flashforge.users'), 2);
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
  check('Events that the dead instance owned', orphanedEvents.length, atLeast(1));
  check('Requests repeated on another instance', failovers, atLeast(1));
  await waitFor('all payments decided', 120, async () => {
    const open = `SELECT count(*) FROM flashforge.outbox_events WHERE event_type = 'OrderCreated' AND status <> 'PROCESSED'`;
    return (await number(open)) === 0;
  });
  check(
    'Of them taken over and processed by another instance',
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

  step('Reservations run out while payments have no outcome; app-3 is killed while it reconciles one');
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
      const reservation = oneOf(other.campaignId, held);
      const { reservationId } = await expectStatus(201, send(i, session, 'POST', '/reservations', reservation, randomUUID()));
      await expectStatus(201, send(i, session, 'POST', '/orders', { reservationId }, randomUUID()));
    }),
  );
  const orphanedPayments = await killWhileItOwns('app-3', 'payment_attempts');
  check('Payments that the dead instance owned', orphanedPayments.length, atLeast(1));
  await waitFor('all payments voided', 150, async () => {
    return (await number(`SELECT count(*) FROM flashforge.payment_attempts WHERE status = 'VOIDED'`)) === HELD;
  });
  check(
    'Of them taken over and voided by another instance',
    await number(`SELECT count(*) FROM flashforge.payment_attempts
                   WHERE id IN (${list(orphanedPayments)}) AND status = 'VOIDED' AND locked_by IS NULL`),
    orphanedPayments.length,
  );
  check('Stock of the voided orders (on hand/reserved)', await stockOf(held), `${HELD}/0`);
  await waitFor('all reservations expired', 90, async () => (await stockOf(expiring)) === `${EXPIRING}/0`);
  check('Stock of the expired reservations (on hand/reserved)', await stockOf(expiring), `${EXPIRING}/0`);

  step('The whole database afterwards');
  check(
    'Payments without exactly one outcome event',
    await number(`SELECT count(*) FROM flashforge.payment_attempts p
                   WHERE (SELECT count(*) FROM flashforge.outbox_events e
                           WHERE e.event_type IN ('PaymentSucceeded', 'PaymentFailed', 'PaymentVoided')
                             AND e.aggregate_id IN (p.id, p.order_id)) <> 1`),
    0,
  );
  check(
    'Payments that the provider does not know once with the same outcome',
    await number(`SELECT count(*) FROM flashforge.payment_attempts p
                    FULL JOIN payment_simulator.simulated_payments s ON s.payment_attempt_id = p.id
                   WHERE p.status IS DISTINCT FROM s.status`),
    0,
  );
  check(
    'Dead letters',
    await number(`SELECT count(*) FROM flashforge.outbox_events WHERE status = 'DEAD_LETTER'`),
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
console.log(`\n${failures === 0 ? 'PASSED' : `FAILED (${failures})`} in ${Math.round((Date.now() - startedAt) / 1000)} s`);
process.exitCode = failures === 0 ? 0 : 1;
