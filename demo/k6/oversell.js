// Overselling scene of the demo (DOC-004): many customers reserve the same product at the same instant. The customer
// (login, common start, reservation with an Idempotency-Key, 503 retry, replay check) is the one of the benchmark.
// The product and the campaign come from demo/scenes/oversell.sh.
import { flashSaleBuyer, options as benchmark } from '/benchmark/flashforge.js';

export { flashSaleBuyer };

export const options = {
    scenarios: { spike: benchmark.scenarios.spike },
    noCookiesReset: true,
};

export function setup() {
    return {
        campaign: __ENV.CAMPAIGN_ID,
        products: [__ENV.PRODUCT_ID],
        gateAt: Date.now() + Number(__ENV.SPIKE_GATE_SECONDS) * 1000,
    };
}

export function handleSummary(summary) {
    const values = (name) => (summary.metrics[name] ? summary.metrics[name].values : {});
    const count = (name) => values(name).count || 0;
    return {
        stdout: [
            `CREATED=${count('res_created')}`,
            `CREATED_QUANTITY=${count('res_created_quantity')}`,
            `SOLD_OUT=${count('res_insufficient_stock')}`,
            `UNKNOWN=${count('res_unknown_outcome')}`,
            `UNEXPECTED=${count('res_other_error') + count('res_limit_exceeded') + count('res_service_busy_final')
                + count('login_failures') + count('res_replay_mismatch')}`,
            `LATE=${count('spike_late_arrivals')}`,
            `BURST_MS=${Math.round(values('spike_completion_ms').max || 0)}`,
        ].join('\n') + '\n',
    };
}
