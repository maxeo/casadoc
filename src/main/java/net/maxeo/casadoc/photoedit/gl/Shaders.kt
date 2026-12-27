package net.maxeo.casadoc.photoedit.gl

/**
 * Gli shader dell'editor, gli stessi per l'anteprima e per il file. La prima riga di una texture è quella in alto dell'immagine; i passaggi in mezzo
 * hanno i colori moltiplicati per la trasparenza. Le formule di fusione sono quelle della specifica PDF, e la luce soffusa quella dei PSD.
 */
internal object Shaders {
    const val VERTEX = """#version 300 es
void main() {
  gl_Position = vec4(float(gl_VertexID % 2) * 2.0 - 1.0, float(gl_VertexID / 2) * 2.0 - 1.0, 0.0, 1.0);
}"""

    private const val HEAD = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
"""

    /**
     * Un'immagine o una maschera messa al suo posto. uAcross e uDown portano un punto del disegno ai punti dell'immagine ridotta, di misura uSize;
     * nella texture ce n'è solo il pezzo che comincia a uFrom.
     */
    private fun placed(n: String) = """
uniform sampler2D u${n};
uniform vec3 u${n}Across;
uniform vec3 u${n}Down;
uniform vec4 u${n}Size;
vec4 ${n}At(ivec2 p) {
  p = clamp(p, ivec2(0), ivec2(u${n}Size.xy) - 1) - ivec2(u${n}Size.zw);
  vec4 c = texelFetch(u${n}, clamp(p, ivec2(0), textureSize(u${n}, 0) - 1), 0);
  return vec4(c.rgb * c.a, c.a);
}
// i bordi sfumano solo dove tagliano un punto a metà
float ${n}Edge(vec2 p) {
  vec2 step = vec2(length(u${n}Across.xy), length(u${n}Down.xy));
  vec2 d = clamp(min(p, u${n}Size.xy - p) / step + 0.5, 0.0, 1.0);
  return d.x * d.y;
}
vec4 ${n}Color(vec2 p) {
  p -= 0.5;
  vec2 low = floor(p + 0.001);
  vec2 f = p - low;
  ivec2 i = ivec2(low);
  if (max(abs(f.x), abs(f.y)) < 0.002) return ${n}At(i);
  return mix(mix(${n}At(i), ${n}At(i + ivec2(1, 0)), f.x), mix(${n}At(i + ivec2(0, 1)), ${n}At(i + ivec2(1, 1)), f.x), f.y);
}
vec2 ${n}Place() {
  vec3 p = vec3(gl_FragCoord.xy, 1.0);
  return vec2(dot(u${n}Across, p), dot(u${n}Down, p));
}
"""

    private val MASK = placed("Mask") + """
uniform int uMasked;
uniform float uOutside;
uniform float uOpacity;
float shown() {
  if (uMasked == 0) return uOpacity;
  vec2 p = MaskPlace();
  return uOpacity * mix(uOutside, MaskColor(p).r, MaskEdge(p));
}
"""

    private const val BLEND = """
uniform int uBlend;
uniform float uFill;
float light(vec3 c) { return dot(c, vec3(0.3, 0.59, 0.11)); }
vec3 kept(vec3 c) {
  float l = light(c);
  float n = min(c.r, min(c.g, c.b));
  float x = max(c.r, max(c.g, c.b));
  if (n < 0.0) c = l + (c - l) * l / max(l - n, 1e-5);
  if (x > 1.0) c = l + (c - l) * (1.0 - l) / max(x - l, 1e-5);
  return c;
}
vec3 lit(vec3 c, float l) { return kept(c + l - light(c)); }
float vivid(vec3 c) { return max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b)); }
vec3 saturated(vec3 c, float s) {
  float n = min(c.r, min(c.g, c.b));
  float d = vivid(c);
  return d < 1e-5 ? vec3(0.0) : (c - n) * s / d;
}
vec3 burn(vec3 b, vec3 s) { return mix(mix(1.0 - min(vec3(1.0), (1.0 - b) / max(s, 1e-5)), vec3(0.0), lessThanEqual(s, vec3(0.0))), vec3(1.0), greaterThanEqual(b, vec3(1.0))); }
vec3 dodge(vec3 b, vec3 s) { return mix(mix(min(vec3(1.0), b / max(1.0 - s, 1e-5)), vec3(1.0), greaterThanEqual(s, vec3(1.0))), vec3(0.0), lessThanEqual(b, vec3(0.0))); }
vec3 filled(vec3 s) {
  switch (uBlend) {
    case 7: case 13: case 15: return s * uFill;
    case 14: case 16: return mix(vec3(1.0), s, uFill);
    case 20: case 21: return mix(vec3(0.5), s, uFill);
    default: return s;
  }
}
vec3 blended(vec3 b, vec3 top) {
  vec3 s = uFill < 1.0 ? filled(top) : top;
  switch (uBlend) {
    case 1: return b * s;
    case 2: return b + s - b * s;
    case 3: return mix(2.0 * b * s, 1.0 - 2.0 * (1.0 - b) * (1.0 - s), step(0.5, b));
    case 4: return mix(2.0 * b * s + b * b * (1.0 - 2.0 * s), 2.0 * b * (1.0 - s) + sqrt(b) * (2.0 * s - 1.0), step(0.5, s));
    case 5: return max(b, s);
    case 6: return min(b, s);
    case 7: return abs(b - s);
    case 8: return lit(s, light(b));
    case 9: return lit(b, light(s));
    case 10: return lit(saturated(s, vivid(b)), light(b));
    case 11: return lit(saturated(b, vivid(s)), light(b));
    case 12: return mix(2.0 * b * s, 1.0 - 2.0 * (1.0 - b) * (1.0 - s), step(0.5, s));
    case 13: return dodge(b, s);
    case 14: return burn(b, s);
    case 15: return min(b + s, 1.0);
    case 16: return max(b + s - 1.0, 0.0);
    case 17: return b + s - 2.0 * b * s;
    case 18: return max(b - s, 0.0);
    case 19: return min(b / max(s, 1e-5), 1.0);
    case 20: return mix(burn(b, 2.0 * s), dodge(b, 2.0 * s - 1.0), step(0.5, s));
    case 21: return clamp(b + 2.0 * s - 1.0, 0.0, 1.0);
    case 22: return mix(min(b, 2.0 * s), max(b, 2.0 * s - 1.0), step(0.5, s));
    case 23: return uFill < 1.0 ? clamp((b - uFill + uFill * s) / (1.0 - uFill), 0.0, 1.0) : step(1.0, b + s);
    default: return s;
  }
}
vec3 straight(vec4 c) { return c.a > 0.0 ? c.rgb / c.a : vec3(0.0); }
"""

    /** Un livello sopra gli altri. uWhole: la sorgente è grande come il disegno e già moltiplicata (un gruppo). uClip: solo dove c'è già qualcosa. */
    val LAYER = HEAD + placed("Image") + MASK + BLEND + """
