#version 150

uniform sampler2D InSampler;
uniform sampler2D PrevSampler;
uniform float Blend;

in vec2 texCoord;

out vec4 fragColor;

void main() {
    vec4 curr = texture(InSampler, texCoord);
    vec4 prev = texture(PrevSampler, texCoord);
    // prev.a gates the mix: a freshly made prev target is cleared to alpha 0, so
    // the first frame (and the first after a resize) shows the plain frame
    // instead of darkening toward black - fail-soft.
    float keep = Blend * prev.a;
    // Move at least one colour step (1/255) toward the new frame. The stored frame has 8 bits a
    // channel, so at high frame rates a smaller step rounds away and a faint ghost never leaves.
    vec3 gap = curr.rgb - prev.rgb;
    vec3 move = max(abs(gap) * (1.0 - keep), vec3(1.0 / 255.0));
    fragColor = vec4(prev.rgb + sign(gap) * min(abs(gap), move), 1.0);
}
