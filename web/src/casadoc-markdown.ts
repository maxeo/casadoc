// Le forme di Markdown che un casadoc riconosce (../../docs/casadoc-format.md, §5). Le usa l'editor dal vivo
// (./casadoc-editor.ts); chi impagina la lettura con le stesse regole mostra quello che si è scritto.

// nome «images/<file>» → indirizzo da cui si legge
export type ImmaginiCasadoc = ReadonlyMap<string, string>;

// ---------------------------------------------------------------- blocchi

export const TITOLO = /^(#{1,3})[ \t]+(.+?)[ \t#]*$/;
export const RIGA = /^ {0,3}-{3,}[ \t]*$/;
export const CASELLA = /^[ \t]*[-*][ \t]+\[([ xX])\][ \t]+(.*)$/;
export const PUNTO = /^[ \t]*[-*][ \t]+(.*)$/;
export const NUMERO = /^[ \t]*(\d{1,9})\.[ \t]+(.*)$/;
export const CITAZIONE = /^ {0,3}>[ \t]?(.*)$/;
export const LINK_AMMESSO = /^(https?:\/\/|mailto:)/i;
export const IMMAGINE_AMMESSA = /^images\/[A-Za-z0-9][A-Za-z0-9._-]{0,119}\.(jpg|png|webp)$/i;

export function inizioBlocco(riga: string): boolean {
  return TITOLO.test(riga) || RIGA.test(riga) || PUNTO.test(riga) || NUMERO.test(riga) || CITAZIONE.test(riga);
}

// ---------------------------------------------------------------- in linea

export const ESCAPE = /\\([\\`*_[\]()#!>+.~=-])/y;
export const IMMAGINE = /!\[([^\]\n]*)\]\(([^)\s]+)\)/y;
export const LINK = /\[([^\]\n]+)\]\(([^)\s]+)\)/y;
export const GRASSETTO = /\*\*(?=\S)(.+?)(?<=\S)\*\*/y;
export const CORSIVO = /\*(?=[^\s*])(.+?)(?<=[^\s*])\*/y;
export const SOTTOLINEATO = /\+\+(?=\S)(.+?)(?<=\S)\+\+/y;
export const BARRATO = /~~(?=\S)(.+?)(?<=\S)~~/y;
export const EVIDENZIATO = /==(?=\S)(.+?)(?<=\S)==/y;
