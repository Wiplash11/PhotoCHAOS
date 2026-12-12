"""Referenzdaten aus der getesteten Python-Version: Kotlin-Kern muss exakt dasselbe liefern."""
import json, sys, glob, os
import numpy as np
sys.path.insert(0, "/home/claude/work/PhotoMaster")
from photomaster import terms, concepts, classify
from photomaster.db import Database
from photomaster.pipeline import Pipeline
from PIL import Image

MD = "/home/claude/work/models_fp16"
out = {}
# --- 1) Begriffe -----------------------------------------------------------------------------------------------
names = [("Fuß OP", ""), ("Familie", ""), ("Garten", ""), ("Fuß", ""), ("Krankenhausbesuch", ""), ("Urlaub Italien", ""), ("Hunde", "Hund, Welpe"),
         ("Kaffee", "Tasse; Espresso"), ("Hand OP, Gips", ""), ("Schönes Wetter", ""), ("Mein Auto", ""), ("Oldtimer", ""), ("Katze", ""),
         ("Stuhl", ""), ("Zahnarztbesuch", ""), ("Kinder Geburtstag", ""), ("Haus_Umbau", ""), ("Raumfahrt", "Rakete; Astronaut"),
         ("Pferd", ""), ("Hochzeit Kirche", ""), ("Fußball", ""), ("Weihnachten 2023", ""), ("Ärztin Röntgen", ""), ("Zug und Bahn", "")]
names += [(k, "") for k in terms.GLOSS]
cases = []
for n, kw in names:
    for inc in (True, False):
        q = terms.build(n, kw, include_name=inc)
        cases.append({"name": n, "kw": kw, "inc": inc, "group": q.group, "comp": q.competitors, "explain": q.explain,
                      "concept": concepts.concept_for_folder(n),
                      "entries": [[[a, b] for a, b in e] for e in q.entries]})
out["terms"] = cases
# --- 2) Fotos + Tagger ------------------------------------------------------------------------------------------
pipe = Pipeline(Database(":memory:"), MD, only_own=True)
clip = pipe.classifier
d = np.load("/home/claude/work/PhotoMaster/tests/data/concept_eval.npz", allow_pickle=True)
embs = [e.astype(np.float32) for e in d["emb"]]
for f in sorted(glob.glob("/home/claude/work/PhotoMaster/photomaster/diagdata/*.jpg")):
    embs.append(clip.encode_images([Image.open(f).convert("RGB")])[0])
embs = [e / (np.linalg.norm(e) + 1e-9) for e in embs]
scen = [
    [("Urlaub", ""), ("Garten", ""), ("Strand", ""), ("Hunde", ""), ("Katzen", ""), ("Pferde", ""), ("Familie", ""), ("Fuß OP", ""),
     ("Kaffee", "Tasse, Espresso"), ("Raumfahrt", "Rakete; Astronaut")],
    [("Reisen", ""), ("Reisen/Italien", ""), ("Wasser", ""), ("Schönes Wetter", ""), ("Kleidung", ""), ("Autos", ""), ("Fuß", "")],
]
out["photos"] = [e.tolist() for e in embs]
out["scenarios"] = []
for fl in scen:
    db = Database(":memory:")
    p = Pipeline(db, MD, only_own=True)
    p.classifier = clip
    for i, e in enumerate(embs):
        db.save({"path": f"/p/{i}.jpg", "kind": "image", "emb": e.astype(np.float32).tobytes(), "size": 1, "mtime": 1.0, "sha256": "x"})
    for n, kw in fl:
        db.add_folder(n, None, kw)
    p.tag()
    rows = db.rows("1=1 ORDER BY id")
    out["scenarios"].append({"folders": [{"name": n, "kw": kw} for n, kw in fl],
                             "expected": [{"cat": r["category"], "tags": json.loads(r["tags"]), "conf": r["conf"]} for r in rows],
                             "fill": p.last_fill})
tc = clip._cache
out["text_emb"] = {t: v.astype(float).tolist() for t, v in tc.items()}
# --- 3) Tokenizer ------------------------------------------------------------------------------------------------
extra = ["Fuß", "a photo of a human foot", "Mädchen & Jungen", "it's 2023, don't", "Ärztin Röntgenbild!!", "日本語 text", "  many   spaces ", "x", "Zürich 8001", "a photo showing hospital, surgery and a human foot"]
toks = []
for t in list(tc.keys())[:400] + extra:
    ids = clip.tok.encode(t)
    toks.append({"t": t, "ids": [49406] + ids[:75] + [49407]})
out["tokens"] = toks
json.dump(out, open("tools/golden.json", "w"), ensure_ascii=False)
print("terms", len(cases), "photos", len(embs), "text", len(tc), "tokens", len(toks), os.path.getsize("tools/golden.json") // 1024, "KB")
