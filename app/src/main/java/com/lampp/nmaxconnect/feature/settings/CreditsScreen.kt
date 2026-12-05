package com.lampp.nmaxconnect.feature.settings

import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.core.net.toUri
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.ui.components.AppScaffold
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.GroupedRow
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme

/** The projects and map data NmaxConnect builds on, each opening its page. Static, so no ViewModel. */
@Composable
fun CreditsScreen(navigateUp: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    AppScaffold(title = stringResource(R.string.settings_section_credits), modifier = modifier, navigateUp = navigateUp) {
        item {
            GroupedItems(count = CREDITS.size) { index ->
                val credit = CREDITS[index]
                GroupedRow(
                    headline = credit.name,
                    supporting = stringResource(R.string.settings_credit_body, credit.author, credit.store),
                    leading = { Icon(Icons.Filled.Handshake, contentDescription = null) },
                    onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, credit.url.toUri())) } },
                )
            }
        }
    }
}

/** Names, authors and stores are proper nouns, so not translated. */
private class Credit(val name: String, val author: String, val store: String, val url: String)

private val CREDITS = listOf(
    Credit("Vela Maps", "PimpinPumpkin", "GitHub", "https://github.com/PimpinPumpkin/Vela"),
    Credit("OpenStreetMap", "OpenStreetMap contributors", "ODbL", "https://www.openstreetmap.org/copyright"),
    Credit("Overture Maps", "Overture Maps Foundation", "CDLA Permissive 2.0", "https://cdla.dev/permissive-2-0/"),
)

@PreviewLightDark
@Composable
private fun CreditsScreenPreview() = NmaxConnectTheme { CreditsScreen(navigateUp = {}) }
