#!/usr/bin/env bash
# Everything arm64 the launcher needs to make an image for an Android phone, built from source into launcher/resources/native/android.
# Not part of the launcher's own build: run it after a new GraalVM (Native.kt, FRAME_FOR), LWJGL or NDK, and commit what comes out.
#   launcher/android/build.sh            the libraries
#   launcher/android/build.sh cap        and the answers about C structures (needs GRAALVM_HOME = Oracle GraalVM 25.0.3 and qemu-aarch64-static)
# Needs git, make, curl, a JDK 25 with lib/src.zip (GRAALVM_HOME or JAVA_HOME). Downloads into ~/.cache/pzopt-launcher-build/android (the NDK is 720 MB).
# build/launcher/android/pzopt-launcher-android-sources.tar.gz: the sources of the GPL parts, to be published with every release that carries them.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); root=$(cd "$here/../.." && pwd)
c="$HOME/.cache/pzopt-launcher-build/android"; w="$root/build/launcher/android"; to="$here/../resources/native/android"
JDK=${GRAALVM_HOME:-${JAVA_HOME:?a JDK 25 with lib/src.zip}}
API=30
mkdir -p "$c"

get() { # <name> <repository> <commit> <folder ...>: only these folders of that commit
  local n=$1 r=$2 h=$3; shift 3
  [[ -f $c/$n/.done-$h ]] && return
  rm -rf "${c:?}/$n"; git init -q "$c/$n"; git -C "$c/$n" config core.sparseCheckoutCone false
  git -C "$c/$n" sparse-checkout set --no-cone "$@"
  git -C "$c/$n" fetch -q --depth 1 --filter=blob:none "$r" "$h"
  git -C "$c/$n" -c advice.detachedHead=false checkout -q FETCH_HEAD
  [[ $(git -C "$c/$n" rev-parse HEAD) == "$h" ]]; touch "$c/$n/.done-$h"
}
file() { # <file> <sha256> <url>
  [[ -f $c/$1 ]] || { curl -fSL --retry 2 -o "$c/$1.part" "$3"; mv "$c/$1.part" "$c/$1"; }
  echo "$2  $c/$1" | sha256sum -c --quiet
}
get jdk https://github.com/openjdk/jdk25u.git 2fce64f0ecc22355298b9ab9c1ba9477a2f1ec86 /LICENSE /ADDITIONAL_LICENSE_INFO /ASSEMBLY_EXCEPTION \
  '/src/java.base/*/native/' '/src/hotspot/share/include/' '/src/hotspot/os/posix/include/' '/src/java.management/share/native/' '/src/jdk.management/*/native/' '/src/jdk.net/linux/native/'
get graal https://github.com/oracle/graal.git dbf49c84828af03fa88021e71d4ebcf37a78356d /substratevm/LICENSE /substratevm/src/com.oracle.svm.native.libchelper/ /substratevm/src/com.oracle.svm.native.jvm.posix/
get lwjgl3 https://github.com/LWJGL/lwjgl3.git b800ccffab14396fc529ddb6c931b7c5c5226763 /LICENSE.md /modules/lwjgl/core/src/main/c/ /modules/lwjgl/core/src/generated/c/ /modules/lwjgl/opengl/src/main/c/ /modules/lwjgl/opengl/src/generated/c/ /modules/lwjgl/stb/src/
file libffi-3.5.2.tar.gz f3a3082a23b37c293a4fcd1053147b371f2ff91fa7ea1b2a52e335676bac82dc https://github.com/libffi/libffi/releases/download/v3.5.2/libffi-3.5.2.tar.gz
file android-ndk-r28c-linux.zip dfb20d396df28ca02a8c708314b814a4d961dc9074f9a161932746f815aa552f https://dl.google.com/android/repository/android-ndk-r28c-linux.zip
[[ -d $c/android-ndk-r28c ]] || { unzip -q "$c/android-ndk-r28c-linux.zip" -d "$c/ndk.part"; mv "$c/ndk.part/android-ndk-r28c" "$c/"; rmdir "$c/ndk.part"; }
B="$c/android-ndk-r28c/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$B/aarch64-linux-android$API-clang"

rm -rf "$w"; mkdir -p "$w"/{obj,static,lib,hdr,src}
MAP="-ffile-prefix-map=$c=src -ffile-prefix-map=$here=src -ffile-prefix-map=$w=src"

