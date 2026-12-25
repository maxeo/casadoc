// I collegamenti da una slide a un'altra: la slide d'arrivo può non essere ancora disegnata, ma il suo posto c'è.
export function ready(root) {
  root.onclick = e => {
    const link = e.target.closest('[data-slide]');
    if (link) window.viewer.part(+link.dataset.slide);
  };
}
