"""Erzeugt core/Data.kt aus den Python-Quellen der Windows-Version (eine Wahrheit fuer Woerterbuch, Konzepte, Taxonomie)."""
import json, sys
sys.path.insert(0, "/home/claude/work/PhotoMaster")
from photomaster import terms, concepts, classify, pipeline

def s(x):
    return json.dumps(x, ensure_ascii=False).replace("$", "\\$")

def lst(xs):
    return "listOf(" + ", ".join(s(x) for x in xs) + ")"

o = ["// GENERIERT von tools/gen_data.py - nicht von Hand aendern.", "package ch.rm.photomaster.core", "", "object Data {"]
o.append("    val GLOSS: Map<String, String> = mapOf(" + ", ".join(f"{s(k)} to {s(v)}" for k, v in terms.GLOSS.items()) + ")")
o.append("    val STOP: Set<String> = setOf(" + ", ".join(s(x) for x in sorted(terms.STOP)) + ")")
o.append("    val IGNORE_WORDS: Set<String> = setOf(" + ", ".join(s(x) for x in sorted(terms.IGNORE_WORDS)) + ")")
o.append("    val EXTRA: Map<String, List<String>> = mapOf(" + ", ".join(f"{s(k)} to {lst(v)}" for k, v in terms.EXTRA.items()) + ")")
o.append("    val BODY: List<String> = " + lst(terms.BODY))
o.append("    val OBJ: List<String> = " + lst(terms.OBJ))
o.append("    val CONFUSE_EXTRA: Map<String, List<String>> = mapOf(" + ", ".join(f"{s(k)} to {lst(v)}" for k, v in terms.CONFUSE.items() if k not in terms.BODY) + ")")
o.append("    val TAXONOMY: List<Pair<String, String>> = listOf(" + ", ".join(f"{s(n)} to {s(p)}" for n, p in classify.TAXONOMY) + ")")
o.append("    val SCENE: Set<String> = setOf(" + ", ".join(s(x) for x in sorted(pipeline.SCENE)) + ")")
o.append("    val NEUTRAL: List<String> = " + lst(pipeline.NEUTRAL))
o.append("    val SPECIAL: Set<String> = setOf(" + ", ".join(s(x) for x in sorted(pipeline.SPECIAL)) + ")")
o.append("    val NEG_COMMON: List<String> = " + lst(concepts.NEG_COMMON))
cs = []
for c in concepts.CONCEPTS.values():
    cs.append(f"        Concept({s(c.name)}, {lst(c.aliases)}, {lst(c.pos)}, {lst(c.neg)}, {c.thr}, {c.rank}, {s(c.info)})")
o.append("    val CONCEPTS: List<Concept> = listOf(\n" + ",\n".join(cs) + "\n    )")
o.append("}")
open("app/src/main/java/ch/rm/photomaster/core/Data.kt", "w").write("\n".join(o) + "\n")
print("ok", len(terms.GLOSS), "glossary entries")
