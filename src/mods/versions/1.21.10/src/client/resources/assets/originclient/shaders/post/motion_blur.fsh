#version 330

uniform sampler2D InSampler;
uniform sampler2D PrevSampler;

layout(std140) uniform BlendConfig {
    float Blend;
};

in vec2 texCoord;

out vec4 fragColor;

void main() {
    vec4 curr = texture(InSampler, texCoord);
    vec4 prev = texture(PrevSampler, texCoord);
    // prev.a gates the mix: on the first frame (or if the pipeline ever clears
    // the prev target) alpha is 0, so we show the plain frame instead of
    // darkening toward black - fail-soft.
    float keep = Blend * prev.a;
    // Move at least one colour step (1/255) toward the new frame. The stored frame has 8 bits a
    // channel, so at high frame rates a smaller step rounds away and a faint ghost never leaves.
    vec3 gap = curr.rgb - prev.rgb;
    vec3 move = max(abs(gap) * (1.0 - keep), vec3(1.0 / 255.0));
    fragColor = vec4(prev.rgb + sign(gap) * min(abs(gap), move), 1.0);
}
