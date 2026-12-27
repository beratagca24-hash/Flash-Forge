// FlashForge benchmark scenarios (TEST-008). One script, one scenario per run, chosen with SCENARIO:
//   warmup | baseline | rampup | spike | sustained
// Run through tests/performance/run.sh, which starts the isolated perf stack, seeds the customers and checks the
// database invariants afterwards. The thresholds are sanity checks of the contract (no unexpected status, no replay
// mismatch). CHECK_TARGETS=1 adds the MVP targets of documents/PerformanceBaseline.md §9 (PL-005), which hold for the
// reference machine described there only; that is why they are off by default.
import http from 'k6/http';
import { check, sleep } from 'k6';
import exec from 'k6/execution';
import { Counter, Trend } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://app:8080';
const METRICS_URL = __ENV.METRICS_URL || 'http://app:8081/actuator/prometheus';
const SCENARIO = __ENV.SCENARIO || 'baseline';
const RESULTS_DIR = __ENV.RESULTS_DIR || '/results';
const RUN_ID = __ENV.RUN_ID || `${Date.now()}`;

const CUSTOMER_COUNT = int('CUSTOMER_COUNT', 3000);
const CUSTOMER_PASSWORD = required('CUSTOMER_PASSWORD');
const ADMIN_EMAIL = __ENV.ADMIN_EMAIL || 'perf-admin@flashforge.local';
const ADMIN_PASSWORD = required('ADMIN_PASSWORD');

// Share of successful reservations that are sent again with the same key and body (replay check).
const REPLAY_RATIO = float('REPLAY_RATIO', 0.05);
// Attempts per idempotency key when the answer is 503 SERVICE_BUSY (same key, after Retry-After).
const MAX_ATTEMPTS = int('MAX_ATTEMPTS', 3);
// Large stock for the mixed scenarios, so that they measure the write path rather than a sold-out product.
const BULK_STOCK = int('BULK_STOCK', 1000000);
const LIMITED_MAX_PER_CUSTOMER = int('LIMITED_MAX_PER_CUSTOMER', 2);

const SPIKE_CUSTOMERS = int('SPIKE_CUSTOMERS', 2000);
const SPIKE_STOCK = int('SPIKE_STOCK', 500);
const SPIKE_GATE_SECONDS = int('SPIKE_GATE_SECONDS', 40);

const RAMP_RATES = (__ENV.RAMP_RATES || '25,50,100,200,400').split(',').map(Number);
const RAMP_STEP_SECONDS = int('RAMP_STEP_SECONDS', 60);
const BASELINE_RATE = int('BASELINE_RATE', 10);
const BASELINE_DURATION = __ENV.BASELINE_DURATION || '2m';
const SUSTAINED_RATE = int('SUSTAINED_RATE', 50);
const SUSTAINED_DURATION = __ENV.SUSTAINED_DURATION || '5m';
const MAX_VUS = int('MAX_VUS', 1000);
const POOL_SAMPLES_PER_SECOND = int('POOL_SAMPLES_PER_SECOND', 4);

// ---- metrics ------------------------------------------------------------------------------------------------
// Reservation outcomes: one count per logical request (idempotency key), after the 503 retries.
const resCreated = new Counter('res_created');
const resCreatedQuantity = new Counter('res_created_quantity');
const resInsufficientStock = new Counter('res_insufficient_stock');
const resLimitExceeded = new Counter('res_limit_exceeded');
const resServiceBusyFinal = new Counter('res_service_busy_final');
const resOtherError = new Counter('res_other_error');
const resUnknown = new Counter('res_unknown_outcome');
// Individual 503 answers (every attempt) and the retries they caused.
const serviceBusyResponses = new Counter('service_busy_responses');
const resRetries = new Counter('res_retries_after_503');
const replayOk = new Counter('res_replay_ok');
const replayMismatch = new Counter('res_replay_mismatch');
const readErrors = new Counter('read_errors');
const loginFailures = new Counter('login_failures');
const unexpectedStatus = new Counter('unexpected_status');
const spikeLate = new Counter('spike_late_arrivals');
// Spike: time from the common start instant until a buyer has its final answer (drain time of the burst).
const spikeCompletion = new Trend('spike_completion_ms', true);

