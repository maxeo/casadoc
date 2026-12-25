// Il disegno di una geometria con WebGL: chiede le tabelle a pezzi (res/mesh/…), le mette nella scheda grafica e non le tiene.
import {compile, mesh, lines, path} from './model-shaders.js';

const REACH = 16; // quanti pixel attorno al dito si guardano per trovare la forma

export class Scene {
  constructor(canvas, data, camera) {
    this.canvas = canvas;
    this.data = data;
    this.camera = camera;
    this.hidden = new Set();
    this.color = null;
    this.cut = null;
    this.wire = this.edges = false;
    this.floor = true;
    this.shown = ~1 >>> 0;
    this.layer = data.layers?.length ?? 0;
    this.gl = canvas.getContext('webgl2', {antialias: true, alpha: false, stencil: true, powerPreference: 'high-performance'});
  }

  /** Carica tutto; si richiama anche quando il telefono ha tolto la scheda grafica alla pagina e poi gliel'ha ridata. */
  async load() {
    const {gl, data} = this;
    this.ready = false;
    this.programs = {};
    this.lineBuffer = null;
    this.wireSize = 0;
    this.building = null;
    gl.enable(gl.DEPTH_TEST);
    gl.depthFunc(gl.LEQUAL);
    gl.clearColor(0.125, 0.129, 0.141, 1);
    this.grid();
    if (data.kind === 'path') await this.loadPath();
    else await this.loadMesh();
    this.ready = true;
    this.draw();
  }

  async table(name, size, target = this.gl.ARRAY_BUFFER) {
    const {gl} = this, buffer = gl.createBuffer(), {part} = this.data;
    gl.bindVertexArray(null);
    gl.bindBuffer(target, buffer);
    gl.bufferData(target, size * 4, gl.STATIC_DRAW);
    for (let i = 0; i * part < size; i++) {
      const bytes = await piece(name, i);
      gl.bindVertexArray(null);
      gl.bindBuffer(target, buffer);
      gl.bufferSubData(target, i * part * 4, bytes);
    }
    if (gl.getError() === gl.OUT_OF_MEMORY) throw new Error('memory');
    return buffer;
  }

