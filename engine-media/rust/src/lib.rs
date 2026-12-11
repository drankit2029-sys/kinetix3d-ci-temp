//! Kinetix3D Studio — Rust native core for `:engine-media`.
//!
//! Phase 3 will grow this into the AAudio/cpal audio engine and the
//! spectral-flux beat detector. The current slice carries the ABI probe and a
//! real-time-safe gain/limiter used by the Kotlin AudioTrack path.

use jni::objects::{JFloatArray, JObject};
use jni::sys::{jboolean, jfloat, jint};
use jni::EnvUnowned;
use std::cell::RefCell;

// Reusable per-thread JNI scratch (TASK-P0D §1.2): zero per-call heap
// allocation for block buffers once the capacity is reached.
thread_local! {
    static JNI_SCRATCH: RefCell<Vec<f32>> = RefCell::new(Vec::with_capacity(8192));
}

/// ABI version of the native Rust core. Bump whenever the JNI contract
/// changes so callers can assert compatibility at startup.
const KINETIX_AUDIO_ABI_VERSION: jint = 4;

#[no_mangle]
pub extern "system" fn Java_com_kinetix3d_media_KinetixAudioNative_abiVersion<'frame>(
    _env: EnvUnowned<'frame>,
    _class: JObject,
) -> jint {
    KINETIX_AUDIO_ABI_VERSION
}

fn apply_gain_and_limit(buf: &mut [f32], gain: f32, limit: f32) {
    // Normalize limit before clamping: prevent f32::clamp panic on negative
    // or NaN limits, and default non-finite limits to 1.0.
    let lim = if limit.is_finite() { limit.abs() } else { 1.0 };
    for sample in buf.iter_mut() {
        let scaled = *sample * gain;
        // NaN / infinite input samples are silenced; never poison output.
        *sample = if scaled.is_finite() {
            scaled.clamp(-lim, lim)
        } else {
            0.0
        };
    }
}

/// Applies `gain` and a symmetric `limit` clamp to interleaved float samples.
/// The Kotlin audio path calls this per decoded PCM buffer.
#[no_mangle]
pub extern "system" fn Java_com_kinetix3d_media_KinetixAudioNative_applyGainAndLimit<'frame>(
    mut env: EnvUnowned<'frame>,
    _class: JObject,
    samples: JFloatArray<'frame>,
    gain: jfloat,
    limit: jfloat,
) {
    let _ = env.with_env(|env| -> jni::errors::Result<()> {
        let len = samples.len(env)?;
        JNI_SCRATCH.with(|cell| -> jni::errors::Result<()> {
            let mut guard = cell.borrow_mut();
            if guard.len() < len {
                guard.resize(len, 0.0);
            }
            guard[..len].fill(0.0);
            samples.get_region(env, 0, &mut guard[..len])?;
            apply_gain_and_limit(&mut guard[..len], gain, limit);
            samples.set_region(env, 0, &guard[..len])?;
            Ok(())
        })
    });
}

/// One-pole envelope coefficients for the compressor, derived from the
/// attack/release times in seconds and the sample rate.
struct EnvelopeCoefficients {
    attack: f32,
    release: f32,
}

impl EnvelopeCoefficients {
    fn new(attack_seconds: f32, release_seconds: f32, sample_rate: f32) -> Self {
        let rate = sample_rate.max(1.0);
        Self {
            attack: (-1.0 / (attack_seconds.max(0.0001) * rate)).exp(),
            release: (-1.0 / (release_seconds.max(0.0001) * rate)).exp(),
        }
    }
}

/// Soft-knee compressor. `envelope` carries the follower state across buffers.
fn compress(
    buf: &mut [f32],
    threshold: f32,
    ratio: f32,
    coefficients: &EnvelopeCoefficients,
    envelope: &mut f32,
) {
    let ratio = ratio.max(1.0);
    // Guard against threshold <= 0.0 / NaN causing 0.0 / 0.0 NaN poisoning.
    let threshold = threshold.max(1e-6);
    for sample in buf.iter_mut() {
        // Non-finite samples are silenced; never poison the envelope.
        if !sample.is_finite() {
            *sample = 0.0;
            continue;
        }
        let level = sample.abs();
        let coeff = if level > *envelope {
            coefficients.attack
        } else {
            coefficients.release
        };
        *envelope = coeff * *envelope + (1.0 - coeff) * level;
        let gain = if *envelope > threshold {
            let compressed = threshold + (*envelope - threshold) / ratio;
            compressed / *envelope
        } else {
            1.0
        };
        *sample *= gain;
    }
}

