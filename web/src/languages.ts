// Dal nome del file ai suoi colori: i linguaggi sono quelli della lettura (view/text/Languages.kt). Dei pacchetti serve solo il
// linguaggio: completamento e chiusura dei tag restano fuori. C++ e Rust usano i modi leggeri: i loro pacchetti pesano 180 KB in più.
import { StreamLanguage, type Language, type StreamParser } from "@codemirror/language";
import { cssLanguage } from "@codemirror/lang-css";
import { goLanguage } from "@codemirror/lang-go";
import { html } from "@codemirror/lang-html";
import { javaLanguage } from "@codemirror/lang-java";
import { javascriptLanguage, jsxLanguage, tsxLanguage, typescriptLanguage } from "@codemirror/lang-javascript";
import { jsonLanguage } from "@codemirror/lang-json";
import { markdownLanguage } from "@codemirror/lang-markdown";
import { php } from "@codemirror/lang-php";
import { pythonLanguage } from "@codemirror/lang-python";
import { StandardSQL } from "@codemirror/lang-sql";
import { xmlLanguage } from "@codemirror/lang-xml";
import { yamlLanguage } from "@codemirror/lang-yaml";
import { cpp, csharp, dart, kotlin, objectiveC, scala } from "@codemirror/legacy-modes/mode/clike";
import { less, sCSS } from "@codemirror/legacy-modes/mode/css";
import { cmake } from "@codemirror/legacy-modes/mode/cmake";
import { diff } from "@codemirror/legacy-modes/mode/diff";
import { dockerFile } from "@codemirror/legacy-modes/mode/dockerfile";
import { gas } from "@codemirror/legacy-modes/mode/gas";
import { groovy } from "@codemirror/legacy-modes/mode/groovy";
import { julia } from "@codemirror/legacy-modes/mode/julia";
import { lua } from "@codemirror/legacy-modes/mode/lua";
import { pascal } from "@codemirror/legacy-modes/mode/pascal";
import { perl } from "@codemirror/legacy-modes/mode/perl";
import { powerShell } from "@codemirror/legacy-modes/mode/powershell";
import { properties } from "@codemirror/legacy-modes/mode/properties";
import { r } from "@codemirror/legacy-modes/mode/r";
import { ruby } from "@codemirror/legacy-modes/mode/ruby";
import { rust } from "@codemirror/legacy-modes/mode/rust";
import { shell } from "@codemirror/legacy-modes/mode/shell";
import { stex } from "@codemirror/legacy-modes/mode/stex";
import { swift } from "@codemirror/legacy-modes/mode/swift";
import { toml } from "@codemirror/legacy-modes/mode/toml";
import { vb } from "@codemirror/legacy-modes/mode/vb";

// i due che CodeMirror non ha
const batch: StreamParser<unknown> = {
  name: "batch",
  token(stream) {
    if (stream.sol() && stream.match(/^\s*(?:::|@?rem\b).*/i)) return "comment";
    if (stream.sol() && stream.match(/^\s*:\w+/)) return "typeName";
    if (stream.match(/^%(?:\w+%|~?\w*\d|%\w)|^!\w+!/)) return "variableName.special";
    if (stream.match(/^"[^"]*"?/)) return "string";
    if (stream.match(/^(?:call|cd|choice|cls|copy|defined|del|do|echo|else|endlocal|errorlevel|exist|exit|for|goto|if|in|md|mkdir|move|not|off|on|pause|popd|pushd|rd|ren|rmdir|set|setlocal|shift|start|title|type|xcopy)\b/i)) return "keyword";
    if (!stream.match(/^[\w.-]+/)) stream.next();
    return null;
  },
};
const gcode: StreamParser<unknown> = {
  name: "gcode",
  token(stream) {
    if (stream.match(/^;.*/) || stream.match(/^\([^)]*\)?/)) return "comment";
    if (stream.match(/^[GMT]\d+(?:\.\d+)?/i)) return "keyword";
    if (stream.match(/^[A-Z](?=[-+.\d])/i)) return "propertyName";
    if (stream.match(/^[-+]?(?:\d+\.?\d*|\.\d+)/)) return "number";
    stream.next();
    return null;
  },
};

const old = (parser: StreamParser<any>) => StreamLanguage.define(parser);

// ogni linguaggio si prepara solo quando serve
const LANGUAGES: [string, () => Language][] = [
  ["md markdown", () => markdownLanguage],
  ["json json5 jsonc jsonl ndjson webmanifest har geojson gltf", () => jsonLanguage],
  ["xml xsd xsl xslt svg plist rss atom opml wsdl gpx kml tcx", () => xmlLanguage],
  ["html htm xhtml razor cshtml vue svelte jinja j2", () => html({ autoCloseTags: false }).language],
  ["php", () => php().language],
  ["css", () => cssLanguage],
  ["scss sass", () => old(sCSS)],
  ["less", () => old(less)],
  ["js mjs cjs sculta", () => javascriptLanguage],
  ["jsx", () => jsxLanguage],
  ["ts", () => typescriptLanguage],
  ["tsx", () => tsxLanguage],
  ["java", () => javaLanguage],
  ["kt kts", () => old(kotlin)],
  ["cs", () => old(csharp)],
  ["scala", () => old(scala)],
  ["dart", () => old(dart)],
  ["m mm", () => old(objectiveC)],
  ["c h cpp hpp cc cxx hh ino scad", () => old(cpp)],
  ["gradle groovy", () => old(groovy)],
  ["py", () => pythonLanguage],
  ["rs", () => old(rust)],
  ["go", () => goLanguage],
  ["sql", () => StandardSQL.language],
  ["yaml yml", () => yamlLanguage],
  ["toml", () => old(toml)],
  ["ini cfg conf config properties env editorconfig gitignore reg inf url", () => old(properties)],
  ["sh bash zsh mk makefile", () => old(shell)],
  ["ps1", () => old(powerShell)],
  ["bat cmd", () => old(batch)],
  ["rb", () => old(ruby)],
  ["swift", () => old(swift)],
  ["lua", () => old(lua)],
  ["r", () => old(r)],
  ["jl", () => old(julia)],
  ["pl", () => old(perl)],
  ["vb", () => old(vb)],
  ["pas", () => old(pascal)],
  ["asm", () => old(gas)],
  ["cmake", () => old(cmake)],
  ["tex bib", () => old(stex)],
  ["dockerfile", () => old(dockerFile)],
  ["diff patch", () => old(diff)],
  ["gcode", () => old(gcode)],
];

export const extensionOf = (name: string): string => {
  const whole = name.toLowerCase();
  return whole === "cmakelists.txt" ? "cmake" : whole.slice(whole.lastIndexOf(".") + 1);
};

export const languageOf = (name: string): Language | null => {
  const extension = extensionOf(name);
  return LANGUAGES.find(([names]) => names.split(" ").includes(extension))?.[1]() ?? null;
};
