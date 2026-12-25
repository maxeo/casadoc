# Crea i database di prova di DatabaseReaderTest, tutti con dati inventati: python databases.py <cartella>
import os
import shutil
import sqlite3
import sys

out = sys.argv[1]


def create(name, *setup):
    path = os.path.join(out, name)
    for p in (path, path + "-wal", path + "-shm"):
        if os.path.exists(p):
            os.remove(p)
    c = sqlite3.connect(path, isolation_level=None)
    for s in setup:
        c.execute(s)
    return path, c


# pagine piccole: alberi a più livelli e righe che traboccano con pochi dati
_, c = create("tables.sqlite", "PRAGMA page_size=512", "PRAGMA auto_vacuum=0")
c.execute("""CREATE TABLE "Piante di casa" (
  id INTEGER PRIMARY KEY, -- il numero, fatto di (cifre), e basta
  nome TEXT NOT NULL DEFAULT 'senza, nome', altezza REAL, foto BLOB,
  peso DECIMAL(10,2) CHECK (peso > 0 AND nome <> 'x'), CONSTRAINT solo UNIQUE (nome, id))""")
c.execute("BEGIN")
for i in range(1, 601):
    c.execute('INSERT INTO "Piante di casa" VALUES (?,?,?,?,?)', (i, f"Pianta {i} è verde", i / 4, None if i % 5 else bytes(i // 2), i))
c.execute("COMMIT")
c.execute('INSERT INTO "Piante di casa" VALUES (1000, ?, -1.5, NULL, 9007199254740993)', ("à" * 3000 + "fine",))
c.execute('ALTER TABLE "Piante di casa" ADD COLUMN vaso TEXT DEFAULT \'coccio\'')
c.execute('INSERT INTO "Piante di casa"(id, nome, vaso) VALUES (-7, \'Nuova\', \'latta\')')
c.execute("CREATE TABLE chiavi (valore TEXT, a INT, b TEXT, PRIMARY KEY (b, a)) WITHOUT ROWID")
c.execute("BEGIN")
for i in range(300):
    c.execute("INSERT INTO chiavi VALUES (?,?,?)", (f"v{i}", i, f"b{i:03}"))
c.execute("COMMIT")
c.execute("CREATE TABLE calcoli (n INT, doppio INT AS (n * 2), triplo INT AS (n * 3) STORED, testo TEXT)")
c.execute("INSERT INTO calcoli(n, testo) VALUES (5, 'cinque')")
c.execute("CREATE TABLE vuota (a, b)")
c.execute("CREATE VIEW alte AS SELECT nome FROM \"Piante di casa\" WHERE altezza > 100")
c.execute("CREATE INDEX per_nome ON \"Piante di casa\"(nome)")
c.execute("DELETE FROM \"Piante di casa\" WHERE id BETWEEN 100 AND 109")
c.close()

for name, encoding in (("utf16le.sqlite", "UTF-16le"), ("utf16be.sqlite", "UTF-16be")):
    _, c = create(name, "PRAGMA page_size=512", f"PRAGMA encoding='{encoding}'")
    c.execute("CREATE TABLE città (nome TEXT)")
    c.execute("INSERT INTO città VALUES ('Forlì')")
    c.close()

# il registro va copiato a database aperto: chiudendo, SQLite lo riporta nel file e lo cancella
path, c = create("live.sqlite", "PRAGMA page_size=1024", "PRAGMA journal_mode=WAL", "PRAGMA wal_autocheckpoint=0")
c.execute("CREATE TABLE note (testo TEXT)")
c.execute("INSERT INTO note VALUES ('nel file')")
c.execute("PRAGMA wal_checkpoint")
c.execute("UPDATE note SET testo = 'cambiata'")
c.execute("INSERT INTO note VALUES ('solo nel registro')")
shutil.copy(path, os.path.join(out, "wal.sqlite"))
shutil.copy(path + "-wal", os.path.join(out, "wal.sqlite-wal"))
c.close()
os.remove(path)
