use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use crc32fast::Hasher;
use jni::objects::{JByteArray, JClass};
use jni::sys::jstring;
use jni::JNIEnv;
use rustfft::{num_complex::Complex, FftPlanner};
use std::collections::BTreeMap;
use std::f32::consts::PI;
use std::io::Cursor;
use symphonia::core::audio::SampleBuffer;
use symphonia::core::codecs::{DecoderOptions, CODEC_TYPE_NULL};
use symphonia::core::formats::FormatOptions;
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;

const TARGET_SR: usize = 16_000;
const FFT_SIZE: usize = 2048;
const STEP_SIZE: usize = 128;
const MAX_SAMPLES: usize = TARGET_SR * 12; // 12 seconds slice

fn decode_mp3_to_mono_16k(mp3_bytes: Vec<u8>) -> Result<(Vec<i16>, u32), String> {
    let mss = MediaSourceStream::new(Box::new(Cursor::new(mp3_bytes)), Default::default());
    let mut hint = Hint::new();
    hint.with_extension("mp3");

    let probed = symphonia::default::get_probe()
        .format(&hint, mss, &FormatOptions::default(), &MetadataOptions::default())
        .map_err(|e| format!("probe error: {e}"))?;

    let mut format = probed.format;
    let track = format
        .tracks()
        .iter()
        .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
        .ok_or_else(|| "no audio track".to_string())?;

    let track_id = track.id;
    let src_sr = track.codec_params.sample_rate.unwrap_or(44_100) as usize;
    let channels = track.codec_params.channels.map(|c| c.count()).unwrap_or(1);

    let mut decoder = symphonia::default::get_codecs()
        .make(&track.codec_params, &DecoderOptions::default())
        .map_err(|e| format!("decoder error: {e}"))?;

    // Skip first ~4 seconds if possible to avoid silent intros
    let skip_src = src_sr * 4;
    let max_src = src_sr * 16;
    let mut seen_src = 0usize;
    let mut mono_src = Vec::with_capacity(src_sr * 12);

    while seen_src < max_src {
        let packet = match format.next_packet() {
            Ok(p) => p,
            Err(_) => break,
        };
        if packet.track_id() != track_id {
            continue;
        }
        let decoded = match decoder.decode(&packet) {
            Ok(d) => d,
            Err(_) => continue,
        };
        let spec = *decoded.spec();
        let frames = decoded.frames();
        let mut sbuf = SampleBuffer::<f32>::new(frames as u64, spec);
        sbuf.copy_interleaved_ref(decoded);
        let samples = sbuf.samples();
        let ch = spec.channels.count().max(channels).max(1);

        for f in 0..frames {
            seen_src += 1;
            if seen_src < skip_src {
                continue;
            }
            let mut sum = 0.0f32;
            for c in 0..ch {
                sum += samples[f * ch + c];
            }
            mono_src.push(sum / ch as f32);
            if mono_src.len() >= src_sr * 12 {
                break;
            }
        }
    }

    if mono_src.len() < FFT_SIZE {
        return Err("audio too short".to_string());
    }

    // Simple linear resample to 16 kHz mono i16
    let ratio = src_sr as f64 / TARGET_SR as f64;
    let out_len = ((mono_src.len() as f64) / ratio) as usize;
    let out_len = out_len.min(MAX_SAMPLES);
    let mut out = Vec::with_capacity(out_len);
    for i in 0..out_len {
        let pos = i as f64 * ratio;
        let idx = pos.floor() as usize;
        let frac = (pos - idx as f64) as f32;
        let s0 = mono_src[idx];
        let s1 = mono_src[(idx + 1).min(mono_src.len() - 1)];
        let val = (s0 + (s1 - s0) * frac).clamp(-1.0, 1.0);
        out.push((val * 32767.0) as i16);
    }

    let len = out.len() as u32;
    Ok((out, len))
}

