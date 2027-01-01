// Compone immagini già pronte sulla scheda grafica, per far vedere un gesto senza chiedere niente al telefono: una sopra l'altra coi loro posti, o due insieme in un riquadro
// o da una parte e dall'altra di una linea. I conti sono quelli di PairStill e PlaceEffect. Le misure sono in punti del fotogramma, dall'angolo in alto a sinistra.

const CORNER = 'attribute vec2 a; varying vec2 v; uniform mat3 uWay; void main() { v = a; gl_Position = vec4((uWay * vec3(a, 1.0)).xy, 0.0, 1.0); }'
const QUAD = 'precision highp float; varying vec2 v; uniform sampler2D uShot; uniform float uOpacity; uniform vec4 uPart; void main() { if (v.x < uPart.x || v.y < uPart.y || v.x > uPart.z || v.y > uPart.w) discard; gl_FragColor = texture2D(uShot, v) * uOpacity; }'
const LAST = 'precision highp float; varying vec2 v; uniform sampler2D uShot; uniform float uDark; void main() { gl_FragColor = vec4(texture2D(uShot, vec2(v.x, 1.0 - v.y)).rgb * (1.0 - uDark), 1.0); }'
// l'immagine sotto sta in uUnderTo e quella sopra in uOverTo; uLine è la perpendicolare alla linea e la sua distanza dall'angolo: sopra sta dove è negativo
const PAIR = `precision highp float;
varying vec2 v;
uniform sampler2D uUnder, uOver;
uniform vec4 uUnderTo, uUnderFrom, uOverTo, uOverFrom;
uniform vec2 uPixels;
uniform vec3 uGround, uInk, uLine;
uniform float uHasUnder, uHasOver, uMode, uRadius, uThick, uSoft, uFeather, uOpacity;
vec4 shot(sampler2D s, vec4 to, vec4 from, float free) {
  vec2 at = (v - to.xy) / (to.zw - to.xy);
  if (free < 0.5 && (at.x < 0.0 || at.y < 0.0 || at.x >= 1.0 || at.y >= 1.0)) return vec4(0.0);
  return texture2D(s, clamp(mix(from.xy, from.zw, at), 0.0, 1.0));
}
float edge() {
  vec2 halfSize = (uOverTo.zw - uOverTo.xy) * uPixels * 0.5;
  float radius = min(halfSize.x, halfSize.y) * uRadius;
  vec2 d = abs((v - (uOverTo.xy + uOverTo.zw) * 0.5) * uPixels) - halfSize + radius;
  return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - radius;
}
void main() {
  float free = uSoft;
  vec4 under = uHasUnder > 0.5 ? shot(uUnder, uUnderTo, uUnderFrom, free) : vec4(0.0);
  vec3 color = under.rgb + uGround * (1.0 - under.a);
  vec4 over = uHasOver > 0.5 ? shot(uOver, uOverTo, uOverFrom, free) : vec4(0.0);
  float part = 1.0;
  if (uMode > 1.5) {
    float side = dot(v * uPixels, uLine.xy) - uLine.z;
    part = uSoft > 0.5 ? 1.0 - smoothstep(-uFeather, uFeather, side) : clamp(0.5 - side, 0.0, 1.0);
    if (uHasOver < 0.5) over = vec4(uGround, 1.0);
  } else if (uMode > 0.5) {
    float d = edge();
    float stroke = uThick <= 0.0 ? 0.0 : uSoft > 0.5 ? step(-uThick, d) : clamp(0.5 + d + uThick, 0.0, 1.0);
    part = uSoft > 0.5 ? uOpacity * (1.0 - smoothstep(-max(uFeather, 0.75), uFeather > 0.0 ? 0.0 : 0.75, d)) : clamp(0.5 - d, 0.0, 1.0);
    over = mix(over, vec4(uInk, 1.0), stroke);
  }
  gl_FragColor = vec4(over.rgb * part + color * (1.0 - over.a * part), 1.0);
}`

const WHOLE = [0, 0, 1, 1]
const rgb = c => [1, 3, 5].map(i => parseInt(c.slice(i, i + 2), 16) / 255)

/** Il nome di quello che si è composto finora: si può mettere sotto, o inquadrare, come un'immagine. */
export const BELOW = ' '

export class Composer {
  /** Si può usare; falso se il browser non ha la scheda grafica, o l'ha persa: allora si fa senza. */
  ready = false
  #shots = new Map()
  #made = null
  #now = 0

