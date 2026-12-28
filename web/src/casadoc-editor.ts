// L'editor del casadoc «dal vivo», come Typora: un riquadro solo, dove il Markdown del casadoc si vede già impaginato
// mentre si scrive (titoli grandi, grassetto, caselle da spuntare, punti degli elenchi, citazioni, immagini). I segni
// (# ** * [ ]( ) > -) si vedono solo dove serve toccarli: quelli dei titoli, delle citazioni e delle righe sulla riga del
// cursore, quelli in linea quando il cursore è dentro, quelli di elenchi e caselle con il cursore sul segno. Il testo
// resta quello scritto, carattere per carattere: niente si riscrive da solo (le caselle si contano sulle righe).
// Le regole sono quelle di ./casadoc-markdown.ts, lo stile è in ./casadoc-style.ts. Sopra CodeMirror 6.
import { EditorSelection, EditorState, Annotation, StateEffect, StateField, Transaction, type ChangeSpec, type Range, type SelectionRange, type Text } from "@codemirror/state";
import { Decoration, EditorView, ViewPlugin, WidgetType, keymap, placeholder, type DecorationSet, type KeyBinding, type ViewUpdate } from "@codemirror/view";
import { defaultKeymap, history, historyKeymap, isolateHistory, redo, undo } from "@codemirror/commands";
import { BARRATO, CASELLA, CORSIVO, ESCAPE, EVIDENZIATO, GRASSETTO, IMMAGINE, IMMAGINE_AMMESSA, LINK, LINK_AMMESSO, NUMERO, PUNTO, RIGA,
  SOTTOLINEATO, TITOLO, inizioBlocco,
  type ImmaginiCasadoc } from "./casadoc-markdown";

export type FormatCommand = "bold" | "italic" | "underline" | "strike" | "highlight" | "h1" | "h2" | "h3" | "bullet" | "number" | "task" | "quote" | "link" | "rule" | "undo" | "redo";

export interface LiveEditor {
  readonly value: string;
  replace(text: string): void;   // testo arrivato da un'altra parte: non conta come modifica da salvare
  focus(): void;
  run(command: FormatCommand): void;
  setPeers(peers: readonly Peer[]): void;   // i cursori degli altri che scrivono lo stesso documento
  destroy(): void;
}

// un altro che scrive: dove ha il cursore (o la scelta) nel testo, con il suo nome e colore
export interface Peer { id: string; name: string; color: string; from: number; to: number }

export interface LiveEditorOptions {
  text: string;
  images: ImmaginiCasadoc;
  onChange: () => void;
  onBlur: () => void;
  onFormats: (active: ReadonlySet<FormatCommand>) => void;   // i tasti da mostrare accesi dove sta il cursore
  onCursor: (from: number, to: number) => void;               // il cursore di qui si è spostato (per gli altri)
}

const fromOutside = Annotation.define<boolean>();

// ------------------------------------------------------------------ righe

type Kind = "blank" | "h1" | "h2" | "h3" | "rule" | "task" | "bullet" | "number" | "more" | "text";

interface LineInfo {
  kind: Kind;
  quote: number;                       // citazioni una dentro l'altra (0: nessuna)
  quoteMarks: [number, number][];      // i «>» (posizioni nel documento)
  markFrom: number;                    // il segno del blocco (# , - , - [ ] , 1. ), dopo le citazioni
  markTo: number;
  done: boolean;                       // casella fatta
  checkAt: number;                     // il carattere fra [ ] della casella
  from: number;                        // inizio del testo della riga (dopo i segni)
  to: number;
}

