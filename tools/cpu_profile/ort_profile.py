"""Times Parakeet's encoder in onnxruntime, operator type by operator type, for the same input length as
examples/parakeet_bench (ENC_HASH): where our Rust interpreter is slower than onnxruntime (2026-12-28 plan:
use every CPU core). Usage: ort_profile.py <encoder.int8.onnx> <seconds> <threads>"""
import json, sys, time, collections
import numpy as np
import onnxruntime as ort

path, secs, threads = sys.argv[1], float(sys.argv[2]), int(sys.argv[3])
frames = int(secs * 100)
o = ort.SessionOptions()
o.intra_op_num_threads = threads
o.enable_profiling = True
s = ort.InferenceSession(path, o, providers=["CPUExecutionProvider"])
names = [i.name for i in s.get_inputs()]
feat = s.get_inputs()[0].shape[1] if isinstance(s.get_inputs()[0].shape[1], int) else 80
x = {names[0]: np.random.default_rng(1).standard_normal((1, feat, frames)).astype(np.float32),
     names[1]: np.array([frames], dtype=np.int64)}
s.run(None, x)  # warm-up
times = []
for _ in range(3):
    t = time.perf_counter(); s.run(None, x); times.append((time.perf_counter() - t) * 1000)
prof = s.end_profiling()
by = collections.Counter()
for e in json.load(open(prof)):
    if e.get("cat") == "Node" and e.get("name", "").endswith("_kernel_time"):
        by[e["args"]["op_name"]] += e["dur"] / 1000 / 4  # 4 runs profiled
print(f"onnxruntime {ort.__version__} {secs}s threads={threads}: runs {', '.join(f'{t:.0f}' for t in times)} ms")
for k, v in by.most_common(14):
    print(f"  {k} {v:.0f} ms")