uniform sampler2D uUnder;
uniform int uWhole;
uniform int uClip;
out vec4 color;
void main() {
  vec4 under = texelFetch(uUnder, ivec2(gl_FragCoord.xy), 0);
  vec4 top;
  if (uWhole == 1) top = texelFetch(uImage, ivec2(gl_FragCoord.xy), 0);
  else {
    vec2 p = ImagePlace();
    float edge = ImageEdge(p);
    top = edge > 0.0 ? ImageColor(p) * edge : vec4(0.0);
  }
  float a = top.a * shown();
  if (a <= 0.0) { color = under; return; }
  vec3 s = straight(top);
  if (uClip == 1) {
    vec3 b = straight(under);
    color = vec4(mix(b, blended(b, s), a) * under.a, under.a);
    return;
  }
  // dove sotto non c'è niente con cui fondersi, il riempimento torna a essere trasparenza
  vec3 c = uBlend == 0 ? s : mix(s * uFill, blended(straight(under), s), under.a);
  color = vec4(under.rgb * (1.0 - a) + c * a, under.a + a * uFill * (1.0 - under.a));
}"""

    /** Da uUnder a uImage, quanto dice la maschera. */
    val MIX = HEAD + MASK + """
uniform sampler2D uUnder;
uniform sampler2D uImage;
out vec4 color;
void main() {
  ivec2 i = ivec2(gl_FragCoord.xy);
  color = mix(texelFetch(uUnder, i, 0), texelFetch(uImage, i, 0), shown());
}"""

    /** Le regolazioni di un punto per volta: vedi [net.maxeo.casadoc.photoedit.ColorSteps]. */
    val ADJUST = HEAD + MASK + BLEND + """
