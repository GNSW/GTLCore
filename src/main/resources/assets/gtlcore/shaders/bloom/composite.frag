#version 150
// Scale weighting derived from Shimmer (MIT, Low-Drag-MC).
uniform sampler2D Blur0;
uniform sampler2D Blur1;
uniform sampler2D Blur2;
uniform sampler2D Blur3;
uniform sampler2D SceneColor;
uniform int Quality;
uniform float Strength;
uniform vec4 Weights;
uniform vec2 BlurScale[4];
in vec2 texCoord;
out vec4 fragColor;
vec3 toneMap(vec3 c) {
    // Independent, monotone channels: adding a blinking red light must not dim an
    // existing blue halo through a shared luminance denominator.
    return c / (c + 1.0);
}
void main() {
    // Only visible emission entered the pyramid. Composite its continuous halo
    // without reinterpreting the destination's depth as the light's origin.
    // Each level spans an integer number of full-resolution pixels. Crop the
    // replicated edge of odd-size targets instead of stretching the image.
    vec3 bloom = Strength * (
        Weights.x * texture(Blur0, texCoord * BlurScale[0]).rgb +
        Weights.y * texture(Blur1, texCoord * BlurScale[1]).rgb +
        Weights.z * texture(Blur2, texCoord * BlurScale[2]).rgb +
        Weights.w * texture(Blur3, texCoord * BlurScale[3]).rgb);
    if (Quality == 0) {
        fragColor = vec4(toneMap(bloom), 0.0);
        return;
    }

    if (all(equal(bloom, vec3(0.0)))) discard;
    vec3 scatter = toneMap(bloom);
    // Required by the texture-barrier path. Do not filter or offset the scene sample.
    vec3 scene = texelFetch(SceneColor, ivec2(gl_FragCoord.xy), 0).rgb;
    vec3 linear = mix(scene / 12.92, pow((scene + 0.055) / 1.055, vec3(2.4)), greaterThan(scene, vec3(0.04045)));
    vec3 lit = linear + (1.0 - linear) * scatter;
    vec3 encoded = mix(lit * 12.92, 1.055 * pow(lit, vec3(1.0 / 2.4)) - 0.055, greaterThan(lit, vec3(0.0031308)));
    fragColor = vec4(encoded, 0.0);
}