/// Soft-knee compressor with an envelope follower. `state` is a one-element
/// array carrying the envelope across buffers.
#[allow(non_snake_case)]
#[no_mangle]
pub extern "system" fn Java_com_kinetix3d_media_KinetixAudioNative_applyCompressor<'frame>(
    mut env: EnvUnowned<'frame>,
    _class: JObject,
    samples: JFloatArray<'frame>,
    threshold: jfloat,
    ratio: jfloat,
    attackSeconds: jfloat,
    releaseSeconds: jfloat,
    sampleRate: jfloat,
    state: JFloatArray<'frame>,
) {
    let _ = env.with_env(|env| -> jni::errors::Result<()> {
        let len = samples.len(env)?;
        JNI_SCRATCH.with(|cell| -> jni::errors::Result<()> {
            let mut guard = cell.borrow_mut();
            if guard.len() < len {
                guard.resize(len, 0.0);
            }
            guard[..len].fill(0.0);
            samples.get_region(env, 0, &mut guard[..len])?;
            let mut envelope_state = [0.0f32; 1];
            state.get_region(env, 0, &mut envelope_state)?;
            let mut envelope = envelope_state[0];
            let coefficients =
                EnvelopeCoefficients::new(attackSeconds, releaseSeconds, sampleRate);
            compress(&mut guard[..len], threshold, ratio, &coefficients, &mut envelope);
            state.set_region(env, 0, &[envelope])?;
            samples.set_region(env, 0, &guard[..len])?;
            Ok(())
        })
    });
}

/// Direct-form-II biquad coefficients (already normalized by a0).
#[derive(Clone, Copy, Default)]
struct Biquad {
    b0: f32,
    b1: f32,
    b2: f32,
    a1: f32,
    a2: f32,
}

impl Biquad {
    fn identity() -> Self {
        Self {
            b0: 1.0,
            ..Self::default()
        }
    }

    fn low_shelf(sample_rate: f32, freq: f32, gain_db: f32) -> Self {
        Self::shelf(sample_rate, freq, gain_db, false)
    }

    fn high_shelf(sample_rate: f32, freq: f32, gain_db: f32) -> Self {
        Self::shelf(sample_rate, freq, gain_db, true)
    }

    fn shelf(sample_rate: f32, freq: f32, gain_db: f32, high: bool) -> Self {
        if gain_db.abs() < 0.001 {
            return Self::identity();
        }
        let a = 10f32.powf(gain_db / 40.0);
        let w0 = 2.0 * std::f32::consts::PI * freq / sample_rate.max(1.0);
        let cos_w0 = w0.cos();
        let sin_w0 = w0.sin();
        // Shelf slope S = 1, so the alpha term simplifies to sin(w0)/2 * sqrt(2).
        let alpha = sin_w0 / 2.0 * std::f32::consts::SQRT_2;
        let two_sqrt_a_alpha = 2.0 * a.sqrt() * alpha;
        let (b0, b1, b2, a0, a1, a2) = if high {
            (
                a * ((a + 1.0) + (a - 1.0) * cos_w0 + two_sqrt_a_alpha),
                -2.0 * a * ((a - 1.0) + (a + 1.0) * cos_w0),
                a * ((a + 1.0) + (a - 1.0) * cos_w0 - two_sqrt_a_alpha),
                (a + 1.0) - (a - 1.0) * cos_w0 + two_sqrt_a_alpha,
                2.0 * ((a - 1.0) - (a + 1.0) * cos_w0),
                (a + 1.0) - (a - 1.0) * cos_w0 - two_sqrt_a_alpha,
            )
        } else {
            (
                a * ((a + 1.0) - (a - 1.0) * cos_w0 + two_sqrt_a_alpha),
                2.0 * a * ((a - 1.0) - (a + 1.0) * cos_w0),
                a * ((a + 1.0) - (a - 1.0) * cos_w0 - two_sqrt_a_alpha),
                (a + 1.0) + (a - 1.0) * cos_w0 + two_sqrt_a_alpha,
                -2.0 * ((a - 1.0) + (a + 1.0) * cos_w0),
                (a + 1.0) + (a - 1.0) * cos_w0 - two_sqrt_a_alpha,
            )
        };
        Self {
            b0: b0 / a0,
            b1: b1 / a0,
            b2: b2 / a0,
            a1: a1 / a0,
            a2: a2 / a0,
        }
    }

