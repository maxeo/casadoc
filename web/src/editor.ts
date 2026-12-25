// L'editor di testo dell'app Casadoc: uno solo, sopra CodeMirror 6, con tre aspetti. «live» è quello dei casadoc
// (./casadoc-editor.ts): il Markdown già impaginato mentre si scrive; «code» ha i colori della sintassi e i numeri di riga;
// «plain» è il testo e basta. Passando dall'uno all'altro cambiano solo le estensioni: testo, cursore e Annulla restano.
// Gira in una WebView senza rete (ui/edit/TextPage.kt): il testo arriva e torna come dato, mai dentro del codice.
import { Compartment, EditorSelection, EditorState, type Extension } from "@codemirror/state";
import { EditorView, highlightActiveLine, highlightActiveLineGutter, keymap, lineNumbers, placeholder, type Command } from "@codemirror/view";
import { defaultKeymap, history, historyKeymap, indentLess, indentMore, redo, redoDepth, undo, undoDepth } from "@codemirror/commands";
import { IndentContext, bracketMatching, getIndentation, indentOnInput, indentString, indentUnit, syntaxHighlighting } from "@codemirror/language";
import { closeSearchPanel, openSearchPanel, search, searchKeymap, searchPanelOpen } from "@codemirror/search";
import { tagHighlighter, tags as t } from "@lezer/highlight";
import { activeFormats, liveKeys, liveLook, runCommand, type FormatCommand } from "./casadoc-editor";
import type { ImmaginiCasadoc } from "./casadoc-markdown";
import { extensionOf, languageOf } from "./languages";

type Mode = "live" | "code" | "plain";

/** Da dove si comincia: lo dice l'app. */
interface Start {
  text: string;
  from: number;
  to: number;
  top: number;          // inizio della prima riga in vista
  mode: Mode;
  name: string;         // il nome del file, per il linguaggio
  markdown: boolean;
  formats: boolean;     // accendere i pulsanti dove sta il cursore (con un testo enorme costa troppo)
  wrap: boolean;
  focus: boolean;
  images: string[];
}

/** Le frasi, nella lingua dell'app: qui non ce n'è scritta nessuna. */
interface Words {
  lang: string;
  label: string;        // il nome del campo per TalkBack
  empty: string;        // quello che si legge finché non c'è testo
  phrases: Record<string, string>;
}

interface Host {
  start(): string;
  colors(): string;
  words(): string;
  text(text: string, from: number, to: number, top: number): void;
  state(json: string): void;
}

declare global {
  interface Window { host: Host; editor: Record<string, (...x: any[]) => void> }
}

const host = window.host;
const start = JSON.parse(host.start()) as Start;
let mode = start.mode, wrap = start.wrap;

// ------------------------------------------------------------------ aspetto

function colors() {
  const { dark, ...names } = JSON.parse(host.colors()) as { dark: boolean } & Record<string, string>;
  const root = document.documentElement;
  root.dataset.dark = String(dark);
  for (const [name, value] of Object.entries(names)) root.style.setProperty(`--${name}`, value);
}

// le stesse classi della lettura (assets/viewer/text.css)
const syntax = syntaxHighlighting(tagHighlighter([
  { tag: [t.keyword, t.bool, t.null, t.atom, t.self], class: "tk-k" },
  { tag: [t.typeName, t.className, t.namespace], class: "tk-t" },
  { tag: [t.function(t.variableName), t.function(t.propertyName), t.propertyName, t.tagName, t.url, t.standard(t.variableName)], class: "tk-f" },
  { tag: [t.string, t.special(t.string), t.regexp, t.attributeValue, t.character, t.monospace], class: "tk-s" },
  { tag: [t.comment], class: "tk-c" },
  { tag: [t.number, t.unit, t.color], class: "tk-n" },
  { tag: [t.attributeName, t.meta, t.annotation, t.modifier, t.processingInstruction], class: "tk-a" },
  { tag: [t.special(t.variableName)], class: "tk-v" },
  { tag: [t.heading], class: "tk-g" },
  { tag: [t.emphasis], class: "tk-em" },
  { tag: [t.strong], class: "tk-strong" },
  { tag: [t.strikethrough, t.deleted], class: "tk-x" },
  { tag: [t.inserted], class: "tk-y" },
]));