  constructor(canvas) {
    this.canvas = canvas
    canvas.addEventListener('webglcontextlost', e => {
      e.preventDefault()
      this.ready = false
      this.#shots.clear()
    })
    canvas.addEventListener('webglcontextrestored', () => this.#build())
    this.gl = canvas.getContext('webgl', { alpha: false, antialias: false, depth: false })
    if (this.gl) this.#build()
  }

  #build() {
    const { gl } = this
    const program = (vertex, fragment) => {
      const p = gl.createProgram()
      for (const [kind, text] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
        const s = gl.createShader(kind)
        gl.shaderSource(s, text)
        gl.compileShader(s)
        gl.attachShader(p, s)
      }
      gl.bindAttribLocation(p, 0, 'a')
      gl.linkProgram(p)
      if (!gl.getProgramParameter(p, gl.LINK_STATUS)) return null
      const at = {}
      for (let i = 0; i < gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i++) {
        const { name } = gl.getActiveUniform(p, i)
        at[name] = gl.getUniformLocation(p, name)
      }
      return { p, at }
    }
    this.pairs = program(CORNER, PAIR)
    this.quads = program(CORNER, QUAD)
    this.last = program(CORNER, LAST)
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer())
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([0, 0, 1, 0, 0, 1, 1, 1]), gl.STATIC_DRAW)
    gl.enableVertexAttribArray(0)
    gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0)
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true)
    gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA)
    this.#made = null
    this.ready = !!(this.pairs && this.quads && this.last)
  }

  #texture() {
    const { gl } = this
    const x = gl.createTexture()
    gl.bindTexture(gl.TEXTURE_2D, x)
    for (const k of [gl.TEXTURE_WRAP_S, gl.TEXTURE_WRAP_T]) gl.texParameteri(gl.TEXTURE_2D, k, gl.CLAMP_TO_EDGE)
    for (const k of [gl.TEXTURE_MIN_FILTER, gl.TEXTURE_MAG_FILTER]) gl.texParameteri(gl.TEXTURE_2D, k, gl.LINEAR)
    return x
  }

  // ---------------------------------------------------------------- le immagini

  /** Tiene [image], un ImageBitmap o un canvas, col nome [name], al posto di quella di prima. */
  put(name, image) {
    if (!this.ready) return
    const { gl } = this
    this.drop(name)
    const texture = this.#texture()
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, image)
    this.#shots.set(name, { texture, width: image.width, height: image.height })
  }
  has(name) { return this.#shots.has(name) }
  /** Quanto è grande l'immagine [name]. */
  sizeOf(name) { return this.#shots.get(name) }
  drop(name) {
    const x = this.#shots.get(name)
    if (x) this.gl.deleteTexture(x.texture)
    this.#shots.delete(name)
  }
  /** Lascia tutte le immagini, e la memoria che tenevano. */
  free() {
    for (const name of [...this.#shots.keys()]) this.drop(name)
    for (const m of this.#made?.all ?? []) {
      this.gl.deleteFramebuffer(m.target)
      this.gl.deleteTexture(m.texture)
    }
    this.#made = null
    this.canvas.width = this.canvas.height = 1
  }

  // ---------------------------------------------------------------- comporre

  /** Comincia un fotogramma largo [width] e alto [height], tutto di [color]. */
  start(width, height, color = '#000000') {
    const { gl } = this
    if (this.#made?.width !== width || this.#made.height !== height) {
      for (const m of this.#made?.all ?? []) {
        gl.deleteFramebuffer(m.target)
        gl.deleteTexture(m.texture)
      }
      const all = [0, 1].map(() => {
        const texture = this.#texture()
        gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, width, height, 0, gl.RGBA, gl.UNSIGNED_BYTE, null)
        const target = gl.createFramebuffer()
        gl.bindFramebuffer(gl.FRAMEBUFFER, target)
        gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, texture, 0)
        return { texture, target }
      })
      this.#made = { width, height, all }
      this.canvas.width = width
      this.canvas.height = height
    }
    this.#now = 0
    gl.viewport(0, 0, width, height)
    gl.bindFramebuffer(gl.FRAMEBUFFER, this.#made.all[0].target)
    gl.clearColor(...rgb(color), 1)
    gl.clear(gl.COLOR_BUFFER_BIT)
  }

  #bind(unit, name) {
    const { gl } = this
    gl.activeTexture(gl.TEXTURE0 + unit)
    gl.bindTexture(gl.TEXTURE_2D, name === BELOW ? this.#made.all[this.#now].texture : this.#shots.get(name)?.texture ?? null)
    gl.activeTexture(gl.TEXTURE0)
  }

  /**
   * Due immagini insieme, al posto di quello che c'era: [under] sotto e [over] sopra, ognuna `{ name, to, from }` coi riquadri `[sinistra, alto, destra, basso]` da 0 a 1, [to]
   * nel fotogramma e [from] nell'immagine; il nome può essere [BELOW]. Quella sopra si vede in `inset`, `{ radius, feather, opacity, thick, ink }`, o dalla parte negativa di
   * `line`, `{ x, y, reach, feather }`; senza nessuno dei due, dappertutto. Con [soft] si mescolano.
   */
  pair({ under, over, inset, line, soft, ground = '#000000' }) {
    const { gl } = this
    const { at, p } = this.pairs
    const next = 1 - this.#now
    gl.disable(gl.BLEND)
    gl.useProgram(p)
    this.#bind(0, under?.name)
    this.#bind(1, over?.name)
    gl.bindFramebuffer(gl.FRAMEBUFFER, this.#made.all[next].target)
    gl.uniform1i(at.uUnder, 0)
    gl.uniform1i(at.uOver, 1)
    gl.uniform1f(at.uHasUnder, under ? 1 : 0)
    gl.uniform1f(at.uHasOver, over ? 1 : 0)
    gl.uniform4fv(at.uUnderTo, under?.to ?? WHOLE)
    gl.uniform4fv(at.uUnderFrom, under?.from ?? WHOLE)
    gl.uniform4fv(at.uOverTo, over?.to ?? inset?.to ?? WHOLE)
    gl.uniform4fv(at.uOverFrom, over?.from ?? WHOLE)
    gl.uniform2f(at.uPixels, this.#made.width, this.#made.height)
    gl.uniform3fv(at.uGround, rgb(ground))
    gl.uniform3fv(at.uInk, rgb(inset?.ink ?? '#ffffff'))
    gl.uniform3f(at.uLine, line?.x ?? 0, line?.y ?? 0, line?.reach ?? 0)
    gl.uniform1f(at.uMode, line ? 2 : inset ? 1 : 0)
    gl.uniform1f(at.uRadius, inset?.radius ?? 0)
    gl.uniform1f(at.uThick, inset?.ink ? inset.thick : 0)
    gl.uniform1f(at.uSoft, soft ? 1 : 0)
    gl.uniform1f(at.uFeather, (line ?? inset)?.feather ?? 0)
    gl.uniform1f(at.uOpacity, inset?.opacity ?? 1)
    gl.uniformMatrix3fv(at.uWay, false, [2, 0, 0, 0, 2, 0, -1, -1, 1])
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4)
    this.#now = next
  }

  /** L'immagine [name] sopra al resto: [way], `[a, b, c, d, e, f]` come in un canvas, porta i suoi punti in quelli del fotogramma; [part] è quella che se ne vede. */
  place(name, [a, b, c, d, e, f], opacity = 1, part = WHOLE) {
    const { gl } = this
    const s = this.#shots.get(name)
    if (!s) return
    const { at, p } = this.quads
    const [w, h] = [2 / this.#made.width, 2 / this.#made.height]
    gl.enable(gl.BLEND)
    gl.useProgram(p)
    this.#bind(0, name)
    gl.bindFramebuffer(gl.FRAMEBUFFER, this.#made.all[this.#now].target)
    gl.uniform1i(at.uShot, 0)
    gl.uniform1f(at.uOpacity, opacity)
    gl.uniform4fv(at.uPart, part)
    gl.uniformMatrix3fv(at.uWay, false, [a * s.width * w, b * s.width * h, 0, c * s.height * w, d * s.height * h, 0, e * w - 1, f * h - 1, 1])
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4)
  }

  /** Finito: si vede sul canvas, più scuro di [dark], da 0 a 1. */
  show(dark = 0) {
    const { gl } = this
    const { at, p } = this.last
    gl.disable(gl.BLEND)
    gl.useProgram(p)
    this.#bind(0, BELOW)
    gl.bindFramebuffer(gl.FRAMEBUFFER, null)
    gl.uniform1i(at.uShot, 0)
    gl.uniform1f(at.uDark, dark)
    gl.uniformMatrix3fv(at.uWay, false, [2, 0, 0, 0, 2, 0, -1, -1, 1])
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4)
  }
}
