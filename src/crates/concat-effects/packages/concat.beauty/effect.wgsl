struct Params { smoothing: f32, whiten: f32, rosy: f32 }

// Real-time GPU portrait beauty in display space:
// 1. Edge-preserving 16-tap bilateral smoothing restricted to skin tones with
//    subtle green-channel micro-texture retention (avoids waxy plastic look).
// 2. Soft midtone brightening curve on skin (avoids clipped highlights).
// 3. Gentle warm-pink rosy tint on skin for healthier complexion.
fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let smooth_amt = clamp(params.smoothing / 100.0, 0.0, 1.0);
    let whiten_amt = clamp(params.whiten / 100.0, 0.0, 1.0);
    let rosy_amt = clamp(params.rosy / 100.0, 0.0, 1.0);
    if (smooth_amt <= 0.001 && whiten_amt <= 0.001 && rosy_amt <= 0.001) {
        return c;
    }

    let base = max(c.rgb, vec3<f32>(0.0));
    let y = luma(base);
    let skin = skin_mask(base) * smoothstep(0.06, 0.22, y);
    if (skin <= 0.005) {
        return c;
    }

    var out = base;

    if (smooth_amt > 0.001) {
        // Scale tap radius gently with resolution so 720p/1080p/4K look consistent.
        let min_dim = min(frame.size.x, frame.size.y);
        let radius = max(1.0, min_dim / 720.0) * (1.2 + smooth_amt * 2.4);
        let t = texel() * radius;

        // 16-tap dual-ring bilateral filter (inner 8 + outer 8).
        var sum = base * 2.0;
        var wsum = 2.0;
        let sigma = 0.06 + smooth_amt * 0.09;
        let inv_2s2 = 1.0 / (2.0 * sigma * sigma);

        let offsets = array<vec2<f32>, 16>(
            vec2<f32>( 1.0,  0.0), vec2<f32>(-1.0,  0.0),
            vec2<f32>( 0.0,  1.0), vec2<f32>( 0.0, -1.0),
            vec2<f32>( 0.707,  0.707), vec2<f32>(-0.707,  0.707),
            vec2<f32>( 0.707, -0.707), vec2<f32>(-0.707, -0.707),
            vec2<f32>( 2.2,  0.0), vec2<f32>(-2.2,  0.0),
            vec2<f32>( 0.0,  2.2), vec2<f32>( 0.0, -2.2),
            vec2<f32>( 1.55,  1.55), vec2<f32>(-1.55,  1.55),
            vec2<f32>( 1.55, -1.55), vec2<f32>(-1.55, -1.55)
        );

        for (var i: i32 = 0; i < 16; i++) {
            let s = max(sample(uv + offsets[i] * t).rgb, vec3<f32>(0.0));
            let d = s - base;
            // Weight green channel slightly higher since blemishes/pores live there.
            let dist2 = d.r * d.r * 0.3 + d.g * d.g * 0.5 + d.b * d.b * 0.2;
            let spatial = select(0.55, 1.0, i < 8);
            let w = spatial * exp(-dist2 * inv_2s2);
            sum += s * w;
            wsum += w;
        }
        let smoothed = sum / wsum;

        // Protect eyebrows, eyelashes, eyes and hair via Sobel edge attenuation.
        let edge_keep = 1.0 - smoothstep(0.08, 0.26, edge_at(uv));
        // Keep a touch of micro-texture so skin looks natural, not waxy.
        let high_freq = (base.g - smoothed.g) * 0.14;
        let natural_smooth = max(smoothed + vec3<f32>(high_freq), vec3<f32>(0.0));
        let blend = smooth_amt * skin * (0.2 + 0.8 * edge_keep);
        out = mix(out, natural_smooth, clamp(blend, 0.0, 0.92));
    }

    if (whiten_amt > 0.001) {
        // Gentle highlight-protected lift + slight yellow-cast reduction.
        let lift = whiten_amt * 0.22 * skin;
        let lifted = out + (1.0 - clamp(out, vec3<f32>(0.0), vec3<f32>(1.0))) * out * (lift * 2.2);
        let l = luma(lifted);
        out = mix(lifted, vec3<f32>(l), whiten_amt * 0.10 * skin);
    }

    if (rosy_amt > 0.001) {
        // Subtle warm-rose shift concentrated in midtones, protected in highlights.
        let mid = smoothstep(0.10, 0.50, luma(out)) * (1.0 - smoothstep(0.75, 1.0, luma(out)));
        let r_amt = rosy_amt * skin * mid;
        let rosy_rgb = vec3<f32>(
            out.r + r_amt * 0.075,
            out.g - r_amt * 0.018,
            out.b + r_amt * 0.015,
        );
        out = max(rosy_rgb, vec3<f32>(0.0));
    }

    return vec4<f32>(out, c.a);
}
