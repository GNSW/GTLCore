#version 150
// Gaussian kernel derived from Shimmer's separable blur (MIT, Low-Drag-MC).
uniform sampler2D Source;
uniform sampler2D SceneDepth;
uniform vec2 DepthScale;
uniform vec2 DepthOffset;
uniform float FarDepth;
uniform float Occlusion;
uniform float VerticalScale;
uniform vec3 Kernel[9]; // normalised UV step and radiance weight
uniform int Count;
uniform int SeedDepth;
out vec4 fragColor;

// The unused alpha lane carries a geometry-only guide through the pyramid.
// Bilinear downsampling averages the same footprint as the radiance taps.
// Encode proximity instead of window Z to keep distant detail in half floats.
float proximity(vec2 uv) {
    float depth = texture(SceneDepth, uv * DepthScale + DepthOffset).r;
    return FarDepth > 0.0 ? FarDepth - depth : 1.0 - depth;
}

vec3 attenuate(vec4 a, vec4 b, float center, float unit) {
    if (Occlusion == 0.0) return a.rgb + b.rgb;
    // Across a silhouette a mixed centre represents partial foreground coverage.
    // Use the depth span of the two taps to avoid saturating on its first pixel.
    float span = max(0.35 * unit, abs(a.a - b.a));
    vec2 blocked = smoothstep(0.06 * unit, span, center - vec2(a.a, b.a));
    return a.rgb * (1.0 - Occlusion * blocked.x) + b.rgb * (1.0 - Occlusion * blocked.y);
}

void main() {
    vec2 uv = gl_FragCoord.xy * Kernel[0].xy;
    vec4 center = texture(Source, uv);
    float unit = FarDepth > 0.0 ? max(1e-6, center.a) : 1.0;
    vec3 result = center.rgb * Kernel[0].z;
    float guide = center.a;
    for (int i = 1; i < Count; ++i) {
        vec2 offset = Kernel[i].xy * vec2(1.0, VerticalScale);
        vec4 a = texture(Source, uv + offset);
        vec4 b = texture(Source, uv - offset);
        result += attenuate(a, b, center.a, unit) * Kernel[i].z;
        // A small tent filter limits aliasing in the next coarser level. Never
        // average depth over the full Gaussian radius or depend on light colour.
        if (i == 1) guide = 0.5 * center.a + 0.25 * (a.a + b.a);
    }
    fragColor = vec4(result, SeedDepth != 0 ? proximity(uv) : guide);
}