# --- Java's own native code (OpenJDK 25.0.3) and GraalVM's support code, as static libraries --------------------------
J="$c/jdk/src"; S="$c/graal/substratevm/src"
# the headers javac makes from the classes with native methods
unzip -q "$JDK/lib/src.zip" 'java.base/*' -d "$w/src"
find "$w/src/java.base" -name '*.java' > "$w/files"
"$JDK/bin/javac" -nowarn -proc:none -Xmaxerrs 5 -h "$w/hdr" -d "$w/cls" --patch-module java.base="$w/src/java.base" "@$w/files" 2> "$w/javac.log" || { tail -20 "$w/javac.log"; exit 1; }
sed 's/@@VERSION_CLASSFILE_MAJOR@@/69/; s/@@VERSION_CLASSFILE_MINOR@@/0/' "$J/java.base/share/native/include/classfile_constants.h.template" > "$w/hdr/classfile_constants.h"
# those of the modules it does not compile only declare what follows in the C file
for h in $(grep -rhoE '#include "(sun_management|com_sun_management|jdk_net|sun_|java_|jdk_)[^"]*"' "$J" --include='*.c' --include='*.h' | cut -d'"' -f2 | sort -u); do [[ -f $w/hdr/$h || -n $(find "$J" -name "$h" -print -quit) ]] || echo '#include <jni.h>' > "$w/hdr/$h"; done
INC="-I$w/hdr"
for d in java.base/{share,unix}/native/include java.base/{share,unix,linux}/native/libjava java.base/{share,unix,linux}/native/libnio java.base/{share,unix,linux}/native/libnio/ch java.base/unix/native/libnio/fs \
  java.base/{share,unix,linux}/native/libnet java.base/share/native/libzip java.base/share/native/libjimage hotspot/share/include hotspot/os/posix/include java.management/share/native/libmanagement jdk.management/share/native/libmanagement_ext; do INC+=" -I$J/$d"; done
