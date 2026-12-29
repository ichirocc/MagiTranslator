# 高精度で訳す: まとめ訳（自動で作られた本文。訳して終わる。待ち受けなし）
import json, os, subprocess, sys
REQ = json.loads('["{\\"path\\": \\"/cmd\\", \\"body\\": {\\"req\\": \\"p\\", \\"cmd\\": \\"prepare\\", \\"args\\": {\\"model\\": \\"echo\\"}, \\"by\\": \\"user\\"}}", "{\\"path\\": \\"/translate\\", \\"body\\": {\\"id\\": \\"s0\\", \\"src\\": \\"ja\\", \\"tgt\\": \\"ne\\", \\"text\\": \\"明日の朝は九時に来てください。\\"}}", "{\\"path\\": \\"/translate\\", \\"body\\": {\\"id\\": \\"s1\\", \\"src\\": \\"ja\\", \\"tgt\\": \\"vi\\", \\"text\\": \\"昼ごはんは食べましたか。\\"}}", "{\\"path\\": \\"/translate\\", \\"body\\": {\\"id\\": \\"s2\\", \\"src\\": \\"ne\\", \\"tgt\\": \\"ja\\", \\"text\\": \\"म भोलि बिहान आउँछु।\\"}}", "{\\"path\\": \\"/translate\\", \\"body\\": {\\"id\\": \\"s3\\", \\"src\\": \\"vi\\", \\"tgt\\": \\"ja\\", \\"text\\": \\"Tôi hơi mệt một chút.\\"}}"]')
ECHO, REF, MAX_MIN = True, 'claude/project-thread-uc34lk', 60
SRC = "/tmp/magi_src"
subprocess.run("git init -q %s && cd %s && git fetch -q --depth 1 https://github.com/ichirocc/ColabMagi %s && git checkout -q FETCH_HEAD" % (SRC, SRC, REF), shell=True, check=True)
open("/tmp/requests.jsonl", "w", encoding="utf-8").write("\n".join(REQ))
env = dict(os.environ, MAGI_MAX_MIN=str(MAX_MIN), MAGI_STORE="/kaggle/input/*/models/{id}")
py = sys.executable
if ECHO:
    env["MAGI_ECHO"] = "1"
else:
    sys.path.insert(0, SRC + "/bigtr"); import kaggle_env
    r = kaggle_env.install("/tmp/magi_env", "/kaggle/input/*/engine")
    json.dump(r, open("/kaggle/working/engine.json", "w"))
    if not r["ok"]: raise SystemExit("engine")
    py = r["py"]
p = subprocess.run([py, SRC + "/bigtr/kaggle_batch.py", "/tmp/requests.jsonl", "/kaggle/working/replies.jsonl"], env=env, capture_output=True, text=True)
open("/kaggle/working/batch_log.txt", "w").write((p.stderr or "")[-6000:])
print((p.stdout or "").strip().split("\n")[-1])          # 数だけ（会話の文は出さない）
