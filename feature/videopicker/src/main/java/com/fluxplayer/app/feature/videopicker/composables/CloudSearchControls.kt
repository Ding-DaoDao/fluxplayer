package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.data.cloud.CloudSearchCategory
import com.fluxplayer.app.core.data.cloud.CloudSearchHistory
import com.fluxplayer.app.core.ui.components.MediaDropdownMenu as DropdownMenu
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.FluxTheme
import com.fluxplayer.app.core.ui.theme.fieldContainerColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SearchHistoryState(private val store: CloudSearchHistory, private val key: String, private val scope: CoroutineScope) {
    var entries by mutableStateOf(emptyList<String>())
        private set
    suspend fun load() {
        entries = withContext(Dispatchers.IO) { store.read(key) }
    }
    fun remember(term: String) = scope.launch {
        withContext(Dispatchers.IO) { store.remember(key, term) }
        load()
    }
    fun remove(term: String) = scope.launch {
        withContext(Dispatchers.IO) { store.remove(key, term) }
        load()
    }
    fun clear() = scope.launch {
        withContext(Dispatchers.IO) { store.clear(key) }
        load()
    }
}

@Composable
internal fun rememberSearchHistory(key: String): SearchHistoryState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val history = remember(key) { SearchHistoryState(CloudSearchHistory.from(context), key, scope) }
    LaunchedEffect(history) { history.load() }
    return history
}

/** 简洁胶囊搜索栏：与原生 SearchScreen 一致，遵循 FluxTheme 配色且不加多余描边/折射。 */
@Composable
internal fun CloudSearchInputBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    canSubmit: Boolean,
    enabled: Boolean = true,
    placeholder: String = "搜索文件及子文件夹",
    onBack: (() -> Unit)? = null,
    autoFocus: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = FluxTheme.colorScheme
    val fieldBg = fieldContainerColor()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(autoFocus) {
        if (autoFocus) runCatching { focusRequester.requestFocus() }
    }
    val submitContainer by animateColorAsState(
        targetValue = if (canSubmit && enabled) colors.primary else fieldBg,
        animationSpec = tween(180, easing = EaseOutCubic),
        label = "SearchSubmitBg",
    )
    val submitContent by animateColorAsState(
        targetValue = if (canSubmit && enabled) colors.onPrimary else colors.onSurfaceVariant.copy(alpha = 0.45f),
        animationSpec = tween(180, easing = EaseOutCubic),
        label = "SearchSubmitFg",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = if (onBack != null) 8.dp else 16.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onBack != null) {
            FilledTonalIconButton(
                onClick = onBack,
                modifier = Modifier.size(40.dp),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = fieldBg,
                    contentColor = colors.onSurface,
                ),
            ) {
                Icon(NextIcons.ArrowBack, "返回目录", Modifier.size(20.dp))
            }
        }
        Surface(
            modifier = Modifier.weight(1f).heightIn(min = 42.dp),
            shape = CircleShape,
            color = fieldBg,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = NextIcons.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = colors.onSurfaceVariant,
                )
                var queryFieldValue by remember {
                    mutableStateOf(
                        androidx.compose.ui.text.input.TextFieldValue(
                            text = query,
                            selection = androidx.compose.ui.text.TextRange(query.length),
                        ),
                    )
                }
                LaunchedEffect(query) {
                    if (queryFieldValue.text != query) {
                        queryFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                            text = query,
                            selection = androidx.compose.ui.text.TextRange(query.length),
                        )
                    }
                }
                BasicTextField(
                    value = queryFieldValue,
                    onValueChange = { newValue ->
                        val changed = queryFieldValue.text != newValue.text
                        queryFieldValue = newValue
                        if (changed) onQueryChange(newValue.text)
                    },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { if (canSubmit && enabled) onSubmit() }),
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    text = placeholder,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant.copy(alpha = 0.65f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
                AnimatedVisibility(
                    visible = query.isNotEmpty(),
                    enter = scaleIn(tween(150, easing = EaseOutCubic)) + fadeIn(tween(150)),
                    exit = scaleOut(tween(120, easing = EaseOutCubic)) + fadeOut(tween(120)),
                ) {
                    IconButton(onClick = onClear, modifier = Modifier.size(34.dp)) {
                        Icon(NextIcons.Close, "清除搜索", Modifier.size(17.dp), tint = colors.onSurfaceVariant)
                    }
                }
            }
        }
        Surface(
            shape = CircleShape,
            color = submitContainer,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = canSubmit && enabled, onClick = onSubmit),
        ) {
            Text(
                text = "搜索",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = submitContent,
                modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp),
            )
        }
    }
}

