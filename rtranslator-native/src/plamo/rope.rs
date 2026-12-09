//! ggml_rope_ext (NEOX mode) with YaRN, as ggml-cpu computes it in f32.

pub struct Rope { pub n_dims: usize, pub n_ctx_orig: i32, pub freq_base: f32, pub freq_scale: f32, pub ext_factor: f32, pub attn_factor: f32, pub beta_fast: f32, pub beta_slow: f32 }


fn corr_dim(n_dims: usize, n_ctx_orig: i32, n_rot: f32, base: f32) -> f32 {
    n_dims as f32 * (n_ctx_orig as f32 / (n_rot * 2.0 * std::f32::consts::PI)).ln() / (2.0 * base.ln())
}

/// clang -ffp-contract=on turns `a*b + c*d` into fma(a, b, c*d) here (checked against the arm64 dump).
fn mix(a: f32, b: f32, c: f32, d: f32) -> f32 { a.mul_add(b, c * d) }

impl Rope {
    /// cos/sin pairs for one position (ggml_rope_cache_init).
    pub fn cache(&self, pos: i32) -> Vec<f32> {
        let nd = self.n_dims;
        let theta_scale = self.freq_base.powf(-2.0 / nd as f32);
        let start = corr_dim(nd, self.n_ctx_orig, self.beta_fast, self.freq_base);
        let end = corr_dim(nd, self.n_ctx_orig, self.beta_slow, self.freq_base);
        // ggml_rope_get_truncate: op_params[3] (no_trunc) is 0 in every rope llama.cpp builds
        let corr = [start.floor().max(0.0), end.ceil().min((nd - 1) as f32)];
        let mut theta = pos as f32;
        let mut c = vec![0f32; nd];
        for i0 in (0..nd).step_by(2) {
            let theta_extrap = theta;
            let theta_interp = self.freq_scale * theta_extrap;
            let mut th = theta_interp;
            let mut mscale = self.attn_factor;
            if self.ext_factor != 0.0 {
                let y = ((i0 / 2) as f32 - corr[0]) / (corr[1] - corr[0]).max(0.001);
                let ramp_mix = (1.0 - y.max(0.0).min(1.0)) * self.ext_factor;
                th = mix(theta_interp, 1.0 - ramp_mix, theta_extrap, ramp_mix);
                mscale *= 0.1f32.mul_add((1.0 / self.freq_scale).ln(), 1.0);
            }
            c[i0] = th.cos() * mscale;
            c[i0 + 1] = th.sin() * mscale;
            theta *= theta_scale;
        }
        c
    }

    /// magi.224: the pure rotation by `d` positions (no YaRN magnitude): a key rotated at `pos` and then by this is
    /// the key rotated at `pos + d` (the angles are linear in the position), as llama.cpp's K-shift does
    pub fn shift_cache(&self, d: i32) -> Vec<f32> {
        let mut c = self.cache(d);
        let unit = self.cache(0);   // cos 0 = 1 times the magnitude, sin 0 = 0
        for i in (0..c.len()).step_by(2) {
            let m = unit[i];
            c[i] /= m;
            c[i + 1] /= m;
        }
        c
    }

    /// Rotates each head (`n_dims` values) of `x` in place, NEOX pairing (i, i + n_dims/2).
    pub fn apply(&self, cache: &[f32], x: &mut [f32]) {
        let h = self.n_dims / 2;
        for head in x.chunks_exact_mut(self.n_dims) {
            for i0 in (0..self.n_dims).step_by(2) {
                let (c, s) = (cache[i0], cache[i0 + 1]);
                let ic = i0 / 2;
                let (x0, x1) = (head[ic], head[ic + h]);
                head[ic] = mix(x0, c, -x1, s);
                head[ic + h] = mix(x0, s, x1, c);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// magi.224: a key rotated at p and shifted by -d is the key rotated at p - d (dense YaRN and sliding layers)
    #[test]
    fn shift_matches_rotation_at_the_new_position() {
        for (base, scale) in [(1e6f32, 1.0f32 / 256.0), (1e4, 1.0)] {
            let r = Rope { n_dims: 128, n_ctx_orig: 4096, freq_base: base, freq_scale: scale, ext_factor: 1.0, attn_factor: 1.0, beta_fast: 32.0, beta_slow: 1.0 };
            let x: Vec<f32> = (0..256).map(|i| ((i * 37 % 101) as f32 / 50.0) - 1.0).collect();
            for (p, d) in [(300, 120), (57, 40), (900, 512)] {
                let mut a = x.clone();
                r.apply(&r.cache(p), &mut a);
                r.apply(&r.shift_cache(-d), &mut a);
                let mut b = x.clone();
                r.apply(&r.cache(p - d), &mut b);
                let worst = a.iter().zip(&b).map(|(u, v)| (u - v).abs()).fold(0f32, f32::max);
                assert!(worst < 2e-3, "base {base} p {p} d {d}: {worst}");
            }
        }
    }
}
