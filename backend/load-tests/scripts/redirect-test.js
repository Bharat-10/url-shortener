// k6 load test for the redirect endpoint: GET /{code}
// Run (from load-tests): k6 run -e CODE=<shortCode> scripts/redirect-test.js
import http from 'k6/http';
import { check } from 'k6';

const CODE = __ENV.CODE || '1Tq1E7p';
const BASE = __ENV.BASE_URL || 'http://localhost:8080';

export const options = {
  vus: 50,            // 50 concurrent users
  duration: '30s',
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export default function () {
  // redirects: 0 -> measure OUR 302 response, not the site it points to
  const res = http.get(`${BASE}/${CODE}`, { redirects: 0 });
  check(res, { 'status is 302': (r) => r.status === 302 });
}
