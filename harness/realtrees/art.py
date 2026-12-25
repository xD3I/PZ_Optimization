#!/usr/bin/env python3
"""The packed pictures side by side (bark, spray, spray in bloom a species). usage: art.py OUTDIR sheet.png"""
import os, sys
import numpy as np
from PIL import Image
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import compare as C
M, V, I, A = C.read(sys.argv[1]); n, h, w, _ = A[0].shape; cols = 14; s = Image.new("RGB", (cols * 170, (n + cols - 1) // cols * 170), (90, 110, 160))
for i in range(n): im = Image.fromarray(A[0][i][::-1].copy(), "RGBA").resize((168, 168)); s.paste(im, (i % cols * 170, i // cols * 170), im)
s.save(sys.argv[2])
