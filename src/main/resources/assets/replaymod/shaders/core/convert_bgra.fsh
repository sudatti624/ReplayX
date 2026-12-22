#version 330

// Swaps the red and blue channels so the result can be used as BGRA by the CPU.

uniform sampler2D InSampler;

out vec4 fragColor;

void main() {
    ivec2 pos = ivec2(gl_FragCoord.xy);
#ifdef FLIP
    pos.y = textureSize(InSampler, 0).y - 1 - pos.y;
#endif
    fragColor = texelFetch(InSampler, pos, 0).bgra;
}
