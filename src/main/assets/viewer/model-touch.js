// I gesti sul disegno, uguali per i modelli 3D e per i disegni piani: un dito, due dita, tocco e doppio tocco; col mouse,
// tasto sinistro, destro e rotella.

/** `on.drag(dx, dy)` con un dito, `on.pinch(dx, dy, scale, x, y)` con due, `on.tap(x, y)` e `on.again()` per il doppio tocco. */
export function touch(element, on) {
  const down = new Map();
  let moved = false, last = 0, center, span;
  const at = e => {
    const box = element.getBoundingClientRect();
    return {x: e.clientX - box.left, y: e.clientY - box.top};
  };
  const pair = () => {
    const [a, b] = [...down.values()];
    return [{x: (a.x + b.x) / 2, y: (a.y + b.y) / 2}, Math.hypot(a.x - b.x, a.y - b.y)];
  };
  element.addEventListener('pointerdown', e => {
    e.preventDefault();
    element.setPointerCapture(e.pointerId);
    down.set(e.pointerId, {...at(e), from: at(e), slide: e.button === 2 || e.button === 1});
    if (down.size === 1) moved = false;
    if (down.size === 2) {
      moved = true;
      [center, span] = pair();
    }
  });
  element.addEventListener('pointermove', e => {
    const p = down.get(e.pointerId);
    if (!p) return;
    const {x, y} = at(e), dx = x - p.x, dy = y - p.y;
    if (down.size === 1 && !moved && Math.hypot(x - p.from.x, y - p.from.y) < 6) return;
    moved = true;
    p.x = x;
    p.y = y;
    if (down.size === 1) return p.slide ? on.pinch(dx, dy, 1, x, y) : on.drag(dx, dy);
    if (down.size > 2) return;
    const [c, s] = pair();
    on.pinch(c.x - center.x, c.y - center.y, span > 0 ? s / span : 1, c.x, c.y);
    [center, span] = [c, s];
  });
  const up = e => {
    const p = down.get(e.pointerId);
    if (!down.delete(e.pointerId) || moved || down.size || e.type !== 'pointerup') return;
    const now = performance.now();
    if (now - last < 320 && on.again()) last = 0;
    else {
      last = now;
      on.tap(p.x, p.y);
    }
  };
  for (const type of ['pointerup', 'pointercancel', 'lostpointercapture']) element.addEventListener(type, up);
  element.addEventListener('contextmenu', e => e.preventDefault());
  element.addEventListener('wheel', e => {
    e.preventDefault();
    const {x, y} = at(e);
    on.pinch(0, 0, Math.exp(-e.deltaY * (e.deltaMode ? 16 : 1) * 0.0015), x, y);
  }, {passive: false});
}
