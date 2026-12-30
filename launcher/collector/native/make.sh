#!/bin/bash
# make.sh <card size> <out dir> [cc]: libfgpause.a for the image (Linux x86-64-v3). FGC_TARGET=arm64-apple-macos13 | x86_64-pc-windows-msvc:
# for the other systems, with clang (compiled only, never linked into an image or run there); FGC_DEF: more definitions (-DVEC, -DCOLD)
cd "$(dirname "$0")"; mkdir -p $2; C=${3:-clang}; V=-fno-vectorize M=-march=x86-64-v3 T=; [[ $C == clang* ]] || V=-fno-tree-loop-vectorize
[[ $FGC_TARGET ]] && T=--target=$FGC_TARGET; [[ $FGC_TARGET == arm64* ]] && M=; P=-fPIC; [[ $FGC_TARGET == *windows* ]] && P=
$C $T -O3 $M $P -ffreestanding -fno-builtin -fno-stack-protector -fomit-frame-pointer -fno-strict-aliasing $V -Wall -DCARD=$1 ${FGC_DEF} -c fgpause.c -o $2/fgpause.o || exit 1
case $FGC_TARGET in *windows*) llvm-lib /out:$2/fgpause.lib $2/fgpause.o;; *apple*) llvm-ar --format=darwin rcs $2/libfgpause.a $2/fgpause.o;; *) ar rcs $2/libfgpause.a $2/fgpause.o;; esac
llvm-objdump -dr --no-show-raw-insn $2/fgpause.o > $2/fgpause.s; wc -l $2/fgpause.s; llvm-nm -u $2/fgpause.o
