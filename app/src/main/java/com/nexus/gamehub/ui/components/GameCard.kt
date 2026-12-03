package com.nexus.gamehub.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.nexus.gamehub.core.CoreRegistry
import com.nexus.gamehub.data.db.GameEntity
import com.nexus.gamehub.ui.theme.NexusColors
import java.io.File

@Composable
fun GameCard(game: GameEntity, onClick: () -> Unit, modifier: Modifier = Modifier, width: androidx.compose.ui.unit.Dp = 130.dp) {
    val interaction = remember { MutableInteractionSource() }
    val tile = RoundedCornerShape(18.dp)
    Box(
        modifier
            .size(width = width, height = width + 34.dp)
            .pressScale(interaction)
            .clip(tile)
            .background(GlassStyle.Fill)
            .glassBorder(tile)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(width + 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (game.coverPath != null && File(game.coverPath).exists()) {
                    AsyncImage(
                        model = File(game.coverPath),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Liquid-glass sheen: light falls onto the cover from the top edge.
                    Box(
                        Modifier.matchParentSize().background(
                            Brush.verticalGradient(
                                0f to Color.White.copy(alpha = 0.10f),
                                0.25f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.45f),
                            ),
                        ),
                    )
                } else {
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.linearGradient(
                                listOf(
                                    NexusColors.Blue.copy(alpha = 0.22f),
                                    NexusColors.Violet.copy(alpha = 0.22f),
                                ),
                            ),
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.VideogameAsset,
                            contentDescription = null,
                            tint = NexusColors.Blue.copy(alpha = 0.65f),
                            modifier = Modifier.size(40.dp),
                        )
                    }
                }
                if (game.isFavorite) {
                    Icon(
                        Icons.Filled.Favorite,
                        contentDescription = "Favorite",
                        tint = NexusColors.Red,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(16.dp),
                    )
                }
            }
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    game.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    CoreRegistry.displayNameOf(game.platformId),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
