// P22 load test for docs/spec.md AC-22 (k6). Run through deploy/loadtest/run-loadtest.sh, which seeds
// the load-test users, applies compose.loadtest.yaml, runs this script and cleans up afterwards.
//
//   k6 run -e BASE=https://18-136-182-249.sslip.io -e LT_PASSWORD=... -e LT_PIN=... -e OUT=summary.json ac22.js
// Stepped runs: -e USERS=200 -e RAMP=2m -e STEADY=3m (defaults 1000 users, 2m ramp, 5m steady); the
// transfer rates scale with USERS (red holds stay open: 15-minute hold). Transfers carry an X-Load-Lane header so
// the server access log (compose.loadtest.yaml) gives server-side latency per lane.
//
// Users lt0001..lt1000 (seed.sql). Each signal VU logs in as "its" user once and sends a behaviour
// batch every 2 s on the transfer screen (1,000 VUs after a 2-minute ramp). In the 5-minute steady
// window transfers run in three lanes, tagged so their latency is reported separately:
//   green  lt0201..lt0500 → lt0501..lt0800 (familiar, within baseline)            1 per second
//   red    lt0001..lt0200 → lt1000..lt0801 (new recipient + pasted account: hold)  200 holds stay open
//   assess lt0501..lt0600 → lt0001..lt0100 (new recipient, calm: Assess is called) 0.5 per second
// `rtt` measures the network round trip to a trivial endpoint, to separate network from server time.
import http from 'k6/http';
import { check, sleep } from 'k6';
import { scenario } from 'k6/execution';

const BASE = __ENV.BASE;
const PASSWORD = __ENV.LT_PASSWORD;
const PIN = __ENV.LT_PIN;
const USERS = Math.max(1, Math.min(1000, parseInt(__ENV.USERS || '1000', 10)));
const RAMP = __ENV.RAMP || '2m';
const STEADY = __ENV.STEADY || '5m';
const scale = USERS / 1000;
// Per-second rates at 1,000 users: green 1/s, red 1/s (200 holds), assess 0.5/s; never below 1 per 10 s.
const perMinute = (atFull) => Math.max(6, Math.round(atFull * 60 * scale));

