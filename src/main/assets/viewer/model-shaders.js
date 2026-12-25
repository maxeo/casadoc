// I programmi che girano sulla scheda grafica. Con PICK, al posto del colore, si scrive la profondità: serve a misurare.
// Con CUT si toglie quello che sta oltre il piano `cut`; con SECTION, sulle facce interne che si vedono, si disegna la sezione.

const HEAD = '#version 300 es\nprecision highp float;\nprecision highp int;\n';

const PACK = `
vec4 pack(float z) {
  vec4 v = fract(min(z, 0.9999999) * vec4(1.0, 255.0, 65025.0, 16581375.0));
  return v - v.yzww * vec4(1.0 / 255.0, 1.0 / 255.0, 1.0 / 255.0, 0.0);
}`;

// una luce da sopra a sinistra di chi guarda, una più debole da destra, e un fondo per non perdere le parti in ombra
const LIGHT = `
uniform vec3 right, up, forward;
float light(vec3 n) {
  float key = max(dot(n, normalize(-forward * 0.75 + up * 0.6 - right * 0.45)), 0.0);
  float fill = max(dot(n, normalize(-forward * 0.5 + right * 0.8 - up * 0.2)), 0.0);
  return 0.24 + 0.74 * key + 0.24 * fill;
}`;

export const mesh = {
  vertex: `
layout(location = 0) in vec3 position;
layout(location = 1) in vec4 normal;
layout(location = 2) in vec4 tint;
layout(location = 3) in vec2 uv;
uniform mat4 matrix;
out vec3 world, turned;
out vec4 painted;
out vec2 place;
void main() {
  world = position;
  turned = normal.xyz;
  painted = tint;
  place = uv;
  gl_Position = matrix * vec4(position, 1.0);
}`,
  fragment: `
in vec3 world, turned;
in vec4 painted;
in vec2 place;
uniform vec3 color, eye;
uniform vec4 cut;
uniform mat4 matrix;
uniform bool repaint, textured;
uniform sampler2D image;
uniform float ratio;
out vec4 result;
${LIGHT}${PACK}
void main() {
  bool section = false;
  float depth = gl_FragCoord.z;
#ifdef CUT
  if (dot(world, cut.xyz) > cut.w) discard;
#endif
#ifdef SECTION
  // la faccia interna sta dietro: la sezione è dove lo sguardo attraversa il piano
  section = true;
  vec3 ray = world - eye;
  vec4 at = matrix * vec4(eye + ray * ((cut.w - dot(cut.xyz, eye)) / dot(cut.xyz, ray)), 1.0);
  depth = at.z / at.w * 0.5 + 0.5;
  gl_FragDepth = depth;
#endif
#ifdef PICK
  result = pack(depth);
#else
  vec3 base = color;
  if (!repaint && painted.a > 0.5) base = painted.rgb;
  if (!repaint && textured) base *= texture(image, place).rgb;
  base = mix(vec3(0.17), vec3(1.0), base); // il nero vero non farebbe vedere la forma
  if (section) {
    float line = mod((gl_FragCoord.x + gl_FragCoord.y) / ratio, 9.0);
    result = vec4(mix(base, vec3(1.0), 0.25) * (line < 1.2 ? 0.7 : 1.0), 1.0);
  } else {
    vec3 n = normalize(turned);
    if (dot(n, eye - world) < 0.0) n = -n;
    result = vec4(base * light(n) * (gl_FrontFacing ? 1.0 : 0.85), 1.0);
  }
#endif
}`,
};

export const lines = {
  vertex: `
layout(location = 0) in vec3 position;
layout(location = 1) in vec4 normal;
uniform mat4 matrix;
uniform float lift;
out vec3 world, turned;
void main() {
  world = position;
  turned = normal.xyz;
  gl_Position = matrix * vec4(position, 1.0);
  gl_Position.z -= lift * gl_Position.w;
}`,
  fragment: `
in vec3 world, turned;
uniform vec4 color, cut;
uniform vec3 eye;
out vec4 result;
${LIGHT}
void main() {
#ifdef CUT
  if (dot(world, cut.xyz) > cut.w) discard;
#endif
  result = color;
#ifdef LIT
  // coi triangoli fitti i fili coprono tutto: la luce fa capire lo stesso la forma
  vec3 n = normalize(turned);
  result.rgb *= light(dot(n, eye - world) < 0.0 ? -n : n);
#endif
}`,
};

// ogni tratto è un nastro largo quanto la plastica, girato verso chi guarda e sfumato come un tubo
export const path = {
  vertex: `
layout(location = 0) in vec3 start;
layout(location = 1) in vec3 end;
layout(location = 2) in uint kind;
uniform mat4 matrix;
uniform vec3 eye, forward;
uniform vec3 palette[16];
uniform uint shown;
uniform float pixel, height;
out vec3 across, toward, tone;
out float side;
void main() {
  uint feature = kind & 255u;
  vec3 along = end - start;
  float size = length(along);
  if ((shown >> feature & 1u) == 0u || size < 1e-6) {
    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
    return;
  }
  along /= size;
  bool last = gl_VertexID > 1;
  side = (gl_VertexID & 1) == 0 ? -1.0 : 1.0;
  vec3 at = last ? end : start;
  toward = normalize(eye - at);
  vec3 cross_ = cross(along, toward);
  across = length(cross_) > 1e-4 ? normalize(cross_) : normalize(cross(along, vec3(0.3, 0.5, 0.8)));
  // la plastica è schiacciata: vista di fianco è alta quanto lo strato, vista da sopra è larga quanto la riga
  float half_ = feature == 0u ? 0.06 : length(vec2(length(across.xy) * float(kind >> 8 & 65535u) / 200.0, across.z * height * 0.5));
  half_ = max(half_, dot(at - eye, forward) * pixel * 0.6);
  tone = palette[feature];
  gl_Position = matrix * vec4(at + across * side * half_ + along * (last ? half_ : -half_) * 0.5, 1.0);
}`,
  fragment: `
in vec3 across, toward, tone;
in float side;
out vec4 result;
${LIGHT}${PACK}
void main() {
#ifdef PICK
  result = pack(gl_FragCoord.z);
#else
  result = vec4(tone * light(normalize(across * side + toward * sqrt(max(0.0, 1.0 - side * side)))), 1.0);
#endif
}`,
};

/** Compila un programma con le parole di [defines] definite; dà anche dove sono le sue variabili. */
export function compile(gl, {vertex, fragment}, defines = []) {
  const program = gl.createProgram();
  for (const [type, source] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const shader = gl.createShader(type);
    gl.shaderSource(shader, HEAD + defines.map(d => `#define ${d}\n`).join('') + source);
    gl.compileShader(shader);
    gl.attachShader(program, shader);
    if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS) && !gl.isContextLost()) throw new Error(gl.getShaderInfoLog(shader));
  }
  gl.linkProgram(program);
  if (!gl.getProgramParameter(program, gl.LINK_STATUS) && !gl.isContextLost()) throw new Error(gl.getProgramInfoLog(program));
  const at = {};
  for (let i = gl.getProgramParameter(program, gl.ACTIVE_UNIFORMS) - 1; i >= 0; i--) {
    const {name} = gl.getActiveUniform(program, i);
    at[name.replace('[0]', '')] = gl.getUniformLocation(program, name);
  }
  return {program, at};
}
