// I passaggi di più visite in una volta sola, per gli strumenti in Python: node passages-cli.mjs < richieste.json
// Entra [{ turns, recordings, items: [sources, …] }, …], una richiesta per visita; esce, nello stesso ordine, un elenco di
// passaggi per visita (null dove la voce non si può ascoltare).
import { readFileSync } from "node:fs";
import { passageOf } from "./passages.mjs";

const requests = JSON.parse(readFileSync(0, "utf8"));
process.stdout.write(JSON.stringify(requests.map((r) => r.items.map((sources) => passageOf(sources, r.turns, r.recordings)))) + "\n");
