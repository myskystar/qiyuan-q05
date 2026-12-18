#!/usr/bin/env python3
"""启源魔方（车机端）命令行构建脚本（零第三方依赖）。

用法:
    python build_apk.py

可选环境变量:
    ANDROID_HOME / ANDROID_SDK_ROOT  Android SDK 路径
    BUILD_TOOLS_VERSION              指定 build-tools 版本（默认取已安装的最新版）
    JAVA_HOME                        JDK 路径（默认使用 PATH 中的 javac/keytool）
    CUBE_KEYSTORE                    签名密钥库路径（默认 cube/keystore/qiyuan-q05.p12，首次构建自动生成）
    CUBE_KEYSTORE_PASS               密钥库口令（默认 qiyuan-q05-local，仅供本地开发签名）

产物:
    cube/dist/qiyuan-q05-cube.apk
    若存在 ../helper，则同时复制为 helper/app/src/main/assets/qiyuan_cube.apk 供启源助手内置安装。
"""
import hashlib
import os
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
BUILD = os.path.join(ROOT, 'build')
DIST = os.path.join(ROOT, 'dist')
OUT_APK = os.path.join(DIST, 'qiyuan-q05-cube.apk')
HELPER_ASSET = os.path.join(os.path.dirname(ROOT), 'helper', 'app', 'src', 'main', 'assets', 'qiyuan_cube.apk')

KEY_ALIAS = 'qiyuan'
KEY_DNAME = 'CN=Qiyuan Q05 Dev, OU=OpenSource, O=Qiyuan Q05, C=CN'


def _first_existing(paths):
    for p in paths:
        if p and os.path.isdir(p):
            return p
    return ''


def resolve_sdk():
    env_sdk = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    local_app = os.environ.get('LOCALAPPDATA', '')
    candidates = [
        env_sdk,
        os.path.join(local_app, 'Android', 'Sdk') if local_app else '',
        os.path.expanduser('~/Android/Sdk'),
        os.path.expanduser('~/Library/Android/sdk'),
    ]
    sdk = _first_existing(candidates)
    if not sdk:
        sys.exit('未找到 Android SDK，请设置环境变量 ANDROID_HOME 指向 SDK 目录。')
    return sdk


def resolve_build_tools(sdk):
    bt_root = os.path.join(sdk, 'build-tools')
    if not os.path.isdir(bt_root):
        sys.exit(f'未找到 build-tools 目录: {bt_root}')
    wanted = os.environ.get('BUILD_TOOLS_VERSION', '').strip()
    if wanted:
        cand = os.path.join(bt_root, wanted)
        if os.path.isdir(cand):
            return cand
        sys.exit(f'指定的 build-tools 版本不存在: {wanted}')
    versions = sorted(os.listdir(bt_root), key=lambda s: [int(x) if x.isdigit() else x for x in s.replace('-', '.').split('.')])
    for v in reversed(versions):
        cand = os.path.join(bt_root, v)
        if os.path.isfile(os.path.join(cand, 'aapt2.exe')) and os.path.isfile(os.path.join(cand, 'zipalign.exe')):
            return cand
    sys.exit('未找到可用的 build-tools（需要 aapt2 / zipalign / apksigner / d8）。')


def resolve_android_jar(sdk, build_tools):
    # 优先使用与当前 build-tools 同代的平台 jar，其次选择已安装的最高版本
    plats = []
    pdir = os.path.join(sdk, 'platforms')
    if os.path.isdir(pdir):
        for name in os.listdir(pdir):
            jar = os.path.join(pdir, name, 'android.jar')
            if os.path.isfile(jar):
                plats.append((name, jar))
    if not plats:
        sys.exit('未找到 platforms/android-*/android.jar，请通过 sdkmanager 安装 platform。')
    major_bt = build_tools.replace('\\', '/').rstrip('/').split('/')[-1].split('.')[0]
    for name, jar in plats:
        if name == f'android-{major_bt}':
            return jar

    def key(item):
        digits = ''.join(ch for ch in item[0].split('-', 1)[-1] if ch.isdigit() or ch == '.')
        try:
            return float(digits or 0)
        except ValueError:
            return 0.0

    plats.sort(key=key)
    return plats[-1][1]


