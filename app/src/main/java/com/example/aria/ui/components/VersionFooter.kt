package com.example.aria.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.example.aria.R
import com.example.aria.ui.theme.AriaColors

/** Renders the app version supplied by the caller using the shared footer resource. */
@Composable
fun VersionFooter(
    versionName: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = stringResource(R.string.version_footer, versionName),
        style = MaterialTheme.typography.labelSmall,
        color = AriaColors.TextTertiary,
        textAlign = TextAlign.Center,
        modifier = modifier
    )
}
