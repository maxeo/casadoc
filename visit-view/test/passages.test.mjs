// Prove dei passaggi: node --test test/passages.test.mjs. Gli esempi stanno in passages.json; quelli di «highlighted» usano gli
// interventi del primo gruppo.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import { highlightedTurn, passageOf, sourcesOfNotes } from "../src/passages.mjs";

const examples = JSON.parse(readFileSync(new URL("passages.json", import.meta.url), "utf8"));
const brief = (p) => p && { ...p, turns: p.turns.map((t) => t.id) };

for (const { what, recordings, turns, cases } of examples.passages) {
  for (const c of cases) {
    test(`${what}: ${c.what}`, () => {
      const before = JSON.stringify({ recordings, turns, c });
      assert.deepEqual(brief(passageOf(c.sources, turns, recordings)), c.passage);
      // l'ordine nel file non conta, e i dati ricevuti non si toccano
      assert.deepEqual(brief(passageOf([...c.sources].reverse(), [...turns].reverse(), recordings)), c.passage);
      assert.equal(JSON.stringify({ recordings, turns, c }), before);
    });
  }
}

const { turns, recordings } = examples.passages[0];
for (const { sources, time, turn } of examples.highlighted) {
  test(`in evidenza a ${time} s di ${sources}: ${turn}`, () => assert.equal(highlightedTurn(passageOf(sources, turns, recordings), time), turn));
}

for (const x of examples.noteSources) {
  test(`appunti, ${x.what}`, () => assert.deepEqual(sourcesOfNotes(x.notes, x.noteSources), x.sources));
}

test("il comando per Python dà gli stessi passaggi", () => {
  const requests = examples.passages.map((g) => ({ turns: g.turns, recordings: g.recordings, items: g.cases.map((c) => c.sources) }));
  // JSON.stringify scriverebbe null al posto dei numeri non finiti
  const input = JSON.stringify(requests, (_, x) => (x === Infinity ? "1e400" : x)).replaceAll('"1e400"', "1e400");
  const r = spawnSync(process.execPath, [fileURLToPath(new URL("../src/passages-cli.mjs", import.meta.url))], { input, encoding: "utf8" });
  assert.equal(r.status, 0, r.stderr);
  assert.deepEqual(JSON.parse(r.stdout).map((g) => g.map(brief)), examples.passages.map((g) => g.cases.map((c) => c.passage)));
});