def resolve_jdk_bin():
    jh = os.environ.get('JAVA_HOME')
    if jh and os.path.isfile(os.path.join(jh, 'bin', 'javac.exe')):
        return os.path.join(jh, 'bin')
    javac = shutil.which('javac')
    keytool = shutil.which('keytool')
    if javac and keytool:
        return None  # use PATH
    sys.exit('未找到 JDK（javac/keytool），请安装 JDK 17+ 并设置 JAVA_HOME。')


SDK = resolve_sdk()
BUILD_TOOLS = resolve_build_tools(SDK)
ANDROID_JAR = resolve_android_jar(SDK, BUILD_TOOLS)
JDK_BIN = resolve_jdk_bin()

AAPT2 = os.path.join(BUILD_TOOLS, 'aapt2.exe')
D8 = os.path.join(BUILD_TOOLS, 'd8.bat')
ZIPALIGN = os.path.join(BUILD_TOOLS, 'zipalign.exe')
APKSIGNER = os.path.join(BUILD_TOOLS, 'apksigner.bat')

ENV = os.environ.copy()
if JDK_BIN:
    ENV['PATH'] = JDK_BIN + os.pathsep + ENV.get('PATH', '')
    ENV['JAVA_HOME'] = os.path.dirname(JDK_BIN)


def _jdk_tool(name):
    if JDK_BIN:
        exe = os.path.join(JDK_BIN, name + '.exe')
        return exe if os.path.isfile(exe) else name
    return name


JAVAC = _jdk_tool('javac')
KEYTOOL = _jdk_tool('keytool')


def run(cmd, desc):
    print(f'\n>>> [{desc}]')
    print('   ', ' '.join(cmd))
    r = subprocess.run(cmd, env=ENV, capture_output=True, text=True, encoding='utf-8', errors='replace')
    if r.stdout.strip():
        print(r.stdout.strip())
    if r.stderr.strip():
        print('[stderr]', r.stderr.strip())
    if r.returncode != 0:
        raise RuntimeError(f'{desc} failed with code {r.returncode}')
    return r.stdout


def ensure_keystore():
    """本地开发签名密钥：首次构建自动生成，绝不入库（见 .gitignore）。"""
    ks = os.environ.get('CUBE_KEYSTORE') or os.path.join(ROOT, 'keystore', 'qiyuan-q05.p12')
    pwd = os.environ.get('CUBE_KEYSTORE_PASS') or 'qiyuan-q05-local'
    if not os.path.exists(ks):
        os.makedirs(os.path.dirname(os.path.abspath(ks)), exist_ok=True)
        print(f'[*] 未找到本地密钥库，正在生成开发用签名密钥: {ks}')
        run([
            KEYTOOL, '-genkeypair', '-v',
            '-keystore', ks,
            '-storetype', 'PKCS12',
            '-alias', KEY_ALIAS,
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
            '-storepass', pwd, '-keypass', pwd,
            '-dname', KEY_DNAME,
        ], 'keytool generate local keystore')
    return ks, pwd


