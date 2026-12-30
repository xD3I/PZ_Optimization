/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ /* The inner loop of a plain pause (see Worker.java, "the plain pause") in C: no marking, every survivor becomes old at once, compressed references.
 * Called by a worker without a transition, no libc, no calls back. What is rare goes to a list ("slow") that Java works off: large and pinned
 * objects, identity hash codes, java.lang.ref, no room in the hole or chunk. Java checks these constants against its own layout before the first use. */
#include <stdint.h>
#ifdef __AVX2__
#include <immintrin.h>
#endif
typedef uint8_t u8; typedef uint16_t u16; typedef uint32_t u32; typedef uint64_t u64; typedef int32_t i32; typedef int64_t i64;
#ifndef CARD
#define CARD 512
#endif
#define CHUNK (512*1024ull)
#define CARDS (CHUNK/CARD)
#define TABLE 0x40ull                      /* card table in the chunk */
#define FIRST (TABLE+CARDS)                /* first object table */
#define OBJECTS (FIRST+CARDS+CHUNK/64)     /* after the mark bits */
#define SLICE 1024
#define HOLE_MAX 2048
#define MARGIN 4096
#define LIKELY(x) __builtin_expect(!!(x),1)
#define UNLIKELY(x) __builtin_expect(!!(x),0)
#define IN static inline __attribute__((always_inline))
/* places of fields in DynamicHub: they differ from image to image (a field nobody uses is left out), so Java tells them for each pause.
 * -DLAYOUT=.. -DTYPE=.. -DMAP=..: fixed ones */
#ifndef LAYOUT
#define LAYOUT c->offLayout
#define TYPE c->offType
#define MAP c->offMap
#define PLACES -1,-1,-1
#else
#define PLACES LAYOUT,TYPE,MAP
#endif
#ifndef VCARD
#define VCARD 3
#endif
#ifndef AHEAD
#define AHEAD 6
#endif

static const i64 constants[16]={CARD,CHUNK,TABLE,FIRST,OBJECTS,SLICE,HOLE_MAX,MARGIN,PLACES};
i64 fg_constant(i64 i){ return constants[i&15]; }

struct ctx {
  u64 heap, young, forward;                /* 0 8 16 */
  u64 holeTop, holeEnd, top, end;          /* 24 32 40 48 */
  u64 holes;                               /* 56: holes may be used */
  u64 stack, stackSize, stackCap;          /* 64 72 80 */
  u64 slow, slowCount;                     /* 88 96 */
  u64 copied, idle, shareAbove;            /* 104 112 120: bytes copied; address of the number of idle workers (16 bits) */
  u64 resSlot, resEnd;                     /* 128 136: the rest of an array */
  u64 maps;                                /* 144 */
  u64 offLayout, offType, offMap, offHash; /* 152 160 168 176 */
  u64 chunk, limit, kept;                  /* 184 192 200: the chunk whose cards are walked */
  u64 runs, run, runCount, obj;            /* 208 216 224 232: its dirty ranges: start, end */
  u64 walked, stop;                        /* 240 248 */
  i64 mask; u64 dst, flags, at;            /* 256 264 272 280: references wait in a ring of mask+1 (-1: none) for their fetched object; bytes ahead of
                                              the copies to fetch; 1: fetch what a card points to, 2: all lines of a card */
  u64 ring;                                /* 288 */
};
enum { DONE=0, SLOW=1, SHARE=2, GROW=3 };

#define R8(a) (*(volatile u8*)(a))
#define L32(a) (*(u32*)(a))
#define L64(a) (*(u64*)(a))

IN void push(struct ctx*c,u64 t){ ((u64*)c->stack)[c->stackSize++]=t; }
IN void slow(struct ctx*c,u64 e){ ((u64*)c->slow)[c->slowCount++]=e; }
IN u64 hubOf(struct ctx*c,u32 h){ return c->heap+((u64)(h>>5)<<3); }