const QUOTE_MARK = /^ {0,3}>[ \t]?/;
const TASK_MARK = /^([ \t]*)[-*][ \t]+\[([ xX])\][ \t]+/;
const BULLET_MARK = /^[ \t]*[-*][ \t]+/;
const NUMBER_MARK = /^[ \t]*(\d{1,9})\.[ \t]+/;
const HEADING_MARK = /^(#{1,3})[ \t]+/;
// i segni di riga che i comandi tolgono o cambiano
const LIST_MARK = /^[ \t]*(?:[-*][ \t]+\[[ xX]\][ \t]+|[-*][ \t]+|\d{1,9}\.[ \t]+)/;

// le righe del documento come le impagina la lettura (./casadoc.ts, blocchi): citazioni anche «pigre» (righe di
// seguito senza >), voci che continuano sulla riga dopo
function analyse(doc: Text): LineInfo[] {
  const out: LineInfo[] = [];
  let prev: "quote" | "list" | "text" | null = null, prevQuote = 0;
  for (let n = 1; n <= doc.lines; n++) {
    const line = doc.line(n), t = line.text;
    const info: LineInfo = { kind: "text", quote: 0, quoteMarks: [], markFrom: line.from, markTo: line.from, done: false, checkAt: -1, from: line.from, to: line.to };
    out.push(info);
    if (!t.trim()) { info.kind = "blank"; prev = null; prevQuote = 0; continue; }
    let at = 0, m: RegExpExecArray | null;
    while (info.quote < 5 && (m = QUOTE_MARK.exec(t.slice(at)))) {
      info.quoteMarks.push([line.from + at, line.from + at + m[0].length]);
      info.quote++;
      at += m[0].length;
    }
    if (!info.quote && prev === "quote" && !inizioBlocco(t)) info.quote = prevQuote;
    const rest = t.slice(at), base = line.from + at;
    info.markFrom = info.markTo = info.from = base;
    const mark = (len: number) => { info.markTo = info.from = base + len; };
    if (!rest.trim()) info.kind = info.quote ? "text" : "blank";
    else if ((m = TITOLO.exec(rest))) { info.kind = (["h1", "h2", "h3"] as const)[m[1].length - 1]; mark(HEADING_MARK.exec(rest)![0].length); }
    else if (RIGA.test(rest)) { info.kind = "rule"; mark(rest.length); }
    else if (CASELLA.test(rest) && (m = TASK_MARK.exec(rest))) {
      info.kind = "task";
      info.done = m[2] !== " ";
      info.checkAt = base + rest.indexOf("[", m[1].length) + 1;
      mark(m[0].length);
    }
    else if (PUNTO.test(rest) && (m = BULLET_MARK.exec(rest))) { info.kind = "bullet"; mark(m[0].length); }
    else if (NUMERO.test(rest) && (m = NUMBER_MARK.exec(rest))) { info.kind = "number"; mark(m[0].length); }
    else if (prev === "list" && !inizioBlocco(rest)) info.kind = "more";
    prev = info.quote ? "quote" : ["task", "bullet", "number", "more"].includes(info.kind) ? "list" : info.kind === "text" ? "text" : null;
    prevQuote = info.quote;
  }
  return out;
}

// ------------------------------------------------------------------ in linea

// gli stili in linea fra due segni uguali: il segno e il comando della barra
type StyleKind = "strong" | "em" | "under" | "strike" | "mark";
const STYLES: { kind: StyleKind; re: RegExp; sign: string; command: FormatCommand }[] = [
  { kind: "strong", re: GRASSETTO, sign: "**", command: "bold" },
  { kind: "em", re: CORSIVO, sign: "*", command: "italic" },
  { kind: "under", re: SOTTOLINEATO, sign: "++", command: "underline" },
  { kind: "strike", re: BARRATO, sign: "~~", command: "strike" },
  { kind: "mark", re: EVIDENZIATO, sign: "==", command: "highlight" },
];

interface Span { kind: StyleKind | "link"; from: number; to: number }

function tryAt(re: RegExp, s: string, at: number): RegExpExecArray | null {
  re.lastIndex = at;
  return re.exec(s);
}

// i pezzi in linea di un testo come li legge ./casadoc.ts (inline): segni da nascondere, stili, immagini
function scanInline(s: string, base: number, emit: (kind: "escape" | "image" | "link" | StyleKind, m: RegExpExecArray, at: number) => void, inLink = false) {
  let i = 0, m: RegExpExecArray | null;
  while (i < s.length) {
    const c = s[i];
    if (c === "\\" && (m = tryAt(ESCAPE, s, i))) { emit("escape", m, base + i); i += m[0].length; continue; }
    if (c === "!" && (m = tryAt(IMMAGINE, s, i))) { emit("image", m, base + i); i += m[0].length; continue; }
    if (c === "[" && !inLink && (m = tryAt(LINK, s, i))) {
      const inner = m[1], at = base + i;
      emit("link", m, at);
      scanInline(inner, at + 1, emit, true);
      i += m[0].length;
      continue;
    }
    let found: { style: (typeof STYLES)[number]; m: RegExpExecArray } | null = null;
    for (const style of STYLES) {
      const hit = style.sign[0] === c ? tryAt(style.re, s, i) : null;
      if (hit) { found = { style, m: hit }; break; }
    }
    if (found) {
      const at = base + i;
      let hit: RegExpExecArray = found.m;
      // «***testo***»: la regola del grassetto lascia fuori l'ultimo asterisco, che invece chiude il corsivo di dentro
      if (found.style.kind === "strong" && /^\*(?!\*)/.test(hit[1]) && s[i + hit[0].length] === "*") {
        hit = Object.assign([`${hit[0]}*`, `${hit[1]}*`], { index: i, input: s }) as RegExpExecArray;
      }
      emit(found.style.kind, hit, at);
      scanInline(hit[1], at + found.style.sign.length, emit, inLink);
      i += hit[0].length;
      continue;
    }
    i++;
  }
}

// grassetto, corsivo e collegamenti della riga: per accendere i tasti dove sta il cursore
function spansOf(doc: Text, info: LineInfo): Span[] {
  const out: Span[] = [];
  scanInline(doc.sliceString(info.from, info.to), info.from, (kind, m, at) => {
    if (kind !== "escape" && kind !== "image") out.push({ kind, from: at, to: at + m[0].length });
  });
  return out;
}

// gli stili di un testo con quanto sono larghi i loro segni, quello di fuori prima di quelli che contiene
function stylesIn(text: string): { kind: StyleKind; from: number; to: number; w: number }[] {
  const out: ReturnType<typeof stylesIn> = [];
  scanInline(text, 0, (kind, m, from) => {
    if (kind !== "escape" && kind !== "image" && kind !== "link") out.push({ kind, from, to: from + m[0].length, w: STYLES.find((x) => x.kind === kind)!.sign.length });
  });
  return out;
}

// ------------------------------------------------------------------ segni disegnati

const CHECK = `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 5 5L19 7"/></svg>`;

class CheckWidget extends WidgetType {
  constructor(readonly done: boolean, readonly offset: number) { super(); }
  eq(o: CheckWidget) { return o.done === this.done && o.offset === this.offset; }
  toDOM(view: EditorView) {
    const box = document.createElement("span");
    box.className = "cm-cd-check";
    box.setAttribute("role", "checkbox");
    box.setAttribute("aria-checked", String(this.done));
    box.setAttribute("aria-label", view.state.phrase(this.done ? "Fatto" : "Da fare"));
    box.innerHTML = CHECK;
    // il tocco spunta senza spostare il cursore (né aprire la tastiera)
    box.addEventListener("mousedown", (e) => e.preventDefault());
    box.addEventListener("click", (e) => {
      e.preventDefault();
      const at = view.posAtDOM(box) + this.offset, ch = view.state.doc.sliceString(at, at + 1);
      if (!/[ xX]/.test(ch)) return;
      view.dispatch({ changes: { from: at, to: at + 1, insert: ch === " " ? "x" : " " }, userEvent: "input.check" });
    });
    return box;
  }
  ignoreEvent() { return true; }
}

class BulletWidget extends WidgetType {
  eq() { return true; }
  toDOM() {
    const s = document.createElement("span");
    s.className = "cm-cd-dot";
    s.textContent = "•";
    return s;
  }
}

class ImageWidget extends WidgetType {
  constructor(readonly src: string, readonly alt: string) { super(); }
  eq(o: ImageWidget) { return o.src === this.src && o.alt === this.alt; }
  toDOM() {
    const img = document.createElement("img");
    img.className = "cm-cd-image";
    img.src = this.src;
    img.alt = this.alt;
    return img;
  }
}

const hide = Decoration.replace({});
const bullet = Decoration.replace({ widget: new BulletWidget() });
const marks = {
  strong: Decoration.mark({ class: "cm-cd-strong" }),
  em: Decoration.mark({ class: "cm-cd-em" }),
  under: Decoration.mark({ class: "cm-cd-under" }),
  strike: Decoration.mark({ class: "cm-cd-strike" }),
  mark: Decoration.mark({ class: "cm-cd-mark" }),
  link: Decoration.mark({ class: "cm-cd-link" }),
  source: Decoration.mark({ class: "cm-cd-source" }),
  sign: Decoration.mark({ class: "cm-cd-sign" }),
  number: Decoration.mark({ class: "cm-cd-num" }),
};

function decorate(view: EditorView, images: ImmaginiCasadoc): DecorationSet {
  const { state } = view, doc = state.doc, focused = view.hasFocus;
  const sel = state.selection.ranges;
  // il cursore tocca [from, to]? (senza fuoco tutto si vede impaginato)
  const touches = (from: number, to: number) => focused && sel.some((r) => r.from <= to && r.to >= from);
  const lineActive = (info: LineInfo) => focused && sel.some((r) => r.from <= info.to && r.to >= doc.lineAt(info.markFrom).from);
  const out: Range<Decoration>[] = [];
  for (const info of analyse(doc)) {
    const start = doc.lineAt(info.from).from, active = lineActive(info);
    const cls = [`cm-cd-${info.kind}`];
    if (info.quote) cls.push("cm-cd-quote");
    if (info.kind === "task" && info.done) cls.push("cm-cd-done");
    out.push(Decoration.line({ class: cls.join(" "), attributes: info.quote ? { style: `--cd-quote: ${info.quote}` } : undefined }).range(start));
    if (info.kind === "blank") continue;
    for (const [a, b] of info.quoteMarks) out.push((active ? marks.sign : hide).range(a, b));
    if (info.markTo > info.markFrom) {
      switch (info.kind) {
        case "h1": case "h2": case "h3": case "rule":
          out.push((active ? marks.sign : hide).range(info.markFrom, info.markTo));
          break;
        case "task":
          // sul segno si vede il testo vero, per poterlo cambiare; se no la casella
          if (touches(info.markFrom, info.markTo - 1)) out.push(marks.sign.range(info.markFrom, info.markTo));
          else out.push(Decoration.replace({ widget: new CheckWidget(info.done, info.checkAt - info.markFrom) }).range(info.markFrom, info.markTo));
          break;
        case "bullet":
          if (touches(info.markFrom, info.markTo - 1)) out.push(marks.sign.range(info.markFrom, info.markTo));
          else out.push(bullet.range(info.markFrom, info.markTo));
          break;
        case "number":
          out.push(marks.number.range(info.markFrom, info.markTo));
          break;
      }
    }
    if (info.kind === "rule" || info.to <= info.from) continue;
    scanInline(doc.sliceString(info.from, info.to), info.from, (kind, m, at) => {
      const end = at + m[0].length, open = touches(at, end);
      switch (kind) {
        case "escape":
          if (!open) out.push(hide.range(at, at + 1));
          break;
        case "image": {
          const src = IMMAGINE_AMMESSA.test(m[2]) ? images.get(m[2]) : undefined;
          if (src && !open) out.push(Decoration.replace({ widget: new ImageWidget(src, m[1]) }).range(at, end));
          else out.push(marks.source.range(at, end));
          break;
        }
        case "link": {
          const textTo = at + 1 + m[1].length;
          if (LINK_AMMESSO.test(m[2])) out.push(marks.link.range(at + 1, textTo));
          if (open) { out.push(marks.sign.range(at, at + 1), marks.source.range(textTo, end)); }
          else out.push(hide.range(at, at + 1), hide.range(textTo, end));
          break;
        }
        default: {
          const w = STYLES.find((x) => x.kind === kind)!.sign.length;
          out.push(marks[kind].range(at + w, end - w));
          if (open) out.push(marks.sign.range(at, at + w), marks.sign.range(end - w, end));
          else out.push(hide.range(at, at + w), hide.range(end - w, end));
          break;
        }
      }
    });
  }
  return Decoration.set(out, true);
}

// ------------------------------------------------------------------ comandi

const lineOf = (state: EditorState, pos: number) => analyse(state.doc)[state.doc.lineAt(pos).number - 1];

function selectedLines(state: EditorState): number[] {
  const set = new Set<number>();
  for (const r of state.selection.ranges) {
    const a = state.doc.lineAt(r.from).number, b = state.doc.lineAt(r.to).number;
    for (let n = a; n <= b; n++) set.add(n);
  }
  return [...set].sort((x, y) => x - y);
}

// le citazioni in testa alla riga (restano come sono quando si cambia il resto)
const quoteLength = (t: string) => { let at = 0, m; while ((m = QUOTE_MARK.exec(t.slice(at)))) at += m[0].length; return at; };

// Con un segno nuovo subito prima, Chrome dice che il cursore è già al suo posto ma scrive ancora prima del segno: lo si sposta e lo si rimette
function replaceCaret(view: EditorView) {
  const selection = view.contentDOM.ownerDocument.getSelection(), node = selection?.focusNode, at = selection?.focusOffset;
  if (!view.hasFocus || !selection?.isCollapsed || !node || at === undefined || !view.contentDOM.contains(node)) return;
  selection.collapse(view.contentDOM, 0);
  selection.collapse(node, at);
}

// titolo, elenco, casella o citazione sulle righe scelte: se ce l'hanno già tutte si toglie, se no si mette
function setLineKind(view: EditorView, kind: "h1" | "h2" | "h3" | "bullet" | "number" | "task" | "quote") {
  const { state } = view, infos = analyse(state.doc), lines = selectedLines(state);
  const has = (n: number) => kind === "quote" ? infos[n - 1].quote > 0 : infos[n - 1].kind === kind;
  const remove = lines.every(has);
  const changes: ChangeSpec[] = [];
  // sotto un elenco numerato si va avanti a contare
  const above = kind === "number" && lines[0] > 1 && infos[lines[0] - 2].kind === "number" ? Number(/\d+/.exec(state.doc.line(lines[0] - 1).text)![0]) : 0;
  lines.forEach((n, k) => {
    const line = state.doc.line(n), t = line.text;
    if (kind === "quote") {
      const m = QUOTE_MARK.exec(t);
      if (remove) { if (m) changes.push({ from: line.from, to: line.from + m[0].length }); }
      else changes.push({ from: line.from, insert: "> " });
      return;
    }
    const q = quoteLength(t), rest = t.slice(q);
    const old = HEADING_MARK.exec(rest)?.[0] ?? LIST_MARK.exec(rest)?.[0] ?? "";
    const fresh = remove ? "" : kind === "bullet" ? "- " : kind === "task" ? "- [ ] " : kind === "number" ? `${above + k + 1}. `
      : `${"#".repeat(Number(kind[1]))} `;
    if (old !== fresh) changes.push({ from: line.from + q, to: line.from + q + old.length, insert: fresh });
  });
  // il cursore in testa alla riga va dopo il segno appena messo: se no si scriverebbe prima
  const set = state.changes(changes);
  view.dispatch({ changes: set, selection: state.selection.map(set, 1), userEvent: "input.format" });
  replaceCaret(view);
}

// Il tasto di uno stile mentre lo si scrive: in fondo se ne esce (gli spazi finali restano fuori), subito dopo ci si
// rientra, e se è aperto ma ci sono solo spazi si toglie. Altrove niente: ci pensa toggleWrap
function stepStyle(state: EditorState, head: number, sign: string) {
  const info = lineOf(state, head), kind = STYLES.find((x) => x.sign === sign)!.kind, w = sign.length;
  if (head < info.from) return null;
  const before = state.sliceDoc(info.from, head), kept = before.trimEnd(), after = state.sliceDoc(head, info.to);
  const gap = before.length - kept.length, styles = stylesIn(kept + after), end = info.from + kept.length;
  // dal più interno: due stili possono chiudersi insieme
  let at = kept.length;
  for (const s of [...styles].reverse()) {
    if (s.to - s.w !== at) continue;
    at = s.to;
    if (s.kind !== kind) continue;
    const out = info.from + at + gap;
    const changes = gap ? [{ from: end, to: head }, { from: out, insert: before.slice(kept.length) }] : [];
    return { changes, range: EditorSelection.cursor(out) };
  }
  if (gap) {
    if (!kept.endsWith(sign) || !after.startsWith(sign) || styles.some((s) => s.from === kept.length || s.to === kept.length)) return null;
    return { changes: [{ from: end - w, to: end }, { from: head, to: head + w }], range: EditorSelection.cursor(head - w) };
  }
  at = kept.length;
  for (const s of styles) {
    if (s.to !== at) continue;
    at -= s.w;
    if (s.kind === kind) return { range: EditorSelection.cursor(info.from + at) };
  }
  return null;
}

// l'ultima parola già scritta messa nello stile: lo stesso tasto, subito dopo, la toglie anche se il cursore è in fondo
let wrappedWord: { doc: Text; head: number } | null = null;

// ** o * intorno alla scelta (o alla parola del cursore); se c'è già, si toglie
function toggleWrap(view: EditorView, sign: string) {
  const { state } = view, w = sign.length;
  const again = wrappedWord?.doc === state.doc && wrappedWord.head === state.selection.main.head;
  let word = false;
  view.dispatch(state.changeByRange((range) => {
    const step = range.empty && !again ? stepStyle(state, range.head, sign) : null;
    if (step) return step;
    let { from, to } = range;
    // senza una scelta il cursore resta dov'era nella parola: sceglierla la farebbe sostituire dalla lettera dopo
    const keep = (r: SelectionRange, by: number) => range.empty && to > from ? EditorSelection.cursor(Math.max(r.from, Math.min(range.head + by, r.to))) : r;
    if (range.empty) {
      const at = state.wordAt(from);
      if (at) ({ from, to } = at);
    }
    // gli spazi ai bordi restano fuori: «** parola**» non sarebbe grassetto
    const text = state.sliceDoc(from, to);
    from += text.length - text.trimStart().length;
    to -= text.length - text.trimEnd().length;
    if (to < from) to = from;
    const before = state.sliceDoc(from - w, from), after = state.sliceDoc(to, to + w);
    // per il corsivo, «**» intorno è un grassetto, non un corsivo (tranne ***)
    const wrapped = before === sign && after === sign
      && (sign === "**" || state.sliceDoc(from - 2, from) !== "**" || state.sliceDoc(from - 3, from) === "***");
    if (wrapped) {
      return { changes: [{ from: from - w, to: from }, { from: to, to: to + w }], range: keep(EditorSelection.range(from - w, to - w), -w) };
    }
    const inner = state.sliceDoc(from, to);
    if (inner.startsWith(sign) && inner.endsWith(sign) && inner.length >= 2 * w + 1) {
      return { changes: [{ from, to: from + w }, { from: to - w, to }], range: keep(EditorSelection.range(from, to - 2 * w), -w) };
    }
    word = range.empty && to > from;
    return { changes: [{ from, insert: sign }, { from: to, insert: sign }], range: keep(EditorSelection.range(from + w, to + w), w) };
  }), { userEvent: "input.format", scrollIntoView: true });
  wrappedWord = word ? { doc: view.state.doc, head: view.state.selection.main.head } : null;
  replaceCaret(view);
}

// [scelta](https://) con l'indirizzo scelto, da scrivere; senza scelta, un testo da cambiare
function insertLink(view: EditorView) {
  const { state } = view;
  view.dispatch(state.changeByRange((range) => {
    const text = state.sliceDoc(range.from, range.to).trim() || state.phrase("collegamento"), url = "https://";
    const insert = `[${text}](${url})`;
    const urlAt = range.from + text.length + 3;
    return { changes: { from: range.from, to: range.to, insert },
      range: range.empty ? EditorSelection.range(range.from + 1, range.from + 1 + text.length) : EditorSelection.range(urlAt, urlAt + url.length) };
  }), { userEvent: "input.format", scrollIntoView: true });
}

// una riga orizzontale sotto la riga del cursore (sulla riga, se è vuota)
function insertRule(view: EditorView) {
  const { state } = view, line = state.doc.lineAt(state.selection.main.head);
  const empty = !line.text.trim();
  const insert = empty ? "---\n" : "\n\n---\n";
  const at = empty ? line.from : line.to;
  view.dispatch({ changes: { from: at, to: empty ? line.to : at, insert }, selection: { anchor: at + insert.length }, userEvent: "input.format", scrollIntoView: true });
}

// A capo in un elenco o in una citazione: la voce dopo ha già il suo segno (il numero dopo, la casella vuota). Su una voce
// vuota il segno si toglie e l'elenco finisce
function continueBlock(view: EditorView): boolean {
  const { state } = view, range = state.selection.main;
  if (state.selection.ranges.length > 1 || !range.empty) return false;
  const info = lineOf(state, range.head), line = state.doc.lineAt(range.head);
  const listy = info.kind === "task" || info.kind === "bullet" || info.kind === "number";
  if (!listy && !info.quote) return false;
  if (range.head < info.from) return false;
  const lead = state.sliceDoc(line.from, info.from);
  if (info.from === info.to || !state.sliceDoc(info.from, info.to).trim()) {
    // voce vuota: via il segno (in una citazione vuota, via un livello). Uscendo da un elenco serve una riga vuota, se no
    // quello che si scrive continua l'ultima voce
    let keep = state.sliceDoc(line.from, listy ? info.markFrom : info.quoteMarks.at(-1)?.[0] ?? line.from);
    const above = listy && line.number > 1 ? analyse(state.doc)[line.number - 2] : null;
    if (above && ["task", "bullet", "number", "more", "text"].includes(above.kind) && state.sliceDoc(above.from, above.to).trim()) {
      keep = `${keep.trimEnd()}\n${keep}`;
    }
    view.dispatch({ changes: { from: line.from, to: line.to, insert: keep }, selection: { anchor: line.from + keep.length }, userEvent: "input",
      annotations: listy ? isolateHistory.of("full") : [], scrollIntoView: true });
    return true;
  }
  let next = lead;
  if (info.kind === "task") next = lead.replace(/\[[xX]\]/, "[ ]");
  else if (info.kind === "number") next = lead.replace(/(\d{1,9})(\.[ \t]+)$/, (_, d: string, rest: string) => `${Number(d) + 1}${rest}`);
  const insert = "\n" + next;
  view.dispatch({ changes: { from: range.head, insert }, selection: { anchor: range.head + insert.length }, userEvent: "input", scrollIntoView: true });
  return true;
}

// A capo in fondo a un grassetto o a un altro stile: prima si esce dal segno che lo chiude, se no resterebbe sulla riga dopo
function leaveStyle(view: EditorView): boolean {
  const { state } = view, range = state.selection.main;
  if (state.selection.ranges.length > 1 || !range.empty) return false;
  let at = range.head;
  // dal più interno: due stili possono chiudersi insieme
  for (const s of spansOf(state.doc, lineOf(state, at)).reverse()) {
    const w = STYLES.find((x) => x.kind === s.kind)?.sign.length;
    if (w && s.to - w === at) at = s.to;
  }
  if (at !== range.head) view.dispatch({ selection: { anchor: at } });
  return false;
}

// Cancella all'inizio del testo di un titolo, di una voce o di una citazione: via il segno, non un carattere alla volta
function removeMark(view: EditorView): boolean {
  const { state } = view, range = state.selection.main;
  if (state.selection.ranges.length > 1 || !range.empty) return false;
  const info = lineOf(state, range.head);
  if (range.head !== info.from || info.kind === "rule") return false;
  if (info.markTo > info.markFrom) {
    view.dispatch({ changes: { from: info.markFrom, to: info.markTo }, userEvent: "delete" });
    return true;
  }
  const last = info.quoteMarks.at(-1);
  if (last && last[1] === range.head) {
    view.dispatch({ changes: { from: last[0], to: last[1] }, userEvent: "delete" });
    return true;
  }
  return false;
}

export function runCommand(view: EditorView, c: FormatCommand) {
  // Con la tastiera che compone ancora la parola, cambiare i segni la fa riscrivere dove stava prima (Gboard 8):
  // tolto e ridato il fuoco, la parola è confermata. Solo dove c'è EditContext (Android): senza, ci pensa Chrome, e il
  // fuoco tolto farebbe sostituire la parola dal tasto dopo
  if (view.compositionStarted && (view.contentDOM as { editContext?: unknown }).editContext) {
    view.contentDOM.blur();
    view.contentDOM.focus({ preventScroll: true });
  }
  switch (c) {
    case "bold": case "italic": case "underline": case "strike": case "highlight":
      toggleWrap(view, STYLES.find((x) => x.command === c)!.sign);
      break;
    case "link": insertLink(view); break;
    case "rule": insertRule(view); break;
    case "undo": undo(view); break;
    case "redo": redo(view); break;
    default: setLineKind(view, c);
  }
}

// i tasti accesi dove sta il cursore
export function activeFormats(state: EditorState): Set<FormatCommand> {
  const out = new Set<FormatCommand>(), head = state.selection.main.head, info = lineOf(state, head);
  if (info.kind === "h1" || info.kind === "h2" || info.kind === "h3" || info.kind === "bullet" || info.kind === "number" || info.kind === "task") out.add(info.kind);
  if (info.quote) out.add("quote");
  for (const s of spansOf(state.doc, info)) if (s.kind === "link" && head >= s.from && head <= s.to) out.add("link");
  // prima e dopo i segni quello che si scrive è fuori dallo stile: il tasto è spento
  const at = head - info.from;
  for (const s of stylesIn(state.sliceDoc(info.from, info.to))) {
    if (at > s.from && at < s.to) out.add(STYLES.find((x) => x.kind === s.kind)!.command);
  }
  return out;
}

// ------------------------------------------------------------------ cursori degli altri

const setPeers = StateEffect.define<readonly Peer[]>();

// il cursore di un altro: una riga sottile del suo colore con il nome sopra
class CaretWidget extends WidgetType {
  constructor(readonly name: string, readonly color: string) { super(); }
  eq(o: CaretWidget) { return o.name === this.name && o.color === this.color; }
  toDOM() {
    const c = document.createElement("span");
    c.className = "cm-cd-peer";
    c.style.setProperty("--peer", this.color);
    c.setAttribute("aria-hidden", "true");
    const label = document.createElement("span");
    label.className = "cm-cd-peer-name";
    label.textContent = this.name;
    c.append(label);
    return c;
  }
  ignoreEvent() { return true; }
}

// le posizioni arrivano con il testo dell'altro: qui si tengono dentro il testo e si spostano con quello che si scrive.
// L'elenco torna intero a ogni cambio di chiunque, anche del cursore di qui: chi non si è mosso (stessa posizione
// ricevuta, `sent`) resta dove lo si è spostato, altrimenti tornerebbe al punto del testo di prima
type PlacedPeer = Peer & { sent: Peer };
const place = (p: Peer, old: PlacedPeer | undefined): PlacedPeer =>
  old && old.sent.from === p.from && old.sent.to === p.to ? { ...p, from: old.from, to: old.to, sent: p } : { ...p, sent: p };
const peers = StateField.define<{ list: PlacedPeer[]; deco: DecorationSet }>({
  create: () => ({ list: [], deco: Decoration.none }),
  update(value, tr) {
    let list = value.list;
    for (const e of tr.effects) if (e.is(setPeers)) list = e.value.map((p) => place(p, value.list.find((x) => x.id === p.id)));
    if (tr.docChanged && list.length) {
      list = list.map((p) => ({ ...p, from: tr.changes.mapPos(Math.min(p.from, tr.startState.doc.length)),
        to: tr.changes.mapPos(Math.min(p.to, tr.startState.doc.length)) }));
    }
    if (list === value.list) return value;
    const len = tr.state.doc.length, out: Range<Decoration>[] = [];
    for (const p of list) {
      const from = Math.min(p.from, len), to = Math.min(Math.max(p.to, from), len);
      if (to > from) out.push(Decoration.mark({ class: "cm-cd-peer-sel", attributes: { style: `--peer: ${p.color}` } }).range(from, to));
      out.push(Decoration.widget({ widget: new CaretWidget(p.name, p.color), side: 1 }).range(to));
    }
    return { list, deco: Decoration.set(out, true) };
  },
  provide: (f) => EditorView.decorations.from(f, (v) => v.deco),
});

// ------------------------------------------------------------------ editor

// i tasti e l'aspetto dal vivo: li usa ./editor.ts, che l'aspetto lo accende e lo spegne
export const liveKeys: readonly KeyBinding[] = [
  { key: "Enter", run: leaveStyle },
  { key: "Enter", run: continueBlock },
  { key: "Backspace", run: removeMark },
  { key: "Mod-b", run: (v) => { toggleWrap(v, "**"); return true; } },
  { key: "Mod-i", run: (v) => { toggleWrap(v, "*"); return true; } },
  { key: "Mod-u", run: (v) => { toggleWrap(v, "++"); return true; } },
  { key: "Mod-k", run: (v) => { insertLink(v); return true; } },
];

export const liveLook = (images: ImmaginiCasadoc) => ViewPlugin.fromClass(class {
  decorations: DecorationSet;
  constructor(view: EditorView) { this.decorations = decorate(view, images); }
  update(u: ViewUpdate) {
    if (u.docChanged || u.selectionSet || u.focusChanged || u.viewportChanged) this.decorations = decorate(u.view, images);
  }
}, { decorations: (p) => p.decorations });

export function createLiveEditor(parent: HTMLElement, o: LiveEditorOptions): LiveEditor {
  let lastFormats = "";
  const report = (state: EditorState) => {
    const active = activeFormats(state), key = [...active].sort().join();
    if (key === lastFormats) return;
    lastFormats = key;
    o.onFormats(active);
  };

  const view = new EditorView({
    parent,
    state: EditorState.create({
      doc: o.text,
      extensions: [
        history(),
        keymap.of([
          ...liveKeys,
          ...historyKeymap,
          ...defaultKeymap,
        ]),
        EditorView.lineWrapping,
        placeholder("Scrivi qui…"),
        liveLook(o.images),
        peers,
        EditorView.contentAttributes.of({ "aria-label": "Testo del documento", spellcheck: "true", autocorrect: "on", autocapitalize: "sentences", lang: "it" }),
        // la barra dei tasti resta in alto sopra il testo: il cursore non ci finisce sotto
        EditorView.scrollMargins.of(() => ({ top: 76, bottom: 24 })),
        EditorView.updateListener.of((u) => {
          if (u.docChanged && !u.transactions.some((t) => t.annotation(fromOutside))) o.onChange();
          if (u.docChanged || u.selectionSet) report(u.state);
          if (u.docChanged || u.selectionSet || u.focusChanged) { const r = u.state.selection.main; o.onCursor(r.from, r.to); }
          if (u.focusChanged && !u.view.hasFocus) o.onBlur();
        }),
      ],
    }),
  });
  report(view.state);

  return {
    get value() { return view.state.doc.toString(); },
    replace(text: string) {
      const old = view.state.doc.toString();
      if (old === text) return;
      // solo la parte cambiata: il cursore resta dov'era
      let a = 0;
      while (a < old.length && a < text.length && old[a] === text[a]) a++;
      let b = 0;
      while (b < old.length - a && b < text.length - a && old[old.length - 1 - b] === text[text.length - 1 - b]) b++;
      view.dispatch({ changes: { from: a, to: old.length - b, insert: text.slice(a, text.length - b) }, annotations: [fromOutside.of(true), Transaction.addToHistory.of(false)] });
    },
    focus() { view.focus(); },
    run(c: FormatCommand) {
      runCommand(view, c);
      if (!view.hasFocus) view.focus();
    },
    setPeers(list: readonly Peer[]) { view.dispatch({ effects: setPeers.of(list) }); },
    destroy() { view.destroy(); },
  };
}
