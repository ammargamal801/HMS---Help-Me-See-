from pathlib import Path

root = Path(__file__).resolve().parent
import numpy as np
import onnxruntime as ort
from PIL import Image
session = ort.InferenceSession(str(root / 'src/main/assets/yolox_nano.onnx'), providers=['CPUExecutionProvider'])
print([(x.name, x.shape) for x in session.get_inputs()], [x.shape for x in session.get_outputs()])
image = Image.open(root.parent / 'render/chair.jpg').convert('RGB')
ratio = min(416/image.width, 416/image.height)
image = np.asarray(image.resize((int(image.width * ratio), int(image.height * ratio)), Image.Resampling.BILINEAR))[:,:,::-1]
frame = np.full((416,416,3),114,dtype=np.float32)
frame[:image.shape[0],:image.shape[1]] = image
for name, data in [('chair', frame), ('empty', np.full((416,416,3),114,dtype=np.float32))]:
    rows = session.run(None, {'images': np.ascontiguousarray(data.transpose(2,0,1)[None])})[0][0]
    scores = rows[:,4:5] * rows[:,5:]
    _, label = np.unravel_index(scores.argmax(), scores.shape)
    print(name, label, float(scores.max()), flush=True)
    assert (label == 56 and scores.max() >= .4) if name == 'chair' else (scores.max() < .4)
