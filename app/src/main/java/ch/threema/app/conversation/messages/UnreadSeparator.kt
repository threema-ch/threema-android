package ch.threema.app.conversation.messages

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewWrapper
import androidx.compose.ui.unit.dp
import ch.threema.app.R
import ch.threema.app.compose.common.spacer.SpacerHorizontal
import ch.threema.app.compose.common.text.ThemedText
import ch.threema.app.compose.theme.ThreemaPreviewWrapper
import ch.threema.app.compose.theme.dimens.GridUnit

@Composable
fun UnreadSeparator(
    modifier: Modifier = Modifier,
    unreadCount: Int,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(
                vertical = GridUnit.x0_5,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpacerHorizontal(GridUnit.x3)
            Icon(
                modifier = Modifier.size(24.dp),
                painter = painterResource(R.drawable.ic_keyboard_arrow_down_outline),
                contentDescription = null,
            )
            SpacerHorizontal(GridUnit.x3)
            ThemedText(
                modifier = Modifier.weight(1f),
                text = pluralStringResource(R.plurals.unread_messages, unreadCount, unreadCount)
                    .uppercase(LocalLocale.current.platformLocale),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalContentColor.current,
                textAlign = TextAlign.Center,
            )
            SpacerHorizontal(GridUnit.x3)
            Icon(
                modifier = Modifier.size(24.dp),
                painter = painterResource(R.drawable.ic_keyboard_arrow_down_outline),
                contentDescription = null,
            )
            SpacerHorizontal(GridUnit.x3)
        }
    }
}

@Composable
@PreviewLightDark
@PreviewFontScale
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun UnreadSeparator_Preview() {
    UnreadSeparator(
        modifier = Modifier.fillMaxWidth(),
        unreadCount = 3,
    )
}
