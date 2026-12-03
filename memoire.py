import os, re, sqlite3, threading, time

_db = None
_dir = None
_lock = threading.Lock()
MEM_LIGNES = 25
MEM_CAR = 600


def init(db_dir, mem_dir):
    global _db, _dir
    os.makedirs(db_dir, exist_ok=True)
    os.makedirs(mem_dir, exist_ok=True)
    _dir = mem_dir
    _db = sqlite3.connect(os.path.join(db_dir, 'niko_hist.db'), check_same_thread=False)
    _db.executescript(
        "CREATE TABLE IF NOT EXISTS disc(id INTEGER PRIMARY KEY, titre TEXT, t REAL, maj REAL);"
        "CREATE TABLE IF NOT EXISTS msg(id INTEGER PRIMARY KEY, did INTEGER, role TEXT, txt TEXT, t REAL);"
        "CREATE VIRTUAL TABLE IF NOT EXISTS msg_fts USING fts5(txt, content='msg', content_rowid='id');")
    _db.commit()


def nouvelle():
    with _lock:
        c = _db.execute("INSERT INTO disc(titre,t,maj) VALUES('Nouvelle discussion',?,?)", (time.time(), time.time()))
        _db.commit()
        return c.lastrowid


def ajouter(did, role, txt):
    txt = (txt or '').strip()
    if not txt:
        return
    with _lock:
        c = _db.execute("INSERT INTO msg(did,role,txt,t) VALUES(?,?,?,?)", (did, role, txt, time.time()))
        _db.execute("INSERT INTO msg_fts(rowid,txt) VALUES(?,?)", (c.lastrowid, txt))
        if role == 'user':
            n = _db.execute("SELECT COUNT(*) FROM msg WHERE did=? AND role='user'", (did,)).fetchone()[0]
            if n == 1:
                _db.execute("UPDATE disc SET titre=? WHERE id=?", (txt[:40], did))
        _db.execute("UPDATE disc SET maj=? WHERE id=?", (time.time(), did))
        _db.commit()


def liste(limite=50):
    with _lock:
        r = _db.execute("SELECT d.id,d.titre,d.maj,(SELECT COUNT(*) FROM msg WHERE did=d.id) "
                        "FROM disc d WHERE EXISTS(SELECT 1 FROM msg WHERE did=d.id) "
                        "ORDER BY d.maj DESC LIMIT ?", (limite,)).fetchall()
    return [{'id': a, 'titre': b, 'date': time.strftime('%d/%m %H:%M', time.localtime(c)), 'n': n}
            for a, b, c, n in r]


def messages(did):
    with _lock:
        r = _db.execute("SELECT role,txt FROM msg WHERE did=? ORDER BY id", (did,)).fetchall()
    return [{'role': a, 'content': b} for a, b in r]


def supprimer(did):
    with _lock:
        for i, t in _db.execute("SELECT id,txt FROM msg WHERE did=?", (did,)).fetchall():
            _db.execute("INSERT INTO msg_fts(msg_fts,rowid,txt) VALUES('delete',?,?)", (i, t))
        _db.execute("DELETE FROM msg WHERE did=?", (did,))
        _db.execute("DELETE FROM disc WHERE id=?", (did,))
        _db.commit()


def rappel(question, sauf=None, n=2):
    mots = [m for m in re.findall(r"\w+", question.lower()) if len(m) > 3]
    if not mots:
        return ''
    q = ' OR '.join('"%s"' % m for m in mots[:8])
    with _lock:
        r = _db.execute("SELECT m.id,m.did,m.txt FROM msg_fts f JOIN msg m ON m.id=f.rowid "
                        "WHERE msg_fts MATCH ? AND m.role='user' AND m.did IS NOT ? "
                        "ORDER BY rank LIMIT ?", (q, sauf, n)).fetchall()
        out = []
        for i, d, t in r:
            a = _db.execute("SELECT txt FROM msg WHERE did=? AND id>? AND role='assistant' ORDER BY id LIMIT 1",
                            (d, i)).fetchone()
            out.append('- %s -> %s' % (t[:100], (a[0] if a else '')[:120]))
    return '\n'.join(out)


def _lire(nom):
    try:
        return open(os.path.join(_dir, nom), encoding='utf-8').read().strip()
    except OSError:
        return ''


def memoire_prompt():
    t = '\n'.join(x for x in (_lire('profil.md'), _lire('memoire.md')) if x)
    return ('A retenir :\n' + t[-MEM_CAR:]) if t else ''


def retenir(fait):
    lignes = [l for l in _lire('memoire.md').split('\n') if l.strip()]
    lignes.append('- ' + fait.strip().rstrip('.'))
    open(os.path.join(_dir, 'memoire.md'), 'w', encoding='utf-8').write('\n'.join(lignes[-MEM_LIGNES:]) + '\n')


def detecter_retiens(txt):
    m = re.match(r"\s*(?:niko[, ]+)?(?:retiens|souviens-toi|n'oublie pas)\s+(?:que\s+)?(.+)$", txt, re.I)
    return m.group(1) if m else None


def init_auto(mem_dir='/sdcard/Niko'):
    import brain
    init(brain.DATA, mem_dir)
    with _lock:
        _db.execute("CREATE TABLE IF NOT EXISTS etat(cle TEXT PRIMARY KEY, val TEXT)")
        _db.commit()


def choisir(did):
    with _lock:
        _db.execute("INSERT OR REPLACE INTO etat VALUES('courante',?)", (str(did),))
        _db.commit()


def nouvelle_courante():
    did = nouvelle()
    choisir(did)
    return did


def courante():
    with _lock:
        r = _db.execute("SELECT val FROM etat WHERE cle='courante'").fetchone()
        if r and _db.execute("SELECT 1 FROM disc WHERE id=?", (int(r[0]),)).fetchone():
            return int(r[0])
    return nouvelle_courante()