export const options = {
  discardResponseBodies: false,
  scenarios: {
    signals: {
      executor: 'ramping-vus', exec: 'signals', startVUs: 0,
      stages: [{ duration: RAMP, target: USERS }, { duration: STEADY, target: USERS }, { duration: '20s', target: 0 }],
      gracefulRampDown: '10s', tags: { flow: 'signals' },
    },
    green: {
      executor: 'constant-arrival-rate', exec: 'green', startTime: RAMP, duration: STEADY,
      rate: perMinute(1), timeUnit: '1m', preAllocatedVUs: 20, maxVUs: 60, tags: { flow: 'green' },
    },
    red: {
      executor: 'constant-arrival-rate', exec: 'red', startTime: RAMP, duration: STEADY,
      rate: perMinute(1), timeUnit: '1m', preAllocatedVUs: 10, maxVUs: 40, tags: { flow: 'red' },
    },
    assess: {
      executor: 'constant-arrival-rate', exec: 'assess', startTime: RAMP, duration: STEADY,
      rate: perMinute(0.5), timeUnit: '1m', preAllocatedVUs: 10, maxVUs: 30, tags: { flow: 'assess' },
    },
    rtt: {
      executor: 'constant-arrival-rate', exec: 'rtt', startTime: RAMP, duration: STEADY,
      rate: 2, timeUnit: '1s', preAllocatedVUs: 4, maxVUs: 10, tags: { flow: 'rtt' },
    },
  },
  thresholds: {
    'http_req_failed{flow:signals}': ['rate<0.01'],
    'http_req_failed{flow:green}': ['rate<0.01'],
    'http_req_failed{flow:red}': ['rate<0.01'],
    'http_req_failed{flow:assess}': ['rate<0.01'],
    'http_req_duration{name:signal_batch}': ['p(95)>=0'],
    'http_req_duration{name:transfer,lane:green}': ['p(95)>=0'],
    'http_req_duration{name:transfer,lane:red}': ['p(95)>=0'],
    'http_req_duration{name:transfer,lane:assess}': ['p(95)>=0'],
    'http_req_duration{name:rtt}': ['p(95)>=0', 'med>=0'],
    checks: ['rate>0.99'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

const user = (n) => `lt${String(n).padStart(4, '0')}`;
const json = { headers: { 'Content-Type': 'application/json' } };

function login(n) {
  const res = http.post(`${BASE}/v1/auth/login`, JSON.stringify({ email: `${user(n)}@loadtest.invalid`, password: PASSWORD }),
    { ...json, tags: { name: 'login' } });
  check(res, { 'login 200': (r) => r.status === 200 });
  return res.status === 200 ? res.json('accessToken') : null;
}

const auth = (token, extra = {}) => ({ headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}`, ...extra } });

// Per-VU state of the signal flow.
let token = null;
let session = null;
let seq = 0;
let started = 0;

export function signals() {
  const n = ((__VU - 1) % USERS) + 1;
  if (!token) { token = login(n); if (!token) { sleep(2); return; } }
  if (!session) {
    const res = http.post(`${BASE}/v1/sessions`, '{}', { ...auth(token), tags: { name: 'session_open' } });
    check(res, { 'session 201': (r) => r.status === 201 });
    if (res.status !== 201) { sleep(2); return; }
    session = res.json('sessionId'); seq = 0; started = Date.now();
  }
  seq += 1;
  const body = { seq, events: [{ type: seq === 1 ? 'screen_view' : 'amount_edit', atMs: Date.now() - started }] };
  const res = http.post(`${BASE}/v1/sessions/${session}/signals`, JSON.stringify(body), { ...auth(token), tags: { name: 'signal_batch' } });
  check(res, { 'signal 202': (r) => r.status === 202 });
  sleep(2);
}

function transfer(lane, sender, recipient, amountMinor, signalsDto) {
  const t = login(sender);
  if (!t) return;
  const body = { recipient: user(recipient), amountMinor, note: 'loadtest', signals: signalsDto, pin: PIN };
  const res = http.post(`${BASE}/v1/transfers`, JSON.stringify(body),
    { ...auth(t, { 'Idempotency-Key': crypto.randomUUID(), 'X-Load-Lane': lane }), tags: { name: 'transfer', lane } });
  check(res, {
    [`${lane} 201`]: (r) => r.status === 201,
    [`${lane} expected status`]: (r) => r.status !== 201 || (lane === 'red' ? r.json('status') === 'HELD' : true),
  });
}

const CALM = { msFromOpenToConfirm: 9000, accountPasted: false, backgroundCount: 0, confirmAttempts: 1 };

export function green() {
  const i = scenario.iterationInTest % 300;            // senders lt0201..lt0500
  transfer('green', 201 + i, 501 + i, 5000000, CALM);
}

export function red() {
  const i = scenario.iterationInTest % 200;            // senders lt0001..lt0200, new recipients lt1000..lt0801 (one hold each)
  transfer('red', 1 + i, 1000 - i, 2000000, { msFromOpenToConfirm: 3000, accountPasted: true, backgroundCount: 0, confirmAttempts: 1 });
}

export function assess() {
  const i = scenario.iterationInTest % 100;            // senders lt0501..lt0600, new recipients lt0001..lt0100
  transfer('assess', 501 + i, 1 + i, 2000000, CALM);
}

export function rtt() {
  const res = http.get(`${BASE}/v1/features`, { tags: { name: 'rtt' } });
  check(res, { 'rtt 200': (r) => r.status === 200 });
}

export function handleSummary(data) {
  const out = {};
  out[__ENV.OUT || 'summary.json'] = JSON.stringify(data, null, 2);
  out.stdout = `\nk6 finished: ${data.metrics.iterations ? data.metrics.iterations.values.count : 0} iterations; full summary in ${__ENV.OUT || 'summary.json'}\n`;
  return out;
}