  async loadMesh() {
    const {gl, data} = this, n = data.vertices;
    const positions = await this.table('positions', n * 3), normals = await this.table('normals', n);
    const colors = data.colors && await this.table('colors', n), uv = data.uv && await this.table('uv', n * 2);
    this.indices = await this.table('indices', data.indices, gl.ELEMENT_ARRAY_BUFFER);
    this.edgeBuffer = data.edges ? await this.table('edges', data.edges, gl.ELEMENT_ARRAY_BUFFER) : null;
    this.faces = gl.createVertexArray();
    gl.bindVertexArray(this.faces);
    attribute(gl, 0, positions, 3, gl.FLOAT);
    attribute(gl, 1, normals, 4, gl.INT_2_10_10_10_REV, true);
    if (colors) attribute(gl, 2, colors, 4, gl.UNSIGNED_BYTE, true);
    if (uv) attribute(gl, 3, uv, 2, gl.FLOAT);
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, this.indices);
    this.outline = gl.createVertexArray();
    gl.bindVertexArray(this.outline);
    attribute(gl, 0, positions, 3, gl.FLOAT);
    attribute(gl, 1, normals, 4, gl.INT_2_10_10_10_REV, true);
    gl.bindVertexArray(null);
    this.images = await Promise.all([...new Set(data.groups.map(g => g[1]))].filter(i => i >= 0).map(async i => [i, await this.image(i)])).then(Object.fromEntries);
  }

  async image(index) {
    const {gl} = this;
    try {
      const bitmap = await createImageBitmap(await (await fetch(`res/image/${index}`)).blob(), {colorSpaceConversion: 'none'});
      const most = Math.min(4096, gl.getParameter(gl.MAX_TEXTURE_SIZE)), k = Math.min(1, most / Math.max(bitmap.width, bitmap.height));
      const small = k < 1 ? await createImageBitmap(bitmap, {resizeWidth: Math.round(bitmap.width * k), resizeHeight: Math.round(bitmap.height * k)}) : bitmap;
      const texture = gl.createTexture();
      gl.bindTexture(gl.TEXTURE_2D, texture);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, small);
      gl.generateMipmap(gl.TEXTURE_2D);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR);
      return texture;
    } catch (e) {
      console.warn('immagine non leggibile', e.message);
      return null;
    }
  }

  async loadPath() {
    const {gl, data} = this, points = await this.table('points', data.points * 4);
    this.ribbon = gl.createVertexArray();
    gl.bindVertexArray(this.ribbon);
    // ogni tratto va da un punto al successivo: la stessa tabella letta due volte, una riga più avanti
    attribute(gl, 0, points, 3, gl.FLOAT, false, 16, 0);
    attribute(gl, 1, points, 3, gl.FLOAT, false, 16, 16);
    gl.enableVertexAttribArray(2);
    gl.vertexAttribIPointer(2, 1, gl.UNSIGNED_INT, 16, 28);
    for (let i = 0; i < 3; i++) gl.vertexAttribDivisor(i, 1);
    gl.bindVertexArray(null);
    this.palette = new Float32Array(48);
    data.palette.forEach((c, i) => this.palette.set([c >> 16, c >> 8 & 255, c & 255].map(v => v / 255), i * 3));
  }

  /** Il piano sotto al modello, a quadretti da 10 mm (di più se il modello è enorme). */
  grid() {
    const {gl, camera: {min, max}} = this, size = Math.max(max[0] - min[0], max[1] - min[1]);
    this.step = 10;
    while (size / this.step > 150) this.step *= 10;
    const s = this.step, from = [0, 1].map(i => Math.floor(min[i] / s) * s - s), to = [0, 1].map(i => Math.ceil(max[i] / s) * s + s);
    const z = min[2] - this.camera.radius * 0.0005, points = [];
    for (let i = 0; from[0] + i * s <= to[0] + s / 2; i++) points.push(from[0] + i * s, from[1], z, from[0] + i * s, to[1], z);
    for (let i = 0; from[1] + i * s <= to[1] + s / 2; i++) points.push(from[0], from[1] + i * s, z, to[0], from[1] + i * s, z);
    this.gridSize = points.length / 3;
    this.plane = gl.createVertexArray();
    gl.bindVertexArray(this.plane);
    const buffer = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, buffer);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(points), gl.STATIC_DRAW);
    attribute(gl, 0, buffer, 3, gl.FLOAT);
    gl.bindVertexArray(null);
  }

  /** Il fil di ferro si prepara la prima volta che si chiede: sono tre lati per triangolo, metà se i triangoli sono tantissimi. */
  async buildWire() {
    const {gl, data} = this, half = data.indices > 3e6, buffer = gl.createBuffer();
    const pieces = [];
    this.wireRanges = data.groups.map(() => [0, 0]);
    let size = 0, group = 0;
    for (let i = 0; i * data.part < data.indices; i++) {
      const from = new Uint32Array(await piece('indices', i)), to = new Uint32Array(from.length * 2);
      let n = 0;
      for (let k = 0; k < from.length; k += 3) {
        while (i * data.part + k >= data.groups[group][2] + data.groups[group][3]) this.wireRanges[++group] = [size + n, 0];
        for (let j = 0; j < 3; j++) {
          const a = from[k + j], b = from[k + (j + 1) % 3];
          if (half && a > b) continue;
          to[n++] = a;
          to[n++] = b;
          this.wireRanges[group][1] += 2;
        }
      }
      size += n;
      pieces.push(to.subarray(0, n));
    }
    gl.bindVertexArray(null);
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, buffer);
    gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, size * 4, gl.STATIC_DRAW);
    let at = 0;
    for (const p of pieces) {
      gl.bufferSubData(gl.ELEMENT_ARRAY_BUFFER, at * 4, p);
      at += p.length;
    }
    this.lineBuffer = buffer;
    this.wireSize = size;
    this.draw();
  }

  /** Chiede un disegno: ne parte uno solo per fotogramma, e solo se è cambiato qualcosa. */
  draw() {
    if (this.queued) return;
    this.queued = true;
    requestAnimationFrame(() => {
      this.queued = false;
      if (this.ready && !this.gl.isContextLost()) this.paint();
      this.drawn?.();
    });
  }

  resize(width, height) {
    // oltre due pixel per punto non si vede differenza, e la scheda grafica fatica il doppio
    this.ratio = Math.min(devicePixelRatio || 1, 2);
    this.canvas.width = Math.max(1, Math.round(width * this.ratio));
    this.canvas.height = Math.max(1, Math.round(height * this.ratio));
    this.camera.resize(width, height);
    this.draw();
  }

  paint() {
    const {gl, canvas} = this;
    gl.viewport(0, 0, canvas.width, canvas.height);
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT | gl.STENCIL_BUFFER_BIT);
    if (this.data.kind === 'path') this.ribbons();
    else this.solids();
    // per ultimo: così sta dietro anche alle sezioni
    if (this.floor) this.strokes(this.plane, null, [0, this.gridSize], [0.42, 0.44, 0.48, 1], 0);
  }

  solids() {
    if (this.wire && !this.lineBuffer) this.building ??= this.buildWire().catch(e => console.error(e));
    if (!this.wire || !this.lineBuffer) this.surfaces();
    if (this.wire && this.lineBuffer) this.data.groups.forEach((g, i) => this.hidden.has(i) || this.strokes(this.outline, this.lineBuffer, this.wireRanges[i], [...(this.color ?? rgb(g[0])), 1], 0, 'LIT'));
    if (this.edges && this.edgeBuffer) {
      // neri sui colori chiari, chiari su quelli scuri
      const color = g => this.wire || Math.max(...this.color ?? rgb(g[0])) < 0.35 ? [0.85, 0.87, 0.9, 1] : [0.05, 0.06, 0.08, 1];
      this.data.groups.forEach((g, i) => this.hidden.has(i) || this.strokes(this.outline, this.edgeBuffer, [g[4], g[5]], color(g), 0.00004));
    }
  }

  use(source, name, ...defines) {
    const key = [name, ...defines].join(), {gl, camera} = this;
    const p = this.programs[key] ??= compile(gl, source, defines);
    gl.useProgram(p.program);
    gl.uniformMatrix4fv(p.at.matrix, false, camera.matrix);
    for (const v of ['eye', 'right', 'up', 'forward']) if (p.at[v]) gl.uniform3fv(p.at[v], camera[v]);
    if (p.at.cut && this.cut) gl.uniform4fv(p.at.cut, this.cut);
    return p.at;
  }

  /**
   * Le facce. Col taglio di una forma piena, dove la prima cosa che si vede è una faccia interna lì c'è la sezione: lo stencil
   * segna quei punti col numero del gruppo, e un secondo giro ci disegna la sezione.
   */
  surfaces(...defines) {
    const {gl} = this;
    if (!this.cut || !this.data.closed) return this.faceGroups([...this.cut ? ['CUT'] : [], ...defines]);
    gl.enable(gl.STENCIL_TEST);
    gl.stencilOpSeparate(gl.FRONT, gl.KEEP, gl.KEEP, gl.ZERO);
    gl.stencilOpSeparate(gl.BACK, gl.KEEP, gl.KEEP, gl.REPLACE);
    this.faceGroups(['CUT', ...defines], i => gl.stencilFunc(gl.ALWAYS, i % 255 + 1, 255));
    gl.stencilOp(gl.KEEP, gl.KEEP, gl.KEEP);
    gl.enable(gl.CULL_FACE);
    gl.cullFace(gl.FRONT);
    gl.depthFunc(gl.ALWAYS);
    this.faceGroups(['CUT', 'SECTION', ...defines], i => gl.stencilFunc(gl.EQUAL, i % 255 + 1, 255));
    gl.depthFunc(gl.LEQUAL);
    gl.disable(gl.CULL_FACE);
    gl.disable(gl.STENCIL_TEST);
  }

  faceGroups(defines, before) {
    const {gl, data} = this, at = this.use(mesh, 'mesh', ...defines);
    gl.uniform1i(at.repaint, this.color !== null);
    gl.uniform1f(at.ratio, this.ratio);
    gl.enable(gl.POLYGON_OFFSET_FILL);
    gl.polygonOffset(1, 1);
    gl.bindVertexArray(this.faces);
    gl.vertexAttrib4f(2, 0, 0, 0, 0);
    data.groups.forEach(([color, image, first, count], i) => {
      if (this.hidden.has(i)) return;
      before?.(i);
      gl.uniform3fv(at.color, this.color ?? rgb(color));
      gl.uniform1i(at.textured, !!this.images[image]);
      if (this.images[image]) gl.bindTexture(gl.TEXTURE_2D, this.images[image]);
      gl.drawElements(gl.TRIANGLES, count, gl.UNSIGNED_INT, first * 4);
    });
    gl.bindVertexArray(null);
    gl.disable(gl.POLYGON_OFFSET_FILL);
  }

  strokes(array, elements, [first, count], color, lift, ...defines) {
    if (!count) return;
    const {gl} = this, at = this.use(lines, 'lines', ...defines, ...elements && this.cut ? ['CUT'] : []);
    gl.uniform4fv(at.color, color);
    gl.uniform1f(at.lift, lift);
    gl.bindVertexArray(array);
    if (elements) {
      gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, elements);
      gl.drawElements(gl.LINES, count, gl.UNSIGNED_INT, first * 4);
    } else gl.drawArrays(gl.LINES, first, count);
    gl.bindVertexArray(null);
  }

  ribbons(...defines) {
    const {gl, data} = this, at = this.use(path, 'path', ...defines);
    const count = (this.layer < data.layers.length ? data.layers[this.layer] : data.points) - 1;
    if (count < 1) return;
    gl.uniform3fv(at.palette, this.palette);
    gl.uniform1ui(at.shown, this.shown);
    gl.uniform1f(at.pixel, this.camera.pixel / this.ratio);
    gl.uniform1f(at.height, data.height);
    gl.bindVertexArray(this.ribbon);
    gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, count);
    gl.bindVertexArray(null);
  }

  /** Il punto della forma sotto (x, y), o il più vicino lì attorno; null se lì non c'è niente. */
  pick(x, y) {
    if (!this.ready) return null;
    const {gl, canvas, ratio, camera} = this, size = REACH * 2 + 1, [px, py] = [Math.round(x * ratio), Math.round(canvas.height - y * ratio)];
    const target = gl.createFramebuffer(), color = gl.createRenderbuffer(), depth = gl.createRenderbuffer();
    gl.bindFramebuffer(gl.FRAMEBUFFER, target);
    for (const [buffer, format, slot] of [[color, gl.RGBA8, gl.COLOR_ATTACHMENT0], [depth, gl.DEPTH24_STENCIL8, gl.DEPTH_STENCIL_ATTACHMENT]]) {
      gl.bindRenderbuffer(gl.RENDERBUFFER, buffer);
      gl.renderbufferStorage(gl.RENDERBUFFER, format, size, size);
      gl.framebufferRenderbuffer(gl.FRAMEBUFFER, slot, gl.RENDERBUFFER, buffer);
    }
    gl.viewport(REACH - px, REACH - py, canvas.width, canvas.height);
    gl.clearColor(1, 1, 1, 1);
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT | gl.STENCIL_BUFFER_BIT);
    if (this.data.kind === 'path') this.ribbons('PICK');
    else this.surfaces('PICK');
    const pixels = new Uint8Array(size * size * 4);
    gl.readPixels(0, 0, size, size, gl.RGBA, gl.UNSIGNED_BYTE, pixels);
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
    gl.deleteFramebuffer(target);
    gl.deleteRenderbuffer(color);
    gl.deleteRenderbuffer(depth);
    gl.clearColor(0.125, 0.129, 0.141, 1);
    let best = null, near = Infinity;
    for (let j = 0; j < size; j++) for (let i = 0; i < size; i++) {
      const k = (j * size + i) * 4, away = Math.hypot(i - REACH, j - REACH);
      if (away >= near || pixels[k] === 255 && pixels[k + 1] === 255) continue;
      near = away;
      best = [(px + i - REACH) / ratio, (canvas.height - py - j + REACH) / ratio, (pixels[k] + pixels[k + 1] / 255 + pixels[k + 2] / 65025 + pixels[k + 3] / 16581375) / 255];
    }
    return best && camera.unproject(...best);
  }
}

const piece = (name, i) => fetch(`res/mesh/${name}/${i}`).then(r => {
  if (!r.ok) throw new Error(`manca ${name} ${i}`);
  return r.arrayBuffer();
});

/** Da 0xBBGGRR, l'ordine del file, a tre numeri fra 0 e 1. */
const rgb = c => [c & 255, c >> 8 & 255, c >> 16 & 255].map(v => v / 255);

function attribute(gl, at, buffer, size, type, scaled = false, stride = 0, offset = 0) {
  gl.bindBuffer(gl.ARRAY_BUFFER, buffer);
  gl.enableVertexAttribArray(at);
  gl.vertexAttribPointer(at, size, type, scaled, stride, offset);
}
