"""Generate Help Me See's English speech clips with Kokoro ONNX 0.6.1."""

import argparse
from pathlib import Path

import numpy as np
import soundfile as sf
from kokoro_onnx import Kokoro


def object_sentence(label):
    if label in {"Skis", "Scissors"}:
        return f"There's a pair of {label.lower()} ahead."
    if label in {"Broccoli", "Pizza"}:
        return f"There's some {label.lower()} ahead."
    article = "an" if label.lower().startswith(("a", "e", "i", "o", "u")) else "a"
    return f"There's {article} {label.lower()} ahead."


def write_clip(path, voice, text):
    samples, rate = voice.create(text, voice="af_heart", speed=1.03, lang="en-us")
    peak = float(np.max(np.abs(samples)))
    active = np.flatnonzero(np.abs(samples) > max(0.003, peak * 0.015))
    if not len(active):
        raise ValueError(f"Silent speech output for {text}")
    first = max(0, int(active[0]) - int(rate * 0.05))
    last = min(len(samples), int(active[-1]) + int(rate * 0.15))
    sf.write(path, samples[first:last], rate, subtype="PCM_16")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("model", type=Path)
    parser.add_argument("voices", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--sample", action="store_true")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    root = Path(__file__).resolve().parent
    labels = (root / "src/main/assets/coco-en.txt").read_text(encoding="utf-8").splitlines()
    if len(labels) != 80:
        raise ValueError("Expected the 80 YOLO COCO labels")
    voice = Kokoro(str(args.model), str(args.voices))
    if args.sample:
        write_clip(args.output / "obj_56.wav", voice, object_sentence(labels[56]))
        return

    for index, label in enumerate(labels):
        write_clip(args.output / f"obj_{index:02d}.wav", voice, object_sentence(label))
    for name, text in {
        "searching": "Looking for objects.",
        "stopped": "Description stopped.",
        "camera_permission": "Allow camera access to start describing.",
        "camera_error": "The camera or object detection is unavailable.",
    }.items():
        write_clip(args.output / f"{name}.wav", voice, text)


if __name__ == "__main__":
    main()
