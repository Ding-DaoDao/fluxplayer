"""在指定暂存工程接入四网盘目录树搜索，不修改账号配置或番茄源。"""
from pathlib import Path
import re
import sys

stage = Path(sys.argv[1]).resolve()
samples = Path(__file__).parent
root = stage / 'src/main/kotlin/com/github/eprendre'
specs = {
    'aliyun': ('Aliyun', 'AliyunFile', 'fileId', 'name', 'isDir', 'ensureConfigured()', 'getRootDirId()', 'AliyunApi'),
    'cloud189': ('Cloud189', 'C189File', 'fileId', 'fileName', 'isDir', 'ensureLogin()', 'getRootDirId()', 'C189Api'),
    'yun139': ('Yun139', 'Yun139File', 'fileId', 'fileName', 'isDir', 'ensureLogin()', 'getRootDirId()', 'Yun139Api'),
    'quark': ('Quark', 'QuarkFile', 'fid', 'fileName', 'dir', 'ensureAuth()', '''findDirIdByPath(
            ExternalSourcePrefs.getString("${getSourceId()}.root_dir", "听书")?.takeIf { it.isNotBlank() } ?: "听书"
        )?.fid ?: error("没有找到书库目录，请检查书源配置")''', ''),
}
for provider, (cls, typ, fid, name, directory, login, library, api) in specs.items():
    package = 'com.github.eprendre.sources_by_' + provider
    folder = root / ('sources_by_' + provider)
    path = folder / (cls + '.kt')
    text = path.read_text(encoding='utf-8')
    assert 'NetdiskFolderSearch(' not in text
    text = text.replace('override fun isSearchable(): Boolean = false', 'override fun isSearchable(): Boolean = true')
    if provider == 'quark':
        start = text.index('        val files = pageItems.map { file ->')
        end = text.index('\n\n        // 下一子页', start)
        block = text[start:end]
        body = block[block.index('            // 和网盘'):block.rfind('\n        }')]
        text = text[:start] + '        val files = pageItems.map(::toBook)' + text[end:]
        text += '\n' if not text.endswith('\n') else ''
        marker = '    /** 从 URL query'
        helper = '    private fun toBook(file: QuarkFile): Book {\n' + body.replace('            Book(', '            return Book(', 1) + '\n    }\n\n'
        text = text.replace(marker, helper + marker, 1)
    if provider in ('aliyun', 'yun139'):
        reader = f'''        val (files, next) = {api}.listFiles(directory, cursor)
        FolderSearchSlice(files, next)
'''
    else:
        call = 'getFilesByPairFid(directory, pageNumber, 100)' if provider == 'quark' else f'{api}.listFiles(directory, pageNumber, 100)'
        unpack = f'''        val response = {call}
        val files = response.data
        val total = response.metadata.total''' if provider == 'quark' else f'        val (files, total) = {call}'
        reader = f'''        val pageNumber = cursor?.substringBefore(':')?.toIntOrNull() ?: 1
{unpack}
        FolderSearchSlice(files, folderSearchNextPage(cursor, files.size, total))
'''
    search_scope = 'coverLoader.scopeId() + "|" + pref("driveType")' if provider == 'aliyun' else 'coverLoader.scopeId()'
    reader = ''.join('    ' + line for line in reader.splitlines(keepends=True))
    property_text = f'''    /** 搜索与浏览页共用列目录接口，账号隔离；每批最多读取十页目录。 */
    private val folderSearch = NetdiskFolderSearch(
        scope = {{ {search_scope} }},
        id = {{ file: {typ} -> file.{fid} }},
        name = {{ it.{name} }},
        isDirectory = {{ it.{directory} }},
        read = {{ directory, cursor ->
{reader}        }},
    )

'''
    search = f'''{property_text}    override fun search(keywords: String, page: Int): Pair<List<Book>, Int> {{
        {login}
        val root = {library}
        val (files, total) = folderSearch.search(root, keywords, page)
        return files.map(::toBook) to total
    }}'''
    pattern = r'    override fun search\([\s\S]*?\): Pair<List<Book>, Int>(?: = Pair\(emptyList\(\), 0\)| \{[\s\S]*?\n    \})'
    text, count = re.subn(pattern, lambda _: search, text, count=1)
    assert count == 1, provider
    text = text.replace('    /** 天翼云盘无搜索接口（TingShu.search 是抽象方法必须实现） */\n', '').replace('    /**\n     * 移动云盘无搜索接口：搜索永远返回空结果（TingShu.search 是抽象方法必须实现）。\n     */\n', '')
    text = text.replace('无搜索功能（139 API 无搜索接口，isSearchable=false）。', '支持书库目录树搜索，仅返回文件夹。').replace('无搜索功能（189 无搜索接口，isSearchable=false）。', '支持书库目录树搜索，仅返回文件夹。').replace('网页版本接口没有给第三方用的全文搜索', '搜索在配置的书库目录内进行').replace('网页版接口没有给第三方用的全文搜索', '支持配置的书库目录及子目录搜索')
    path.write_text(text, encoding='utf-8')
    for template, target in [('NetdiskFolderSearch.kt.template', folder / 'NetdiskFolderSearch.kt'), ('NetdiskFolderSearchTest.kt.template', stage / 'src/test/kotlin/com/github/eprendre' / ('sources_by_' + provider) / 'NetdiskFolderSearchTest.kt')]:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text((samples / template).read_text(encoding='utf-8').replace('PACKAGE_NAME', package), encoding='utf-8')
print('四个网盘源已接入目录树搜索')
