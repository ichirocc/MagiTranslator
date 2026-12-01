"""Inlines If nodes whose branch is known, so ort_prep/ort_dump_arm can expose the values inside them.
usage: inline_if.py in.onnx out.onnx NAME=then|else ...   (NAME = first output of the If node; '*' = every If)
Inlined names keep their subgraph names; the If's outputs become Identity nodes of the branch outputs."""
import sys, onnx
from onnx import helper
src, dst, rules = sys.argv[1], sys.argv[2], dict(a.split("=") for a in sys.argv[3:])

def inline(graph):
    out = []
    for n in graph.node:
        choice = rules.get(n.output[0], rules.get("*")) if n.op_type == "If" else None
        if choice:
            br = next(a.g for a in n.attribute if a.name == choice + "_branch")
            inline(br)
            out.extend(br.node)
            graph.initializer.extend(br.initializer)
            for o_if, o_br in zip(n.output, br.output):
                out.append(helper.make_node("Identity", [o_br.name], [o_if]))
        else:
            for a in n.attribute:
                if a.type == onnx.AttributeProto.GRAPH: inline(a.g)
            out.append(n)
    del graph.node[:]
    graph.node.extend(out)

m = onnx.load(src)
inline(m.graph)
onnx.save(m, dst)
print(dst, len(m.graph.node), "nodes", sorted(set(n.op_type for n in m.graph.node)))