// Pool samples from the scrape listener (instantaneous gauges, sampled several times a second).
const poolGauges = {};
for (const pool of ['http', 'worker', 'simulator']) {
    poolGauges[pool] = {
        active: new Trend(`pool_${pool}_active`),
        pending: new Trend(`pool_${pool}_pending`),
        acquireMaxMs: new Trend(`pool_${pool}_acquire_max_ms`, true),
    };
}
const tomcatBusyThreads = new Trend('tomcat_busy_threads');
const processCpu = new Trend('app_process_cpu_ratio');
// Counter deltas between setup() and teardown(), read from the application's own metrics.
const deltas = {};
for (const name of ['http_timeouts', 'worker_timeouts', 'simulator_timeouts', 'http_acquire_count',
    'worker_acquire_count', 'server_service_busy', 'server_transient_retries', 'server_reservation_busy',
    'server_reservation_created', 'server_reservations_expired', 'server_http_acquire_ms_total',
    'server_worker_acquire_ms_total']) {
    deltas[name] = new Counter(`delta_${name}`);
}

// ---- scenarios ----------------------------------------------------------------------------------------------
function rampStages() {
    const stages = [];
    for (const rate of RAMP_RATES) {
        stages.push({ target: rate, duration: '10s' });
        stages.push({ target: rate, duration: `${RAMP_STEP_SECONDS - 10}s` });
    }
    return stages;
}

function durationSeconds() {
    switch (SCENARIO) {
        case 'warmup': return 30;
        case 'baseline': return seconds(BASELINE_DURATION);
        case 'rampup': return RAMP_RATES.length * RAMP_STEP_SECONDS;
        case 'spike': return SPIKE_GATE_SECONDS + 60;
        case 'sustained': return seconds(SUSTAINED_DURATION);
        default: throw new Error(`Unknown SCENARIO ${SCENARIO}`);
    }
}

const loadScenarios = {
    warmup: { executor: 'constant-arrival-rate', rate: 20, timeUnit: '1s', duration: '30s',
        preAllocatedVUs: 50, maxVUs: 200, exec: 'shopper' },
    baseline: { executor: 'constant-arrival-rate', rate: BASELINE_RATE, timeUnit: '1s', duration: BASELINE_DURATION,
        preAllocatedVUs: 20, maxVUs: 100, exec: 'shopper' },
    rampup: { executor: 'ramping-arrival-rate', startRate: RAMP_RATES[0], timeUnit: '1s', stages: rampStages(),
        preAllocatedVUs: 100, maxVUs: MAX_VUS, exec: 'shopper' },
    spike: { executor: 'per-vu-iterations', vus: SPIKE_CUSTOMERS, iterations: 1,
        maxDuration: `${SPIKE_GATE_SECONDS + 120}s`, exec: 'flashSaleBuyer' },
    sustained: { executor: 'constant-arrival-rate', rate: SUSTAINED_RATE, timeUnit: '1s', duration: SUSTAINED_DURATION,
        preAllocatedVUs: 200, maxVUs: MAX_VUS, exec: 'shopper' },
};

const reportedNames = ['csrf', 'login', 'campaigns_active', 'products_list', 'product_detail', 'reserve',
    'reserve_retry', 'reserve_replay'];
