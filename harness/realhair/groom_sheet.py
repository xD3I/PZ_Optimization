"""groom_sheet.py out.png prefix gender ... : the traced strands on the vanilla head, as shaded lines"""
import sys, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
import moderngl
from PIL import Image
import xfile, viewer, groomio
G = "/games/steamapps/common/ProjectZomboid/projectzomboid/media/"; S = G + "models_X/Skinned/"
FSL = """#version 330
in vec3 N; in vec2 uv; in vec3 P; in vec4 aux; out vec4 o; uniform vec3 tint; uniform vec3 view; uniform vec3 L0;
void main(){ vec3 T=normalize(N); vec3 L=normalize(L0); float d=sqrt(max(0.,1.-pow(dot(T,L),2.))); vec3 H=normalize(L+view);
 float s=pow(sqrt(max(0.,1.-pow(dot(T,H),2.))),60.); vec3 pn=normalize(aux.xyz); float w=0.5+0.5*dot(pn,L);
 o=vec4(tint*(0.35+0.75*d*w)*mix(0.45,1.1,uv.x)*(0.8+0.4*aux.w)+s*0.25*w,1.); }"""


def main():
    out = sys.argv[1]; v = viewer.Viewer(340, 340, 3); rows = []; labels = []
    sk = {g: (xfile.read(S + b), Image.open(G + "textures/Body/" + t)) for g, b, t in (("m", "MaleBody.x", "MaleBody01.png"), ("f", "FemaleBody.x", "FemaleBody01.png"))}
    for pre, g in zip(sys.argv[2::2], sys.argv[3::2]):
        d = groomio.load(pre); p = d["p"]; n, k, _ = p.shape; b, tx = sk[g]
        t = np.gradient(p, axis=1); t /= np.maximum(np.linalg.norm(t, axis=2, keepdims=True), 1e-9)
        idx = np.arange(n * k).reshape(n, k); seg = np.stack([idx[:, :-1], idx[:, 1:]], -1).reshape(-1, 2)
        aux = np.dstack([d["pn"], np.repeat(np.random.default_rng(1).random((n, 1, 1)), k, 1)]).reshape(-1, 4)
        u = np.zeros((n, k, 2)); u[..., 0] = np.linspace(0, 1, k)
        r = []
        for yaw, pitch in ((-20, 10), (-60, 20), (90, 10), (160, 25)):
            M, vd = viewer.ortho_view(yaw, pitch, (0, 0.87, 0.03), 0.17)
            v.begin(); v.draw(M, b["positions"], b["normals"], b["uvs"], b["tris"], tx)
            pr = v.prog(viewer.VS, FSL)
            data = np.hstack([p.reshape(-1, 3), t.reshape(-1, 3), u.reshape(-1, 2), aux]).astype("f4")
            vb = v.ctx.buffer(data.tobytes()); ib = v.ctx.buffer(seg.astype("i4").tobytes())
            va = v.ctx.vertex_array(pr, [(vb, "3f 3f 2f 4f", "in_pos", "in_nor", "in_uv", "in_aux")], ib)
            pr["MVP"].value = tuple(M.T.ravel()); pr["tint"].value = (0.42, 0.27, 0.16); pr["view"].value = tuple(vd); pr["L0"].value = (0.4, 0.8, -0.6)
            va.render(moderngl.LINES); r.append(v.image())
        rows.append(r); labels.append(os.path.basename(pre))
    viewer.sheet(rows, out, labels)
main()
