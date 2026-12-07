package ch.threema.app.compose.common.buttons

import androidx.annotation.DrawableRes
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewWrapper
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ch.threema.app.R
import ch.threema.app.compose.theme.ThreemaPreviewWrapper
import ch.threema.app.compose.theme.dimens.GridUnit

@Composable
private fun ThreemaIconButtonBase(
    painter: Painter,
    onClick: () -> Unit,
    modifierButton: Modifier = Modifier,
    modifierIcon: Modifier = Modifier,
    shape: Shape = IconButtonDefaults.standardShape,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonVibrantColors(),
    interactionSource: MutableInteractionSource? = null,
    contentDescription: String,
    tintIcon: Color? = null,
) {
    IconButton(
        onClick = onClick,
        modifier = modifierButton,
        enabled = enabled,
        shape = shape,
        colors = colors,
        interactionSource = interactionSource,
    ) {
        Icon(
            painter = painter,
            contentDescription = contentDescription,
            modifier = modifierIcon,
            tint = tintIcon ?: LocalContentColor.current,
        )
    }
}

@Composable
fun ThreemaIconButton(
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String,
    enabled: Boolean = true,
    size: Dp = GridUnit.x5,
    tintIcon: Color? = null,
) {
    ThreemaIconButtonBase(
        painter = painterResource(icon),
        onClick = onClick,
        modifierButton = modifier.size(size),
        modifierIcon = Modifier.size(GridUnit.x3),
        contentDescription = contentDescription,
        enabled = enabled,
        tintIcon = tintIcon,
    )
}

@PreviewLightDark
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun ThreemaIconButton_Preview() {
    ThreemaIconButton(
        icon = R.drawable.ic_pause,
        onClick = {},
        contentDescription = "Pause",
    )
}

@Composable
fun ThreemaIconButtonPrimary(
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String,
    size: Dp = 40.dp,
) {
    ThreemaIconButtonBase(
        painter = painterResource(icon),
        onClick = onClick,
        modifierButton = modifier.size(size),
        modifierIcon = Modifier.size(24.dp),
        shape = CircleShape,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        contentDescription = contentDescription,
    )
}

@PreviewLightDark
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun ThreemaIconButtonPrimary_Preview() {
    ThreemaIconButtonPrimary(
        icon = R.drawable.ic_send,
        onClick = {},
        contentDescription = "Send",
    )
}