const thresholds = {
    // Invariant-style checks only (see the header comment).
    unexpected_status: ['count==0'],
    res_replay_mismatch: ['count==0'],
    res_other_error: ['count==0'],
    login_failures: ['count==0'],
    // Always-true thresholds: they only make k6 keep these sub-metrics in the summary.
    'http_req_duration{kind:api}': ['max>=0'],
    'http_reqs{kind:api}': ['count>=0'],
};
for (const name of reportedNames) {
    thresholds[`http_req_duration{name:${name}}`] = ['max>=0'];
    thresholds[`http_reqs{name:${name}}`] = ['count>=0'];
}
// MVP targets (PL-005): derived from the measured baseline, see documents/PerformanceBaseline.md §9.
const targets = {
    baseline: {
        'http_req_duration{kind:api}': ['p(95)<50', 'p(99)<100'],
        'http_req_duration{name:reserve}': ['p(95)<75', 'p(99)<100'],
        service_busy_responses: ['count==0'],
        'dropped_iterations{scenario:baseline}': ['count==0'],
    },
    sustained: {
        'http_req_duration{kind:api}': ['p(95)<75', 'p(99)<150'],
        'http_req_duration{name:reserve}': ['p(95)<100', 'p(99)<150'],
        service_busy_responses: ['count==0'],
        'dropped_iterations{scenario:sustained}': ['count==0'],
    },
    spike: {
        'http_req_duration{name:reserve}': ['p(99)<10000'],
        spike_completion_ms: ['max<10000'],
        res_service_busy_final: ['count==0'],
    },
};
if (__ENV.CHECK_TARGETS === '1') {
    Object.assign(thresholds, targets[SCENARIO] || {});
}
if (SCENARIO === 'rampup') {
    for (let i = 1; i <= RAMP_RATES.length; i++) {
        thresholds[`http_req_duration{name:reserve,stage:s${i}}`] = ['max>=0'];
        thresholds[`http_reqs{kind:api,stage:s${i}}`] = ['count>=0'];
        thresholds[`service_busy_responses{stage:s${i}}`] = ['count>=0'];
    }
}

export const options = {
    scenarios: {
        [SCENARIO]: loadScenarios[SCENARIO],
        pools: { executor: 'constant-arrival-rate', rate: POOL_SAMPLES_PER_SECOND, timeUnit: '1s',
            duration: `${durationSeconds()}s`, preAllocatedVUs: 2, maxVUs: 4, exec: 'samplePools' },
    },
    thresholds,
    // Each VU is one customer and logs in once; its session cookie must survive between iterations.
    noCookiesReset: true,
    setupTimeout: '120s',
    teardownTimeout: '60s',
    summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max', 'count'],
};

// 409 and 503 are part of the contract under load; they are counted by class, not as transport failures.
http.setResponseCallback(http.expectedStatuses(200, 201, 204, 409));

// ---- setup: catalog data through the real admin API -----------------------------------------------------------
export function setup() {
    const before = scrape();
    const admin = login(ADMIN_EMAIL, ADMIN_PASSWORD, 'admin');
    if (!admin) {
        exec.test.abort('Admin login failed');
    }
    const suffix = `${SCENARIO}-${RUN_ID}`;
    let data;
    if (SCENARIO === 'spike') {
        const product = createProduct(suffix, 'S', SPIKE_STOCK);
        const campaign = createCampaign(`Spike ${suffix}`, [{ productId: product, maxQuantityPerCustomer: 1 }]);
        data = { campaign, products: [product], spikeStock: SPIKE_STOCK,
            gateAt: Date.now() + SPIKE_GATE_SECONDS * 1000 };
    } else {
        const bulk = createProduct(suffix, 'B', BULK_STOCK);
        const limited = createProduct(suffix, 'L', BULK_STOCK);
        const campaign = createCampaign(`Load ${suffix}`, [
            { productId: bulk, maxQuantityPerCustomer: null },
            { productId: limited, maxQuantityPerCustomer: LIMITED_MAX_PER_CUSTOMER },
        ]);
        data = { campaign, products: [bulk, limited], bulk, limited };
    }
    http.cookieJar().clear(BASE_URL);
    // Only the counter values: setup data is copied into every VU.
    data.before = before ? counterSnapshot(before) : null;
    data.startedAt = Date.now();
    data.scenario = SCENARIO;
    return data;
}

function createProduct(suffix, kind, stock) {
    const sku = `PERF-${kind}-${suffix}`.slice(0, 64);
    const product = adminCall('POST', '/api/v1/admin/products',
        { sku, name: `Perf ${kind} ${suffix}`, unitPrice: '100.00', currency: 'TRY' }, 201);
    adminCall('POST', `/api/v1/admin/inventory/${product.id}/adjustments`,
        { delta: stock, reason: `TEST-008 benchmark stock (${suffix})` }, 200, crypto.randomUUID());
    return product.id;
}