def main():
    if os.path.exists(BUILD):
        shutil.rmtree(BUILD)
    os.makedirs(os.path.join(BUILD, 'gen'), exist_ok=True)
    os.makedirs(os.path.join(BUILD, 'classes'), exist_ok=True)
    os.makedirs(os.path.join(BUILD, 'dex'), exist_ok=True)
    os.makedirs(DIST, exist_ok=True)

    # 1. 编译资源
    res_zip = os.path.join(BUILD, 'res.zip')
    run([AAPT2, 'compile', '--dir', os.path.join(ROOT, 'res'), '-o', res_zip], 'aapt2 compile')

    # 2. 链接资源 + assets（音频保持不压缩，便于 AssetFileDescriptor 直接播放）
    unsigned_apk = os.path.join(BUILD, 'unsigned.apk')
    link_cmd = [
        AAPT2, 'link',
        '-o', unsigned_apk,
        '-I', ANDROID_JAR,
        '--manifest', os.path.join(ROOT, 'AndroidManifest.xml'),
        '--min-sdk-version', '24',
        '--target-sdk-version', '28',
        '--java', os.path.join(BUILD, 'gen'),
        '-0', '.mp3',
        '-0', '.wav',
    ]
    assets_dir = os.path.join(ROOT, 'assets')
    if os.path.isdir(assets_dir):
        link_cmd.extend(['-A', assets_dir])
    link_cmd.append(res_zip)
    run(link_cmd, 'aapt2 link')

    # 3. 编译 Java 源码
    java_files = []
    for base_dir in [os.path.join(BUILD, 'gen'), os.path.join(ROOT, 'src')]:
        for r, _, files in os.walk(base_dir):
            for fn in files:
                if fn.endswith('.java'):
                    java_files.append(os.path.join(r, fn))
    print('Java files:', len(java_files))

    run([
        JAVAC,
        '-source', '8',
        '-target', '8',
        '-encoding', 'UTF-8',
        '-Xlint:all',
        '-Xlint:-options',
        '-bootclasspath', ANDROID_JAR,
        '-d', os.path.join(BUILD, 'classes'),
    ] + java_files, 'javac compile')

    # 4. 打包 .class 后 d8（--min-api 24 保证 DEX 版本 ≤ 039，兼容 Android 9）
    classes_root = os.path.join(BUILD, 'classes')
    classes_jar = os.path.join(BUILD, 'classes.jar')
    class_count = 0
    with zipfile.ZipFile(classes_jar, 'w', compression=zipfile.ZIP_STORED) as zf:
        for r, _, files in os.walk(classes_root):
            for fn in files:
                if fn.endswith('.class'):
                    full_p = os.path.join(r, fn)
                    arc_name = os.path.relpath(full_p, classes_root).replace('\\', '/')
                    zf.write(full_p, arc_name)
                    class_count += 1
    print(f'Packed {class_count} .class files into {classes_jar}')
    run([
        D8,
        '--release',
        '--min-api', '24',
        '--lib', ANDROID_JAR,
        '--output', os.path.join(BUILD, 'dex'),
        classes_jar,
    ], 'd8 dex')

    dex_path = os.path.join(BUILD, 'dex', 'classes.dex')
    with open(dex_path, 'rb') as f:
        magic = f.read(8)
    print(f'DEX magic: {magic!r}')

    # 5. 写入 classes.dex 并 4KB 对齐
    with zipfile.ZipFile(unsigned_apk, 'a', compression=zipfile.ZIP_DEFLATED) as z:
        z.write(dex_path, 'classes.dex')

    aligned_apk = os.path.join(BUILD, 'aligned.apk')
    run([ZIPALIGN, '-p', '-f', '4', unsigned_apk, aligned_apk], 'zipalign')

    # 6. 使用本地密钥签名（V1 + V2 + V3）
    keystore, store_pass = ensure_keystore()
    signed_apk = os.path.join(BUILD, 'qiyuan-q05-cube-signed.apk')
    run([
        APKSIGNER, 'sign',
        '--ks', keystore,
        '--ks-type', 'PKCS12',
        '--ks-key-alias', KEY_ALIAS,
        '--ks-pass', 'pass:' + store_pass,
        '--key-pass', 'pass:' + store_pass,
        '--v1-signing-enabled', 'true',
        '--v2-signing-enabled', 'true',
        '--v3-signing-enabled', 'true',
        '--min-sdk-version', '21',
        '--out', signed_apk,
        aligned_apk,
    ], 'apksigner sign (V1+V2+V3)')

    # 7. 验签
    run([APKSIGNER, 'verify', '--min-sdk-version', '21', '--verbose', '--print-certs', signed_apk],
        'apksigner verify (V1+V2+V3)')

    # 8. 输出产物（同时写入 helper 内置资产目录，便于本地一起调试）
    shutil.copy2(signed_apk, OUT_APK)
    helper_root = os.path.join(os.path.dirname(ROOT), 'helper')
    if os.path.isdir(helper_root):
        os.makedirs(os.path.dirname(HELPER_ASSET), exist_ok=True)
        shutil.copy2(signed_apk, HELPER_ASSET)
        print(f'Bundled into helper asset: {HELPER_ASSET}')
    size = os.path.getsize(OUT_APK)
    sha256 = hashlib.sha256(open(OUT_APK, 'rb').read()).hexdigest()
    print(f'\nSUCCESS! {OUT_APK} ({size:,} bytes, sha256={sha256})')


if __name__ == '__main__':
    main()