uniform sampler2D uUnder;
uniform sampler2D uCurves;
uniform sampler2D uCube;
uniform vec4 uMatrix[3];
uniform int uHasCurves;
uniform int uHasMatrix;
uniform int uHasCube;
out vec4 color;
void main() {
  vec4 under = texelFetch(uUnder, ivec2(gl_FragCoord.xy), 0);
  if (under.a <= 0.0) { color = under; return; }
  vec3 b = clamp(straight(under), 0.0, 1.0);
  vec3 c = b;
  if (uHasCurves == 1) {
    float n = float(textureSize(uCurves, 0).x);
    vec3 p = (c * (n - 1.0) + 0.5) / n;
    c = vec3(texture(uCurves, vec2(p.r, 0.5)).r, texture(uCurves, vec2(p.g, 0.5)).g, texture(uCurves, vec2(p.b, 0.5)).b);
  }
  if (uHasMatrix == 1) c = clamp(vec3(dot(uMatrix[0], vec4(c, 1.0)), dot(uMatrix[1], vec4(c, 1.0)), dot(uMatrix[2], vec4(c, 1.0))), 0.0, 1.0);
  if (uHasCube == 1) {
    // le fette del cubo stanno una accanto all'altra, otto per riga: non tutti i telefoni sanno leggere una texture a tre dimensioni con questi numeri
    float n = float(textureSize(uCube, 0).x / 8);
    vec3 q = clamp(c, 0.0, 1.0) * (n - 1.0);
    float low = min(floor(q.b), n - 2.0);
    vec2 size = vec2(textureSize(uCube, 0));
    vec3 near = texture(uCube, (vec2(mod(low, 8.0), floor(low / 8.0)) * n + q.rg + 0.5) / size).rgb;
    vec3 far = texture(uCube, (vec2(mod(low + 1.0, 8.0), floor((low + 1.0) / 8.0)) * n + q.rg + 0.5) / size).rgb;
    c = mix(near, far, q.b - low);
  }
  color = vec4(mix(b, blended(b, c), shown()) * under.a, under.a);
}"""

    /** Nitidezza (0), sfocato (1), grana (2), vignettatura (3), e poi gli effetti di [net.maxeo.casadoc.photoedit.Trick]; uSoft è l'immagine già sfocata, più piccola. uStart è dove comincia il disegno nell'immagine intera. */
    val EFFECT = HEAD + MASK + BLEND + """