function createCampaign(name, offers) {
    const now = Date.now();
    const campaign = adminCall('POST', '/api/v1/admin/campaigns', {
        name, startsAt: new Date(now - 60000).toISOString(), endsAt: new Date(now + 6 * 3600000).toISOString(),
    }, 201);
    for (const offer of offers) {
        adminCall('PUT', `/api/v1/admin/campaigns/${campaign.id}/products/${offer.productId}`,
            { salePrice: '80.00', maxQuantityPerCustomer: offer.maxQuantityPerCustomer }, 200);
    }
    adminCall('POST', `/api/v1/admin/campaigns/${campaign.id}/publish`, null, 200);
    return campaign.id;
}

function adminCall(method, path, body, expected, idempotencyKey) {
    const headers = { 'X-XSRF-TOKEN': csrfToken() };
    if (body !== null) {
        headers['Content-Type'] = 'application/json';
    }
    if (idempotencyKey) {
        headers['Idempotency-Key'] = idempotencyKey;
    }
    const res = http.request(method, `${BASE_URL}${path}`, body === null ? null : JSON.stringify(body),
        { headers, tags: { kind: 'setup', name: 'admin' } });
    if (res.status !== expected) {
        exec.test.abort(`${method} ${path} returned ${res.status}: ${res.body}`);
    }
    return res.json();
}

// ---- customer session ------------------------------------------------------------------------------------------
let session = null; // per VU: { email } once logged in

function customerEmail() {
    const index = ((exec.vu.idInTest - 1) % CUSTOMER_COUNT) + 1;
    return `perf-customer-${String(index).padStart(5, '0')}@flashforge.local`;
}

function csrfToken() {
    const cookies = http.cookieJar().cookiesForURL(BASE_URL);
    return cookies['XSRF-TOKEN'] ? cookies['XSRF-TOKEN'][0] : '';
}

/** As the SPA does: CSRF cookie, login (new session and token), then the token of the new session. */
function login(email, password, kind) {
    http.get(`${BASE_URL}/api/v1/auth/csrf`, { tags: { kind, name: 'csrf' } });
    const res = http.post(`${BASE_URL}/api/v1/auth/login`, JSON.stringify({ email, password }), {
        headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrfToken() },
        tags: { kind, name: 'login' },
    });
    if (res.status !== 200) {
        loginFailures.add(1);
        return false;
    }
    http.get(`${BASE_URL}/api/v1/auth/csrf`, { tags: { kind, name: 'csrf' } });
    return true;
}

function ensureSession() {
    if (session === null) {
        const email = customerEmail();
        if (!login(email, CUSTOMER_PASSWORD, 'api')) {
            return false;
        }
        session = { email };
    }
    return true;
}

// ---- reservation with classification, 503 retries and replay ---------------------------------------------------
function reserve(campaignId, productId, quantity) {
    const key = crypto.randomUUID();
    const body = JSON.stringify({ campaignId, items: [{ productId, quantity }] });
    let res;
    for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
        res = http.post(`${BASE_URL}/api/v1/reservations`, body, {
            headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrfToken(), 'Idempotency-Key': key },
            tags: { kind: 'api', name: attempt === 1 ? 'reserve' : 'reserve_retry' },
            timeout: '30s',
        });
        if (res.status !== 503) {
            break;
        }
        serviceBusyResponses.add(1);
        if (attempt < MAX_ATTEMPTS) {
            resRetries.add(1);
            sleep(Number(res.headers['Retry-After'] || 1));
        }
    }
    classify(res, quantity);
    if (res.status === 201 && Math.random() < REPLAY_RATIO) {
        replay(key, body, res);
    }
    return res;
}

