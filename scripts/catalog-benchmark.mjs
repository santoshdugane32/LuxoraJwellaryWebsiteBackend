// Local Compose catalog benchmark. The destination is the staging proxy only.
import http from 'node:http';
import { performance } from 'node:perf_hooks';

const requests = Number(process.env.REQUESTS || 1000);
const concurrency = Number(process.env.CONCURRENCY || 100);
if (!Number.isSafeInteger(requests) || !Number.isSafeInteger(concurrency) ||
    requests < 1 || concurrency < 1) throw new Error('Invalid benchmark size');
const agent = new http.Agent({ keepAlive: true, maxSockets: concurrency });
const times = [];
const errors = new Map();
let next = 0, active = 0, peak = 0, connected = 0, peakConnected = 0;
function fetchPage(page) {
  return new Promise((resolve, reject) => {
    let counted = false, finished = false;
    const finish = () => {
      finished = true;
      if (counted) { connected--; counted = false; }
    };
    const req = http.get({ host: 'proxy', port: 8080, agent,
      path: `/api/products/catalog?page=${page}&size=48` }, res => {
      res.resume();
      res.on('end', () => { finish(); res.statusCode === 200 ? resolve() : reject(Error(`HTTP ${res.statusCode}`)); });
      res.on('error', error => { finish(); reject(error); });
    });
    req.on('socket', socket => {
      const mark = () => {
        if (finished) return;
        counted = true;
        connected++;
        peakConnected = Math.max(peakConnected, connected);
      };
      if (socket.connecting) socket.once('connect', mark);
      else mark();
    });
    req.setTimeout(30000, () => req.destroy(Error('timeout')));
    req.on('error', error => { finish(); reject(error); });
  });
}
try {
  for (let page = 0; page < 21; page++) await fetchPage(page);
  const start = performance.now();
  async function worker() {
    while (true) {
      const index = next++;
      if (index >= requests) return;
      const begin = performance.now();
      active++;
      peak = Math.max(peak, active);
      try { await fetchPage(index % 21); }
      catch (error) { errors.set(error.message, (errors.get(error.message) || 0) + 1); }
      finally { active--; times.push(performance.now() - begin); }
    }
  }
  await Promise.all(Array.from({ length: Math.min(requests, concurrency) }, worker));
  const seconds = (performance.now() - start) / 1000;
  times.sort((a, b) => a - b);
  const percentile = p => times[Math.min(times.length - 1, Math.floor(times.length * p))].toFixed(1);
  console.log(JSON.stringify({ requests, concurrency, peak, peakConnected, seconds: +seconds.toFixed(2),
    requestsPerSecond: +(requests / seconds).toFixed(1), p95ms: percentile(.95), p99ms: percentile(.99),
    errors: Object.fromEntries(errors) }, null, 2));
  if (errors.size) process.exitCode = 1;
} finally { agent.destroy(); }
