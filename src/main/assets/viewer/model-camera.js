// Da dove si guarda il modello. L'asse Z è in alto; gli angoli e i gesti sono quelli del visore delle guide di stampa.

const HALF = 0.26; // la tangente di mezzo angolo di vista, in verticale
const VIEWS = {corner: [-0.55, 0.5], top: [0, Math.PI / 2], front: [0, 0], side: [-Math.PI / 2, 0]};

export class Camera {
  constructor(min, max) {
    this.min = min;
    this.max = max;
    this.center = min.map((v, i) => (v + max[i]) / 2);
    this.radius = Math.max(Math.hypot(...max.map((v, i) => v - min[i])) / 2, 1e-6);
    this.width = this.height = 1;
    this.look('corner');
  }

  resize(width, height) {
    this.width = width;
    this.height = height;
    if (this.whole) this.fit();
  }

  look(view) {
    this.view = view;
    [this.yaw, this.pitch] = VIEWS[view];
    this.fit();
  }

  /** Tutto il modello dentro lo schermo, guardato da dove si è. */
  fit() {
    this.whole = true;
    this.target = [...this.center];
    this.axes();
    let far = 0;
    for (let i = 0; i < 8; i++) {
      const p = this.center.map((c, k) => (i >> k & 1 ? this.max[k] : this.min[k]) - c);
      const depth = dot(p, this.forward);
      far = Math.max(far, Math.abs(dot(p, this.right)) / (HALF * this.width / this.height) - depth, Math.abs(dot(p, this.up)) / HALF - depth);
    }
    this.distance = Math.max(far * 1.12, this.radius * 0.01);
    this.update();
  }

  turn(dx, dy) {
    this.view = '';
    this.whole = false;
    this.yaw += dx * 0.008;
    this.pitch = Math.max(-Math.PI / 2, Math.min(Math.PI / 2, this.pitch + dy * 0.006));
    this.update();
  }

  /** Sposta di pixel e ingrandisce attorno al punto dello schermo (x, y). */
  move(dx, dy, scale, x, y) {
    this.whole = false;
    const before = this.distance;
    this.distance = Math.max(this.radius * 0.02, Math.min(this.radius * 60, before / scale));
    const pixel = 2 * HALF / this.height, change = (before - this.distance) * pixel;
    const across = (x - this.width / 2) * change - dx * this.distance * pixel, along = (this.height / 2 - y) * change + dy * this.distance * pixel;
    this.target = this.target.map((v, i) => v + this.right[i] * across + this.up[i] * along);
    this.update();
  }

  axes() {
    const [sy, cy, sp, cp] = [Math.sin(this.yaw), Math.cos(this.yaw), Math.sin(this.pitch), Math.cos(this.pitch)];
    this.right = [cy, -sy, 0];
    this.forward = [sy * cp, cy * cp, -sp];
    this.up = [sy * sp, cy * sp, cp];
  }

  update() {
    this.axes();
    this.eye = this.target.map((v, i) => v - this.forward[i] * this.distance);
    const deep = dot(this.center.map((v, i) => v - this.eye[i]), this.forward), room = this.radius * 1.7;
    this.near = Math.max(deep - room, this.distance * 0.02, this.radius * 0.001);
    this.far = Math.max(deep + room, this.near * 2);
    const [r, u, f, e, n, z] = [this.right, this.up, this.forward, this.eye, this.near, this.far];
    const [sx, sy] = [1 / (HALF * this.width / this.height), 1 / HALF], a = (z + n) / (z - n), b = -2 * z * n / (z - n);
    this.matrix = new Float32Array([
      r[0] * sx, u[0] * sy, f[0] * a, f[0], r[1] * sx, u[1] * sy, f[1] * a, f[1], r[2] * sx, u[2] * sy, f[2] * a, f[2],
      -dot(r, e) * sx, -dot(u, e) * sy, -dot(f, e) * a + b, -dot(f, e),
    ]);
    /** Quanto è grande un pixel a distanza uno. */
    this.pixel = 2 * HALF / this.height;
  }

  /** Dove cade sullo schermo un punto del modello. */
  project(p) {
    const v = p.map((x, i) => x - this.eye[i]), depth = dot(v, this.forward);
    if (depth <= 0) return null;
    return {x: this.width / 2 + dot(v, this.right) / depth / this.pixel, y: this.height / 2 - dot(v, this.up) / depth / this.pixel};
  }

  /** Il punto del modello sotto (x, y), data la profondità fra 0 e 1 letta dal disegno. */
  unproject(x, y, z) {
    const depth = 2 * this.near * this.far / (this.far + this.near - (2 * z - 1) * (this.far - this.near));
    const [across, along] = [(x - this.width / 2) * this.pixel * depth, (this.height / 2 - y) * this.pixel * depth];
    return this.eye.map((v, i) => v + this.forward[i] * depth + this.right[i] * across + this.up[i] * along);
  }
}

const dot = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