function classify(res, quantity) {
    const code = problemCode(res);
    if (res.status === 201) {
        resCreated.add(1);
        resCreatedQuantity.add(quantity);
    } else if (res.status === 409 && code === 'INSUFFICIENT_STOCK') {
        resInsufficientStock.add(1);
    } else if (res.status === 409 && code === 'CUSTOMER_LIMIT_EXCEEDED') {
        resLimitExceeded.add(1);
    } else if (res.status === 503 && code === 'SERVICE_BUSY') {
        resServiceBusyFinal.add(1);
    } else if (res.status === 0) {
        // Timeout or connection error: the request may or may not have been committed.
        resUnknown.add(1);
    } else {
        resOtherError.add(1);
        unexpectedStatus.add(1);
        console.warn(`reserve: unexpected ${res.status} ${code || ''} ${String(res.body).slice(0, 200)}`);
    }
}

function replay(key, body, original) {
    const res = http.post(`${BASE_URL}/api/v1/reservations`, body, {
        headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrfToken(), 'Idempotency-Key': key },
        tags: { kind: 'api', name: 'reserve_replay' },
        timeout: '30s',
    });
    if (res.status === 503) {
        serviceBusyResponses.add(1);
        return; // safe to give up: a replay never creates anything
    }
    const ok = check(res, {
        'replay 201': (r) => r.status === 201,
        'replay header': (r) => r.headers['Idempotent-Replayed'] === 'true',
        'replay same reservation': (r) => safeJson(r).reservationId === safeJson(original).reservationId,
    });
    (ok ? replayOk : replayMismatch).add(1);
}

function problemCode(res) {
    if (res.status < 400) {
        return null;
    }
    return safeJson(res).code || null;
}

function safeJson(res) {
    try {
        return res.json() || {};
    } catch (e) {
        return {};
    }
}

function read(path, name) {
    const res = http.get(`${BASE_URL}${path}`, { tags: { kind: 'api', name } });
    if (res.status === 503) {
        serviceBusyResponses.add(1);
    } else if (res.status !== 200) {
        readErrors.add(1);
        unexpectedStatus.add(1);
        console.warn(`${name}: unexpected ${res.status}`);
    }
    return res;
}

// ---- scenario functions ----------------------------------------------------------------------------------------
/** Mixed storefront traffic: two reads, one detail, one reservation (80% unlimited offer, 20% limited offer). */
export function shopper(data) {
    if (SCENARIO === 'rampup') {
        const elapsed = (Date.now() - data.startedAt) / 1000;
        exec.vu.metrics.tags.stage = `s${Math.min(RAMP_RATES.length, Math.floor(elapsed / RAMP_STEP_SECONDS) + 1)}`;
    }
    if (!ensureSession()) {
        return;
    }
    read('/api/v1/campaigns/active', 'campaigns_active');
    read('/api/v1/products?page=0&size=20', 'products_list');
    const limited = Math.random() < 0.2;
    const productId = limited ? data.limited : data.bulk;
    read(`/api/v1/products/${productId}`, 'product_detail');
    reserve(data.campaign, productId, limited ? 1 : 1 + Math.floor(Math.random() * 2));
}

/** Flash sale moment: every customer logs in first, waits for the same instant, then reserves one unit. */
export function flashSaleBuyer(data) {
    if (!ensureSession()) {
        return;
    }
    const wait = (data.gateAt - Date.now()) / 1000;
    if (wait > 0) {
        sleep(wait);
    } else {
        spikeLate.add(1);
    }
    reserve(data.campaign, data.products[0], 1);
    spikeCompletion.add(Date.now() - data.gateAt);
}

// ---- pool sampling ---------------------------------------------------------------------------------------------
export function samplePools() {
    const metrics = scrape();
    if (!metrics) {
        return;
    }
    for (const pool of ['http', 'worker', 'simulator']) {
        const label = `pool="flashforge-${pool}"`;
        addIfPresent(poolGauges[pool].active, value(metrics, 'hikaricp_connections_active', label));
        addIfPresent(poolGauges[pool].pending, value(metrics, 'hikaricp_connections_pending', label));
        addIfPresent(poolGauges[pool].acquireMaxMs,
            value(metrics, 'hikaricp_connections_acquire_seconds_max', label) * 1000);
    }
    addIfPresent(tomcatBusyThreads, value(metrics, 'tomcat_threads_busy_threads', ''));
    addIfPresent(processCpu, value(metrics, 'process_cpu_usage', ''));
}

