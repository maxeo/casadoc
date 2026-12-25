// Aspetta i caratteri del file; se uno non si carica lo dice, perché le prove uscirebbero scritte con un altro.
export async function ready(root) {
  await Promise.all([...document.fonts].map(async face => {
    try {
      await face.load();
    } catch {
      const part = root.children[+face.family.replace(/\D/g, '')];
      part?.querySelector('.failed').removeAttribute('hidden');
    }
  }));
}
