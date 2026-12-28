#!/usr/bin/env python3
"""Where rain falls in a held picture: the pixels that change from one captured frame to the next (fine detail only), by tile.

    map.py <run> <out.png>     prints the share of changed pixels in the middle and the four corners (15 % x 20 % of the screen)
"""
import os, sys
import numpy as np
from PIL import Image, ImageFilter
sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "ppl"))
import capture

frames, stamps = capture.load(sys.argv[1], True)
def fine(f):
    im = Image.fromarray(capture.lum(f.astype(np.float32)).clip(0, 255).astype(np.uint8))
    return np.asarray(im, np.float32) - np.asarray(im.filter(ImageFilter.BoxBlur(6)), np.float32)
n, h, w = frames.shape[:3]
act = np.zeros((h, w), np.float32); last = fine(frames[0]); k = 0
for i in range(1, n):
    now = fine(frames[i]); act += np.abs(now - last) > 3.0; last = now; k += 1
act /= k
T = 40
t = act[:h // T * T, :w // T * T].reshape(h // T, T, w // T, T).mean((1, 3)) * 100
ch, cw = int(h * .20), int(w * .15)
reg = {"middle": act[int(h*.35):int(h*.65), int(w*.3):int(w*.47)], "top left": act[:ch, int(w*.03):cw], "top right": act[:ch, -cw:-int(w*.04)],
       "bottom left": act[-ch:, :cw], "bottom right": act[int(h*.8):int(h*.97), -cw:-int(w*.0) or None],
       "top middle": act[:ch, int(w*.4):int(w*.6)], "bottom middle": act[-ch:-int(h*.06), int(w*.42):int(w*.58)], "left middle": act[int(h*.4):int(h*.6), int(w*.02):cw], "right middle": act[int(h*.4):int(h*.6), -cw:]}
print(f"{n} frames {w}x{h}: " + ", ".join(f"{a} {b.mean()*100:.3f} %" for a, b in reg.items()))
top = np.percentile(t, 98) + 1e-6
hm = Image.fromarray((np.clip(t / top, 0, 1) * 255).astype(np.uint8)).resize((w // 2, h // 2), Image.NEAREST)
pic = Image.fromarray(np.clip(frames[n // 2].astype(np.float32) * 1.8, 0, 255).astype(np.uint8)).resize((w // 2, h // 2))
out = Image.new("RGB", (w // 2, h // 2 * 2 + 6), "white"); out.paste(pic, (0, 0)); out.paste(hm.convert("RGB"), (0, h // 2 + 6)); out.save(sys.argv[2])
