#!/usr/bin/env python3
"""Export a NeMo Parakeet TDT(-CTC) Japanese model for the app (magi.240, Ken 12-10: Parakeet 0.6B ja on the phone).

    python export_parakeet.py --model dena-ai/parakeet-tdt_ctc-0.6b-ja-dialogue --out out

Writes to --out:
    encoder.onnx        audio_signal f32[1,80,T] + length i64[1] -> outputs f32[1,1024,T'] + encoded_lengths   (NeMo export)
    decoder_joint.onnx  encoder_outputs f32[1,1024,1], targets i32[1,1], target_length i32[1], input_states_1/2
                        -> outputs f32[1,1,1,V+1+D], prednet_lengths, output_states_1/2                       (NeMo export)
    decoder.onnx        targets i32[1,1], h_in / c_in f32[L,1,H] -> pred f32[1,1,H], h_out, c_out    (magi.248)
    joint.onnx          encoder_frame f32[1,1,D], pred f32[1,1,H] -> logits f32[1,1,1,V+1+D]         (magi.248)
    *.int8.onnx         dynamic int8 (weights; the LSTM stays float); shipped: encoder, decoder, joint
    vocab.txt           one SentencePiece piece per line (id = line number); blank = len(vocab)
    mel_fb.bin          f32[80*257] mel filterbank of the model's preprocessor (row major)
    window.bin          f32[400] its analysis window
    config.json         preprocessing constants, durations, blank id, state shapes
The app reproduces the preprocessing (preemphasis, STFT, power, mel, log, per-feature normalisation) from these
files; reference_decode.py checks that reproduction against NeMo's preprocessor and the whole pipeline against
NeMo's transcribe().
"""
import argparse
import json
import os

