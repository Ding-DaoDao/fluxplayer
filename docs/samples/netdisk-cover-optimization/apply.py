"""将已核对的五个网盘源接入按需封面流水线，仅修改指定的暂存工程。"""

from pathlib import Path
import re
import sys

stage = Path(sys.argv[1]).resolve()
root = stage / 'src/main/kotlin/com/github/eprendre'
template = Path(__file__).with_name('NetdiskCoverLoader.kt.template').read_text(encoding='utf-8')


def method(text, name):
    start = text.index('    private fun ' + name + '(')
    line_end = text.index('\n', start)
    opening = text.find('{', start, line_end)
    if opening < 0:
        end = line_end + 1
        while end < len(text) and text[end:text.find('\n', end)].strip():
            end = text.index('\n', end) + 1
        return text[start:end]
    depth = 0
    for end in range(opening, len(text)):
        if text[end] == '{':
            depth += 1
        elif text[end] == '}':
            depth -= 1
            if depth == 0:
                return text[start:end + 1] + '\n'
    raise ValueError(name)


def replace_method(text, name, replacement):
    old = method(text, name)
    start = text.index(old)
    comment = text.rfind('    /**', 0, start)
    if comment >= 0:
        end = text.find('*/', comment) + 2
        if end <= start and not text[end:start].strip():
            old = text[comment:start] + old
    return text.replace(old, replacement, 1)


specs = {
    'aliyun': ('Aliyun', 'AliyunFile', 'isDir', 'fileId', 'thumbnail', 'AliyunApi.accountScope()', '3 * 3600_000L'),
    'cloud189': ('Cloud189', 'C189File', 'isDir', 'fileId', 'thumbnailUrl', 'pref("credentialInput").orEmpty()', '30 * 60_000L'),
    'yun139': ('Yun139', 'Yun139File', 'isDir', 'fileId', 'thumbnailUrl', 'ExternalSourcePrefs.getString("${getSourceId()}.phone", null).orEmpty() + "|" + ExternalSourcePrefs.getString("${getSourceId()}.authorization", null).orEmpty()', '30 * 60_000L'),
    'pan123': ('Pan123', 'Pan123File', 'isDirectory', 'fileId', 'thumbnailUrl', 'readSeed().hash', '24 * 3600_000L'),
    'quark': ('Quark', 'QuarkFile', 'dir', 'fid', None, 'currentCookie().split(\';\').map { it.trim() }.firstOrNull { it.startsWith("__uid=") } ?: currentCookie().split(\';\').map { it.trim() }.firstOrNull { it.startsWith("__pus=") } ?: currentCookie()', '30 * 60_000L'),
}