cat > "$w/hdr/build.h" <<'H'
#define ARCHPROPNAME "aarch64"
#define ARCH "aarch64"
#define VERSION_STRING "25.0.3"
#define VERSION_SPECIFICATION "25"
H
CF="-O2 -fPIC -std=gnu11 -ffunction-sections -fdata-sections -fno-strict-aliasing -w -D_GNU_SOURCE -D_REENTRANT -D_LARGEFILE64_SOURCE -DLINUX -D__linux__ -DSTATIC_BUILD=1 -D_LITTLE_ENDIAN -D_LP64=1"
CF+=" -Daarch64 -DNDEBUG -DRELEASE=1 -include $w/hdr/build.h $MAP"
lib() { # <name> <more options> <source ...>
  local n=$1 more=$2 s o; shift 2; mkdir -p "$w/obj/$n"
  for s in "$@"; do
    o="$w/obj/$n/$(basename "${s%.*}")"; while [[ -e $o.o ]]; do o+=_; done
    echo "$CC $CF -DLIBRARY_NAME=$n $INC $more -c $s -o $o.o"
  done > "$w/obj/$n.list"
  xargs -P "${JOBS:-4}" -L 1 bash -c '"$@"' _ < "$w/obj/$n.list"
  "$B/llvm-ar" rcsD "$w/static/lib$n.a" $(ls "$w/obj/$n"/*.o | LC_ALL=C sort)
}
sources() { find "$@" -name '*.c' 2>/dev/null | LC_ALL=C sort; }
NET="-include netinet/in.h"
lib java "$NET" $(sources "$J"/java.base/{share,unix,linux}/native/libjava)
lib nio "$NET" $(sources "$J"/java.base/{share,unix,linux}/native/libnio)
lib net "$NET" $(sources "$J"/java.base/{share,unix,linux}/native/libnet)
lib zip "$NET" "$J"/java.base/share/native/libzip/*.c
lib management "" $(sources "$J/java.management")
lib management_ext "" $(sources "$J"/jdk.management/{share,unix,linux})
lib extnet "" $(sources "$J/jdk.net/linux")
lib libchelper "$NET -I$S/com.oracle.svm.native.libchelper/include" "$S"/com.oracle.svm.native.libchelper/src/*.c
"$CC" -O2 -fPIC -c "$here/src/shim.c" -o "$w/obj/libchelper/shim.o"; "$B/llvm-ar" rcsD "$w/static/liblibchelper.a" "$w/obj/libchelper/shim.o"
lib jvm "$NET" "$S"/com.oracle.svm.native.jvm.posix/src/*.c

# --- LWJGL 3.4.1's libraries (the game's Java part is of the same version) with libffi inside --------------------------
mkdir -p "$w/ffi"; tar xzf "$c/libffi-3.5.2.tar.gz" -C "$w/ffi"
( cd "$w/ffi/libffi-3.5.2" && CC="$CC" AR="$B/llvm-ar" RANLIB="$B/llvm-ranlib" CFLAGS="-O2 -fPIC $MAP -ffile-prefix-map=$w/ffi=src" ./configure --host=aarch64-linux-android --disable-shared --enable-static --disable-docs --prefix="$w/ffi/out" > ../log 2>&1 && make -j4 install >> ../log 2>&1 ) || { tail -20 "$w/ffi/log"; exit 1; }
M="$c/lwjgl3/modules/lwjgl"; JI="$JDK/include"
F="-O2 -fPIC -std=gnu11 -DNDEBUG -DLWJGL_LINUX -DLWJGL_arm64 -D_GNU_SOURCE -I$JI -I$JI/linux -I$M/core/src/main/c -I$M/core/src/main/c/linux -I$M/stb/src/main/c -I$M/opengl/src/main/c -I$w/ffi/out/include -Wno-everything $MAP -ffile-prefix-map=$JI=java"
objects() { local n=$1 s; shift; mkdir -p "$w/obj/$n"; for s in "$@"; do [[ $s != */common_tools.c ]] && grep -qE "WindowsLWJGL.h|MacOSLWJGL|WindowsConfig" "$s" || echo "$CC $F -c $s -o $w/obj/$n/$(basename "$s" .c).o"; done | xargs -P "${JOBS:-4}" -L 1 bash -c '"$@"' _; }
objects lwjgl "$M"/core/src/main/c/*.c "$M"/core/src/generated/c/*.c $(ls "$M"/core/src/generated/c/linux/*.c | grep -v liburing)
objects gl "$M"/opengl/src/generated/c/*.c
objects stb "$M"/stb/src/generated/c/*.c
LD="$CC -shared -s -Wl,--no-undefined -Wl,--build-id=none"
$LD -Wl,-soname,liblwjgl.so -o "$w/lib/liblwjgl.so" "$w"/obj/lwjgl/*.o "$w/ffi/out/lib/libffi.a" -llog -ldl
$LD -Wl,-soname,liblwjgl_opengl.so -o "$w/lib/liblwjgl_opengl.so" "$w"/obj/gl/*.o -ldl
$LD -Wl,-soname,liblwjgl_stb.so -o "$w/lib/liblwjgl_stb.so" "$w"/obj/stb/*.o -lm
$LD -O2 -fPIC -w -I"$JI" -I"$JI/linux" -Wl,-soname,libawt.so -o "$w/lib/libawt.so" "$here/src/awt.c"

if [[ ${1:-} == cap ]]; then "$here/cap.sh" "$B" "$w"; rm -rf "$to/cap"; mkdir -p "$to/cap"; cp "$w"/cap/*.cap "$to/cap/"; fi
mkdir -p "$to"; rm -rf "$to/static" "$to/lib" "$to/licenses"; cp -r "$w/static" "$w/lib" "$to/"; mkdir "$to/licenses"
cat "$c/jdk/LICENSE" "$c/jdk/ASSEMBLY_EXCEPTION" > "$to/licenses/openjdk-graalvm.txt"; cp "$c/lwjgl3/LICENSE.md" "$to/licenses/lwjgl.txt"; cp "$w/ffi/libffi-3.5.2/LICENSE" "$to/licenses/libffi.txt"
if grep -rlF "$HOME" "$to"; then echo "a path of this PC is in these files" >&2; exit 1; fi

# --- what has to be published with them ---------------------------------------------------------------------------------
s="$w/pzopt-launcher-android-sources"; mkdir -p "$s"; cp -r "$here" "$s/launcher-android"
(cd "$c" && tar --exclude=.git --exclude='.done-*' -cf - jdk graal) | tar xf - -C "$s"
tar --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner -czf "$s.tar.gz" -C "$w" pzopt-launcher-android-sources
rm -rf "$w"/{src,cls,obj,ffi,files}
ls -la "$to"/static "$to"/lib "$s.tar.gz"