fn generate_shazam_sig(samples: &[i16], num_samples: u32) -> String {
    let mut window = [0.0f32; FFT_SIZE];
    for i in 0..FFT_SIZE {
        window[i] = 0.5 - 0.5 * (2.0 * PI * i as f32 / FFT_SIZE as f32).cos();
    }

    let mut planner = FftPlanner::<f32>::new();
    let fft = planner.plan_fft_forward(FFT_SIZE);

    let mut ffts: Vec<[f32; FFT_SIZE / 2 + 1]> = Vec::new();
    let mut buf = vec![Complex { re: 0.0f32, im: 0.0f32 }; FFT_SIZE];

    let mut offset = 0usize;
    while offset + FFT_SIZE <= samples.len() {
        for i in 0..FFT_SIZE {
            buf[i].re = samples[offset + i] as f32 * window[i];
            buf[i].im = 0.0;
        }
        fft.process(&mut buf);
        let mut mag = [0.0f32; FFT_SIZE / 2 + 1];
        for i in 0..=(FFT_SIZE / 2) {
            let m = (buf[i].re * buf[i].re + buf[i].im * buf[i].im) / (1 << 17) as f32;
            mag[i] = m.max(1e-10);
        }
        ffts.push(mag);
        offset += STEP_SIZE;
    }

    // Band boundaries in FFT bins (16000 / 2048 = 7.8125 Hz per bin)
    let bands: [(u32, usize, usize); 4] = [
        (0, 32, 66),   // 250 - 520 Hz
        (1, 66, 185),  // 520 - 1450 Hz
        (2, 185, 448), // 1450 - 3500 Hz
        (3, 448, 704), // 3500 - 5500 Hz
    ];

    let mut peaks_by_band: BTreeMap<u32, Vec<(u32, u16, u16)>> = BTreeMap::new();
    for &(b_id, _, _) in &bands {
        peaks_by_band.insert(b_id, Vec::new());
    }

    if ffts.len() > 12 {
        for pass in 4..(ffts.len() - 4) {
            for bin in 32..700 {
                let val = ffts[pass][bin];
                if val < 1.0 / 64.0 {
                    continue;
                }
                let mut is_max = true;
                for dt in [-2isize, -1, 1, 2] {
                    if ffts[(pass as isize + dt) as usize][bin] >= val {
                        is_max = false;
                        break;
                    }
                }
                if !is_max {
                    continue;
                }
                for df in [-2isize, -1, 1, 2] {
                    if ffts[pass][(bin as isize + df) as usize] >= val {
                        is_max = false;
                        break;
                    }
                }
                if !is_max {
                    continue;
                }

                let band_id = bands
                    .iter()
                    .find(|&&(_, lo, hi)| bin >= lo && bin < hi)
                    .map(|&(id, _, _)| id);

                if let Some(bid) = band_id {
                    let fft_m1 = ffts[pass][bin - 1].ln().max(-20.0);
                    let fft_0 = ffts[pass][bin].ln().max(-20.0);
                    let fft_p1 = ffts[pass][bin + 1].ln().max(-20.0);
                    let mag_log = (val.ln() * 1477.3 + 6144.0).clamp(0.0, 65535.0) as u16;
                    let denom = 2.0 * (fft_m1 - 2.0 * fft_0 + fft_p1);
                    let adj = if denom.abs() > 1e-6 {
                        (fft_m1 - fft_p1) / denom
                    } else {
                        0.0
                    };
                    let corrected_bin = ((bin as f32 + adj) * 64.0).clamp(0.0, 65535.0) as u16;
                    if let Some(list) = peaks_by_band.get_mut(&bid) {
                        list.push((pass as u32, mag_log, corrected_bin));
                    }
                }
            }
        }
    }

    // Serialize body TLVs
    let mut contents = Vec::<u8>::new();
    for (band_id, mut list) in peaks_by_band {
        if list.is_empty() {
            continue;
        }
        // Keep strongest peaks per band to avoid oversized signature
        list.sort_by(|a, b| b.1.cmp(&a.1));
        list.truncate(250);
        list.sort_by_key(|p| p.0);

        let mut band_buf = Vec::<u8>::new();
        let mut prev_pass = 0u32;
        for (pass, mag, bin) in list {
            let delta = pass.saturating_sub(prev_pass);
            if delta >= 255 {
                band_buf.push(0xff);
                band_buf.extend_from_slice(&pass.to_le_bytes());
            } else {
                band_buf.push(delta as u8);
            }
            band_buf.extend_from_slice(&mag.to_le_bytes());
            band_buf.extend_from_slice(&bin.to_le_bytes());
            prev_pass = pass;
        }
        while band_buf.len() % 4 != 0 {
            band_buf.push(0);
        }
        contents.extend_from_slice(&(0x6003_0040u32 + band_id).to_le_bytes());
        contents.extend_from_slice(&(band_buf.len() as u32).to_le_bytes());
        contents.extend_from_slice(&band_buf);
    }

    let size_minus_header = (contents.len() + 8) as u32;
    let mut raw = Vec::<u8>::with_capacity(48 + 8 + contents.len());
    raw.extend_from_slice(&0xcafe_babeu32.to_le_bytes()); // magic1
    raw.extend_from_slice(&0u32.to_le_bytes()); // crc32 placeholder
    raw.extend_from_slice(&size_minus_header.to_le_bytes());
    raw.extend_from_slice(&0x9411_9c00u32.to_le_bytes()); // magic2
    raw.extend_from_slice(&[0u8; 12]); // void
    raw.extend_from_slice(&(3u32 << 27).to_le_bytes()); // 16000 Hz
    raw.extend_from_slice(&[0u8; 8]); // void
    let n_samples_adj = num_samples + (TARGET_SR as f32 * 0.24) as u32;
    raw.extend_from_slice(&n_samples_adj.to_le_bytes());
    raw.extend_from_slice(&((15u32 << 19) + 0x40000).to_le_bytes());

    raw.extend_from_slice(&0x4000_0000u32.to_le_bytes());
    raw.extend_from_slice(&(contents.len() as u32).to_le_bytes());
    raw.extend_from_slice(&contents);

    let mut hasher = Hasher::new();
    hasher.update(&raw[8..]);
    let crc = hasher.finalize();
    raw[4..8].copy_from_slice(&crc.to_le_bytes());

    format!("data:audio/vnd.shazam.sig;base64,{}", B64.encode(raw))
}

#[no_mangle]
pub extern "system" fn Java_com_personal_tiktokmp3bot_ShazamNative_generateSignature(
    env: JNIEnv,
    _class: JClass,
    mp3_bytes: JByteArray,
) -> jstring {
    let bytes = match env.convert_byte_array(mp3_bytes) {
        Ok(b) => b,
        Err(_) => return std::ptr::null_mut(),
    };
    let (samples, n) = match decode_mp3_to_mono_16k(bytes) {
        Ok(res) => res,
        Err(_) => return std::ptr::null_mut(),
    };
    let uri = generate_shazam_sig(&samples, n);
    match env.new_string(uri) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
