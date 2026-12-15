"""Macht text.onnx fuer onnxruntime-android 1.19 lauffaehig.

Das CLIP-Textmodell sucht mit ArgMax auf int64-Werten die Position des Textendes.
Die Android-Runtime hat dafuer keine CPU-Implementierung (Fehler ORT_NOT_IMPLEMENTED
fuer ArgMax(13)). Ein vorgeschalteter Cast auf int32 aendert das Ergebnis nicht
(die Ausgabe ist bitgleich), laeuft aber auf dem Handy.
Aufruf: python3 patch_text_onnx.py <text.onnx>   (ueberschreibt die Datei)
"""
import sys
import onnx
from onnx import helper, TensorProto

path = sys.argv[1]
m = onnx.load(path)
g = m.graph
done = 0
for i, n in enumerate(list(g.node)):
    if n.op_type == "ArgMax":
        src = n.input[0]
        cast = helper.make_node("Cast", [src], [src + "_i32"], to=TensorProto.INT32, name=n.name + "_cast")
        n.input[0] = src + "_i32"
        g.node.insert(list(g.node).index(n), cast)
        done += 1
onnx.checker.check_model(m)
onnx.save(m, path)
print(f"ArgMax-Knoten angepasst: {done}")
if done == 0:
    sys.exit("Kein ArgMax-Knoten gefunden - Modell unerwartet.")
