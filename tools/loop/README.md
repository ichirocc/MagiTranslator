# Loop tools (checker false-alarm work)

One iteration = change the validator in both ports (Python `tools/eval/metrics.py`, Java `jane/ir/*`), then:

1. `python3 tools/loop/gate.py` — false alarms (`fa_count.py`) must not rise, no injected-error "missed" count may
   rise, metric tests, Java library test and Java/Python parity (0 mismatches) must pass.
2. `python3 tools/loop/gate.py --update` — record the new baseline (commit `baseline.json` with the change).
3. `tools/loop/ship.sh` — push the branch, wait for Release Build, merge into main, wait for main's build.

`python3 tools/loop/fa_count.py --json` lists the remaining false alarms by category with examples.