    fn peak(sample_rate: f32, freq: f32, q: f32, gain_db: f32) -> Self {
        if gain_db.abs() < 0.001 {
            return Self::identity();
        }
        let a = 10f32.powf(gain_db / 40.0);
        let w0 = 2.0 * std::f32::consts::PI * freq / sample_rate.max(1.0);
        let cos_w0 = w0.cos();
        let alpha = w0.sin() / (2.0 * q.max(0.01));
        let b0 = 1.0 + alpha * a;
        let b1 = -2.0 * cos_w0;
        let b2 = 1.0 - alpha * a;
        let a0 = 1.0 + alpha / a;
        let a1 = -2.0 * cos_w0;
        let a2 = 1.0 - alpha / a;
        Self {
            b0: b0 / a0,
            b1: b1 / a0,
            b2: b2 / a0,
            a1: a1 / a0,
            a2: a2 / a0,
        }
    }

    fn process(&self, x: f32, z1: &mut f32, z2: &mut f32) -> f32 {
        let y = self.b0 * x + *z1;
        *z1 = self.b1 * x - self.a1 * y + *z2;
        *z2 = self.b2 * x - self.a2 * y;
        y
    }
}

/// Three-band EQ: low shelf at 200 Hz, peak at 1 kHz (Q 0.7), high shelf at
/// 4 kHz. `state` is 6 floats per channel (z1/z2 for each band).
fn apply_eq(
    buf: &mut [f32],
    low_db: f32,
    mid_db: f32,
    high_db: f32,
    sample_rate: f32,
    channels: usize,
    state: &mut [f32],
) {
    if low_db.abs() < 0.001 && mid_db.abs() < 0.001 && high_db.abs() < 0.001 {
        return;
    }
    let channels = channels.clamp(1, 2);
    let low = Biquad::low_shelf(sample_rate, 200.0, low_db);
    let mid = Biquad::peak(sample_rate, 1_000.0, 0.7, mid_db);
    let high = Biquad::high_shelf(sample_rate, 4_000.0, high_db);
    for (index, sample) in buf.iter_mut().enumerate() {
        let base = (index % channels) * 6;
        let mut value = *sample;
        let (mut low_z1, mut low_z2) = (state[base], state[base + 1]);
        value = low.process(value, &mut low_z1, &mut low_z2);
        state[base] = low_z1;
        state[base + 1] = low_z2;
        let (mut mid_z1, mut mid_z2) = (state[base + 2], state[base + 3]);
        value = mid.process(value, &mut mid_z1, &mut mid_z2);
        state[base + 2] = mid_z1;
        state[base + 3] = mid_z2;
        let (mut high_z1, mut high_z2) = (state[base + 4], state[base + 5]);
        value = high.process(value, &mut high_z1, &mut high_z2);
        state[base + 4] = high_z1;
        state[base + 5] = high_z2;
        *sample = value;
    }
}

/// Three-band EQ JNI entry. `state` is a 12-float array (2 channels x 3 bands
/// x 2 history values) carried across decoded buffers.
#[allow(non_snake_case)]
#[no_mangle]
pub extern "system" fn Java_com_kinetix3d_media_KinetixAudioNative_applyEq<'frame>(
    mut env: EnvUnowned<'frame>,
    _class: JObject,
    samples: JFloatArray<'frame>,
    lowDb: jfloat,
    midDb: jfloat,
    highDb: jfloat,
    sampleRate: jfloat,
    channels: jint,
    state: JFloatArray<'frame>,
) {
    let _ = env.with_env(|env| -> jni::errors::Result<()> {
        let len = samples.len(env)?;
        JNI_SCRATCH.with(|cell| -> jni::errors::Result<()> {
            let mut guard = cell.borrow_mut();
            if guard.len() < len {
                guard.resize(len, 0.0);
            }
            guard[..len].fill(0.0);
            samples.get_region(env, 0, &mut guard[..len])?;
            // Stack-allocated fixed array: zero heap allocation (TASK-P0D §1.2).
            let mut eq_state = [0.0f32; 12];
            state.get_region(env, 0, &mut eq_state)?;
            apply_eq(
                &mut guard[..len],
                lowDb,
                midDb,
                highDb,
                sampleRate,
                channels.max(1) as usize,
                &mut eq_state,
            );
            state.set_region(env, 0, &eq_state)?;
            samples.set_region(env, 0, &guard[..len])?;
            Ok(())
        })
    });
}

