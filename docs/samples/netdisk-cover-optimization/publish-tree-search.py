"""校验原件并备份后同步四个目录树搜索源，123 和番茄只校验、不覆盖。"""
from pathlib import Path
import datetime
import hashlib
import json
import shutil
import sys

workspace = Path(__file__).resolve().parents[3]
origin = Path(sys.argv[1]).resolve()
source = origin / 'tingshu/CustomSources'
work = workspace / 'build/netdisk-tree-search'
stage = work / 'CustomSources'
release = workspace / 'artifacts/网盘文件夹搜索-20261101'
expected = json.loads((work / 'original-hashes.json').read_text(encoding='utf-8'))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


files = []
for provider, cls in [('aliyun', 'Aliyun'), ('cloud189', 'Cloud189'), ('quark', 'Quark'), ('yun139', 'Yun139')]:
    package = f'com/github/eprendre/sources_by_{provider}'
    for rel in [f'src/main/kotlin/{package}/{cls}.kt', f'src/main/kotlin/{package}/NetdiskFolderSearch.kt', f'src/test/kotlin/{package}/NetdiskFolderSearchTest.kt']:
        destination = source / rel
        destination.resolve().relative_to(origin)
        if str(destination) in expected:
            assert digest(destination) == expected[str(destination)], f'原源码已变化：{destination}'
        else:
            assert not destination.exists(), f'同名新文件已存在：{destination}'
        files.append((stage / rel, destination))
    destination = origin / f'sources_by_{provider}.jar'
    assert digest(destination) == expected[str(destination)], f'原 JAR 已变化：{destination.name}'
    files.append((release / destination.name, destination))
for provider in ('pan123', 'fanqie'):
    path = origin / f'sources_by_{provider}.jar'
    assert digest(path) == expected[str(path)], f'其他源已变化：{provider}'
files.append((release.with_suffix('.zip'), origin / release.with_suffix('.zip').name))
assert all(prepared.is_file() for prepared, _ in files)
backup = origin / 'backups' / ('netdisk-tree-search-' + datetime.datetime.now().strftime('%Y%m%d-%H%M%S'))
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
for provider in ('pan123', 'fanqie'):
    path = origin / f'sources_by_{provider}.jar'
    assert digest(path) == expected[str(path)]
(work / 'publish-result.json').write_text(json.dumps({'backup': str(backup), 'updated': [str(b) for _, b in files]}, ensure_ascii=False, indent=2), encoding='utf-8')
print('备份：', backup)
print('四个网盘源已同步，123 与番茄未修改')
