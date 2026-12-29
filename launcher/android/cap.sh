#!/usr/bin/env bash
# The sizes and constants of the C structures native-image asks for (its "CAP cache"), answered for Android arm64: the builder writes small C
# programs, the NDK compiles them, an ARM emulator runs them. The launcher ships the answers, so a player's PC needs neither.
#   cap.sh <the NDK's bin folder> <work folder>     QEMU=<qemu-aarch64-static>, GRAALVM_HOME = Oracle GraalVM 25.0.3
set -euo pipefail
B=$1; w=$2; QEMU=${QEMU:-$(command -v qemu-aarch64-static || command -v qemu-aarch64)}
mkdir -p "$w"/capwork/{bin,cls,lib}; rm -rf "$w/cap"
cat > "$w/capwork/bin/clang" <<W
#!/usr/bin/env bash
out=""; prev=""; for a in "\$@"; do [[ \$prev == -o ]] && out=\$a; prev=\$a; done
if [[ -n \$out && "\$*" == *Directives* ]]; then
  "$B/aarch64-linux-android30-clang" -static "\$@" || exit \$?
  mv "\$out" "\$out.arm"; printf '#!/bin/sh\nexec %s %s "\$@"\n' "$QEMU" "\$out.arm" > "\$out"; chmod +x "\$out"
else exec "$B/aarch64-linux-android30-clang" "\$@"; fi
W
chmod +x "$w/capwork/bin/clang"
echo 'public class T { public static void main(String[] a) { System.out.println("ok"); } }' > "$w/capwork/T.java"
"$GRAALVM_HOME/bin/javac" -d "$w/capwork/cls" "$w/capwork/T.java"
"$GRAALVM_HOME/bin/native-image" -J-Xmx4g '-J-Dsvm.platform=org.graalvm.nativeimage.Platform$ANDROID_AARCH64' -J-Djdk.internal.foreign.CABI=LINUX_AARCH_64 --libc=bionic -H:+UnlockExperimentalVMOptions --native-compiler-path="$w/capwork/bin/clang" -H:-CheckToolchain \
  -H:-UseContainerSupport -H:-UseCAPCache -H:+NewCAPCache -H:CAPCacheDir="$w/cap" -H:+ExitAfterCAPCache -H:TempDirectory="$w/capwork" --no-fallback -cp "$w/capwork/cls" -o "$w/capwork/t" T
ls -la "$w/cap"
