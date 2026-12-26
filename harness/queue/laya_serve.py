#!/usr/bin/env python3
"""laya_serve.py <weights dir> [port]: the fine-tuned Laya behind POST /order {"state", "questions"} -> {"probabilities"}; runs in laya.sh's container."""
import json, sys, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import laya, torch
torch.set_num_threads(4); A = laya.Agent(sys.argv[1], device='cpu'); LOCK = threading.Lock()
class H(BaseHTTPRequestHandler):
    def out(self, code, o):
        b = json.dumps(o).encode(); self.send_response(code); self.send_header('Content-Type', 'application/json'); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self): self.out(200 if self.path == '/health' else 404, {'status': 'ok'})
    def do_POST(self):
        try:
            q = json.loads(self.rfile.read(min(int(self.headers['Content-Length']), 200000)))
            with LOCK: r = A.predict(q['state'], q['questions'], max_len=2048, head_max_len=720)  # the lengths it was trained with
            self.out(200, {'probabilities': r.get('answers', r)['next']['probabilities']})
        except Exception as e: self.out(400, {'error': str(e)[:300]})
    def log_message(self, *a): pass
ThreadingHTTPServer(('0.0.0.0', int(sys.argv[2]) if len(sys.argv) > 2 else 8080), H).serve_forever()