uniform sampler2D uUnder;
uniform sampler2D uSoft;
uniform vec2 uSoftStep;
uniform int uKind;
uniform float uAmount;
uniform float uSize;
uniform vec2 uStart;
uniform vec2 uCanvas;
uniform int uClip;
out vec4 color;
float random(ivec2 p) {
  uvec2 q = uvec2(p + 32768) * uvec2(1597334673u, 3812015801u);
  uint n = (q.x ^ q.y) * 1597334673u;
  n = (n ^ (n >> 15)) * 2246822519u;
  return float((n ^ (n >> 13)) >> 8) / 16777215.0;
}
float grain(vec2 p) {
  ivec2 i = ivec2(floor(p));
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(mix(random(i), random(i + ivec2(1, 0)), f.x), mix(random(i + ivec2(0, 1)), random(i + ivec2(1, 1)), f.x), f.y) - 0.5;
}
/** L'immagine sfocata nel punto p del disegno intero. */
vec3 softAt(vec2 p) { return straight(texture(uSoft, (clamp(p, vec2(0.5), uCanvas - 0.5) - uStart) * uSoftStep)); }
vec3 styled(vec3 b, vec2 at) {
  if (uKind == 4) {
    vec3 s = smoothstep(0.3, 1.0, softAt(at));
    return 1.0 - (1.0 - b) * (1.0 - s * uAmount);
  }
  vec3 c = b;
  if (uKind == 5) c = softAt((floor(at / uSize) + 0.5) * uSize);
  else if (uKind == 6) {
    // le tessere: ogni punto va al centro più vicino, spostato a caso, e dove due centri sono lontani uguale c'è la fuga
    vec2 g = at / uSize;
    ivec2 i = ivec2(floor(g));
    float near = 9.0;
    float next = 9.0;
    vec2 middle = g;
    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
      ivec2 k = i + ivec2(x, y);
      vec2 o = vec2(k) + 0.5 + 0.7 * (vec2(random(k), random(k + ivec2(57, 113))) - 0.5);
      float d = distance(g, o);
      if (d < near) { next = near; near = d; middle = o; } else next = min(next, d);
    }
    c = softAt(middle * uSize) * mix(0.5, 1.0, smoothstep(0.03, 0.11, next - near));
  } else if (uKind == 7) {
    vec2 size = vec2(textureSize(uUnder, 0));
    vec2 by = vec2(uSize, 0.0);
    c = vec3(straight(texture(uUnder, (gl_FragCoord.xy + by) / size)).r, b.g, straight(texture(uUnder, (gl_FragCoord.xy - by) / size)).b);
  } else if (uKind == 8) {
    mat2 turned = mat2(0.7071, 0.7071, -0.7071, 0.7071);
    vec2 g = turned * at / uSize;
    vec2 middle = floor(g) + 0.5;
    vec3 s = softAt(transpose(turned) * middle * uSize);
    float r = sqrt(max(0.0, 1.0 - light(s))) * 0.74;
    float soft = 0.7 / uSize;
    c = mix(vec3(1.0), s * 0.7, smoothstep(r + soft, r - soft, distance(g, middle)));
  } else if (uKind == 9) c = vec3(pow(clamp(light(b) / max(light(softAt(at)), 0.02), 0.0, 1.0), 4.0));
  else c = clamp(floor(b * uSize) / (uSize - 1.0), 0.0, 1.0);
  return mix(b, c, uAmount);
}
void main() {
  vec4 under = texelFetch(uUnder, ivec2(gl_FragCoord.xy), 0);
  float m = shown();
  vec2 at = gl_FragCoord.xy + uStart;
  vec3 b = straight(under);
  if (uKind == 1) {
    vec4 soft = texture(uSoft, gl_FragCoord.xy * uSoftStep);
    if (uClip == 0) color = uBlend == 0 ? mix(under, soft, m) : vec4(mix(b, blended(b, straight(soft)), m) * under.a, under.a);
    else color = vec4(mix(b, blended(b, straight(soft)), m) * under.a, under.a);
    return;
  }
  vec3 c = b;
  if (uKind == 0) {
    vec4 soft = texture(uSoft, gl_FragCoord.xy * uSoftStep);
    c = clamp(b + (b - straight(soft)) * uAmount, 0.0, 1.0);
  } else if (uKind == 2) {
    float l = dot(b, vec3(0.2126, 0.7152, 0.0722));
    c = clamp(b + grain(at / uSize) * uAmount * (1.0 - 0.6 * abs(2.0 * l - 1.0)), 0.0, 1.0);
  } else if (uKind >= 4) c = styled(b, at);
  else {
    float d = smoothstep(uSize, uSize + 0.8, length(at / uCanvas * 2.0 - 1.0) / 1.4142);
    c = uAmount > 0.0 ? b * (1.0 - uAmount * d) : b + (1.0 - b) * -uAmount * d;
  }
  color = vec4(mix(b, blended(b, c), m) * under.a, under.a);
}"""

    /** Metà della grandezza, con la media di quattro punti. */
    const val HALF = HEAD + """
