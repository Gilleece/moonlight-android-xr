#!/usr/bin/env python3
"""Export Nightfall's MIT EdgePad weights with Moonlight’s conversion tools.

From the repository root run python tools/convert_edgepad.py. The public ONNX
graph outputs a full depth map, unlike the packed mobile GPU exports. Only the
verified model and the upstream notice are copied to the APK assets.

Tested in a fresh Python 3.9 environment with these pip packages
    numpy==1.26.4 onnx==1.19.1 onnx2tf==1.20.0 onnx-graphsurgeon==0.6.1
    onnxruntime==1.19.2 onnxsim==0.4.36 sng4onnx==2.0.1 tensorflow==2.20.0
    tf-keras==2.20.1 psutil==7.2.2 pillow==11.3.0
"""

import os
from pathlib import Path
import shutil

from convert_common import BUILD_DIR, download, fold, pattern, run_onnx2tf, verify

RELEASE = "https://github.com/tB0nE/nightfall/releases/download/edgepad-models-2026-10-08/"
MODEL = "zipdepth_wide_512x288.onnx"


def compare(onnx, tflite):
    """Catch channel or spatial ordering errors before installing the asset."""
    import numpy as np
    import onnxruntime as ort
    import tensorflow as tf

    reference = ort.InferenceSession(onnx, providers=["CPUExecutionProvider"])
    source = reference.get_inputs()[0]
    mobile = tf.lite.Interpreter(model_path=tflite)
    mobile.allocate_tensors()
    for seed in range(4):
        image = pattern(np.random.default_rng(seed), 512, 288)[None].astype(np.float32)
        original = image.transpose(0, 3, 1, 2) if source.shape[1] == 3 else image
        expected = reference.run(None, {source.name: original})[0].ravel()
        mobile.set_tensor(mobile.get_input_details()[0]["index"], image)
        mobile.invoke()
        actual = mobile.get_tensor(mobile.get_output_details()[0]["index"]).ravel()
        correlation = np.corrcoef(actual, expected)[0, 1]
        print("image %d, depth correlation %.8f" % (seed, correlation))
        if not np.isfinite(correlation) or correlation < 0.999:
            raise SystemExit("depth output differs from the public ONNX model")


def main():
    assets = Path("app/src/main/assets").resolve()
    work = Path(BUILD_DIR, "edgepad").resolve()
    work.mkdir(parents=True, exist_ok=True)
    os.chdir(work)
    download(RELEASE + MODEL, MODEL, 24625797,
             "197d598f50ee3270b12831096dbab260c6bd5979bab13b87f01a28fad0268274")
    download(RELEASE + "LICENSE", "LICENSE", 1206,
             "1d4389fc42eef7a0c0feec87235720c7e1c0a9efc70f68ccdcb2715d451c37c3")
    graph = fold(MODEL, "edgepad.onnx")
    output = run_onnx2tf(graph, "export")
    verify(output, 512, 288)
    compare(MODEL, output)
    shutil.copyfile("LICENSE", assets / "licenses/edgepad_LICENSE.txt")
    shutil.copyfile(output, assets / "edgepad_512x288_fp16.tflite")


if __name__ == "__main__":
    main()
