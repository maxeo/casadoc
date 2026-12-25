// I comandi del visore di modelli 3D e disegni tecnici. La pagina la scrive ModelPage.kt; qui si collegano pulsanti, gesti e disegno.
import {Camera} from './model-camera.js';
import {Scene} from './model-scene.js';
import {touch} from './model-touch.js';
import texts from './texts.js';

const number = (n, digits = n >= 1000 ? 0 : n >= 10 ? 1 : 2) => n.toLocaleString(texts.language, {minimumFractionDigits: digits, maximumFractionDigits: digits});
// «%1$s» e gli altri segnaposto dei testi
const fill = (text, ...values) => text.replace(/%(\d)\$s/g, (_, i) => values[i - 1]);

export async function ready(root) {
  const canvas = root.querySelector('canvas'), paper = root.querySelector('.paper');
  if (!canvas && !paper) return;
  const stage = root.querySelector('.stage'), all = selector => [...root.querySelectorAll(selector)];
  const hint = text => {
    const line = root.querySelector('.hint');
    line.textContent = text ?? '';
    line.hidden = !text;
  };
  const model = canvas ? await solid(canvas, stage, root, hint) : flat(paper, stage);
  if (!model) return;

  // ---------------------------------------------------------------- misura fra due punti

  let measuring = false, points = [];
  const marks = root.querySelector('.marks');
  const mark = () => {
    const at = points.map(model.project);
    marks.innerHTML = at.every(p => p) ? (at.length === 2 ? `<line x1="${at[0].x}" y1="${at[0].y}" x2="${at[1].x}" y2="${at[1].y}"/>` : '') + at.map(p => `<circle cx="${p.x}" cy="${p.y}" r="6"/>`).join('') : '';
  };
  const measure = on => {
    measuring = on;
    points = [];
    mark();
    hint(on ? texts.firstPoint : null);
  };
  model.drawn(mark);

  touch(canvas ?? paper, {
    drag: model.drag,
    pinch: model.pinch,
    tap(x, y) {
      if (!measuring) return;
      const p = model.pick(x, y);
      if (!p) return hint(texts.noPoint);
      points = points.length === 1 ? [points[0], p] : [p];
      mark();
      hint(points.length === 1 ? texts.secondPoint : model.distance(...points));
    },
    // mentre si misura due tocchi vicini sono due punti
    again() {
      if (measuring) return false;
      model.reset();
      pressView('corner');
      return true;
    },
  });

  // ---------------------------------------------------------------- pulsanti

  const pressView = name => all('[data-view]').forEach(b => b.classList.toggle('current', b.dataset.view === name));
  model.turned?.(() => pressView(''));
  pressView('corner');
  const open = name => all('.panel').forEach(p => {
    const show = p.dataset.panel === name;
    p.hidden = !show;
    const button = root.querySelector(`[data-panel="${p.dataset.panel}"]:not(.panel)`);
    button?.setAttribute('aria-pressed', show);
    button?.setAttribute('aria-expanded', show);
  });
  const opened = () => all('.panel').find(p => !p.hidden)?.dataset.panel;

  root.addEventListener('click', e => {
    const button = e.target.closest('button');
    if (!button) return;
    const {view, toggle, panel, act, axis, color} = button.dataset;
    if (view) {
      model.look(view);
      pressView(view);
    }
    if (panel) open(opened() === panel ? null : panel);
    if (toggle) {
      // il taglio è acceso ma il suo riquadro è chiuso: prima si riapre
      if (toggle === 'cut' && model.cutting() && opened() !== 'cut') return open('cut');
      const on = button.getAttribute('aria-pressed') !== 'true';
      button.setAttribute('aria-pressed', on);
      if (toggle === 'measure') measure(on);
      else model.toggle(toggle, on);
      if (toggle === 'cut') open(on ? 'cut' : opened() === 'cut' ? null : opened());
    }
    if (act) model.act(act);
    if (axis || color !== undefined) for (const b of button.parentElement.children) b.setAttribute('aria-pressed', b === button);
    if (axis) model.axis(+axis);
    if (color !== undefined) model.paint(color);
  });
  root.addEventListener('input', e => {
    const {piece, cut, layer} = e.target.dataset;
    if (piece) model.show(+piece, e.target.checked);
    if (cut !== undefined) model.cut(e.target.value / 1000);
    if (layer !== undefined) model.layer(+e.target.value);
  });
}

// ---------------------------------------------------------------- modelli 3D e percorsi di stampa

