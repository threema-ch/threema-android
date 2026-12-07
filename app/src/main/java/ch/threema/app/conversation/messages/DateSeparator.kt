package ch.threema.app.conversation.messages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewWrapper
import androidx.compose.ui.unit.dp
import ch.threema.app.compose.common.text.ThemedText
import ch.threema.app.compose.theme.ThreemaPreviewWrapper
import ch.threema.app.compose.theme.dimens.GridUnit
import ch.threema.app.utils.LocaleUtil
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun DateSeparator(
    modifier: Modifier = Modifier,
    date: LocalDate,
    floating: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = CircleShape,
            shadowElevation = if (floating) 4.dp else 0.dp,
        ) {
            ThemedText(
                modifier = Modifier.padding(
                    horizontal = GridUnit.x2,
                    vertical = GridUnit.x0_5,
                ),
                maxLines = 1,
                text = date.getRelativeDateString(),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
        }
    }
}

private fun LocalDate.getRelativeDateString(): String =
    LocaleUtil.formatDateRelative(
        atStartOfDay(ZoneId.systemDefault()).toInstant(),
    )

@Composable
@PreviewLightDark
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun DateSeparatorRow_Preview() {
    DateSeparator(
        date = LocalDate.of(2026, 10, 8),
        floating = false,
    )
}

@Composable
@PreviewLightDark
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun DateSeparatorRow_PinnedPreview() {
    DateSeparator(
        date = LocalDate.of(2026, 10, 8),
        floating = true,
    )
}
