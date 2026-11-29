package com.example.prism.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.prism.R
import com.example.prism.ui.theme.AppAccent
import com.example.prism.ui.theme.AppAccentSoft
import com.example.prism.ui.theme.AppSurface
import com.example.prism.ui.theme.AppSurface2
import com.example.prism.ui.theme.AppTextPrimary
import com.example.prism.ui.theme.AppTextSecondary
import com.example.prism.ui.theme.PrismTheme

/**
 * Reusable circular icon button used across Player, Equalizer, and top bars.
 */
@Composable
fun PrismCircleIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    isActive: Boolean = false,
    containerColor: Color = if (isActive) AppAccentSoft.copy(alpha = 0.2f) else AppSurface2,
    iconTint: Color = if (isActive) AppAccentSoft else AppTextPrimary,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Reusable gradient circular Play/Pause button shared between MiniPlayer and PlaybackControls.
 */
@Composable
fun GradientPlayPauseButton(
    isPlaying: Boolean,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    elevation: Dp = 0.dp,
) {
    val playBrush = remember {
        Brush.linearGradient(colors = listOf(AppAccentSoft, AppAccent))
    }
    val baseModifier = if (elevation > 0.dp) {
        modifier
            .size(buttonSize)
            .shadow(elevation, CircleShape)
    } else {
        modifier.size(buttonSize)
    }

    Box(
        modifier = baseModifier
            .clip(CircleShape)
            .background(brush = playBrush)
            .clickable(
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Reusable circular edit badge overlay for editable song/album artwork.
 */
@Composable
fun ArtworkEditBadge(
    contentDescription: String?,
    modifier: Modifier = Modifier,
    badgeSize: Dp = 32.dp,
    iconSize: Dp = 16.dp,
    containerColor: Color = AppSurface.copy(alpha = 0.85f),
) {
    Box(
        modifier = modifier
            .size(badgeSize)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = contentDescription,
            tint = AppTextPrimary,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Reusable styled single-line text input container used in SearchBar and dialogs.
 */
@Composable
fun PrismTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 14.sp,
    containerColor: Color = AppSurface2,
    cornerRadius: Dp = 10.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val textStyle = remember(fontSize) {
        TextStyle(color = AppTextPrimary, fontSize = fontSize)
    }
    val cursorBrush = remember { SolidColor(AppAccentSoft) }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(containerColor)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(modifier = Modifier.width(10.dp))
        }
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = AppTextSecondary.copy(alpha = 0.65f),
                    fontSize = fontSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = textStyle,
                cursorBrush = cursorBrush,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Reusable top header bar for screens with circular back button, title, and trailing actions.
 */
@Composable
fun PrismScreenTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    centeredTitle: Boolean = true,
    letterSpacing: TextUnit = 1.5.sp,
    titleSize: TextUnit = 11.sp,
    trailingContent: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (centeredTitle) Arrangement.SpaceBetween else Arrangement.Start,
    ) {
        PrismCircleIconButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.cd_back),
            onClick = onBack,
        )

        if (!centeredTitle) {
            Spacer(modifier = Modifier.width(12.dp))
        }

        Text(
            text = title,
            color = if (centeredTitle) AppTextSecondary else AppTextPrimary,
            fontSize = titleSize,
            fontWeight = if (centeredTitle) FontWeight.SemiBold else FontWeight.Bold,
            letterSpacing = letterSpacing,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = if (centeredTitle) Modifier else Modifier.weight(1f),
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = trailingContent,
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0A0F)
@Composable
private fun PrismCommonUiPreview() {
    PrismTheme {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PrismCircleIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                onClick = {},
            )
            GradientPlayPauseButton(
                isPlaying = true,
                contentDescription = null,
                onClick = {},
            )
            PrismTextField(
                value = "",
                onValueChange = {},
                placeholder = "Search...",
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = AppTextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}
