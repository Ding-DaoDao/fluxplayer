"""校验并备份原文件后，同步已验证的五个网盘源；番茄只核对哈希。"""

from pathlib import Path
import datetime
import hashlib
import json
import shutil
import sys

workspace = Path(__file__).resolve().parents[3]
origin = Path(sys.argv[1]).resolve()
source = origin / 'tingshu/CustomSources'
stage = workspace / 'build/netdisk-cover-opt/CustomSources'
release = workspace / 'artifacts/网盘封面按需加载-20261031'
expected = json.loads((workspace / 'build/netdisk-cover-opt/original-hashes.json').read_text(encoding='utf-8'))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


files = []
for provider, cls in [('aliyun', 'Aliyun'), ('cloud189', 'Cloud189'), ('quark', 'Quark'), ('yun139', 'Yun139'), ('pan123', 'Pan123')]:
    package = 'com/github/eprendre/sources_by_' + provider
    paths = [f'src/main/kotlin/{package}/{cls}.kt', f'src/main/kotlin/{package}/NetdiskCoverLoader.kt', f'src/test/kotlin/{package}/NetdiskCoverLoaderTest.kt']
    if provider == 'pan123':
        paths += [f'src/main/kotlin/{package}/Pan123FolderSearchPage.kt', f'src/test/kotlin/{package}/Pan123FolderSearchPageTest.kt']
    for rel in paths:
        destination = source / rel
        destination.resolve().relative_to(origin)
        expected_key = str(Path(rel))
        if expected_key in expected:
            assert digest(destination) == expected[expected_key], f'原源码发生变化，停止同步：{destination}'
        else:
            assert not destination.exists(), f'发现未核对的同名文件，停止同步：{destination}'
        files.append((stage / rel, destination))
    jar = origin / f'sources_by_{provider}.jar'
    assert digest(jar) == expected[str(jar)], f'原 JAR 已变化：{jar}'
    files.append((release / jar.name, jar))

fanqie = origin / 'sources_by_fanqie.jar'
assert digest(fanqie) == expected[str(fanqie)], '番茄 JAR 已变化，停止同步以重新核对'
files.append((release.with_suffix('.zip'), origin / '网盘封面按需加载-20261031.zip'))
assert all(a.is_file() for a, _ in files), '有交付文件尚未生成'
backup = origin / 'backups' / ('netdisk-cover-on-demand-' + datetime.datetime.now().strftime('%Y%m%d-%H%M%S'))
backup.mkdir(parents=True)
for _, destination in files:
    if destination.exists():
        saved = backup / destination.relative_to(origin)
        saved.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(destination, saved)
for prepared, destination in files:
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(prepared, destination)
    assert digest(prepared) == digest(destination)
assert digest(fanqie) == expected[str(fanqie)], '番茄 JAR 校验失败'
report = {'backup': str(backup), 'updated_files': [str(b) for _, b in files], 'fanqie_sha256_unchanged': digest(fanqie)}
(workspace / 'build/netdisk-cover-opt/publish-result.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
print('原文件备份：', backup)
print('已同步文件数：', len(files), '；番茄 JAR 未修改')
