#version 330

// Converts to NV12 (BT.601, limited range, same as ffmpeg does by default) with the top row first.
// Each output pixel holds four consecutive bytes of the result, so the output is a quarter of the video's width.
// Its height is that of the Y plane plus that of the UV plane.
// If the input is larger than the video by FACTOR (anti-aliasing), then it is scaled down by averaging.

uniform sampler2D InSampler;

out vec4 fragColor;

const vec3 Y = vec3(65.481, 128.553, 24.966) / 255.0;
const vec3 U = vec3(-37.797, -74.203, 112.0) / 255.0;
const vec3 V = vec3(112.0, -93.786, -18.214) / 255.0;

// Average color of a square with the given size of input pixels. pos is relative to the top left.
vec3 average(ivec2 pos, int size, int inputHeight) {
    vec3 sum = vec3(0.0);
    for (int y = 0; y < size; y++) {
        for (int x = 0; x < size; x++) {
            sum += texelFetch(InSampler, ivec2(pos.x + x, inputHeight - 1 - pos.y - y), 0).rgb;
        }
    }
    return sum / float(size * size);
}

float luma(ivec2 pos, int inputHeight) {
    return dot(average(pos * FACTOR, FACTOR, inputHeight), Y) + 16.0 / 255.0;
}

vec2 chroma(ivec2 pos, int inputHeight) {
    vec3 color = average(pos * 2 * FACTOR, 2 * FACTOR, inputHeight);
    return vec2(dot(color, U), dot(color, V)) + 128.0 / 255.0;
}

void main() {
    ivec2 pos = ivec2(gl_FragCoord.xy);
    int inputHeight = textureSize(InSampler, 0).y;
    int videoHeight = inputHeight / FACTOR;
    if (pos.y < videoHeight) {
        ivec2 pixel = ivec2(pos.x * 4, pos.y);
        fragColor = vec4(
            luma(pixel, inputHeight),
            luma(pixel + ivec2(1, 0), inputHeight),
            luma(pixel + ivec2(2, 0), inputHeight),
            luma(pixel + ivec2(3, 0), inputHeight)
        );
    } else {
        ivec2 pixel = ivec2(pos.x * 2, pos.y - videoHeight);
        fragColor = vec4(chroma(pixel, inputHeight), chroma(pixel + ivec2(1, 0), inputHeight));
    }
}
