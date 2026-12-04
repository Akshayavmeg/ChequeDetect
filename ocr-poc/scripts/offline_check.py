"""Step 2 (run with --network none): load from local cache, run one generic non-cheque image, report timings/memory."""
import socket, time, psutil
from common import make_engine, generic_image

try:
    socket.create_connection(("huggingface.co", 443), timeout=3); print("NETWORK: reachable (NOT offline)")
except OSError:
    print("NETWORK: unreachable (offline confirmed)")
p = psutil.Process()
t = time.time(); ocr = make_engine(); load = time.time() - t
rss_load = p.memory_info().rss / 1e6
generic_image("/tmp/generic.png")
times = []
for i in range(6):
    t = time.time(); res = ocr.predict("/tmp/generic.png"); times.append(time.time() - t)
r = res[0]
print(f"load {load:.2f}s | RSS after load {rss_load:.0f} MB | peak RSS now {p.memory_info().rss/1e6:.0f} MB")
print(f"first inference {times[0]:.2f}s | warm mean {sum(times[1:])/5:.2f}s")
print(f"detected {len(r['rec_texts'])} lines:")
for tx, sc in zip(r["rec_texts"], r["rec_scores"]):
    print(f"  {sc:.3f}  {tx}")
