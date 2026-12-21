#!/usr/bin/env python3
"""Writes the text tables of :ml:ocr (ml/ocr/src/main/resources/ocr/).

ppocrv6_dict.txt   the recogniser's characters, one per line, in class order (class 0 is the CTC blank, the class after
                   the last line is a space). Taken from the `character_dict` of PaddlePaddle/PP-OCRv6_small_rec_onnx
                   (inference.yml, Apache-2.0), pinned below.
variants.txt       three lines: characters used only in simplified Chinese, only in traditional Chinese, only in
                   Japanese (shinjitai). Derived from the OpenCC dictionaries (Apache-2.0).

Usage:  python3 tools/ocr/make_tables.py <out dir>      Needs: pyyaml, opencc-python-reimplemented, network.
"""
import sys
import urllib.request
from pathlib import Path

import opencc
import yaml

REVISION = "b8f84f0b80c529de40b4fbb3544b84fa7233a513"
URL = f"https://huggingface.co/PaddlePaddle/PP-OCRv6_small_rec_onnx/resolve/{REVISION}/inference.yml"


def table(name):
    path = Path(opencc.__file__).parent / "dictionary" / name
    rows = (line.rstrip("\n").split("\t") for line in path.read_text(encoding="utf-8").splitlines() if "\t" in line)
    return {k: v.split(" ") for k, v in rows if len(k) == 1}


def main(out):
    out = Path(out)
    chars = [str(c) for c in yaml.safe_load(urllib.request.urlopen(URL).read())["PostProcess"]["character_dict"]]
    assert all(c and "\n" not in c for c in chars)
    (out / "ppocrv6_dict.txt").write_bytes("\n".join(chars).encode("utf-8"))
    st, ts = table("STCharacters.txt"), table("TSCharacters.txt")
    simplified = {s for s, t in st.items() if s not in t}
    traditional = {t for t, s in ts.items() if t not in s and t not in st}
    jp = table("JPVariants.txt")
    japanese = {j for old, new in jp.items() for j in new if j != old and j not in st and j not in ts and j not in simplified}
    known = set(chars)
    lines = ["".join(sorted(s & known)) for s in (simplified, traditional - simplified, japanese - traditional)]
    (out / "variants.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(len(chars), "characters;", [len(v) for v in lines], "simplified / traditional / Japanese only")


if __name__ == "__main__":
    main(sys.argv[1])
