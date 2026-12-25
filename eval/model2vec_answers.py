#!/usr/bin/env python3
"""The Model2Vec candidate: nearest bank phrase by cosine. Reads commands (one per line, as `eval dump` prints them) and
writes `command <tab> label <tab> score <tab> margin` for `eval commands --clf`.

  model2vec_answers.py COMMANDS OUT [minishlab/potion-base-8M]
"""
import pathlib
import sys

import numpy as np
from model2vec import StaticModel

here = pathlib.Path(__file__).resolve().parent
model = StaticModel.from_pretrained(sys.argv[3] if len(sys.argv) > 3 else "minishlab/potion-base-8M")
bank = [l.split("\t") for l in (here / "commands" / "bank.tsv").read_text().splitlines()[1:]]
commands = pathlib.Path(sys.argv[1]).read_text().splitlines()


def unit(v):
    return v / (np.linalg.norm(v, axis=1, keepdims=True) + 1e-9)


b, q = unit(model.encode([t for _, t in bank])), unit(model.encode([c.lower() for c in commands]))
out = ["command\tlabel\tscore\tmargin"]
for command, sims in zip(commands, q @ b.T):
    best = {}
    for (label, _), s in zip(bank, sims):
        best[label] = max(best.get(label, -1.0), float(s))
    ranked = sorted(best.items(), key=lambda kv: -kv[1])
    out.append(f"{command}\t{ranked[0][0]}\t{ranked[0][1]:.4f}\t{ranked[0][1] - ranked[1][1]:.4f}")
pathlib.Path(sys.argv[2]).write_text("\n".join(out) + "\n")
