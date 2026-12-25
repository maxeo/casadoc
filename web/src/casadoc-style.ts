// Lo stile dell'editor dal vivo (./casadoc-editor.ts). I colori sono variabili (--…-dc): li dà chi lo usa, qui ./editor.css.
export const LIVE_STYLE = `  .vista-dc .editor-body-cd .cm-editor { font: inherit; color: inherit; background: none; }
  .vista-dc .editor-body-cd .cm-editor.cm-focused { outline: none; }
  .vista-dc .editor-body-cd .cm-scroller { font-family: inherit; line-height: inherit; overflow: visible; }
  .vista-dc .editor-body-cd .cm-content { padding: 0 0 2em; min-height: 40cqh; caret-color: var(--blu-dc); }
  .vista-dc .editor-body-cd .cm-line { padding: 0; }
  /* i segnaposto invisibili di CodeMirror accanto ai segni nascosti sono <img>: niente regole delle immagini della lettura */
  .vista-dc .editor-body-cd img.cm-widgetBuffer { display: inline; width: 0; height: 1em; margin: 0; box-shadow: none; border-radius: 0; vertical-align: text-top; }
  .vista-dc .editor-body-cd .cm-placeholder { color: var(--sec-dc); }
  .cm-line.cm-cd-blank { line-height: 1.05; }
  .vista-dc .editor-body-cd .cm-line:is(.cm-cd-h1, .cm-cd-h2, .cm-cd-h3) { line-height: 1.3; font-weight: 700; letter-spacing: -.2px; padding: .5em 0 .15em; }
  .vista-dc .editor-body-cd .cm-line.cm-cd-task { padding-top: 3px; padding-bottom: 3px; }
  .cm-line.cm-cd-h1 { font-size: 1.45em; }
  .cm-line.cm-cd-h2 { font-size: 1.2em; }
  .cm-line.cm-cd-h3 { font-size: 1.05em; color: var(--sec-dc); }
  .cm-cd-sign { color: var(--sec-dc); font-weight: 400; font-style: normal; opacity: .75; }
  .cm-cd-strong { font-weight: 700; }
  .cm-cd-em { font-style: italic; }
  .cm-cd-under { text-decoration: underline; text-underline-offset: 2px; }
  .cm-cd-strike { text-decoration: line-through; }
  .cm-cd-mark, .casadoc-dc mark { background: color-mix(in srgb, #ffd54a 55%, transparent); color: inherit; border-radius: 3px; padding: 0 1px; }
  /* i cursori degli altri: una riga del loro colore con il nome sopra, la scelta velata dello stesso colore */
  .cm-cd-peer-sel { background: color-mix(in srgb, var(--peer) 24%, transparent); border-radius: 2px; }
  .cm-cd-peer { position: relative; display: inline-block; width: 0; height: 1.2em; vertical-align: text-bottom;
    border-left: 2px solid var(--peer); margin: 0 -1px; pointer-events: none; }
  .cm-cd-peer-name { position: absolute; left: -2px; bottom: 100%; padding: 1px 5px; border-radius: 4px 4px 4px 0;
    background: var(--peer); color: #fff; font: 600 11px/1.3 system-ui, sans-serif; white-space: nowrap; z-index: 2;
    text-decoration: none; font-style: normal; }
  .casadoc-dc u { text-underline-offset: 2px; }
  .cm-cd-link { color: var(--blu-dc); text-decoration: underline; text-decoration-thickness: 1px; text-underline-offset: 2px; }
  .cm-cd-source { color: var(--sec-dc); font-size: .9em; }
  .cm-cd-num { color: var(--sec-dc); }
  .vista-dc .editor-body-cd .cm-line:is(.cm-cd-bullet, .cm-cd-task, .cm-cd-number) { padding-left: 1.5em; text-indent: -1.5em; }
  .vista-dc .editor-body-cd .cm-line.cm-cd-more { padding-left: 1.5em; }
  .cm-cd-dot { display: inline-block; width: 1.5em; text-indent: 0; padding-left: .35em; color: var(--sec-dc); }
  .cm-cd-check { position: relative; display: inline-grid; place-items: center; width: 1.15em; height: 1.15em; margin-right: .35em;
    vertical-align: -.17em; text-indent: 0; border: 2px solid var(--sec-dc); border-radius: 5px; cursor: pointer; }
  .cm-cd-check::after { content: ""; position: absolute; inset: -9px -10px; }
  .cm-cd-check svg { width: 100%; height: 100%; fill: none; stroke: #fff; stroke-width: 3.4; stroke-linecap: round; stroke-linejoin: round; visibility: hidden; }
  .cm-cd-done .cm-cd-check { background: var(--pieno-dc); border-color: var(--pieno-dc); }
  .cm-cd-done .cm-cd-check svg { visibility: visible; }
  .cm-line.cm-cd-done { color: var(--sec-dc); }
  .vista-dc .editor-body-cd .cm-line.cm-cd-quote { border-left: 4px solid var(--blu-dc); background: var(--tinta-dc);
    padding-left: calc(var(--cd-quote, 1) * .9em); padding-right: .8em; }
  .vista-dc .editor-body-cd .cm-line.cm-cd-quote:is(.cm-cd-bullet, .cm-cd-task, .cm-cd-number) { padding-left: calc(var(--cd-quote, 1) * .9em + 1.5em); }
  .vista-dc .editor-body-cd .cm-line.cm-cd-rule { background: linear-gradient(var(--linea-dc), var(--linea-dc)) center / 100% 1px no-repeat; }
  .vista-dc .editor-body-cd .cm-cd-image { display: block; max-width: 100%; height: auto; margin: .4em auto; border-radius: 8px; box-shadow: none; }
`;
