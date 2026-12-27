"""Check the local R8 mapping without printing or uploading it."""
from pathlib import Path
import sys


def verify(lines):
    seen = set()
    for line in lines:
        if not line.startswith("androidx.media3.extractor.ts."):
            continue
        original, separator, output = line.strip().partition(" -> ")
        if not separator or output != original + ":":
            raise ValueError("A transport extractor lost its diagnostic class name")
        seen.add(original)
    if "androidx.media3.extractor.ts.TsExtractor" not in seen:
        raise ValueError("Missing transport stream extractor in release mapping")


if __name__ == "__main__":
    with Path(sys.argv[1]).open(encoding="utf-8") as mapping:
        verify(mapping)
