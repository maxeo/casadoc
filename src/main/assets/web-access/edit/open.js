// Che cosa è aperto in un editor. I nomi non passano mai dall'indirizzo né dalla cronologia, che il browser conserva: la pagina dei file lascia detto
// nella memoria della scheda, che si svuota uscendo, e ricaricando si ritrova. Nella cronologia va solo un numero a caso.
export const KEY = 'editing'

// finché la pagina è aperta: scollegati e rientrati, la memoria della scheda è vuota
let last = null

/** `{ at, draft, project, name, folder, files }`; con [change] lo aggiorna, con null lo dimentica. Null se non c'è niente da aprire. */
export function opened(change) {
  const known = typeof history.state?.editing === 'string' ? history.state.editing : null
  const page = known ?? Math.random().toString(36).slice(2)
  const read = name => JSON.parse(sessionStorage.getItem(name))
  let now = null
  try {
    now = read(KEY) ?? (known && read(KEY + known)) ?? last
    sessionStorage.removeItem(KEY)
    if (change !== undefined) now = change && { ...now, ...change }
    now ? sessionStorage.setItem(KEY + page, JSON.stringify(now)) : sessionStorage.removeItem(KEY + page)
  } catch { /* senza memoria si riparte dai file */ }
  last = now
  history.replaceState(now && { editing: page }, '')
  return now
}
