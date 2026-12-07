package ch.threema.app.setupwizard.components

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewWrapper
import ch.threema.app.backupcenter.models.LocalDataBackupPassword
import ch.threema.app.compose.theme.ThreemaPreviewWrapper
import ch.threema.app.compose.theme.color.BrandGreyColors

@Composable
fun BackupPasswordTextField(
    modifier: Modifier = Modifier,
    value: String,
    onChangeValue: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    var textFieldValueState by remember { mutableStateOf(TextFieldValue(text = value)) }
    var lastTextValue by remember(value) { mutableStateOf(value) }

    BasicTextField(
        modifier = modifier,
        value = textFieldValueState.copy(text = value),
        onValueChange = { newTextFieldValueState ->
            val newNormalizedText = normalizePasswordInput(newTextFieldValueState.text)
            val textChanged = newTextFieldValueState.text != lastTextValue
            if (textChanged && newNormalizedText == lastTextValue) {
                return@BasicTextField
            }
            textFieldValueState = newTextFieldValueState.copy(
                text = newNormalizedText,
            )
            lastTextValue = newNormalizedText
            if (textChanged) {
                onChangeValue(newNormalizedText)
            }
        },
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            capitalization = KeyboardCapitalization.Characters,
            imeAction = ImeAction.Go,
        ),
        keyboardActions = KeyboardActions(
            onGo = { onSubmit() },
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
        textStyle = MaterialTheme.typography.titleMedium.copy(
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Normal,
            lineHeight = MaterialTheme.typography.titleMedium.lineHeight * 1.2f,
        ),
        visualTransformation = LocalDataBackupPasswordVisualTransformation(
            placeholderColor = BrandGreyColors.dynamicGrey300,
        ),
    )
}

private fun normalizePasswordInput(passwordInput: String): String =
    passwordInput.uppercase()
        .filter(LocalDataBackupPassword::isValidPasswordCharacter)
        .take(LocalDataBackupPassword.LENGTH)

@PreviewLightDark
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun BackupPasswordTextField_Preview() {
    BackupPasswordTextField(
        value = "ABCD123",
        onChangeValue = {},
        onSubmit = {},
    )
}
