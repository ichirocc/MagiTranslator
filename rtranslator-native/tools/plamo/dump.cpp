// arm64 reference dump for the Rust port: runs one prompt through PLaMo with the engine's context settings and
// writes every intermediate tensor of the prompt pass (name, ggml type, ne[4], raw data) and the greedy tokens.
// usage: dump model.gguf prompt.txt out.bin [threads] [n_gen] [decode_out.bin]
// (decode_out.bin: the tensors of the first one-token decode pass, which runs the GEMV kernels)
#include "llama.h"
#include "ggml.h"
#include "ggml-backend.h"
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>
static FILE *g_out = nullptr;
static int g_pass = 0;
static bool cb(struct ggml_tensor *t, bool ask, void *) {
    if (ask) return g_out != nullptr;
    if (!g_out) return true;
    if (t->op == GGML_OP_ROPE && g_pass == 0) {
        const int32_t *ip = (const int32_t *) t->op_params; float fp[6]; memcpy(fp, ip + 5, sizeof fp);
        fprintf(stderr, "rope %s n_dims=%d mode=%d n_ctx_orig=%d freq_base=%.9g freq_scale=%.9g ext_factor=%.9g attn_factor=%.9g beta_fast=%.9g beta_slow=%.9g\n",
                t->name, ip[1], ip[2], ip[4], fp[0], fp[1], fp[2], fp[3], fp[4], fp[5]);
    }
    size_t n = ggml_nbytes(t);
    std::vector<char> buf(n);
    ggml_backend_tensor_get(t, buf.data(), 0, n);
    uint32_t nl = strlen(t->name); fwrite(&nl, 4, 1, g_out); fwrite(t->name, 1, nl, g_out);
    uint32_t ty = t->type; fwrite(&ty, 4, 1, g_out);
    for (int i = 0; i < 4; i++) { int64_t v = t->ne[i]; fwrite(&v, 8, 1, g_out); }
    for (int i = 0; i < 4; i++) { uint64_t v = t->nb[i]; fwrite(&v, 8, 1, g_out); }
    uint64_t sz = n; fwrite(&sz, 8, 1, g_out); fwrite(buf.data(), 1, n, g_out);
    return true;
}
int main(int argc, char **argv) {
    llama_backend_init();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0; mp.use_extra_bufts = true;
    llama_model *model = llama_model_load_from_file(argv[1], mp);
    std::ifstream f(argv[2]); std::stringstream ss; ss << f.rdbuf(); std::string prompt = ss.str();
    while (!prompt.empty() && (prompt.back() == '\n')) prompt.pop_back();
    int threads = argc > 4 ? atoi(argv[4]) : 4, ngen = argc > 5 ? atoi(argv[5]) : 8;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 2048; cp.n_batch = 1024; cp.n_ubatch = 512; cp.n_seq_max = 2; cp.kv_unified = true;
    cp.n_threads = threads; cp.n_threads_batch = threads; cp.swa_full = true; cp.no_perf = true;
    cp.cb_eval = cb; cp.cb_eval_user_data = nullptr;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (const char *lp = getenv("PLAMO_LORA")) {   // optional LoRA adapter, scale 1 (as the app's engine)
        llama_adapter_lora *ad = llama_adapter_lora_init(model, lp);
        float sc = 1.0f;
        if (!ad || llama_set_adapters_lora(ctx, &ad, 1, &sc) != 0) { fprintf(stderr, "cannot apply %s\n", lp); return 1; }
    }
    const llama_vocab *v = llama_model_get_vocab(model);
    fprintf(stderr, "eog:");
    for (int i = 0; i < llama_vocab_n_tokens(v); i++) if (llama_vocab_is_eog(v, i)) fprintf(stderr, " %d", i);
    fprintf(stderr, "\n");
    std::vector<llama_token> ids(prompt.size() + 16);
    int n = llama_tokenize(v, prompt.c_str(), prompt.size(), ids.data(), ids.size(), true, true); ids.resize(n);
    g_out = fopen(argv[3], "wb");
    llama_batch b = llama_batch_get_one(ids.data(), n);
    if (llama_decode(ctx, b)) { fprintf(stderr, "decode failed\n"); return 1; }
    fclose(g_out); g_out = nullptr; g_pass = 1;
    printf("prompt %d tokens:", n); for (auto i : ids) printf(" %d", i); printf("\ngen:");
    for (int k = 0; k < ngen; k++) {
        const float *lg = llama_get_logits_ith(ctx, -1); int nv = llama_vocab_n_tokens(v), best = 0;
        for (int i = 1; i < nv; i++) if (lg[i] > lg[best]) best = i;
        printf(" %d", best); fflush(stdout);
        llama_token t = best; llama_batch b1 = llama_batch_get_one(&t, 1);
        if (k == 0 && argc > 6) g_out = fopen(argv[6], "wb");
        if (llama_decode(ctx, b1)) break;
        if (g_out) { fclose(g_out); g_out = nullptr; }
    }
    printf("\n");
    return 0;
}