/// 2nd-order Butterworth high-pass biquad (Q = 1/sqrt(2)).
fn butterworth_high_pass(sample_rate: f32, freq: f32) -> Biquad {
    let w0 = 2.0 * std::f32::consts::PI * freq / sample_rate.max(1.0);
    let cos_w0 = w0.cos();
    let alpha = w0.sin() / (2.0 * (1.0f32 / std::f32::consts::SQRT_2));
    let b0 = (1.0 + cos_w0) / 2.0;
    let b1 = -(1.0 + cos_w0);
    let b2 = (1.0 + cos_w0) / 2.0;
    let a0 = 1.0 + alpha;
    let a1 = -2.0 * cos_w0;
    let a2 = 1.0 - alpha;
    Biquad {
        b0: b0 / a0,
        b1: b1 / a0,
        b2: b2 / a0,
        a1: a1 / a0,
        a2: a2 / a0,
    }
}

/// Fused master-bus DSP (TASK-P0D §1.2): HPF + 3-band EQ -> stereo-linked
/// soft-knee compressor -> master/makeup gain -> tanh soft-clip limiter.
/// `eq_state` is 16 floats [0..11]=2ch x 3 bands x (z1,z2), [12..15]=2ch HPF.
/// `comp_state` is [envelope (linear peak), smoothed gain-reduction dB].
/// Must match MasterAudioDspFallback.processMasterBlock within 1e-5.
#[allow(clippy::too_many_arguments)]
fn process_master_block(
    buf: &mut [f32],
    frame_count: usize,
    sample_rate: f32,
    master_gain: f32,
    low_db: f32,
    mid_db: f32,
    high_db: f32,
    high_pass_enabled: bool,
    comp_threshold_db: f32,
    comp_ratio: f32,
    comp_attack_ms: f32,
    comp_release_ms: f32,
    comp_makeup_db: f32,
    limiter_ceiling: f32,
    eq_state: &mut [f32; 16],
    comp_state: &mut [f32; 2],
) {
    let frames = frame_count.min(buf.len() / 2);
    if frames == 0 {
        return;
    }
    let rate = if sample_rate.is_finite() && sample_rate > 0.0 {
        sample_rate
    } else {
        48_000.0
    };
    let low = Biquad::low_shelf(rate, 200.0, low_db);
    let mid = Biquad::peak(rate, 1_000.0, 0.7, mid_db);
    let high = Biquad::high_shelf(rate, 4_000.0, high_db);
    let hpf = if high_pass_enabled {
        butterworth_high_pass(rate, 80.0)
    } else {
        Biquad::identity()
    };
    let comp_bypass = comp_ratio <= 1.001 || comp_threshold_db >= 0.0;
    let attack_s = (comp_attack_ms / 1000.0).max(0.0001);
    let release_s = (comp_release_ms / 1000.0).max(0.0001);
    let attack_coeff = (-1.0 / (attack_s * rate)).exp();
    let release_coeff = (-1.0 / (release_s * rate)).exp();
    let knee_db = 6.0f32;
    let makeup = if comp_makeup_db.is_finite() {
        10f32.powf(comp_makeup_db.clamp(0.0, 12.0) / 20.0)
    } else {
        1.0
    };
    let ceiling = if limiter_ceiling.is_finite() {
        limiter_ceiling.clamp(0.1, 1.0)
    } else {
        0.98
    };
    let linear_ceiling = 0.85 * ceiling;
    let gain = if master_gain.is_finite() { master_gain } else { 1.0 };
    let total_gain = if comp_bypass { gain } else { gain * makeup };

    for frame in 0..frames {
        let mut ch_out = [0.0f32; 2];
        for ch in 0..2 {
            let idx = frame * 2 + ch;
            let mut x = buf[idx];
            if !x.is_finite() {
                x = 0.0;
            }
            // HPF (state 12..15)
            let hb = ch * 2;
            let (mut hz1, mut hz2) = (eq_state[12 + hb], eq_state[13 + hb]);
            x = hpf.process(x, &mut hz1, &mut hz2);
            eq_state[12 + hb] = hz1;
            eq_state[13 + hb] = hz2;
            // 3-band EQ (state 0..11)
            let base = ch * 6;
            let (mut z1, mut z2) = (eq_state[base], eq_state[base + 1]);
            x = low.process(x, &mut z1, &mut z2);
            eq_state[base] = z1;
            eq_state[base + 1] = z2;
            let (mut z1, mut z2) = (eq_state[base + 2], eq_state[base + 3]);
            x = mid.process(x, &mut z1, &mut z2);
            eq_state[base + 2] = z1;
            eq_state[base + 3] = z2;
            let (mut z1, mut z2) = (eq_state[base + 4], eq_state[base + 5]);
            x = high.process(x, &mut z1, &mut z2);
            eq_state[base + 4] = z1;
            eq_state[base + 5] = z2;
            ch_out[ch] = x;
        }
        // Stereo-linked compressor on peak envelope.
        let mut comp_gain = 1.0f32;
        if comp_bypass {
            comp_state[1] = 0.0;
        } else {
            let peak = ch_out[0].abs().max(ch_out[1].abs());
            let coeff = if peak > comp_state[0] {
                attack_coeff
            } else {
                release_coeff
            };
            comp_state[0] = coeff * comp_state[0] + (1.0 - coeff) * peak;
            let env_db = 20.0 * comp_state[0].max(1e-6).log10();
            let over_db = env_db - comp_threshold_db;
            let gr_db = if over_db <= -knee_db / 2.0 {
                0.0
            } else if over_db < knee_db / 2.0 {
                let ratio = comp_ratio.max(1.0);
                let x = over_db + knee_db / 2.0;
                (1.0 / ratio - 1.0) * x * x / (2.0 * knee_db)
            } else {
                // -(1 - 1/ratio) * over  (<= 0)
                over_db / comp_ratio.max(1.0) - over_db
            };
            // gr_db <= 0; smooth it via the same envelope coefficient blend.
            let target = gr_db.min(0.0);
            comp_state[1] = coeff * comp_state[1] + (1.0 - coeff) * target;
            comp_gain = 10f32.powf(comp_state[1].min(0.0) / 20.0);
        }
        for ch in 0..2 {
            let idx = frame * 2 + ch;
            let mut y = ch_out[ch] * comp_gain * total_gain;
            if !y.is_finite() {
                y = 0.0;
            }
            let abs_y = y.abs();
            let limited = if abs_y <= linear_ceiling {
                y
            } else {
                // Continuous tanh knee above the linear ceiling, asymptoting
                // to +/-ceiling (identical math in MasterAudioDspFallback).
                let span = (ceiling - linear_ceiling).max(1e-6);
                let knee = ((abs_y - linear_ceiling) / span).tanh();
                (linear_ceiling + span * knee) * y.signum()
            };
            buf[idx] = if limited.is_finite() {
                limited.clamp(-ceiling, ceiling)
            } else {
                0.0
            };
        }
    }
}