#ifdef COLD
#if defined(__clang__) && defined(__x86_64__)
#define RARE __attribute__((noinline,preserve_most))
#else
#define RARE __attribute__((noinline))
#endif
static RARE void firstRest(signed char*t,u64 si,u64 ei){
  u64 i=si+1, lin=si+63; int e=1; if(lin>ei) lin=ei;
  for(;i<=lin;i++) t[i]=(signed char)e++;
  for(int x=6;i<=ei;x++) for(int n=0;n<(1<<x)&&i<=ei;n++) t[i++]=(signed char)(58+x);
}
#endif
/* FirstObjectTable.setTableForObject */
IN void first(u64 m,u64 size){
  u64 chunk=m&~(CHUNK-1), s=m-chunk-OBJECTS, si=s/CARD, ei=(s+size-1)/CARD; i64 at0=(s%CARD)==0;
  if(LIKELY(si==ei && !at0)) return;
  signed char*t=(signed char*)(chunk+FIRST);
  if(at0) t[si]=0; else { si++; t[si]=(signed char)-(i64)((si*CARD-s)>>3); }
#ifdef COLD   /* what is rare in functions of its own that save the registers: the loop itself then keeps its values in registers */
  if(LIKELY(si==ei)) return;
  firstRest(t,si,ei); return;
#endif
  u64 i=si+1, lin=si+63; int e=1; if(lin>ei) lin=ei;
  for(;i<=lin;i++) t[i]=(signed char)e++;
  for(int x=6;i<=ei;x++) for(int n=0;n<(1<<x)&&i<=ei;n++) t[i++]=(signed char)(58+x);
}
IN u64 firstObject(u64 chunk,u64 i){
  signed char*t=(signed char*)(chunk+FIRST); int e=t[i];
  while(e>63){ i-=1ull<<(e-58); e=t[i]; }
  if(e>0){ i-=(u64)e; e=t[i]; }
  return chunk+OBJECTS+i*CARD-((u64)(-e)<<3);
}

