#include <metal_stdlib>
#include <SwiftUI/SwiftUI_Metal.h>
using namespace metal;

// The player's backdrop: a soft lava lamp in the cover's colours. Each shape has its own outline, which keeps changing: it
// stretches, tapers and bends as it drifts, and shapes that meet flow into one.
// blobs: x, y, radius, angle, stretch, taper, phase each (lengths in screen heights). cols: the liquid's colour, then one
// per blob. Both are worked out once a frame in Lava.swift.

[[ stitchable ]] half4 lava(float2 position, half4 color, float2 size, constant float *blobs, int nb, constant float *cols, int nc) {
    float2 p = position / size.y;
    float3 liquid = float3(cols[0], cols[1], cols[2]);

    float F = 0.0, W = 0.0;
    float3 wax = float3(0.0), around = float3(0.0);
    float A = 0.0;
    int n = nb / 7;
    for (int i = 0; i < n; i++) {
        constant float *b = blobs + i * 7;
        float r = max(b[2], 0.001);
        float2 d = (p - float2(b[0], b[1])) / r;
        float cs = cos(b[3]), sn = sin(b[3]);
        float2 u = float2(cs * d.x + sn * d.y, cs * d.y - sn * d.x); // along the shape is y
        // its own slow bends: waves about as long as the shape, so it leans and bulges but never breaks into streaks
        float ph = b[6];
        u += 0.27 * float2(sin(u.y * 1.25 + ph), sin(u.x * 1.10 + ph * 1.31 + 2.0));
        u.y /= b[4];
        u.x *= b[4] * (1.0 + b[5] * clamp(u.y, -1.3, 1.3)); // narrower at one end: a drop
        float q = dot(u, u);
        float f = exp(1.05 * (1.0 - q)) * smoothstep(0.0, 0.03, r);
        F += f;
        float w = r * r * exp(-0.85 * q) + 1e-6; // colours bleed into each other over a wide band
        W += w;
        int o = 3 + i * 3;
        float3 col = float3(cols[o], cols[o + 1], cols[o + 2]);
        wax += w * col;
        // the liquid has no colour of its own to speak of: every place takes on the colours of the shapes round it, over about
        // a third of the screen, so the whole background shifts from one to the next (one flat colour made the shapes look
        // like splotches on it)
        float2 far = p - float2(b[0], b[1]);
        float a = (0.05 + r) * exp(-dot(far, far) * 11.0) + 1e-5;
        A += a;
        around += a * col;
    }
    wax /= W;
    around /= A;
    liquid = mix(liquid, around * 0.74, 0.80) * (0.92 + 0.16 * p.y); // a little lighter towards the lamp below

    float body = smoothstep(0.05, 2.25, F);         // a wide, soft edge: a shape, but no outline
    float core = smoothstep(1.4, 4.2, F);           // a little brighter towards the middle
    float3 c = mix(liquid, wax * (0.90 + 0.22 * core), body);

    // a pale spot is held down so light lyrics stand out
    float L = dot(c, float3(0.299, 0.587, 0.114));
    c /= 1.0 + max(L - 0.44, 0.0) * 2.2;
    return half4(half3(c), 1.0h);
}
