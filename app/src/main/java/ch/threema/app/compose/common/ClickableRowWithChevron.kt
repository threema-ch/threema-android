package ch.threema.app.compose.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewWrapper
import ch.threema.app.R
import ch.threema.app.compose.common.surface.RoundedCornerSurface
import ch.threema.app.compose.common.text.ThemedText
import ch.threema.app.compose.theme.ThreemaPreviewWrapper
import ch.threema.app.compose.theme.color.BrandGreyColors
import ch.threema.app.compose.theme.dimens.GridUnit

@Composable
fun ClickableRowWithChevron(
    modifier: Modifier,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clickable(
                onClick = onClick,
                role = Role.Button,
            )
            .then(modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f)
                .heightIn(min = GridUnit.x4),
            verticalArrangement = Arrangement.Center,
        ) {
            ThemedText(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
            )
            subtitle?.let {
                ThemedText(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrandGreyColors.dynamicGrey700,
                    maxLines = 2,
                )
            }
        }
        Icon(
            painter = painterResource(R.drawable.ic_keyboard_arrow_right),
            contentDescription = null,
            tint = BrandGreyColors.dynamicGrey400,
        )
    }
}

@PreviewLightDark
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun ClickableRowWithChevron_WithSubtitle_Preview() {
    RoundedCornerSurface {
        ClickableRowWithChevron(
            modifier = Modifier.padding(
                horizontal = GridUnit.x2,
                vertical = GridUnit.x1,
            ),
            title = "Click here",
            subtitle = "Something cool will happen",
            onClick = {},
        )
    }
}

@PreviewLightDark
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun ClickableRowWithChevron_WithoutSubtitle_Preview() {
    RoundedCornerSurface {
        ClickableRowWithChevron(
            modifier = Modifier.padding(
                horizontal = GridUnit.x2,
                vertical = GridUnit.x1,
            ),
            title = "Click here",
            onClick = {},
        )
    }
}
