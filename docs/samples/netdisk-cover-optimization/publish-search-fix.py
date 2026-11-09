"""备份后同步 123 文件夹搜索修复，其余网盘和番茄只校验、不覆盖。"""

from pathlib import Path
import datetime
import hashlib
import json
import shutil
import sys

workspace = Path(__file__).resolve().parents[3]
origin = Path(sys.argv[1]).resolve()
source = origin / 'tingshu/CustomSources'
work = workspace / 'build/netdisk-search-cache'
stage = work / 'CustomSources'
release = workspace / 'artifacts/网盘目录搜索与缓存修复-20261031'
expected = json.loads((work / 'original-hashes.json').read_text(encoding='utf-8'))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


package = 'com/github/eprendre/sources_by_pan123'
paths = [f'src/main/kotlin/{package}/Pan123.kt', f'src/main/kotlin/{package}/Pan123FolderSearchPage.kt', f'src/test/kotlin/{package}/Pan123FolderSearchPageTest.kt']
files = []
for rel in paths:
    destination = source / rel
    destination.resolve().relative_to(origin)
    if str(destination) in expected:
        assert digest(destination) == expected[str(destination)], f'原源码已变化：{destination}'
    else:
        assert not destination.exists(), f'同名新文件已存在：{destination}'
    files.append((stage / rel, destination))
jar = origin / 'sources_by_pan123.jar'
assert digest(jar) == expected[str(jar)], '原 123 JAR 已变化，停止同步'
for name, sha in expected['unchanged_jars'].items():
    assert digest(origin / name) == sha, f'其他书源已变化：{name}'
files.append((release / jar.name, jar))
files.append((release.with_suffix('.zip'), origin / '网盘目录搜索与缓存修复-20261031.zip'))
assert all(a.is_file() for a, _ in files)
backup = origin / 'backups' / ('netdisk-folder-search-' + datetime.datetime.now().strftime('%Y%m%d-%H%M%S'))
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
for name, sha in expected['unchanged_jars'].items():
    assert digest(origin / name) == sha
(work / 'publish-result.json').write_text(json.dumps({'backup': str(backup), 'updated': [str(b) for _, b in files]}, ensure_ascii=False, indent=2), encoding='utf-8')
print('备份：', backup)
print('123 源码、JAR 和合集已同步，其余书源哈希未变')