/* a reference to a new object: 0, or 1 when there was no room for the copy (the slot is in the slow list then) */
IN int claim(struct ctx*c,u32*slot,u32 r){
  u64 p=c->heap+((u64)r<<3), w=__atomic_load_n((u64*)p,__ATOMIC_RELAXED);
  if(UNLIKELY(w&31)){
    if(LIKELY((w&6)==4)) *slot=(u32)(w>>32); else slow(c,(u64)slot);
    return 0;
  }
  u64 hub=hubOf(c,(u32)w); i32 enc=(i32)L32(hub+LAYOUT); u64 size, m;
  if(enc<0) size=((((u32)enc>>8)&0xfff)+((w>>32)<<(enc&0xff))+7)&~7ull; else size=(u32)enc;
  int hole=c->holes && size<=HOLE_MAX;
  if(hole){ m=c->holeTop; if(UNLIKELY(m+size>c->holeEnd)){ slow(c,(u64)slot); return 1; } c->holeTop=m+size; }
  else { m=c->top; if(UNLIKELY(m+size>c->end)){ slow(c,(u64)slot); return 1; } c->top=m+size; }
  L64(m)=w|2;
  u64 at=8;
#ifdef VEC   /* 32 bytes at a time */
  for(;at+32<=size;at+=32) _mm256_storeu_si256((__m256i*)(m+at),_mm256_loadu_si256((__m256i*)(p+at)));
#endif
  for(;at+16<=size;at+=16){ u64 a=L64(p+at),b=L64(p+at+8); L64(m+at)=a; L64(m+at+8)=b; __asm__ volatile("":::"memory"); }
  if(at<size) L64(m+at)=L64(p+at);
  u64 f=((m-c->heap)>>3)<<32|c->forward;
  if(c->dst) __builtin_prefetch((void*)(m+c->dst),1);   /* the claim below waits until all earlier writes are done */
#ifdef NOLOCK   /* measurement only, one worker: what the claim costs */
  if(0){
#else
  if(UNLIKELY(!__atomic_compare_exchange_n((u64*)p,&w,f,0,__ATOMIC_ACQ_REL,__ATOMIC_RELAXED))){
#endif
    if(hole) c->holeTop=m; else c->top=m;
    *slot=(u32)(w>>32); return 0;
  }
#ifdef NOLOCK
  L64(p)=f;
#endif
  *slot=(u32)(f>>32);
  first(m,size); c->copied+=size;
  u8 type=*(u8*)(hub+TYPE);
  if(type==5 || (type==0 && L32(c->maps+(i64)(i32)L32(hub+MAP))==0)) return 0;
  push(c,m); return 0;
}

IN int visit(struct ctx*c,u32*slot,u32 r){
  if(LIKELY(c->mask<0)) return claim(c,slot,r);
  __builtin_prefetch((void*)(c->heap+((u64)r<<3)),1);
  u64 i=c->at++&(u64)c->mask; u64*q=(u64*)c->ring; u32*o=(u32*)q[i]; q[i]=(u64)slot;
  return o ? claim(c,o,*o) : 0;
}
/* what waits in the ring: worked off by fg_run before it says DONE */
IN int flush(struct ctx*c){
  int full=0; for(i64 k=0;k<=c->mask;k++){ u64 i=c->at++&(u64)c->mask; u64*q=(u64*)c->ring; u32*o=(u32*)q[i]; if(o){ q[i]=0; full|=claim(c,o,*o); } } return full;
}

IN void array(struct ctx*c,u32*s,u32*e){
  u32 y=(u32)c->young;
  for(;s<e;s++){ u32 r=*s;
#ifdef PRE   /* headers of what comes in the array: the claim (a locked instruction) lets no two misses overlap by themselves */
    if(s+PRE<e && s[PRE]>=y) __builtin_prefetch((void*)(c->heap+((u64)s[PRE]<<3)));
#endif
    if(LIKELY(r<y)) continue;
    if(UNLIKELY(visit(c,s,r))){ c->resSlot=(u64)(s+1); c->resEnd=(u64)e; c->stop=1; return; } }
}
IN void slice(struct ctx*c,u64 a,u64 n){
  u64 len=L32(a+4), from=n*SLICE, count=len-from; i32 enc=(i32)L32(hubOf(c,L32(a))+LAYOUT);
  if(count>SLICE){ count=SLICE; push(c,(n+1)<<40|((a-c->heap)>>3<<1)|1); }
  u32*s=(u32*)(a+(((u32)enc>>8)&0xfff))+from; array(c,s,s+count);
}
IN void object(struct ctx*c,u64 o,u64 hub){
  u8 type=*(u8*)(hub+TYPE);
  if(LIKELY(type==0)){
    i32*m=(i32*)(c->maps+(i64)(i32)L32(hub+MAP)); i32 n=*m++; u32 y=(u32)c->young;
    for(;n>0;n--,m+=2){ u32*s=(u32*)(o+(i64)m[0]),*e=s+(u32)m[1];
      do{ u32 r=*s; if(UNLIKELY(r>=y) && UNLIKELY(visit(c,s,r))) c->stop=1; }while(++s<e); }
  } else if(type==6) slice(c,o,0);
  else if(type!=5) slow(c,o|1);
}
IN u64 sizeOf(struct ctx*c,u64 o,u64 hub){
  u32 h=L32(o); i32 enc=(i32)L32(hub+LAYOUT); int hash=(h&24)==16;
  if(enc<0){ u64 n=(((u32)enc>>8)&0xfff)+((u64)L32(o+4)<<(enc&0xff)); if(UNLIKELY(hash)) n=((n+3)&~3ull)+4; return (n+7)&~7ull; }
  u64 n=(u32)enc; if(UNLIKELY(hash)){ u64 a=(u64)*(u16*)(hub+c->offHash)+4; if(n<a) n=(a+7)&~7ull; }
  return n;
}

/* until the stack is empty */
int fg_run(struct ctx*g){
  struct ctx l=*g,*c=&l; int n=0,r=DONE; l.stop=0;
  if(l.resSlot!=l.resEnd){ u64 s=l.resSlot,e=l.resEnd; l.resSlot=l.resEnd=0; array(c,(u32*)s,(u32*)e); }
  for(;;){
    if(UNLIKELY(l.stop|(l.slowCount>=256))){ r=SLOW; break; }
    if(l.stackSize==0){ if(l.mask>=0){ if(flush(c)) l.stop=1; if(l.stackSize) continue; } r=l.slowCount?SLOW:DONE; break; }
    if(UNLIKELY(l.stackSize+MARGIN>l.stackCap)){ r=GROW; break; }
    if((++n&15)==0 && l.stackSize>l.shareAbove && *(volatile u16*)l.idle){ r=SHARE; break; }
    u64 t=((u64*)l.stack)[--l.stackSize];
    if(UNLIKELY(t&1)) slice(c,l.heap+((t&((1ull<<40)-1))>>1<<3),t>>40); else object(c,t,hubOf(c,L32(t)));
  }
  *g=l; return r;
}

/* the dirty cards of a chunk of old objects; run==runCount and obj==0: a new chunk */
int fg_cards(struct ctx*g){
  struct ctx l=*g,*c=&l; u64*R=(u64*)l.runs; int ret=DONE; l.stop=0;
  if(l.resSlot!=l.resEnd){ u64 s=l.resSlot,e=l.resEnd; l.resSlot=l.resEnd=0; array(c,(u32*)s,(u32*)e); if(l.stop){ *g=l; return SLOW; } }
  if(l.run==~0ull){
    u64 base=l.chunk+OBJECTS, cards=(l.limit-base+CARD-1)/CARD, i=0, k=0; volatile u8*t=(volatile u8*)(l.chunk+TABLE);
    while(i<cards){
      if((i&7)==0){ u64 w=~*(volatile u64*)(t+i)&0x0101010101010101ull; if(w==0){ i+=8; continue; } i+=(u64)__builtin_ctzll(w)>>3; if(i>=cards) break; }
      u8 d=t[i]; if(d&5){ i++; continue; }
      u64 from=i;
      do{ if(!(i==cards-1 && l.kept)) t[i]=d|1; i++; if(i>=cards) break; d=t[i]; }while(!(d&5));
      u64 s=base+from*CARD,e=base+i*CARD; if(e>l.limit) e=l.limit; l.walked+=(i-from)*CARD;
      R[k*2]=s; R[k*2+1]=e; if(k<AHEAD){ u64 f=firstObject(l.chunk,from); __builtin_prefetch((void*)f); __builtin_prefetch((void*)s); __builtin_prefetch((void*)(s+64)); } k++;
    }
    l.run=0; l.runCount=k; l.obj=0;
  }
  while(l.run<l.runCount){
    u64 s=R[l.run*2],e=R[l.run*2+1],o=l.obj;
    if(o==0){
      if(l.run+AHEAD<l.runCount){ u64 a=R[(l.run+AHEAD)*2],f=firstObject(l.chunk,(a-l.chunk-OBJECTS)/CARD); __builtin_prefetch((void*)f); __builtin_prefetch((void*)a); __builtin_prefetch((void*)(a+64)); __builtin_prefetch((void*)(a+128)); if(l.flags&2) for(u64 q=192;q<CARD+64;q+=64) __builtin_prefetch((void*)(a+q)); }
#ifdef __AVX2__
      if((l.flags&1) && l.run+VCARD<l.runCount){ u64 a=R[(l.run+VCARD)*2]; if(a+CARD<=l.limit){ __m256i y=_mm256_set1_epi32((int)l.young), lim=_mm256_set1_epi32(0x1ffffff);   /* what the first card of a later range points to: any 32 bits that would be a reference to a new object */
        for(int q=0;q<CARD;q+=32){ __m256i v=_mm256_sub_epi32(_mm256_loadu_si256((__m256i*)(a+q)),y); u32 b=(u32)_mm256_movemask_ps(_mm256_castsi256_ps(_mm256_cmpeq_epi32(_mm256_min_epu32(v,lim),v)));
          while(b){ int x=__builtin_ctz(b); b&=b-1; __builtin_prefetch((void*)(l.heap+((u64)L32(a+q+4*x)<<3)),1); } } } }
#endif
      o=firstObject(l.chunk,(s-l.chunk-OBJECTS)/CARD); if(o<s) o+=sizeOf(c,o,hubOf(c,L32(o)));
    }
    while(o<e){
      u64 hub=hubOf(c,L32(o)), z=sizeOf(c,o,hub); object(c,o,hub); o+=z;
      if(UNLIKELY(l.stop|(l.slowCount>=256)|(l.stackSize+MARGIN>l.stackCap))){ l.obj=o; ret=l.stackSize+MARGIN>l.stackCap?GROW:SLOW; *g=l; return ret; }
    }
    l.obj=0; l.run++;
  }
  *g=l; return l.slowCount?SLOW:DONE;
}
