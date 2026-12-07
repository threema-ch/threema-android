package ch.threema.app.compose.common.dialogs

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import ch.threema.app.R

@Composable
fun GenericInfoDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = onDismiss,
            ) {
                Text(text = stringResource(R.string.ok))
            }
        },
        title = {
            Text(title)
        },
        text = {
            Text(message)
        },
    )
}
