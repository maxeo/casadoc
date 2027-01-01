// Che cosa è aperto in un editor. I nomi non passano mai dall'indirizzo, che resta fra le pagine viste: la pagina dei file lascia detto qui, e ricaricando si ritrova.
export const KEY = 'editing'

/** `{ at, draft, project, name, folder, files }`; con [change] lo aggiorna, con null lo dimentica. Null se non c'è niente da aprire. */
export function opened(change) {
  let now = history.state?.editing ?? null
  try {
    const fresh = sessionStorage.getItem(KEY)
    sessionStorage.removeItem(KEY)
    if (fresh) now = JSON.parse(fresh)
  } catch { /* senza memoria si riparte dai file */ }
  if (change !== undefined) now = change && { ...now, ...change }
  history.replaceState({ editing: now }, '')
  return now
}