function addIfPresent(trend, sample) {
    if (!Number.isNaN(sample)) {
        trend.add(sample);
    }
}

function scrape() {
    const res = http.get(METRICS_URL, { tags: { kind: 'metrics', name: 'metrics' }, timeout: '10s' });
    return res.status === 200 ? res.body : null;
}

/** Sum of every sample of a metric whose labels contain the given fragment (NaN when there is none). */
function value(text, metric, labelFragment) {
    let sum = 0;
    let found = false;
    for (const line of text.split('\n')) {
        if (!line.startsWith(metric) || line.startsWith('#')) {
            continue;
        }
        const rest = line.slice(metric.length);
        if (rest[0] !== '{' && rest[0] !== ' ') {
            continue; // another metric with the same prefix
        }
        if (labelFragment && !rest.includes(labelFragment)) {
            continue;
        }
        sum += parseFloat(rest.slice(rest.lastIndexOf(' ') + 1));
        found = true;
    }
    return found ? sum : NaN;
}

function counterSnapshot(text) {
    const pool = (name, p) => value(text, name, `pool="flashforge-${p}"`) || 0;
    return {
        http_timeouts: pool('hikaricp_connections_timeout_total', 'http'),
        worker_timeouts: pool('hikaricp_connections_timeout_total', 'worker'),
        simulator_timeouts: pool('hikaricp_connections_timeout_total', 'simulator'),
        http_acquire_count: pool('hikaricp_connections_acquire_seconds_count', 'http'),
        worker_acquire_count: pool('hikaricp_connections_acquire_seconds_count', 'worker'),
        server_http_acquire_ms_total: pool('hikaricp_connections_acquire_seconds_sum', 'http') * 1000,
        server_worker_acquire_ms_total: pool('hikaricp_connections_acquire_seconds_sum', 'worker') * 1000,
        server_service_busy: value(text, 'flashforge_http_service_busy_total', '') || 0,
        server_transient_retries: value(text, 'flashforge_db_transient_retry_total', '') || 0,
        server_reservation_busy: value(text, 'flashforge_reservation_create_seconds_count', 'outcome="busy"') || 0,
        server_reservation_created: value(text, 'flashforge_reservation_create_seconds_count', 'outcome="created"') || 0,
        server_reservations_expired: value(text, 'flashforge_reservation_expired_total', '') || 0,
    };
}

export function teardown(data) {
    const after = scrape();
    if (!data.before || !after) {
        console.warn('teardown: metrics scrape failed; counter deltas are missing');
        return;
    }
    const a = counterSnapshot(after);
    const b = data.before;
    for (const name of Object.keys(deltas)) {
        deltas[name].add(Math.max(0, a[name] - b[name]));
    }
}

// ---- summary ---------------------------------------------------------------------------------------------------
export function handleSummary(summary) {
    const setupData = summary.setup_data || {};
    const count = (name) => (summary.metrics[name] ? summary.metrics[name].values.count : 0);
    const env = [
        `SCENARIO=${SCENARIO}`,
        `CAMPAIGN_ID=${setupData.campaign || ''}`,
        `PRODUCT_IDS=${(setupData.products || []).join(',')}`,
        `SPIKE_STOCK=${setupData.spikeStock || 0}`,
        `CREATED_COUNT=${count('res_created')}`,
        `CREATED_QUANTITY=${count('res_created_quantity')}`,
        `UNKNOWN_COUNT=${count('res_unknown_outcome')}`,
        `REPLAY_MISMATCH=${count('res_replay_mismatch')}`,
    ].join('\n') + '\n';
    const base = `${RESULTS_DIR}/${RUN_ID}-${SCENARIO}`;
    if (summary.setup_data) {
        delete summary.setup_data.before;
    }
    return {
        stdout: textSummary(summary),
        [`${base}-summary.json`]: JSON.stringify(summary, null, 2),
        [`${base}-summary.txt`]: textSummary(summary),
        [`${base}-counts.env`]: env,
    };
}