import numpy as np
import torch


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)

    import nemo.collections.asr as nemo_asr
    m = nemo_asr.models.ASRModel.from_pretrained(a.model)
    m.eval()
    if hasattr(m, "change_decoding_strategy") and hasattr(m, "ctc_decoder"):
        m.change_decoding_strategy(decoder_type="rnnt")   # hybrid TDT-CTC: the TDT branch
    try:
        m.set_export_config({"decoder_type": "rnnt"})
    except Exception as e:
        print("set_export_config:", e)
    # offline encoder: no streaming cache inputs (bool("False") turned them on in the first try)
    m.encoder.export_cache_support = False

    f = m.preprocessor.featurizer
    cfg = m.cfg
    pre = cfg.preprocessor
    durations = list(cfg.get("model_defaults", {}).get("tdt_durations", [])) or list(cfg.decoding.get("durations", []))
    vocab = [m.tokenizer.ids_to_tokens([i])[0] for i in range(m.tokenizer.vocab_size)]
    with open(os.path.join(a.out, "vocab.txt"), "w", encoding="utf-8") as fo:
        fo.write("\n".join(vocab) + "\n")
    fb = f.fb.squeeze(0).detach().cpu().numpy().astype(np.float32)          # [80, 257]
    fb.tofile(os.path.join(a.out, "mel_fb.bin"))
    win = f.window.detach().cpu().numpy().astype(np.float32)
    win.tofile(os.path.join(a.out, "window.bin"))
    conf = {
        "model": a.model, "sample_rate": int(pre.sample_rate), "n_fft": int(f.n_fft), "hop": int(f.hop_length),
        "win_length": int(f.win_length), "features": int(fb.shape[0]), "preemph": float(f.preemph or 0.0),
        "log_zero_guard": float(f.log_zero_guard_value if not callable(f.log_zero_guard_value) else 2 ** -24),
        "normalize": str(pre.get("normalize", "per_feature")), "mag_power": float(f.mag_power),
        "center": True, "pad_mode": str(getattr(f, "stft_pad_mode", "constant") or "constant"),
        "exact_pad": bool(getattr(f, "exact_pad", False)),
        "durations": durations, "blank": len(vocab), "vocab_size": len(vocab),
        "pred_hidden": int(cfg.decoder.prednet.pred_hidden), "pred_layers": int(cfg.decoder.prednet.pred_rnn_layers),
        "subsampling": int(cfg.encoder.get("subsampling_factor", 8)), "d_model": int(cfg.encoder.d_model),
    }
    print(json.dumps(conf, indent=1))
    json.dump(conf, open(os.path.join(a.out, "config.json"), "w"), indent=1)

    # the export's input example is longer than the positional table (10073 vs 5073 frames): the table is widened
    # first (the shipped model then takes parts of any length the app cuts, 30 s at most)
    try:
        m.encoder.update_max_seq_length(seq_length=12000, device=next(m.parameters()).device)
    except Exception as e:
        print("update_max_seq_length:", e)
    # NeMo's own export: encoder-model.onnx and decoder_joint-model.onnx
    path = os.path.join(a.out, "model.onnx")
    m.export(path, onnx_opset_version=17, check_trace=False)
    for src, dst in (("encoder-model.onnx", "encoder.onnx"), ("decoder_joint-model.onnx", "decoder_joint.onnx")):
        s = os.path.join(a.out, src)
        if os.path.exists(s):
            os.replace(s, os.path.join(a.out, dst))
    print(sorted(os.listdir(a.out)))

    # magi.248: the prediction network and the joint as two models besides NeMo's decoder_joint. In greedy TDT the
    # prediction network's output only changes when a token is emitted: the app runs decoder.onnx once per token and
    # joint.int8.onnx once per frame (decoder_joint ran the LSTM again on every frame, blank or not)
    class PredNet(torch.nn.Module):
        def __init__(self, dec):
            super().__init__()
            self.dec = dec

        def forward(self, targets, h, c):          # targets i32[1,1], h / c f32[L,1,H]
            g, st = self.dec.predict(targets.long(), state=[h, c], add_sos=False, batch_size=None)
            return g, st[0], st[1]                  # g f32[1,1,H]

    class Joint(torch.nn.Module):
        def __init__(self, joint):
            super().__init__()
            self.j = joint

        def forward(self, f, g):                     # f f32[1,1,D] (one encoder frame), g f32[1,1,H]
            return self.j.joint(f, g)               # f32[1,1,1,V+1+durations]

    L, H, D = conf["pred_layers"], conf["pred_hidden"], conf["d_model"]
    with torch.inference_mode():
        tg = torch.tensor([[conf["blank"]]], dtype=torch.int32)
        hz = torch.zeros(L, 1, H)
        torch.onnx.export(PredNet(m.decoder).eval(), (tg, hz, hz), os.path.join(a.out, "decoder.onnx"), opset_version=17,
                          input_names=["targets", "h_in", "c_in"], output_names=["pred", "h_out", "c_out"], dynamo=False)
        g0, _, _ = PredNet(m.decoder).eval()(tg, hz, hz)
        torch.onnx.export(Joint(m.joint).eval(), (torch.zeros(1, 1, D), g0), os.path.join(a.out, "joint.onnx"), opset_version=17,
                          input_names=["encoder_frame", "pred"], output_names=["logits"], dynamo=False)

    import onnx
    from onnxruntime.quantization import quantize_dynamic, QuantType
    for name in ("encoder", "decoder_joint", "decoder", "joint"):
        src = os.path.join(a.out, name + ".onnx")
        g = onnx.load(src, load_external_data=False)
        print(name, [(i.name, [d.dim_param or d.dim_value for d in i.type.tensor_type.shape.dim]) for i in g.graph.input],
              "->", [o.name for o in g.graph.output])
        # the prediction network's LSTM stays float (the app's interpreter has LSTM, not DynamicQuantizeLSTM;
        # the decoder is small): only its MatMuls are quantised
        kw = {"op_types_to_quantize": ["MatMul"]} if name in ("decoder_joint", "decoder", "joint") else {}
        quantize_dynamic(src, os.path.join(a.out, name + ".int8.onnx"), weight_type=QuantType.QInt8,
                         use_external_data_format=False, **kw)
    for fn in sorted(os.listdir(a.out)):
        print(f"{fn}\t{os.path.getsize(os.path.join(a.out, fn)) / 1e6:.1f} MB")


if __name__ == "__main__":
    main()
