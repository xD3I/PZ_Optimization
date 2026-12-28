#!/usr/bin/env bash
# build.sh <Oracle GraalVM 25.0.3> <GraalVM Community source, tag graal-25.0.3>: out/macros/frame-gc/{pzgc.jar,native-image.properties},
# byte for byte what the launcher carries in resources/native/gc. Linux; needs git's checkout only for its two annotation processors.
set -e; cd "$(dirname "$0")"; [[ -x $1/bin/native-image && -d $2/substratevm ]] || { echo "use: build.sh <Oracle GraalVM 25.0.3> <graal source at tag graal-25.0.3>"; exit 2; }
G=$1; S=$2; O=${OUT:-out}; J=$G/bin
X=(); for p in java.base/jdk.internal.misc java.base/jdk.internal.vm.annotation java.base/sun.nio.ch java.base/jdk.internal.event java.management/sun.management jdk.internal.vm.ci/jdk.vm.ci.code jdk.internal.vm.ci/jdk.vm.ci.meta org.graalvm.nativeimage/org.graalvm.nativeimage.impl org.graalvm.word/org.graalvm.word.impl; do X+=(--add-exports $p=ALL-UNNAMED); done
CP=$(ls $G/lib/svm/builder/{svm,native-image-base,pointsto,objectfile}.jar | tr '\n' ':')
if [[ ! -d $O/proc ]]; then mkdir -p $O/proc; $J/javac -nowarn -proc:none -d $O/proc $(find $S/compiler/src/jdk.graal.compiler.processor/src $S/substratevm/src/com.oracle.svm.processor/src -name '*.java') 2>&1 | grep -v '^Note' || true
  mkdir -p $O/proc/META-INF/services; cat $S/substratevm/src/com.oracle.svm.processor/src/META-INF/services/* $S/compiler/src/jdk.graal.compiler.processor/src/META-INF/services/* > $O/proc/META-INF/services/javax.annotation.processing.Processor; fi
for m in $($J/java --list-modules | grep -oE '^(jdk.graal.compiler|org.graalvm.[a-z.]*)' | sort -u); do MODS+=,$m; done
E=$($J/jimage list $G/lib/modules | awk '/^Module: /{m=$2} m=="jdk.graal.compiler" && /\.class$/{p=$1; if (sub(/\/[^\/]*$/,"",p)) {gsub(/\//,".",p); if(!(p in s)){s[p]=1; print "--add-exports jdk.graal.compiler/" p "=ALL-UNNAMED"}}}')
rm -rf $O/classes; mkdir -p $O/classes
$J/javac -nowarn -g -d $O/classes --add-modules ${MODS#,} "${X[@]}" $E -cp "$CP" -processorpath $O/proc -s $O/classes -implicit:none $(find src -name '*.java') 2>&1 | grep -vE '^Note|^warning' || true
[[ -f $O/classes/pzgc/HeapImpl.class ]] && ls $O/classes/pzgc/*OptionDescriptors.class > /dev/null
# the service files (mx makes them from META-INF/providers)
M=$O/classes/META-INF; mkdir -p $M/services; for p in $M/providers/*; do for s in $(cat "$p"); do basename "$p" >> $M/services/$s; done; done; rm -r $M/providers
(cd $O/classes; find . -name '*_OptionDescriptors.class' | sed 's#^\./##;s#/#.#g;s#\.class$##' | sort) > $M/services/jdk.graal.compiler.options.OptionDescriptors
find $O/classes -name '*.java' -delete
$J/jar cf $O/pzgc.jar -C $O/classes . ; ls -la $O/pzgc.jar; wc -l $M/services/*
# what the builder has to open for it: every package the classes import from its modules (an unmodified GraalVM; nothing of it is replaced)
G=$G python3 - > $O/exports.txt <<'P'
import os,re,glob,subprocess
G=os.environ['G']; src=set()
for f in glob.glob('src/**/*.java',recursive=True):
    for l in open(f):
        m=re.match(r'import (?:static )?([a-z_0-9.]+)\.[A-Z]',l)
        if m: src.add(m.group(1))
mods={}
m=None
for l in open('/dev/null'): pass
o=subprocess.run([G+'/bin/jimage','list',G+'/lib/modules'],capture_output=True,text=True).stdout
for l in o.splitlines():
    if l.startswith('Module: '): m=l[8:].strip()
    elif l.strip().endswith('.class') and '/' in l: mods.setdefault(l.strip().rsplit('/',1)[0].replace('/','.'),m)
for j,n in (('svm','org.graalvm.nativeimage.builder'),('native-image-base','org.graalvm.nativeimage.base'),('pointsto','org.graalvm.nativeimage.pointsto'),('objectfile','org.graalvm.nativeimage.objectfile')):
    for l in subprocess.run(['unzip','-Z1',G+'/lib/svm/builder/'+j+'.jar'],capture_output=True,text=True).stdout.splitlines():
        if l.endswith('.class') and '/' in l: mods.setdefault(l.rsplit('/',1)[0].replace('/','.'),n)
# generated code and subclasses need some more than the imports say
for p in 'com.oracle.svm.core.feature jdk.graal.compiler.nodes.graphbuilderconf jdk.graal.compiler.options jdk.graal.compiler.graph jdk.graal.compiler.nodes.spi jdk.graal.compiler.nodes jdk.graal.compiler.core.common.type jdk.graal.compiler.replacements jdk.graal.compiler.api.replacements jdk.vm.ci.meta jdk.vm.ci.code com.oracle.svm.core com.oracle.svm.core.option com.oracle.svm.core.heap com.oracle.svm.util com.oracle.svm.core.util com.oracle.svm.core.c'.split(): src.add(p)
src|={p for p,m in mods.items() if m in ('org.graalvm.nativeimage.builder','org.graalvm.nativeimage.base','org.graalvm.nativeimage.pointsto','org.graalvm.nativeimage.objectfile','org.graalvm.nativeimage') or m=='jdk.graal.compiler' and 'hotspot' not in p and 'libgraal' not in p and 'truffle' not in p}
for p in sorted(src):
    if p in mods and mods[p] not in ('java.base',) or p.startswith('jdk.internal'): print(f'--add-exports={mods[p]}/{p}=ALL-UNNAMED')
P
wc -l $O/exports.txt
# the driver's own extension point: a macro directory outside of the GraalVM (native-image --configurations-path <dir> --macro:frame-gc)
D=$O/macros/frame-gc; mkdir -p $D; cp $O/pzgc.jar $D/
{ echo "ImageBuilderClasspath = \${.}/pzgc.jar"; echo "ProvidedHostedOptions = UseFrameGC FrameBarrierValueFirst FrameClassTable FrameFetchLoops= FrameFetchDepth="; echo "Args = -H:+UnlockExperimentalVMOptions -H:+UseFrameGC --features=pzgc.graal.GenScavengeGCFeature --initialize-at-build-time=pzgc"; echo "JavaArgs = $(sed 's/ALL-UNNAMED/ALL-UNNAMED/' $O/exports.txt | tr '\n' ' ')"; } | sed '2,3s/\([^ ]\)=/\1\\=/g;2,3s/:/\\:/g' > $D/native-image.properties
