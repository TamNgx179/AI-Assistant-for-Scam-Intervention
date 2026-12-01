"""Server-side latency from the load-test Tomcat access log (P22, run-loadtest.sh).

Line format (compose.loadtest.yaml): <start epoch ms> <method> <path> <status> <X-Load-Lane or -> <ms>
Usage: python latency.py access.log [--from-ms EPOCH_MS] > latency.json
Prints, per endpoint group (and per lane for transfers): count, p50, p95, p99, max (ms), 5xx count.
"""
import json
import math
import re
import sys


def percentile(sorted_values, p):
    if not sorted_values:
        return None
    # Nearest-rank: the smallest value with at least p % of the values at or below it.
    rank = max(1, math.ceil(p / 100 * len(sorted_values)))
    return sorted_values[rank - 1]


def group(method, path, lane):
    if method == 'POST' and path == '/v1/transfers':
        return 'transfer:' + (lane if lane and lane != '-' else 'other')
    if method == 'POST' and re.fullmatch(r'/v1/sessions/[0-9a-f-]+/signals', path):
        return 'signal_batch'
    if method == 'POST' and path == '/v1/sessions':
        return 'session_open'
    if method == 'POST' and path == '/v1/auth/login':
        return 'login'
    if method == 'GET' and path == '/v1/features':
        return 'features'
    return None


def main(argv):
    path = argv[1]
    start = int(argv[argv.index('--from-ms') + 1]) if '--from-ms' in argv else 0
    groups = {}
    with open(path, encoding='utf-8', errors='replace') as log:
        for line in log:
            parts = line.split()
            if len(parts) != 6:
                continue
            at, method, url, status, lane, ms = parts
            if not at.isdigit() or int(at) < start:
                continue
            name = group(method, url.split('?')[0], lane)
            if name is None:
                continue
            g = groups.setdefault(name, {'ms': [], 'errors_5xx': 0, 'status': {}})
            g['ms'].append(float(ms))
            g['status'][status] = g['status'].get(status, 0) + 1
            if status.startswith('5'):
                g['errors_5xx'] += 1
    out = {}
    for name, g in sorted(groups.items()):
        values = sorted(g['ms'])
        out[name] = {'count': len(values), 'p50': percentile(values, 50), 'p95': percentile(values, 95),
                     'p99': percentile(values, 99), 'max': values[-1], 'errors_5xx': g['errors_5xx'], 'status': g['status']}
    json.dump(out, sys.stdout, indent=2)
    print()


if __name__ == '__main__':
    main(sys.argv)
