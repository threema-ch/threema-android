package ch.threema.app.setupwizard.components

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import ch.threema.app.backupcenter.models.LocalDataBackupPassword

@Immutable
class LocalDataBackupPasswordVisualTransformation(
    private val placeholderColor: Color,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val transformedText = buildAnnotatedString {
            val text = text.text
                .padEnd(LocalDataBackupPassword.LENGTH, PLACEHOLDER)
                .chunked(CHUNK_SIZE)
                .joinToString(CHUNK_SEPARATOR)

            append(text)

            text.indexOf(PLACEHOLDER)
                .takeUnless { it == -1 }
                ?.let { firstPlaceholderIndex ->
                    addStyle(
                        style = SpanStyle(color = placeholderColor),
                        start = firstPlaceholderIndex,
                        end = text.length,
                    )
                }
        }

        return TransformedText(
            text = transformedText,
            offsetMapping = object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int =
                    (offset + (offset / CHUNK_SIZE) * CHUNK_SEPARATOR.length).coerceAtMost(transformedText.length)

                override fun transformedToOriginal(offset: Int): Int =
                    (offset - (offset / (CHUNK_SIZE + CHUNK_SEPARATOR.length)) * CHUNK_SEPARATOR.length).coerceAtMost(text.length)
            },
        )
    }

    companion object {
        private const val PLACEHOLDER = '_'
        private const val CHUNK_SIZE = 4
        private const val CHUNK_SEPARATOR = "  "
    }
}
