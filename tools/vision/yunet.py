"""Makes src/main/assets/vision/yunet.tflite from the published model, whose weights have 16 bits: LiteRT 2.1.3 runs those on the slow path,
and takes twice the time. The values stay the same, written with 32 bits, and so do the results.

  pip install ai-edge-litert==2.5.0 numpy flatbuffers
  python tools/vision/yunet.py yunet_fp16.tflite src/main/assets/vision/yunet.tflite

The published model: https://huggingface.co/litert-community/YuNet-Face-LiteRT (BSD-3-Clause, from github.com/ShiqiYu/libfacedetection)."""
import hashlib
import sys

import flatbuffers
import numpy as np
from ai_edge_litert import schema_py_generated as schema

PUBLISHED = "ced5f52bef6e76ad4a66d1055b2b404336ceafbae8eeac8fed6aa9c7b2e4d776"

source, target = sys.argv[1:]
data = open(source, "rb").read()
if hashlib.sha256(data).hexdigest() != PUBLISHED:
    sys.exit("not the published model")
model = schema.ModelT.InitFromObj(schema.Model.GetRootAsModel(data, 0))
graph = model.subgraphs[0]
kept = []
for op in graph.operators:
    code = model.operatorCodes[op.opcodeIndex]
    weight = graph.tensors[op.inputs[0]]
    values = model.buffers[weight.buffer].data
    if max(code.builtinCode, code.deprecatedBuiltinCode) == schema.BuiltinOperator.DEQUANTIZE and weight.type == schema.TensorType.FLOAT16 and values is not None:
        wide = schema.BufferT()
        wide.data = np.frombuffer(np.frombuffer(bytes(values), np.float16).astype(np.float32).tobytes(), np.uint8)
        model.buffers.append(wide)
        graph.tensors[op.outputs[0]].buffer = len(model.buffers) - 1
        model.buffers[weight.buffer].data = None
    else:
        kept.append(op)
graph.operators = kept
builder = flatbuffers.Builder(1 << 20)
builder.Finish(model.Pack(builder), b"TFL3")
with open(target, "wb") as f:
    f.write(builder.Output())
print(hashlib.sha256(builder.Output()).hexdigest())