for provider, (cls, file_type, is_dir, file_id, thumbnail, scope, ttl) in specs.items():
    directory = root / ('sources_by_' + provider)
    path = directory / (cls + '.kt')
    original = text = path.read_text(encoding='utf-8')
    assert 'NetdiskCoverLoader(' not in text, '不能重复应用补丁'
    (directory / 'NetdiskCoverLoader.kt').write_text(template.replace('PACKAGE_NAME', 'com.github.eprendre.sources_by_' + provider), encoding='utf-8')
    tests = Path(__file__).with_name('NetdiskCoverLoaderTest.kt.template').read_text(encoding='utf-8')
    test_path = stage / 'src/test/kotlin/com/github/eprendre' / ('sources_by_' + provider) / 'NetdiskCoverLoaderTest.kt'
    test_path.parent.mkdir(parents=True, exist_ok=True)
    test_path.write_text(tests.replace('PACKAGE_NAME', 'com.github.eprendre.sources_by_' + provider), encoding='utf-8')
    query = 'queryCoverUrl' if provider != 'quark' else 'queryCoverUrlForLoader'
    download = 'downloadCover' if provider != 'quark' else 'downloadCoverLocal'
    property_text = f'''    /** 可见卡片共用查询和下载结果；缓存按账号隔离，列表不再等待封面网络请求。 */
    private val coverLoader = NetdiskCoverLoader(
        sourceId = getSourceId(),
        scope = {{ {scope} }},
        read = {{ ExternalSourcePrefs.getString(it, null) }},
        write = {{ key, value -> ExternalSourcePrefs.putString(key, value) }},
        query = ::{query},
        download = ::{download},
        remoteTtl = {ttl},
        queries = Executors.newFixedThreadPool({2 if provider == 'pan123' else 4}),
    )

'''
    resolve = '''    private fun resolveCover(dirId: String): String = coverLoader.resolve(
        dirId,
        ExternalSourcePrefs.getString("${getSourceId()}.refreshCover", "false").toBoolean(),
        ExternalSourcePrefs.getString("${getSourceId()}.coverScope", null),
    )
'''
    cached = '''    private fun cachedCover(fileId: String): String? = coverLoader.cached(fileId)
'''
    seed = f'''    /** 复用列表已有缩略图；仅记录地址，不预取整页，不阻塞列表。 */
    private fun seedCovers(files: List<{file_type}>) {{
'''
    if thumbnail and provider != 'aliyun':
        seed += f'        files.filter {{ it.{is_dir} }}.forEach {{ coverLoader.seed(it.{file_id}, it.{thumbnail}) }}\n'
    else:
        seed += '        // 此源的目录缩略图不作为封面候选，交给可见卡片查找目录内图片。\n'
    seed += '    }\n'
    if provider == 'quark':
        start = text.index('    /** 封面内存缓存')
        end = text.index('    // ============ 登录态', start)
        text = text[:start] + property_text + '    private const val SUB_PAGE_SIZE = 20\n\n' + text[end:]
        old = '''            val cachedCover = coverCache[file.fid]?.takeIf { it.isNotEmpty() }
                ?: getLocalCache(file.fid).second'''
        assert old in text
        text = text.replace(old, '            val cachedCover = coverLoader.cached(file.fid)')
        start = text.index('        } else {\n            // [DBG]')
        end = text.index('\n        return BookDetail(', start)
        text = text[:start] + '''        } else {
            coverUrl = coverLoader.resolve(
                bookUrl,
                ExternalSourcePrefs.getString("${getSourceId()}.refreshCover", "false").toBoolean(),
                ExternalSourcePrefs.getString("${getSourceId()}.coverScope", null),
            )
        }
''' + text[end:]
        text = replace_method(text, 'preloadCovers', seed)
        extra_query = '''    /** 直接过滤图片，复用原来的鉴权管理器和图片地址字段。 */
    private fun queryCoverUrlForLoader(fid: String): String {
        val images = getFilesByPairFid(fid, cat = "image").data
        val picked = images.firstOrNull { it.isCoverName } ?: images.firstOrNull() ?: return ""
        return picked.thumbnail.ifEmpty { picked.previewUrl }.ifEmpty {
            getDownloadUrls(picked.fid).firstOrNull()?.third.orEmpty()
        }
    }

'''
        text = text.replace('    private fun downloadCoverLocal(', extra_query + '    private fun downloadCoverLocal(', 1)
    else:
        download_text = method(text, 'downloadCover')
        query_text = method(text, 'queryCoverUrl')
        start = text.index('    // ============ 封面')
        end = text.index('    // ============ 播放', start)
        functions = property_text + cached + '\n' + resolve + '\n' + seed + '\n'
        if provider == 'aliyun':
            functions += '    private val desktopUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"\n'
            functions += '    private val coverDirNames = setOf("cover", "covers", "封面", "书封", "封皮", "folder", "front", "poster", "thumb", "images", "image")\n'
            functions += method(text, 'coverCacheDir') + '\n' + method(text, 'coverUrlOf') + '\n'
        else:
            functions += '    private const val TAG = "' + {'cloud189': 'C189Debug', 'yun139': 'Yun139Debug', 'pan123': 'Pan123Debug'}[provider] + '"\n' if provider != 'cloud189' else ''
            functions += method(text, 'coverCacheDir') + '\n' + method(text, 'compareNatural') + '\n'
            if provider in ('pan123', 'yun139'):
                cache_start = text.index('    /** 目录列表缓存 TTL')
                cache_end = text.index('    /** 内存缓存 fileId', cache_start)
                functions += text[cache_start:cache_end]
        functions += query_text + '\n' + download_text + '\n'
        text = text[:start] + '    // ============ 按需封面查询与下载 ============\n\n' + functions + text[end:]
        if provider == 'pan123':
            text = replace_method(text, 'resolveCover', '') if text.count('private fun resolveCover(') > 1 else text
        text = re.sub(r'        cancelCoverPrefetch\(\)\n', '', text)
    text = re.sub(r'preloadCovers\((pageItems|filtered), (?:if \(sub == 0\) 800L else 300L|800L)\)', r'seedCovers(\1)', text)
    text = text.replace('coverCache.clear()', 'coverLoader.invalidate()')
    if provider == 'pan123':
        for name, prefix in [('Pan123FolderSearchPage.kt', 'src/main/kotlin'), ('Pan123FolderSearchPageTest.kt', 'src/test/kotlin')]:
            target = stage / prefix / 'com/github/eprendre/sources_by_pan123' / name
            target.write_text(Path(__file__).with_name(name + '.template').read_text(encoding='utf-8'), encoding='utf-8')
        start = text.index('    override fun search(')
        end = text.index('    // ============ 分类', start)
        text = text[:start] + '''    override fun search(keywords: String, page: Int): Pair<List<Book>, Int> {
        ensureLogin()
        val (files, total) = Pan123Api.listFiles("0", page, keywords, 0)
        val result = pan123FolderSearchPage(files, page, total)
        val folders = sortFiles(result.folders)
        seedCovers(folders)
        return Pair(folders.map { toBook(it) }, result.totalPages)
    }

''' + text[end:]
    # 复用宿主已经支持的透传字段，图片缓存只携带匿名账号标识。
    text = re.sub(r'(CloudSort\.metadata\((book|this),[^\n]+\))', r'\1\n            \2.jdrExtras = org.json.JSONObject(\2.jdrExtras).put("coverScope", coverLoader.scopeId()).toString()', text)
    if provider in ('aliyun', 'quark'):
        text = replace_method(text, 'seedCovers', '')
        text = re.sub(r'        seedCovers\(pageItems\)\n', '', text)
    text = re.sub(r'        // 首屏等一会儿封面[^\n]*\n(?:        // [^\n]*\n)?', '        // 仅记录列表中的缩略图，可见卡片再按需查询和下载。\n', text)
    text = text.replace('seedCovers(filtered) // 同步预取封面（最多等 0.8 秒）：首屏能出的封面先出，其余走后台/下次命中', 'seedCovers(filtered)')
    assert 'preloadCovers(' not in text
    assert 'coverCache[' not in text
    assert 'latch.await' not in text
    path.write_text(text, encoding='utf-8')
    print(provider, 'patched')