uniform sampler2D uUnder;
out vec4 color;
void main() {
  ivec2 i = ivec2(gl_FragCoord.xy) * 2;
  ivec2 top = textureSize(uUnder, 0) - 1;
  color = (texelFetch(uUnder, min(i, top), 0) + texelFetch(uUnder, min(i + ivec2(1, 0), top), 0) + texelFetch(uUnder, min(i + ivec2(0, 1), top), 0) + texelFetch(uUnder, min(i + ivec2(1, 1), top), 0)) * 0.25;
}"""

    /** Una passata dello sfocato, lungo uWay; uSigma in punti di questa texture. */
    const val SOFT = HEAD + """
uniform sampler2D uUnder;
uniform ivec2 uWay;
uniform float uSigma;
out vec4 color;
void main() {
  ivec2 i = ivec2(gl_FragCoord.xy);
  ivec2 top = textureSize(uUnder, 0) - 1;
  vec4 sum = vec4(0.0);
  float total = 0.0;
  int reach = int(ceil(uSigma * 3.0));
  for (int k = -reach; k <= reach; k++) {
    float w = exp(-float(k * k) / (2.0 * uSigma * uSigma));
    sum += texelFetch(uUnder, clamp(i + uWay * k, ivec2(0), top), 0) * w;
    total += w;
  }
  color = sum / total;
}"""

    /**
     * Il risultato a 8 bit. Il punto (0, 0) del disegno va in uFrom, col verso di uFlip. uShow 1: sullo schermo, con gli scacchi sotto il trasparente e
     * lo sfondo fuori; 0: nel file, coi colori non moltiplicati, o stesi su uGround se uFlat. Il retino contro le bande dipende dal punto dell'immagine:
     * due riquadri vicini non si vedono, e i colori che erano già a 8 bit restano quelli.
     */
    const val OUTPUT = HEAD + """
uniform sampler2D uUnder;
uniform ivec2 uFrom;
uniform ivec2 uStart;
uniform int uHeight;
uniform vec4 uInside;
uniform int uShow;
uniform int uFlat;
uniform int uWide;
uniform vec3 uGround;
uniform float uCheck;
out vec4 color;
float noise(ivec2 p) {
  return fract(52.9829189 * fract(dot(vec2(p & 1023), vec2(0.06711056, 0.00583715)))) - 0.5;
}
vec3 decoded(vec3 c) { return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c)); }
vec3 encoded(vec3 c) { return mix(c * 12.92, 1.055 * pow(max(c, 0.0), vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c)); }
void main() {
  ivec2 at = ivec2(gl_FragCoord.xy);
  if (uShow == 1) at.y = uHeight - 1 - at.y;
  vec2 p = vec2(at) + 0.5;
  if (uShow == 1 && (p.x < uInside.x || p.y < uInside.y || p.x > uInside.z || p.y > uInside.w)) { color = vec4(uGround, 1.0); return; }
  ivec2 from = clamp(at + uFrom, ivec2(0), textureSize(uUnder, 0) - 1);
  vec4 c = clamp(texelFetch(uUnder, from, 0), 0.0, 1.0);
  float d = noise(from + uStart) * 0.8 / 255.0;
  if (uShow == 1) {
    float check = mod(floor(p.x / uCheck) + floor(p.y / uCheck), 2.0) < 0.5 ? 0.72 : 0.9;
    vec3 v = c.rgb + check * (1.0 - c.a);
    if (uWide == 1) {
      v = decoded(v);
      v = encoded(clamp(vec3(1.2249401 * v.r - 0.2249404 * v.g, -0.0420569 * v.r + 1.0420571 * v.g, -0.0196376 * v.r - 0.0786361 * v.g + 1.0982735 * v.b), 0.0, 1.0));
    }
    color = vec4(v + d, 1.0);
  } else if (uFlat == 1) color = vec4(c.rgb + uGround * (1.0 - c.a) + d, 1.0);
  else color = vec4(c.a > 0.0 ? c.rgb / c.a + d : vec3(0.0), c.a);
}"""
}
