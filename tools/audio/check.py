"""Build a host probe with the six AOSP files listed in ARCHITECTURE_MODES.md."""
from pathlib import Path
import argparse
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
POLICY = (ROOT / "app/src/main/java/com/maisolo/octoeqtv/AudioPolicy.kt").read_text()


def curve(name):
    values = re.search(rf"val {name} = \w+ArrayOf\(([^)]+)\)", POLICY)[1]
    result = [item.strip().rstrip("f") for item in values.split(",")]
    assert len(result) == 10
    return result


def constant(name):
    return re.search(rf"const val {name} = ([-.\d]+)f", POLICY)[1]


def run(dsp, eigen):
    params = curve("centers") + curve("cutoffs")
    frame_ms = constant("PRECISE_FRAME_MS")
    with tempfile.TemporaryDirectory() as directory:
        tmp = Path(directory)
        (tmp / "android").mkdir()
        (tmp / "log").mkdir()
        (tmp / "android/log.h").write_text("#pragma once\n")
        (tmp / "log/log.h").write_text(
            "#pragma once\n#include <cstdio>\n#define ALOGV(...) ((void)0)\n"
            "#define ALOGE(...) std::fprintf(stderr,__VA_ARGS__)\n"
            "#define ALOGW(...) std::fprintf(stderr,__VA_ARGS__)\n"
        )
        exe = tmp / "probe"
        subprocess.run([
            "g++", "-std=c++17", "-O2", "-include", "math.h", "-I", tmp, "-I", dsp, "-I", eigen,
            dsp / "DPBase.cpp", dsp / "DPFrequency.cpp", ROOT / "tools/audio/probe.cpp", "-o", exe
        ], check=True)
        print("0.3.0 reference (expected to miss isolation target):", flush=True)
        baseline = subprocess.run([exe, "48000", "10", "0", *params])
        if baseline.returncode not in (0, 1):
            baseline.check_returncode()
        print("Precise and fixed input reserve:", flush=True)
        for rate in ("48000", "44100"):
            for gain in ("0", constant("SAFE_INPUT_DB")):
                subprocess.run([exe, rate, frame_ms, gain, *params], check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dsp", type=Path, help="Path to Android media/libeffects/dynamicsproc/dsp")
    parser.add_argument("--eigen", type=Path, default=Path("/usr/include/eigen3"))
    args = parser.parse_args()
    run(args.dsp, args.eigen)
