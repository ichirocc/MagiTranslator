"""Silero VAD v5 (MIT) for a whole part at once: app/src/main/resources/vad/silero_v5_part.onnx (PartVoice.java).

    python3 -I silero_part.py silero_vad.onnx OUT.onnx      # silero_vad.onnx of the silero-vad 5.1.2 wheel

Same weights and the same arithmetic as the 16 kHz half of that file, without its If nodes: frames [N, 576] (64 samples of
the frame before + 512) go in, the voice probability of each frame [N] comes out, the LSTM starting from nothing.
Needs onnx, numpy, onnxruntime; compares the two on made sounds before it writes.
"""
import hashlib, sys
import numpy as np, onnx, onnxruntime as ort
from onnx import TensorProto as T, helper as h, numpy_helper as nh

SHA = "2623a2953f6ff3d2c1e61740c6cdb7168133479b267dfef114a4a3cc5bdd788f"

def convert(src):
    branch = [a.g for n in src.graph.node if n.op_type == "If" for a in n.attribute if a.name == "then_branch"][0]
    w = {n.output[0].split("Inline_0__")[-1]: nh.to_array(n.attribute[0].t) for n in branch.node if n.op_type == "Constant"}
    gates = lambda x: np.concatenate([x[0:128], x[384:512], x[128:384]])   # PyTorch's i f c o -> ONNX's i o f c
    init, nodes = [], []
    def const(name, v):
        init.append(nh.from_array(np.ascontiguousarray(v), name)); return name
    def op(kind, ins, out, **kw):
        nodes.append(h.make_node(kind, ins, [out] if isinstance(out, str) else out, name=out if isinstance(out, str) else kind, **kw))
        return out if isinstance(out, str) else out[0]
    ints = lambda name, *v: const(name, np.array(v, np.int64))
    x = op("Pad", ["frames", ints("pads", 0, 0, 0, 64)], "padded", mode="reflect")
    x = op("Unsqueeze", [x, ints("one", 1)], "wave")
    x = op("Conv", [x, const("stft", w["stft.forward_basis_buffer"])], "spectrum", kernel_shape=[256], strides=[128], pads=[0, 0])
    re = op("Slice", [x, ints("zero", 0), ints("bins", 129), "one"], "re")
    im = op("Slice", [x, "bins", ints("all", 258), "one"], "im")
    two = const("two", np.float32(2))
    x = op("Sqrt", [op("Add", [op("Pow", [re, two], "re2"), op("Pow", [im, two], "im2")], "power")], "size")
    for i, stride in enumerate((1, 2, 2, 1)):
        k = f"encoder.{i}.reparam_conv."
        x = op("Conv", [x, const(f"w{i}", w[k + "weight"]), const(f"b{i}", w[k + "bias"])], f"conv{i}", kernel_shape=[3], strides=[stride], pads=[1, 1])
        x = op("Relu", [x], f"relu{i}")
    x = op("Transpose", [x], "steps", perm=[0, 2, 1])
    x = op("LSTM", [x, const("W", gates(w["decoder.rnn.weight_ih"])[None]), const("R", gates(w["decoder.rnn.weight_hh"])[None]),
                    const("B", np.concatenate([gates(w["decoder.rnn.bias_ih"]), gates(w["decoder.rnn.bias_hh"])])[None])], ["memory"], hidden_size=128)
    x = op("Relu", [op("Reshape", [x, ints("column", -1, 128, 1)], "features")], "relu4")
    x = op("Conv", [x, const("w4", w["decoder.decoder.2.weight"]), const("b4", w["decoder.decoder.2.bias"])], "logit", kernel_shape=[1])
    op("Reshape", [op("Sigmoid", [x], "p"), ints("flat", -1)], "voice")
    g = h.make_graph(nodes, "silero_v5_part", [h.make_tensor_value_info("frames", T.FLOAT, ["n", 576])],
                     [h.make_tensor_value_info("voice", T.FLOAT, ["n"])], init)
    m = h.make_model(g, opset_imports=[h.make_opsetid("", 16)], ir_version=8, producer_name="silero-vad 5.1.2 (MIT), silero_part.py")
    onnx.checker.check_model(m); return m

def frames(x):
    x = np.pad(x, (64, -len(x) % 512)).astype(np.float32)
    return np.stack([x[i:i + 576] for i in range(0, len(x) - 64, 512)])

def one_by_one(s, x):
    state, out = np.zeros((2, 1, 128), np.float32), []
    for f in frames(x):
        p, state = s.run(None, {"input": f[None], "state": state, "sr": np.array(16000)}); out.append(p[0, 0])
    return np.array(out)

if __name__ == "__main__":
    raw = open(sys.argv[1], "rb").read()
    assert hashlib.sha256(raw).hexdigest() == SHA, "another silero_vad.onnx"
    new = convert(onnx.load_from_string(raw)).SerializeToString()
    a, b, rng = ort.InferenceSession(raw), ort.InferenceSession(new), np.random.default_rng(1)
    for seconds, f0, voice, noise in ((3, 130, .1, 0), (1.3, 220, .01, .002), (2, 0, 0, .01), (.3, 0, 0, 0), (8, 180, .03, .003)):
        t = np.arange(int(16000 * seconds)) / 16000
        phase = 2 * np.pi * np.cumsum(f0 * (1 + .05 * np.sin(2 * np.pi * 3 * t))) / 16000
        x = voice * (.5 + .5 * np.sin(8 * np.pi * t)) * sum(np.sin(k * phase) / k * np.exp(-((k * f0 - 600) / 700) ** 2) for k in range(1, 25)) + rng.normal(0, 1, len(t)) * noise
        p, q = one_by_one(a, x), b.run(None, {"frames": frames(x)})[0]
        print(f"{seconds} s: highest {p.max():.4f}, difference {np.abs(p - q).max():.1e}")
        assert np.abs(p - q).max() < 1e-4
    open(sys.argv[2], "wb").write(new)
    print(sys.argv[2], len(new), hashlib.sha256(new).hexdigest())