/// Fused master-bus JNI entry (TASK-P0D §1.2 exact signature).
#[allow(non_snake_case, clippy::too_many_arguments)]
#[no_mangle]
pub extern "system" fn Java_com_kinetix3d_media_KinetixAudioNative_processMasterBlock<'frame>(
    mut env: EnvUnowned<'frame>,
    _class: JObject,
    samples: JFloatArray<'frame>,
    frameCount: jint,
    sampleRate: jfloat,
    masterGain: jfloat,
    lowDb: jfloat,
    midDb: jfloat,
    highDb: jfloat,
    highPassEnabled: jboolean,
    compThresholdDb: jfloat,
    compRatio: jfloat,
    compAttackMs: jfloat,
    compReleaseMs: jfloat,
    compMakeupDb: jfloat,
    limiterCeiling: jfloat,
    eqState: JFloatArray<'frame>,
    compState: JFloatArray<'frame>,
) {
    let _ = env.with_env(|env| -> jni::errors::Result<()> {
        let frames = frameCount.max(0) as usize;
        let need = frames * 2;
        let len = samples.len(env)?.min(need.max(1));
        JNI_SCRATCH.with(|cell| -> jni::errors::Result<()> {
            let mut guard = cell.borrow_mut();
            if guard.len() < len {
                guard.resize(len, 0.0);
            }
            guard[..len].fill(0.0);
            samples.get_region(env, 0, &mut guard[..len])?;
            let mut eq_state = [0.0f32; 16];
            eqState.get_region(env, 0, &mut eq_state)?;
            let mut comp_state = [0.0f32; 2];
            compState.get_region(env, 0, &mut comp_state)?;
            process_master_block(
                &mut guard[..len],
                frames,
                sampleRate,
                masterGain,
                lowDb,
                midDb,
                highDb,
                highPassEnabled,
                compThresholdDb,
                compRatio,
                compAttackMs,
                compReleaseMs,
                compMakeupDb,
                limiterCeiling,
                &mut eq_state,
                &mut comp_state,
            );
            eqState.set_region(env, 0, &eq_state)?;
            compState.set_region(env, 0, &comp_state)?;
            samples.set_region(env, 0, &guard[..len])?;
            Ok(())
        })
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn gain_and_limit_scales_and_clamps() {
        let mut buf = [0.25f32, -0.5, 0.9, -0.9];
        apply_gain_and_limit(&mut buf, 2.0, 1.0);
        assert_eq!(buf, [0.5, -1.0, 1.0, -1.0]);
    }

    #[test]
    fn gain_and_limit_negative_limit_uses_absolute_value() {
        // limit < 0.0 must not panic; clamps to |limit|.
        let mut buf = [5.0f32, -5.0, 0.25];
        apply_gain_and_limit(&mut buf, 1.0, -1.0);
        assert_eq!(buf, [1.0, -1.0, 0.25]);
        let mut buf2 = [5.0f32, -5.0];
        apply_gain_and_limit(&mut buf2, 1.0, -2.0);
        assert_eq!(buf2, [2.0, -2.0]);
    }

    #[test]
    fn gain_and_limit_nan_limit_defaults_to_one() {
        // limit = f32::NAN must not panic; uses lim = 1.0.
        let mut buf = [5.0f32, -5.0, 0.25];
        apply_gain_and_limit(&mut buf, 1.0, f32::NAN);
        assert_eq!(buf, [1.0, -1.0, 0.25]);
    }

    #[test]
    fn gain_and_limit_nan_input_sample_is_safe() {
        let mut buf = [f32::NAN, 0.5, f32::INFINITY, f32::NEG_INFINITY];
        apply_gain_and_limit(&mut buf, 1.0, 1.0);
        assert!(buf.iter().all(|s| s.is_finite()), "no NaN/Inf output");
    }

    #[test]
    fn compress_nonpositive_threshold_is_safe() {
        // threshold <= 0.0 must not cause 0.0 / 0.0 NaN poisoning.
        let coefficients = EnvelopeCoefficients::new(0.001, 0.1, 48_000.0);
        for threshold in [0.0f32, -0.5, f32::NEG_INFINITY, f32::NAN] {
            let mut envelope = 0.0f32;
            let mut buf = vec![0.5f32; 480];
            compress(&mut buf, threshold, 4.0, &coefficients, &mut envelope);
            assert!(
                buf.iter().all(|s| s.is_finite()),
                "threshold {threshold} must not poison output"
            );
            assert!(envelope.is_finite());
        }
    }

    #[test]
    fn compress_nan_input_sample_is_safe() {
        let coefficients = EnvelopeCoefficients::new(0.001, 0.1, 48_000.0);
        let mut envelope = 0.0f32;
        let mut buf = vec![0.5f32, f32::NAN, 0.5, f32::INFINITY, 0.5];
        compress(&mut buf, 0.5, 4.0, &coefficients, &mut envelope);
        assert!(buf.iter().all(|s| s.is_finite()), "NaN/Inf samples silenced");
        assert!(envelope.is_finite());
    }

    #[test]
    fn compressor_leaves_quiet_signal_untouched() {
        let coefficients = EnvelopeCoefficients::new(0.01, 0.1, 48_000.0);
        let mut envelope = 0.0f32;
        let mut buf = [0.1f32, -0.1, 0.05];
        let original = buf;
        compress(&mut buf, 0.7, 4.0, &coefficients, &mut envelope);
        assert_eq!(buf, original);
    }

    #[test]
    fn compressor_reduces_loud_signal_and_tracks_envelope() {
        let coefficients = EnvelopeCoefficients::new(0.001, 0.1, 48_000.0);
        let mut envelope = 0.0f32;
        let mut buf = vec![1.0f32; 4_800];
        compress(&mut buf, 0.5, 4.0, &coefficients, &mut envelope);
        assert!(envelope > 0.5, "envelope should follow the loud signal");
        let last = *buf.last().unwrap();
        assert!(last < 1.0, "loud samples must be attenuated");
        assert!(last > 0.5, "compression should be gentle at 4:1");
    }

    #[test]
    fn compressor_state_carries_across_buffers() {
        let coefficients = EnvelopeCoefficients::new(0.001, 0.1, 48_000.0);
        let mut envelope = 0.0f32;
        let mut first = vec![1.0f32; 480];
        compress(&mut first, 0.5, 4.0, &coefficients, &mut envelope);
        let carried = envelope;
        assert!(carried > 0.0);
        let mut second = vec![1.0f32; 480];
        compress(&mut second, 0.5, 4.0, &coefficients, &mut envelope);
        assert!(envelope > carried, "the follower keeps rising on a held tone");
    }

    fn rms(buf: &[f32]) -> f32 {
        (buf.iter().map(|sample| sample * sample).sum::<f32>() / buf.len() as f32).sqrt()
    }

    fn sine(freq: f32, sample_rate: f32, seconds: f32) -> Vec<f32> {
        let frames = (sample_rate * seconds) as usize;
        (0..frames)
            .map(|i| {
                (2.0 * std::f32::consts::PI * freq * i as f32 / sample_rate).sin() * 0.5
            })
            .collect()
    }

    #[test]
    fn flat_eq_is_identity() {
        let mut buf = [0.25f32, -0.5, 0.9, -0.9];
        let original = buf;
        let mut state = [0.0f32; 12];
        apply_eq(&mut buf, 0.0, 0.0, 0.0, 48_000.0, 2, &mut state);
        assert_eq!(buf, original);
        assert!(state.iter().all(|value| *value == 0.0));
    }

    #[test]
    fn low_boost_increases_low_frequency_rms() {
        let sample_rate = 48_000.0;
        let input = sine(100.0, sample_rate, 1.0);
        let mut output = input.clone();
        let mut state = [0.0f32; 12];
        apply_eq(&mut output, 12.0, 0.0, 0.0, sample_rate, 1, &mut state);
        let half = input.len() / 2;
        let input_rms = rms(&input[half..]);
        let output_rms = rms(&output[half..]);
        assert!(
            output_rms > input_rms * 1.5,
            "low shelf should boost 100 Hz: {input_rms} -> {output_rms}"
        );
    }

    #[test]
    fn high_cut_reduces_high_frequency_rms() {
        let sample_rate = 48_000.0;
        let input = sine(8_000.0, sample_rate, 1.0);
        let mut output = input.clone();
        let mut state = [0.0f32; 12];
        apply_eq(&mut output, 0.0, 0.0, -12.0, sample_rate, 1, &mut state);
        let half = input.len() / 2;
        let input_rms = rms(&input[half..]);
        let output_rms = rms(&output[half..]);
        assert!(
            output_rms < input_rms * 0.7,
            "high shelf should cut 8 kHz: {input_rms} -> {output_rms}"
        );
    }

    #[test]
    fn eq_state_carries_across_buffers() {
        let sample_rate = 48_000.0;
        let input = sine(100.0, sample_rate, 0.5);
        let mut one_shot = input.clone();
        let mut one_shot_state = [0.0f32; 12];
        apply_eq(
            &mut one_shot,
            6.0,
            -3.0,
            4.0,
            sample_rate,
            1,
            &mut one_shot_state,
        );

        let split = input.len() / 2;
        let mut first = input[..split].to_vec();
        let mut second = input[split..].to_vec();
        let mut split_state = [0.0f32; 12];
        apply_eq(
            &mut first,
            6.0,
            -3.0,
            4.0,
            sample_rate,
            1,
            &mut split_state,
        );
        apply_eq(
            &mut second,
            6.0,
            -3.0,
            4.0,
            sample_rate,
            1,
            &mut split_state,
        );
        let mut split_output = first;
        split_output.extend_from_slice(&second);
        let max_diff = one_shot
            .iter()
            .zip(split_output.iter())
            .map(|(a, b)| (a - b).abs())
            .fold(0.0f32, f32::max);
        assert!(
            max_diff < 1e-6,
            "split buffers should match the one-shot output (max diff {max_diff})"
        );
    }

    #[test]
    fn master_block_flat_is_identity_below_ceiling() {
        let mut buf = vec![0.25f32, -0.25, 0.1, -0.1];
        let mut eq = [0.0f32; 16];
        let mut comp = [0.0f32; 2];
        process_master_block(
            &mut buf, 2, 48_000.0, 1.0, 0.0, 0.0, 0.0, false, 0.0, 1.0, 10.0, 120.0, 0.0, 0.98,
            &mut eq, &mut comp,
        );
        assert_eq!(buf, vec![0.25, -0.25, 0.1, -0.1]);
    }

    #[test]
    fn master_block_soft_clips_and_silences_nan() {
        let mut buf = vec![2.0f32, f32::NAN, -2.0, f32::INFINITY];
        let mut eq = [0.0f32; 16];
        let mut comp = [0.0f32; 2];
        process_master_block(
            &mut buf, 2, 48_000.0, 1.0, 0.0, 0.0, 0.0, false, 0.0, 1.0, 10.0, 120.0, 0.0, 0.98,
            &mut eq, &mut comp,
        );
        assert!(buf.iter().all(|s| s.is_finite()));
        assert!(buf[0].abs() <= 0.98 && buf[2].abs() <= 0.98);
        assert_eq!(buf[1], 0.0);
        assert_eq!(buf[3], 0.0);
    }

    #[test]
    fn master_block_compressor_reduces_loud_signal() {
        let frames = 4_800usize;
        let mut buf = vec![0.9f32; frames * 2];
        let mut eq = [0.0f32; 16];
        let mut comp = [0.0f32; 2];
        process_master_block(
            &mut buf, frames, 48_000.0, 1.0, 0.0, 0.0, 0.0, false, -18.0, 4.0, 10.0, 120.0, 0.0, 0.98,
            &mut eq, &mut comp,
        );
        assert!(comp[0] > 0.1, "envelope follows loud signal: {}", comp[0]);
        assert!(comp[1] < 0.0, "gain reduction dB negative: {}", comp[1]);
        assert!(buf[buf.len() - 1].abs() < 0.9);
    }

    #[test]
    fn master_block_state_carries_across_blocks() {
        let input: Vec<f32> = (0..480).flat_map(|i| {
            let v = (2.0 * std::f32::consts::PI * 100.0 * i as f32 / 48_000.0).sin() * 0.5;
            [v, v]
        }).collect();
        let mut one_shot = input.clone();
        let (mut eq1, mut comp1) = ([0.0f32; 16], [0.0f32; 2]);
        process_master_block(
            &mut one_shot, 480, 48_000.0, 1.0, 6.0, -3.0, 4.0, true, -18.0, 4.0, 10.0, 120.0, 0.0,
            0.98, &mut eq1, &mut comp1,
        );
        let mut split = input.clone();
        let (mut eq2, mut comp2) = ([0.0f32; 16], [0.0f32; 2]);
        process_master_block(
            &mut split[..480], 240, 48_000.0, 1.0, 6.0, -3.0, 4.0, true, -18.0, 4.0, 10.0, 120.0,
            0.0, 0.98, &mut eq2, &mut comp2,
        );
        process_master_block(
            &mut split[480..], 240, 48_000.0, 1.0, 6.0, -3.0, 4.0, true, -18.0, 4.0, 10.0, 120.0,
            0.0, 0.98, &mut eq2, &mut comp2,
        );
        let max_diff = one_shot
            .iter()
            .zip(split.iter())
            .map(|(a, b)| (a - b).abs())
            .fold(0.0f32, f32::max);
        assert!(max_diff < 1e-5, "split master blocks diverge: {max_diff}");
    }
}
