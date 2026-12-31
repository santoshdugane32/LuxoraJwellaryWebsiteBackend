"""Local staging browsing benchmark. Never points at a production host."""
import argparse
import asyncio
import collections
import time


async def run(users, concurrency, rounds):
    gate = asyncio.Semaphore(concurrency)
    durations = []
    end_to_end = []
    errors = collections.Counter()
    active = 0
    peak = 0
    started = time.perf_counter()

    async def request(page):
        nonlocal active, peak
        queued = time.perf_counter()
        async with gate:
            active += 1
            peak = max(peak, active)
            begin = time.perf_counter()
            writer = None
            try:
                reader, writer = await asyncio.wait_for(
                    asyncio.open_connection('127.0.0.1', 18080), 10)
                writer.write((f'GET /api/products/catalog?page={page}&size=48 HTTP/1.1\r\n'
                              'Host: localhost\r\nConnection: close\r\n\r\n').encode())
                await writer.drain()
                headers = await asyncio.wait_for(reader.readuntil(b'\r\n\r\n'), 15)
                lines = headers.split(b'\r\n')
                status = lines[0].split()[1].decode()
                fields = dict(line.split(b':', 1) for line in lines[1:] if b':' in line)
                fields = {k.lower(): v.strip() for k, v in fields.items()}
                if b'content-length' in fields:
                    await asyncio.wait_for(reader.readexactly(int(fields[b'content-length'])), 15)
                elif fields.get(b'transfer-encoding') == b'chunked':
                    while True:
                        size = int((await asyncio.wait_for(reader.readline(), 15)).split(b';')[0], 16)
                        if not size:
                            break
                        await asyncio.wait_for(reader.readexactly(size + 2), 15)
                else:
                    await asyncio.wait_for(reader.read(), 15)
                if status != '200':
                    errors[status] += 1
            except Exception as exc:
                errors[type(exc).__name__] += 1
            finally:
                durations.append(time.perf_counter() - begin)
                end_to_end.append(time.perf_counter() - queued)
                active -= 1
                if writer:
                    writer.close()
                    try:
                        await writer.wait_closed()
                    except OSError:
                        pass

    async def user(index):
        for turn in range(rounds):
            await request((index + turn) % 21)
            if turn + 1 < rounds:
                await asyncio.sleep(5)

    await asyncio.gather(*(user(i) for i in range(users)))
    elapsed = time.perf_counter() - started
    durations.sort()
    end_to_end.sort()
    def percentile(p):
        return durations[min(len(durations) - 1, int(len(durations) * p))] * 1000
    print(f'users={users} max_in_flight={concurrency} requests={len(durations)} '
          f'seconds={elapsed:.2f} requests_per_second={len(durations)/elapsed:.1f}')
    print(f'HTTP latency p95={percentile(.95):.1f}ms p99={percentile(.99):.1f}ms '
          f'errors={dict(errors)}')
    print(f'peak_client_requests={peak} end_to_end_p95_ms='
          f'{end_to_end[min(len(end_to_end)-1, int(len(end_to_end)*.95))]*1000:.1f}')
    print('HTTP latency excludes client queue time. End-to-end latency includes it.')
    return bool(errors)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--users', type=int, default=1000)
    parser.add_argument('--concurrency', type=int, default=100)
    parser.add_argument('--rounds', type=int, default=2)
    args = parser.parse_args()
    if min(args.users, args.concurrency, args.rounds) < 1:
        parser.error('All values must be positive')
    raise SystemExit(asyncio.run(run(args.users, args.concurrency, args.rounds)))