async function solid(canvas, stage, root, hint) {
  const data = JSON.parse(canvas.dataset.model), {min, max} = data;
  const camera = new Camera(min, max), scene = new Scene(canvas, data, camera);
  if (!scene.gl) return hint(texts.no3d);
  const load = () => scene.load().catch(e => {
    console.error(e);
    if (!scene.gl.isContextLost()) hint(texts.modelTooLarge);
  });
  // il telefono può riprendersi la scheda grafica, per esempio quando si passa a un'altra app
  canvas.addEventListener('webglcontextlost', e => e.preventDefault());
  canvas.addEventListener('webglcontextrestored', load);
  const resize = () => scene.resize(stage.clientWidth, stage.clientHeight);
  resize();
  new ResizeObserver(resize).observe(stage);
  await load();

  let axis = 2, at = 0.5, turned = () => {};
  const cutOut = root.querySelector('[data-panel=cut] output'), layerOut = root.querySelector('[data-panel=layers] output');
  const slice = () => {
    // di fronte si toglie la parte verso chi guarda, dalle altre direzioni quella più lontana dall'origine
    const position = min[axis] + (max[axis] - min[axis]) * at, sign = axis === 1 ? -1 : 1;
    scene.cut = [0, 0, 0, sign * position];
    scene.cut[axis] = sign;
    cutOut.textContent = `${number(position - min[axis])} mm`;
    scene.draw();
  };
  const layer = n => {
    scene.layer = n;
    layerOut.textContent = fill(texts.layer, n, data.layers.length, number(data.heights[n - 1], 2));
    scene.draw();
  };
  if (layerOut && data.layers.length) layer(data.layers.length);

  return {
    drawn: then => scene.drawn = then,
    turned: then => turned = then,
    project: p => camera.project(p),
    pick: (x, y) => scene.pick(x, y),
    distance(a, b) {
      const [x, y, z] = a.map((v, i) => Math.abs(v - b[i]));
      return fill(texts.modelDistance, ...[Math.hypot(x, y, z), x, y, z].map(v => number(v)));
    },
    drag(dx, dy) {
      camera.turn(dx, dy);
      turned();
      scene.draw();
    },
    pinch(...how) {
      camera.move(...how);
      scene.draw();
    },
    reset: () => {
      camera.look('corner');
      scene.draw();
    },
    look(view) {
      camera.look(view);
      scene.draw();
    },
    toggle(name, on) {
      if (name === 'cut') {
        if (on) return slice();
        scene.cut = null;
      } else scene[name] = on;
      scene.draw();
    },
    cutting: () => !!scene.cut,
    cut(value) {
      at = value;
      slice();
    },
    axis(value) {
      axis = value;
      slice();
    },
    paint(color) {
      scene.color = color ? [1, 3, 5].map(i => parseInt(color.slice(i, i + 2), 16) / 255) : null;
      scene.draw();
    },
    show(piece, on) {
      if (data.kind === 'path') scene.shown = (on ? scene.shown | 1 << piece : scene.shown & ~(1 << piece)) >>> 0;
      else if (on) scene.hidden.delete(piece);
      else scene.hidden.add(piece);
      scene.draw();
    },
    layer,
  };
}

// ---------------------------------------------------------------- disegni piani (SVG)

function flat(paper, stage) {
  const svg = paper.firstElementChild, [, , width, height] = svg.getAttribute('viewBox').split(' ').map(Number);
  const {scale, unit} = paper.dataset;
  // quanti pixel vale un'unità del disegno, e dove cade il suo angolo in alto a sinistra
  let k = 1, left = 0, top = 0, whole = true, then = () => {}, queued = false;
  const draw = () => {
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => {
      queued = false;
      svg.setAttribute('viewBox', `${-left / k} ${-top / k} ${stage.clientWidth / k} ${stage.clientHeight / k}`);
      then();
    });
  };
  const fit = () => {
    whole = true;
    k = Math.min(stage.clientWidth / width, stage.clientHeight / height) * 0.94;
    left = (stage.clientWidth - width * k) / 2;
    top = (stage.clientHeight - height * k) / 2;
    draw();
  };
  const pinch = (dx, dy, s, x, y) => {
    whole = false;
    const next = Math.max(0.01, Math.min(500, k * s)), r = next / k;
    k = next;
    left = x - (x - left) * r + dx;
    top = y - (y - top) * r + dy;
    draw();
  };
  new ResizeObserver(() => whole ? fit() : draw()).observe(stage);
  fit();
  return {
    drawn: f => then = f,
    project: p => ({x: left + p[0] * k, y: top + p[1] * k}),
    pick: (x, y) => [(x - left) / k, (y - top) / k],
    distance(a, b) {
      const [x, y] = [0, 1].map(i => Math.abs(a[i] - b[i]) * scale);
      return fill(texts.drawingDistance, number(Math.hypot(x, y)), unit, number(x), number(y));
    },
    drag: (dx, dy) => pinch(dx, dy, 1, 0, 0),
    pinch,
    reset: fit,
    act: name => name === 'whole' ? fit() : pinch(0, 0, name === 'closer' ? 1.5 : 1 / 1.5, stage.clientWidth / 2, stage.clientHeight / 2),
    toggle() {},
    show(piece, on) {
      svg.querySelector(`[data-group="${piece}"]`).style.display = on ? '' : 'none';
    },
  };
}
