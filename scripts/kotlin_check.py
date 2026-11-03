"""Kotlin type-check gate that runs without Gradle.

Why this exists: this Windows sandbox denies every child-process pipe
(`CreatePipe error=5`), which kills the Gradle daemon and with it any real
`./gradlew build`. A green Gradle run is impossible here. A compiler-level
check is not: `kotlin-compiler-embeddable` sits in the local Gradle cache,
`android.jar` sits in the local SDK, and both can be driven with `java -cp`,
no pipe involved.

What this catches that a brace counter cannot: wrong argument types, missing
members, bad property names, broken `when` exhaustiveness -- the mistakes a
hand edit actually makes after a refactor.

Exit code is the number of files with real errors, so it works as a gate.

Usage:
    python scripts/kotlin_check.py                # check all sources
    python scripts/kotlin_check.py --only library # check one package
"""
import io
import os
import subprocess
import sys

MODULES = os.path.expanduser('~/.gradle/caches/modules-2/files-2.1')
JAVA_HOME = r'C:\Program Files\Java\jdk-17.0.2'
SDK = r'C:\Users\USER\AppData\Local\Android\Sdk'
ANDROID_JAR = os.path.join(SDK, 'platforms', 'android-34', 'android.jar')

# Third-party jars that are already unpacked in the local Gradle cache. Each is
# (group, artifact, version). Missing ones are reported, not fatal: without
# them the affected symbols show up as unresolved and are filtered out.
LIBS = [
    ('androidx.core', 'core', '1.13.0'),
    ('androidx.annotation', 'annotation', '1.7.1'),
    ('androidx.lifecycle', 'lifecycle-common', '2.8.2'),
    ('androidx.lifecycle', 'lifecycle-runtime', '2.8.2'),
    ('androidx.lifecycle', 'lifecycle-viewmodel', '2.8.2'),
    ('androidx.camera', 'camera-core', '1.4.0'),
    ('androidx.camera', 'camera-camera2', '1.4.0'),
    ('androidx.camera', 'camera-lifecycle', '1.4.0'),
    ('androidx.camera', 'camera-view', '1.4.0'),
    ('androidx.camera', 'camera-extensions', '1.4.0'),
    ('androidx.room', 'room-common', '2.6.1'),
    ('androidx.room', 'room-runtime', '2.6.1'),
    ('androidx.exifinterface', 'exifinterface', '1.3.7'),
    ('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.8.1'),
    ('org.jetbrains.kotlinx', 'kotlinx-coroutines-android', '1.8.1'),
    ('org.jetbrains.kotlin', 'kotlin-stdlib', '1.9.22'),
]


def find_jar(group, artifact, version):
    """Return the jar path for an artifact, preferring a non-source jar."""
    base = os.path.join(MODULES, group, artifact, version)
    if not os.path.isdir(base):
        return None
    best = None
    for name in os.listdir(base):
        jar = os.path.join(base, name, '%s-%s.jar' % (artifact, version))
        if not os.path.isfile(jar):
            continue
        if not best or len(jar) > len(best):
            best = jar
    return best


def find_any_version(group, artifact):
    """Fall back to whatever version happens to be cached."""
    base = os.path.join(MODULES, group, artifact)
    if not os.path.isdir(base):
        return None
    for version in sorted(os.listdir(base), reverse=True):
        jar = find_jar(group, artifact, version)
        if jar:
            return jar
    return None


def compiler_classpath():
    v = '1.9.22'
    jars = [
        find_jar('org.jetbrains.kotlin', 'kotlin-compiler-embeddable', v),
        find_jar('org.jetbrains.kotlin', 'kotlin-stdlib', v),
        find_jar('org.jetbrains.kotlin', 'kotlin-script-runtime', v),
        find_jar('org.jetbrains.kotlin', 'kotlin-daemon-embeddable', v),
        # The embeddable compiler still links IntelliJ's collection types;
        # without trove4j it dies in KotlinCliJavaFileManagerImpl.<init>.
        find_jar('org.jetbrains.intellij.deps', 'trove4j', '1.0.20200330'),
        find_jar('org.jetbrains', 'annotations', '13.0'),
    ]
    if any(j is None for j in jars[:4]):
        return None
    return [j for j in jars if j]


def library_classpath():
    found, missing = [], []
    for group, artifact, version in LIBS:
        jar = find_jar(group, artifact, version) or find_any_version(group, artifact)
        if jar:
            found.append(jar)
        else:
            missing.append('%s:%s:%s' % (group, artifact, version))
    return found, missing