const images: ImmaginiCasadoc = new Map(start.images.map((name) => [`images/${name}`, `images/${encodeURIComponent(name)}`]));
const prose = EditorView.contentAttributes.of({ spellcheck: "true", autocorrect: "on", autocapitalize: "sentences" });
// il rientro che il file usa già, se no quello solito del linguaggio
function unitOf(text: string): string {
  const lead = /^(\t| {2,8})(?=\S)/m.exec(text)?.[1];
  if (lead) return lead;
  const extension = extensionOf(start.name);
  return /^(go|mk|makefile|tsv)$/.test(extension) ? "\t" : /^(py|java|kts?|cs|rs|php|swift)$/.test(extension) ? "    " : "  ";
}

let codeLook: Extension | null = null;   // si prepara la prima volta che serve
const lookOf = (m: Mode): Extension => {
  if (m === "live") return [prose, liveLook(images), EditorView.lineWrapping, EditorView.editorAttributes.of({ class: "live-mode" })];
  if (m === "plain") return [prose, EditorView.lineWrapping, EditorView.editorAttributes.of({ class: "plain-mode" })];
  codeLook ??= [languageOf(start.name) ?? [], syntax, lineNumbers(), highlightActiveLine(), highlightActiveLineGutter(), bracketMatching(), indentOnInput(),
    indentUnit.of(unitOf(start.text)), EditorView.editorAttributes.of({ class: "code-mode" })];
  return [codeLook, wrap ? EditorView.lineWrapping : []];
};
const look = new Compartment();

// ------------------------------------------------------------------ lingua

const words = new Compartment();
function wordsNow(): Extension {
  const { lang, label, empty, phrases } = JSON.parse(host.words()) as Words;
  document.documentElement.lang = lang;
  return [EditorState.phrases.of(phrases), placeholder(empty), EditorView.contentAttributes.of({ "aria-label": label })];
}

// ------------------------------------------------------------------ tasti

// A capo col rientro giusto. Quello di CodeMirror toglie gli spazi rimasti sulla riga: qui non si toccano mai
const newline: Command = (view) => {
  const { state } = view;
  view.dispatch(state.changeByRange(({ from, to }) => {
    const line = state.doc.lineAt(from);
    const lead = /^[ \t]*/.exec(line.text)![0].slice(0, from - line.from);
    if (mode !== "code") return { changes: { from, to, insert: `\n${mode === "live" ? lead : ""}` }, range: EditorSelection.cursor(from + 1 + (mode === "live" ? lead.length : 0)) };
    const between = from === to && /^(?:\(\)|\[\]|\{\})$/.test(state.sliceDoc(from - 1, from + 1));
    const context = new IndentContext(state, { simulateBreak: from, simulateDoubleBreak: between });
    const column = getIndentation(context, from);
    const indent = column === null ? lead : indentString(state, column);
    // gli spazi prima del testo che va a capo diventano il suo rientro
    if (column !== null) to += /^[ \t]+(?=\S)/.exec(state.sliceDoc(to, state.doc.lineAt(to).to))?.[0].length ?? 0;
    const after = between ? `\n${indentString(state, context.lineIndent(line.from, -1))}` : "";
    return { changes: { from, to, insert: `\n${indent}${after}` }, range: EditorSelection.cursor(from + 1 + indent.length) };
  }), { scrollIntoView: true, userEvent: "input" });
  return true;
};

const tab: Command = (view) => {
  if (!view.state.selection.main.empty) return indentMore(view);
  view.dispatch(view.state.replaceSelection(view.state.facet(indentUnit)), { scrollIntoView: true, userEvent: "input" });
  return true;
};

// ------------------------------------------------------------------ verso l'app

let timer = 0;
function send() {
  clearTimeout(timer);
  timer = 0;
  const { main } = view.state.selection;
  host.text(view.state.doc.toString(), main.from, main.to, top());
}
// un testo lungo costa di più da mandare: si aspetta un po' di più
const changed = () => { timer ||= window.setTimeout(send, view.state.doc.length < 200_000 ? 150 : 500); };

