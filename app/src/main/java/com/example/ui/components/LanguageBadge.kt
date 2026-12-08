package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LangCpp
import com.example.ui.theme.LangDefault
import com.example.ui.theme.LangGo
import com.example.ui.theme.LangJavaScript
import com.example.ui.theme.LangKotlin
import com.example.ui.theme.LangPython
import com.example.ui.theme.LangRust
import com.example.ui.theme.LangSwift
import com.example.ui.theme.LangTypeScript
import java.util.Locale

fun languageDotColor(language: String?): Color = when (language?.lowercase()) {
    "kotlin" -> LangKotlin
    "rust" -> LangRust
    "python" -> LangPython
    "typescript" -> LangTypeScript
    "javascript" -> LangJavaScript
    "c++", "c" -> LangCpp
    "go" -> LangGo
    "swift" -> LangSwift
    else -> LangDefault
}

@Composable
fun LanguagePillBadge(
    language: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(languageDotColor(language))
            )
            Text(
                text = language,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

fun formatCompactCount(count: Int): String {
    return when {
        count >= 1_000_000 -> String.format(Locale.US, "%.1fm", count / 1_000_000.0)
        count >= 1_000 -> String.format(Locale.US, "%.1fk", count / 1_000.0)
        else -> count.toString()
    }
}

fun formatIsoDateShort(isoString: String): String {
    if (isoString.length < 10) return isoString
    val datePart = isoString.substring(0, 10)
    val parts = datePart.split("-")
    if (parts.size != 3) return datePart
    val monthNames = listOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )
    val monthIdx = parts[1].toIntOrNull()?.minus(1) ?: return datePart
    val month = monthNames.getOrNull(monthIdx) ?: return datePart
    val day = parts[2].toIntOrNull()?.toString() ?: parts[2]
    return "$month $day, ${parts[0]}"
}

data class CollectionIconOption(
    val key: String,
    val label: String,
    val icon: ImageVector
)

val collectionIconOptions = listOf(
    CollectionIconOption("folder", "Folder", Icons.Rounded.Folder),
    CollectionIconOption("code", "Code", Icons.Rounded.Code),
    CollectionIconOption("terminal", "Terminal", Icons.Rounded.Terminal),
    CollectionIconOption("smart_toy", "AI", Icons.Rounded.SmartToy),
    CollectionIconOption("palette", "Design", Icons.Rounded.Palette),
    CollectionIconOption("rocket", "Launch", Icons.Rounded.RocketLaunch),
    CollectionIconOption("layers", "Stack", Icons.Rounded.Layers),
    CollectionIconOption("security", "Security", Icons.Rounded.Security),
    CollectionIconOption("science", "Research", Icons.Rounded.Science),
    CollectionIconOption("bookmark", "Saved", Icons.Rounded.Bookmark)
)

fun resolveCollectionIcon(iconName: String): ImageVector {
    return collectionIconOptions.firstOrNull { it.key == iconName }?.icon ?: Icons.Rounded.Folder
}