/** 轻量无描边筛选条：左侧范围分段胶囊，右侧类型筛选。 */
@Composable
internal fun CloudSearchFilterBar(
    category: CloudSearchCategory,
    onCategory: (CloudSearchCategory) -> Unit,
    entireDrive: Boolean? = null,
    onScope: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = FluxTheme.colorScheme
    val fieldBg = fieldContainerColor()
    var menu by remember { mutableStateOf(false) }
    val categoryActive = category != CloudSearchCategory.All
    val categoryBg by animateColorAsState(
        targetValue = if (categoryActive) colors.primary else fieldBg,
        animationSpec = tween(180, easing = EaseOutCubic),
        label = "CategoryChipBg",
    )
    val categoryFg by animateColorAsState(
        targetValue = if (categoryActive) colors.onPrimary else colors.onSurfaceVariant,
        animationSpec = tween(180, easing = EaseOutCubic),
        label = "CategoryChipFg",
    )
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (entireDrive != null) {
            Surface(
                shape = CircleShape,
                color = fieldBg,
            ) {
                Row(
                    modifier = Modifier.padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ScopeSegmentPill(label = "全部文件", selected = entireDrive, onClick = { onScope(true) })
                    ScopeSegmentPill(label = "当前文件夹", selected = !entireDrive, onClick = { onScope(false) })
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Box {
            Surface(
                shape = CircleShape,
                color = categoryBg,
                modifier = Modifier.clip(CircleShape).clickable { menu = true },
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "类型：${category.label}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (categoryActive) FontWeight.SemiBold else FontWeight.Medium,
                        color = categoryFg,
                    )
                    Icon(
                        imageVector = NextIcons.ArrowDownward,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = categoryFg,
                    )
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                CloudSearchCategory.entries.forEach { value ->
                    DropdownMenuItem(
                        text = { Text(value.label) },
                        trailingIcon = { if (value == category) Icon(NextIcons.Check, null, Modifier.size(16.dp)) },
                        onClick = {
                            menu = false
                            onCategory(value)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ScopeSegmentPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = FluxTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (selected) colors.primary else Color.Transparent,
        animationSpec = tween(180, easing = EaseOutCubic),
        label = "ScopePillBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
        animationSpec = tween(180, easing = EaseOutCubic),
        label = "ScopePillFg",
    )
    Surface(
        shape = CircleShape,
        color = bg,
        modifier = Modifier.clip(CircleShape).clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** 搜索前态：清爽无边框历史标签，无历史时显示轻量化引导文案（与原生 SearchScreen 保持一致）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudSearchHistoryPane(
    history: SearchHistoryState,
    onHistory: (String) -> Unit,
    providerLabel: String = "网盘",
    bottomPadding: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    val colors = FluxTheme.colorScheme
    val chipBg = fieldContainerColor()
    AnimatedContent(
        targetState = history.entries.isNotEmpty(),
        transitionSpec = { fadeIn(tween(180, easing = EaseOutCubic)) togetherWith fadeOut(tween(120)) },
        label = "SearchHistoryState",
        modifier = modifier.fillMaxSize(),
    ) { hasHistory ->
        if (hasHistory) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "最近搜索",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { history.clear() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("清空历史", style = MaterialTheme.typography.labelMedium)
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    history.entries.forEach { term ->
                        Surface(
                            shape = CircleShape,
                            color = chipBg,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            ) {
                                Text(
                                    text = term,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .widthIn(max = 200.dp)
                                        .clip(CircleShape)
                                        .clickable { onHistory(term) }
                                        .padding(vertical = 6.dp, horizontal = 2.dp)
                                        .semantics { contentDescription = "搜索历史：$term" },
                                )
                                IconButton(
                                    onClick = { history.remove(term) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = NextIcons.Close,
                                        contentDescription = "删除搜索历史：$term",
                                        modifier = Modifier.size(14.dp),
                                        tint = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, bottom = bottomPadding),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = NextIcons.Search,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = colors.onSurfaceVariant.copy(alpha = 0.45f),
                    )
                    Text(
                        text = "搜索${providerLabel}文件",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = "输入关键词后点击搜索，支持按类型筛选",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }
            }
        }
    }
}