function textSummary(summary) {
    const m = summary.metrics;
    const lines = [`FlashForge k6 summary: scenario=${SCENARIO} run=${RUN_ID}`, ''];
    const trend = (key) => {
        const v = m[key] && m[key].values;
        if (!v) {
            return null;
        }
        const f = (x) => (x === undefined ? '-' : x.toFixed(1));
        return `n=${v.count} avg=${f(v.avg)} p50=${f(v.med)} p90=${f(v['p(90)'])} p95=${f(v['p(95)'])} `
            + `p99=${f(v['p(99)'])} max=${f(v.max)}`;
    };
    // k6's rate divides by the whole test duration (setup included); a stage lasts RAMP_STEP_SECONDS.
    const rate = (key) => (m[key] ? `${m[key].values.count} (${m[key].values.rate.toFixed(1)}/s over the test)` : '-');
    const stageRate = (key) => (m[key]
        ? `${m[key].values.count} (${(m[key].values.count / RAMP_STEP_SECONDS).toFixed(1)}/s in the stage)` : '-');
    lines.push(`http_reqs{kind:api}: ${rate('http_reqs{kind:api}')}`);
    lines.push(`http_req_duration{kind:api} ms: ${trend('http_req_duration{kind:api}')}`);
    for (const name of reportedNames) {
        const t = trend(`http_req_duration{name:${name}}`);
        if (t && !t.startsWith('n=0')) {
            lines.push(`  ${name} ms: ${t} | reqs ${rate(`http_reqs{name:${name}}`)}`);
        }
    }
    if (SCENARIO === 'rampup') {
        for (let i = 1; i <= RAMP_RATES.length; i++) {
            lines.push(`  stage s${i} (${RAMP_RATES[i - 1]} it/s): reserve ms ${trend(`http_req_duration{name:reserve,stage:s${i}}`)}`
                + ` | api reqs ${stageRate(`http_reqs{kind:api,stage:s${i}}`)}`
                + ` | 503 ${m[`service_busy_responses{stage:s${i}}`] ? m[`service_busy_responses{stage:s${i}}`].values.count : 0}`);
        }
    }
    lines.push('');
    for (const key of Object.keys(m).sort()) {
        if (key.startsWith('res_') || key.startsWith('delta_') || ['service_busy_responses', 'read_errors',
            'login_failures', 'unexpected_status', 'spike_late_arrivals', 'dropped_iterations'].includes(key)) {
            lines.push(`${key}: ${m[key].values.count}`);
        }
    }
    lines.push('');
    for (const key of Object.keys(m).sort()) {
        if (key.startsWith('pool_') || ['tomcat_busy_threads', 'app_process_cpu_ratio', 'spike_completion_ms']
            .includes(key)) {
            const v = m[key].values;
            lines.push(`${key}: avg=${v.avg.toFixed(2)} p95=${v['p(95)'].toFixed(2)} max=${v.max.toFixed(2)} (samples ${v.count})`);
        }
    }
    lines.push('');
    for (const [name, t] of Object.entries(summary.root_group.checks || {})) {
        lines.push(`check ${t.name}: passes=${t.passes} fails=${t.fails}`);
    }
    for (const [key, metric] of Object.entries(m)) {
        if (metric.thresholds) {
            for (const [expr, result] of Object.entries(metric.thresholds)) {
                if (!result.ok) {
                    lines.push(`THRESHOLD FAILED: ${key} ${expr}`);
                }
            }
        }
    }
    return lines.join('\n') + '\n';
}

// ---- helpers ---------------------------------------------------------------------------------------------------
function int(name, fallback) {
    return __ENV[name] ? parseInt(__ENV[name], 10) : fallback;
}

function float(name, fallback) {
    return __ENV[name] ? parseFloat(__ENV[name]) : fallback;
}

function required(name) {
    if (!__ENV[name]) {
        throw new Error(`${name} must be set`);
    }
    return __ENV[name];
}

function seconds(duration) {
    const match = /^(\d+)(s|m)$/.exec(duration);
    if (!match) {
        throw new Error(`Use a duration like 90s or 5m, not ${duration}`);
    }
    return Number(match[1]) * (match[2] === 'm' ? 60 : 1);
}