let lastState = "";
function report() {
  const { state } = view;
  const json = JSON.stringify({ undo: undoDepth(state) > 0, redo: redoDepth(state) > 0, search: searchPanelOpen(state),
    formats: start.markdown && start.formats ? [...activeFormats(state)] : [] });
  if (json !== lastState) host.state(lastState = json);
}

const top = () => view.lineBlockAtHeight(view.scrollDOM.getBoundingClientRect().top - view.documentTop).from;

// ------------------------------------------------------------------ editor

const clamp = (n: number, text: string) => Math.max(0, Math.min(n, text.length));

const view = new EditorView({
  parent: document.querySelector(".editor-body-cd")!,
  state: EditorState.create({
    doc: start.text,
    selection: { anchor: clamp(start.from, start.text), head: clamp(start.to, start.text) },
    extensions: [
      history(),
      keymap.of([
        ...(start.markdown ? liveKeys : []),
        { key: "Enter", run: newline },
        { key: "Tab", run: (v) => mode === "code" && tab(v), shift: (v) => mode === "code" && indentLess(v) },
        ...historyKeymap,
        ...(start.markdown || mode === "code" ? searchKeymap : []),
        ...defaultKeymap,
      ]),
      search({ top: true }),
      EditorState.tabSize.of(4),
      words.of(wordsNow()),
      look.of(lookOf(mode)),
      EditorView.updateListener.of((u) => {
        if (u.docChanged) changed();
        // accanto a «Sostituisci» si legge solo «Tutti»: chi ascolta lo schermo sente la frase intera
        const all = searchPanelOpen(u.state) && view.dom.querySelector(".cm-search [name=replaceAll]:not([aria-label])");
        if (all) all.setAttribute("aria-label", u.state.phrase("replace all matches"));
        report();
      }),
    ],
  }),
});

const show = (pos: number, y: "start" | "nearest", yMargin: number) => EditorView.scrollIntoView(pos, { y, yMargin });

function setLook(m: Mode) {
  // resta dov'è la riga del cursore, o la prima in vista se il cursore è altrove
  const box = view.scrollDOM.getBoundingClientRect(), head = view.state.selection.main.head, at = view.coordsAtPos(head);
  const seen = at && at.top >= box.top && at.bottom <= box.bottom;
  const effects = seen ? show(head, "start", at.top - box.top) : show(top(), "start", 0);
  mode = m;
  if (m === "live") closeSearchPanel(view);
  view.dispatch({ effects: [look.reconfigure(lookOf(m)), effects] });
}

// si apre la tastiera: la riga che si scrive resta in vista
window.addEventListener("resize", () => {
  if (view.hasFocus) view.dispatch({ effects: show(view.state.selection.main.head, "nearest", 24) });
});

window.editor = {
  send,
  colors,
  // la ricerca aperta ha le frasi di prima: si chiude
  words: () => { closeSearchPanel(view); view.dispatch({ effects: words.reconfigure(wordsNow()) }); },
  focus: () => view.focus(),
  format: (command: FormatCommand) => { runCommand(view, command); view.focus(); },
  undo: () => { undo(view); },
  redo: () => { redo(view); },
  tab: () => { tab(view); view.focus(); },
  insert: (text: string) => { view.dispatch(view.state.replaceSelection(text), { scrollIntoView: true, userEvent: "input.type" }); view.focus(); },
  mode: setLook,
  wrap: (on: boolean) => { wrap = on; setLook(mode); },
  search: () => {
    if (searchPanelOpen(view.state)) { closeSearchPanel(view); return; }
    openSearchPanel(view);
    // si cerca e si sostituisce quello che si scrive, senza maiuscole né correzioni messe dalla tastiera
    for (const field of view.dom.querySelectorAll(".cm-search .cm-textfield"))
      for (const [name, value] of [["autocapitalize", "off"], ["autocorrect", "off"], ["spellcheck", "false"]]) field.setAttribute(name, value);
    // su Android la selezione che fa CodeMirror non basta a portarci il cursore, e si scriverebbe nel testo
    view.dom.querySelector<HTMLInputElement>(".cm-search [main-field]")?.focus();
  },
};

colors();
report();
if (start.top > 0) view.dispatch({ effects: show(clamp(start.top, start.text), "start", 0) });
if (start.focus) {
  view.focus();
  view.dispatch({ effects: show(view.state.selection.main.head, "nearest", 24) });
}
