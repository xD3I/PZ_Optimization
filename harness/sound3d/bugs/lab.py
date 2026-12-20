import sys,importlib.util,ctypes as C,math
import numpy as np
sys.argv=[sys.argv[0]]+sys.argv[1:]
import os;H=os.path.join(os.path.dirname(os.path.abspath(__file__)),'..','banks.py')
sp=importlib.util.spec_from_file_location('banks',H);B=importlib.util.module_from_spec(sp);sp.loader.exec_module(B)
st,core,P,ck,path,lst=B.st,B.core,B.P,B.ck,B.path,B.lst
s,c,v,bk=B.open_banks(output=4)
class V(C.Structure): _fields_=[(k,C.c_float) for k in "xyz"]
class A3(C.Structure): _fields_=[("p",V),("v",V),("f",V),("u",V)]
def listener(x=0,y=0,z=0):
    l=A3();l.p=V(x,y,z*3);l.f=V(-.70710677,-.70710677,0);l.u=V(0,0,1);st.FMOD_Studio_System_SetListenerAttributes(s,0,C.byref(l),None)
listener()
evs={}
for b in bk[1:]:
    for e in lst(st.FMOD_Studio_Bank_GetEventCount,st.FMOD_Studio_Bank_GetEventList,b): evs[path(st.FMOD_Studio_EventDescription_GetPath,e)]=e
class M(C.Structure): _fields_=[("n",C.c_int),("peak",C.c_float*32),("rms",C.c_float*32),("ch",C.c_short)]
master=P();core.FMOD_System_GetMasterChannelGroup(c,C.byref(master))
d=P();core.FMOD_ChannelGroup_GetDSP(master,-1,C.byref(d));core.FMOD_DSP_SetMeteringEnabled(d,0,1)
def G(name,val): return st.FMOD_Studio_System_SetParameterByName(s,name.encode(),C.c_float(val),1)
def pos(i,x,y,z,raw=False):
    a=A3();a.p=V(x,y,z if raw else z*3);a.f=V(0,1,0);a.u=V(0,0,1);st.FMOD_Studio_EventInstance_Set3DAttributes(i,C.byref(a))
def setp(i,n,val): return st.FMOD_Studio_EventInstance_SetParameterByName(i,n.encode(),C.c_float(val),1)
def upd(n=1):
    for _ in range(n): ck(st.FMOD_Studio_System_Update(s))
def state(i):
    x=C.c_int(-1);st.FMOD_Studio_EventInstance_GetPlaybackState(i,C.byref(x));return ['PLAYING','SUSTAINING','STOPPED','STARTING','STOPPING'][x.value] if x.value>=0 else '?'
def new(ev): 
    i=P();ck(st.FMOD_Studio_EventDescription_CreateInstance(evs['event:/'+ev],C.byref(i)),ev);return i
def start(i):
    ck(st.FMOD_Studio_EventInstance_Start(i));ck(st.FMOD_Studio_System_FlushCommands(s));ck(st.FMOD_Studio_System_FlushSampleLoading(s))
def stop(i):
    st.FMOD_Studio_EventInstance_Stop(i,1);st.FMOD_Studio_EventInstance_Release(i);upd(15)
def meter(secs):
    n=max(1,int(secs*32000/1024));acc=np.zeros(6)
    for _ in range(n):
        upd();m=M();core.FMOD_DSP_GetMeteringInfo(d,None,C.byref(m));acc+=np.square(np.array(m.rms[:6]))
    return np.sqrt(acc/n)
db=lambda x:20*math.log10(max(x,1e-7))
def play(ev,x=0,y=0,z=0,secs=3,raw=False,pre=0.5,**pr):
    i=new(ev);pos(i,x,y,z,raw);rs={k:setp(i,k,val) for k,val in pr.items()}
    start(i);upd(int(pre*32)) ;r=meter(secs);stt=state(i);stop(i)
    bad={k:a for k,a in rs.items() if a}
    return r,stt,bad
def show(lbl,r): print(f"{lbl:60} total {db(float(np.sqrt((r[0]**2).sum()))):6.1f} dB  FL FR C LFE SL SR",' '.join(f'{db(a):6.1f}' for a in r[0]),r[1],r[2] or '')