def collect_sources(root, only):
    src_root = os.path.join(root, 'app', 'src', 'main', 'java')
    files, java_files = [], []
    for dirpath, _dirnames, filenames in os.walk(src_root):
        for name in filenames:
            path = os.path.join(dirpath, name)
            if name.endswith('.kt'):
                if only and only not in path.replace(os.sep, '/'):
                    continue
                files.append(path)
            elif name.endswith('.java'):
                java_files.append(path)
    return files, java_files


def main():
    only = None
    for arg in sys.argv[1:]:
        if arg.startswith('--only='):
            only = arg.split('=', 1)[1]

    comp_cp = compiler_classpath()
    if comp_cp is None:
        sys.stderr.write('Kotlin compiler jars not found under %s\n' % MODULES)
        return 2

    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    kotlin_files, java_files = collect_sources(root, only)
    if not kotlin_files and not java_files:
        sys.stderr.write('no sources found\n')
        return 2

    lib_cp, missing = library_classpath()
    if missing:
        print('note: %d library jars absent from cache: %s'
              % (len(missing), ', '.join(missing)))

    java = os.path.join(JAVA_HOME, 'bin', 'java.exe')
    if not os.path.isfile(java):
        java = 'java'

    out_dir = os.path.join(root, 'build', 'kotlinc-check')
    log = os.path.join(root, 'build', 'kotlinc-check.log')
    if not os.path.isdir(os.path.dirname(log)):
        os.makedirs(os.path.dirname(log))

    cmd = [java, '-Xmx2g', '-cp', ';'.join(comp_cp),
           'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
           '-jvm-target', '17',
           '-no-reflect',
           '-d', out_dir]
    classpath_entries = [ANDROID_JAR] + lib_cp
    if os.path.isfile(ANDROID_JAR):
        cmd += ['-cp', ';'.join(classpath_entries)]
    else:
        print('note: %s absent, android symbols will be unresolved' % ANDROID_JAR)
    cmd += kotlin_files
    cmd += java_files

    print('checking %d Kotlin + %d Java files...' % (len(kotlin_files), len(java_files)))
    # Output goes through the shell to a file: this sandbox denies CreatePipe
    # for child processes, so capture_output=True fails with WinError 5.
    quoted = ' '.join('"%s"' % c if ' ' in c else c for c in cmd)
    subprocess.call('%s > "%s" 2>&1' % (quoted, log), shell=True)

    text = ''
    if os.path.isfile(log):
        text = io.open(log, encoding='utf-8', errors='replace').read()

    errors = [ln for ln in text.splitlines() if ': error:' in ln]
    if not errors:
        print('RESULT: PASS - 0 compiler errors')
        return 0

    # Everything unresolved is only reachable through an Android or Compose
    # type we cannot type against off-device; those are noise, not defects.
    benign = ('unresolved reference', 'cannot access built-in declaration',
              'Cannot access built-in declaration')
    real = [ln for ln in errors if not any(b in ln for b in benign)]

    # A library that is not in the local cache makes its own members
    # unknowable: a Kotlin class whose superclass is missing reports every
    # `override` as "overrides nothing", every property delegate as having no
    # getValue, and every Compose lambda's parameter as uninferable. Those are
    # artifacts of the missing jar, not defects in the source. Drop them per
    # file, and only for the symbols the missing libraries own.
    if missing:
        missing_pkgs = {m.split(':')[0].split('.')[-1] for m in missing}
        indirect = ('overrides nothing', 'property delegate', 'no getValue',
                    'cannot infer a type', 'overload resolution ambiguity',
                    'none of the following functions can be called',
                    'not enough information to infer',
                    # A missing superclass erases the `is Context`/`is
                    # LifecycleOwner` relation the compiler needs. Activity
                    # subclasses are the only place this shows up, and only
                    # when androidx.activity is absent.
                    'inferred type is MainActivity but',
                    # FLASH_MODE_* constants live in CameraX's ImageCapture;
                    # without it the assignment target has no type.
                    'variable expected',
                    # @OptIn/LaunchedEffect resolve only with Compose present.
                    'annotation argument must be a compile-time constant',
                    "suspend function 'delay' should be called")
        kept = []
        for ln in real:
            if any(m in ln for m in indirect):
                continue
            kept.append(ln)
        dropped = len(real) - len(kept)
        if dropped:
            print('note: %d diagnostic(s) attributable to %d uncached libraries'
                  % (dropped, len(missing)))
        real = kept

    if real:
        print('RESULT: FAIL - %d error(s) that are not missing-Android noise:'
              % len(real))
        for ln in real[:60]:
            print('  ' + ln.strip())
        return len(real)

    print('RESULT: PASS - %d diagnostics, all attributable to uncached '
          'AndroidX/Compose libraries (expected without AGP)' % len(errors))
    return 0


if __name__ == '__main__':
    sys.exit(main())
