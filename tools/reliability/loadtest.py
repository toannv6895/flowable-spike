#!/usr/bin/env python3
"""Capacity probe (L80): fixed-concurrency load, honest denominator.

Usage: loadtest.py <base-url> <path> <concurrency> <seconds> [tenant]
Prints requests, ok/shed/error mix, req/s, p50/p95/p99 ms.
Dev-header identity (X-User/X-Tenant) matches the dev profile.
"""
import concurrent.futures, statistics, sys, time, urllib.request, urllib.error

base, path = sys.argv[1], sys.argv[2]
conc, seconds = int(sys.argv[3]), float(sys.argv[4])
tenant = sys.argv[5] if len(sys.argv) > 5 else "default"
deadline = time.time() + seconds
results = []

def one(i):
    lat = []
    codes = []
    n = 0
    while time.time() < deadline:
        req = urllib.request.Request(base + path, headers={
            "X-User": "loadtest", "X-Tenant": f"{tenant}-{i % 8}",
            "X-Groups": "admin"})
        start = time.time()
        try:
            with urllib.request.urlopen(req, timeout=10) as r:
                r.read(); codes.append(r.status)
        except urllib.error.HTTPError as e:
            e.read(); codes.append(e.code)
        except Exception:
            codes.append(0)
        lat.append((time.time() - start) * 1000)
        n += 1
    return lat, codes

t0 = time.time()
with concurrent.futures.ThreadPoolExecutor(max_workers=conc) as ex:
    for lat, codes in ex.map(one, range(conc)):
        results.append((lat, codes))
elapsed = time.time() - t0
all_lat = sorted(x for lat, _ in results for x in lat)
all_codes = [c for _, codes in results for c in codes]
total = len(all_codes)
def pct(p):
    return all_lat[min(total - 1, int(total * p))] if total else 0
from collections import Counter
print(f"concurrency={conc} seconds={seconds} elapsed={elapsed:.1f} "
      f"requests={total} req_per_s={total/elapsed:.1f} "
      f"p50_ms={pct(0.50):.1f} p95_ms={pct(0.95):.1f} "
      f"p99_ms={pct(0.99):.1f} codes={dict(Counter(all_codes))}")
