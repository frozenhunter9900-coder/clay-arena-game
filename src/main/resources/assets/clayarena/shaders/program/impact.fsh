#version 150

uniform sampler2D DiffuseSampler;
uniform vec2 OutSize;
uniform float CenterX;
uniform float CenterY;
uniform float Radius;   // about a soldier's height on the screen
uniform float Negative; // 1: white ink on black
uniform float Ink;      // 1: only black and white, 0: greys
uniform float Grey;     // 1: no colour left
uniform float Blur;     // zoom blur away from the hit
uniform float Seed;

in vec2 texCoord;
out vec4 fragColor;

float lum(vec2 uv) { return dot(texture(DiffuseSampler, clamp(uv, 0.001, 0.999)).rgb, vec3(0.299, 0.587, 0.114)); }
float hash(float n) { return fract(sin(n * 91.345 + Seed * 47.77) * 43758.5453); }

// rays from the hit outwards: thin near it, wide at the edge of the picture
float rays(float ang, float dist, float count, float share) {
    float a = (ang / 6.2831853 + 0.5) * count;
    float id = floor(a);
    if (hash(id) > share) return 0.0;
    float from = Radius * (1.3 + 2.2 * hash(id + 311.0));
    float wide = 0.5 * smoothstep(from, from + 0.55, dist);
    float px = count / (6.2831853 * max(dist, 0.01) * OutSize.y);
    return smoothstep(wide + px, wide, abs(fract(a) - 0.5)) * step(from, dist);
}

void main() {
    vec2 aspect = vec2(OutSize.x / OutSize.y, 1.0);
    vec2 center = vec2(CenterX, CenterY);
    vec2 d = (texCoord - center) * aspect;
    float dist = length(d), ang = atan(d.y, d.x);

    vec3 color = vec3(0.0);
    float pull = Blur * smoothstep(Radius, Radius + 0.5, dist);
    for (int i = 0; i < 8; i++) color += texture(DiffuseSampler, mix(texCoord, center, pull * float(i) / 8.0)).rgb;
    color /= 8.0;
    float g = dot(color, vec3(0.299, 0.587, 0.114));

    // ink: darker than what is around it, or an outline
    vec2 px = 1.0 / OutSize, wide = 0.03 / aspect;
    float around = 0.0;
    for (int i = 0; i < 12; i++) {
        float a = float(i) * 0.5235988;
        around += lum(texCoord + vec2(cos(a), sin(a)) * wide * (i % 2 == 0 ? 1.0 : 0.45));
    }
    around /= 12.0;
    vec2 e = px * max(1.0, OutSize.y / 720.0);
    float edge = abs(lum(texCoord + vec2(e.x, 0.0)) - lum(texCoord - vec2(e.x, 0.0))) + abs(lum(texCoord + vec2(0.0, e.y)) - lum(texCoord - vec2(0.0, e.y)));
    float ink = smoothstep(-0.06, -0.02, g - around) * (1.0 - smoothstep(0.10, 0.22, edge));
    // the fighters keep their shading, only much harder
    float hard = smoothstep(around * 0.35, around * 0.9, g);
    float bw = mix(hard, ink, smoothstep(Radius * 0.8, Radius * 1.5, dist));
    float lines = max(rays(ang, dist, 150.0, 0.34), rays(ang + 0.7, dist, 64.0, 0.16));
    bw = mix(bw, 0.0, lines);
    bw = mix(bw, 1.0 - bw, Negative);

    float grey = mix(smoothstep(0.02, 0.85, g), bw, Ink);
    fragColor = vec4(mix(color, vec3(grey), Grey), 1.0);
}
