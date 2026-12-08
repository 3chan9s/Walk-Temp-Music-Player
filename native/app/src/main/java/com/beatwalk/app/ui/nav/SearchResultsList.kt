package com.beatwalk.app.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.domain.nav.GeoPoint
import kotlin.math.roundToInt
import com.beatwalk.app.ui.theme.SpotifyGreen

/**
 * 場所の検索結果。選んでも一覧は残し、選んだ行に印を付ける（ほかの候補と見比べながら選べる）。
 * 地図上の候補はオレンジの丸、選んだ場所はピンで表示される。
 */
@Composable
fun SearchResultsList(
    results: List<Place>,
    selected: Place?,
    onSelect: (Place) -> Unit,
    onClose: () -> Unit,
    /** 現在地（分かれば各候補までの直線距離を出す） */
    from: GeoPoint? = null,
    /** 一覧の上に出す説明（言い換えた言葉で見つけたときなど） */
    note: String? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        note?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFE8833A),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "検索結果 ${results.size} 件・近い順（タップで地図にピン）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClose) { Text("一覧を閉じる") }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 150.dp)) {
            items(results) { place ->
                val isSelected = selected != null && place.point == selected.point
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (isSelected) SpotifyGreen.copy(alpha = 0.15f) else Color.Transparent)
                        .clickable { onSelect(place) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.Place,
                        null,
                        tint = if (isSelected) SpotifyGreen else Color(0xFFF2994A),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            place.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        place.address?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    from?.let {
                        val d = place.point.distanceTo(it)
                        Text(
                            if (d >= 1000) "%.1f km".format(d / 1000) else "${d.roundToInt()} m",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
