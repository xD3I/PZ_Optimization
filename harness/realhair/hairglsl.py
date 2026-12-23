"""the hair shading of pzopt.RealHair for the offline viewer: its functions are read from RealHair.java, the lighting around them is the game's basicEffect.frag"""
import json, os, re
VS = """#version 330
in vec3 in_pos; in vec3 in_nor; in vec2 in_uv; uniform mat4 MVP; out vec3 N; out vec2 uv; out vec3 P;
void main(){ gl_Position = MVP * vec4(in_pos,1); N=in_nor; uv=in_uv; P=in_pos; }"""
JAVA = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../src/pzopt/pzopt/RealHair.java")).read()
BODY = re.search(r'FRAG_FUNCS = """\n(.*?)"""', JAVA, re.S).group(1)
for kv in filter(None, os.environ.get("SUB", "").split(",")):  # SUB=NAME=value,... : a placeholder of an experiment
    BODY = BODY.replace(*kv.split("="))
for a, b in json.loads(os.environ.get("SUBJ", "[]")):  # the same with any text
    assert a in BODY, a
    BODY = BODY.replace(a, b)
FS = """#version 330
in vec3 N; in vec2 uv; in vec3 P; out vec4 o; uniform sampler2D tex; uniform vec3 tint; uniform vec3 view;
uniform vec3 L0; uniform vec3 C0; uniform vec3 L1; uniform vec3 C1; uniform vec3 amb;
""" + BODY + """
void main(){ vec3 n=normalize(N); vec4 t=texture(tex,uv); pzHairSurface(t,n,uv,P,P,view,1.0,tex); if(t.w<0.2) discard;
 vec3 l0=normalize(L0), l1=normalize(L1), lit=min(C0*max(dot(n,l0),0.0)+C1*max(dot(n,l1),0.0)+amb, vec3(1.0));
 vec3 c=pzHairColour(t.xyz*tint*lit, tint, t.x, lit, n, view, l0,C0, l1,C1, vec3(0),vec3(0), vec3(0),vec3(0), vec3(0),vec3(0));
 o=vec4(c,t.w); }"""
