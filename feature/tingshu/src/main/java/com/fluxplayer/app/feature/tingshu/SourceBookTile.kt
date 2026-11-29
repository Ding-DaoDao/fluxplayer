package com.fluxplayer.app.feature.tingshu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.fluxplayer.app.core.ui.cache.rememberBookCoverImageLoader
import com.fluxplayer.app.core.ui.theme.FluxTheme
import com.fluxplayer.app.feature.player.ListeningDefaultCover
import com.github.eprendre.tingshu.utils.Book

@Composable
internal fun SourceBookTile(book: Book, cover: Any?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val hasCover = book.coverUrl.isNotBlank() && cover != null
    var failed by remember(book.bookUrl, book.coverUrl) { mutableStateOf(false) }
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceBright),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(0.75f), contentAlignment = Alignment.Center) {
                // 底色占位常驻最下层：加载中/失败/本来没封面，都不会留一块空灰
                ListeningDefaultCover(book.title, book.author, Modifier.fillMaxSize())
                if (hasCover && !failed) {
                    AsyncImage(
                        model = cover,
                        imageLoader = rememberBookCoverImageLoader(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onState = { state -> if (state is AsyncImagePainter.State.Error) failed = true },
                    )
                }
            }
            Text(
                book.title,
                modifier = Modifier.padding(horizontal = 8.dp),
                style = FluxTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = FluxTheme.colorScheme.onSurface,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                book.author.ifBlank { "点击收听" },
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                style = FluxTheme.typography.labelSmall,
                color = FluxTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
