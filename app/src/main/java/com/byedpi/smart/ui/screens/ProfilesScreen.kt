package com.byedpi.smart.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.byedpi.smart.R
import com.byedpi.smart.adaptive.NetworkProfile
import com.byedpi.smart.adaptive.ProfileStore
import com.byedpi.smart.ui.AppViewModel
import java.text.DateFormat
import java.util.Date

@Composable
fun ProfilesScreen(viewModel: AppViewModel) {
    val profiles by viewModel.profiles.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.nav_profiles),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(16.dp),
            )
        }

        if (profiles.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.profiles_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        } else {
            items(profiles.entries.toList(), key = { it.key }) { (_, profile) ->
                ProfileCard(viewModel, profile)
            }
        }
    }
}

@Composable
private fun ProfileCard(viewModel: AppViewModel, profile: NetworkProfile) {
    val title = when (profile.type) {
        com.byedpi.smart.adaptive.NetType.WIFI ->
            profile.label.removePrefix("Wi-Fi").trim().let {
                stringResource(R.string.profiles_wifi) + if (it.isNotEmpty()) " $it" else ""
            }
        com.byedpi.smart.adaptive.NetType.CELLULAR -> stringResource(R.string.profiles_cellular)
    }

    Card(modifier = Modifier.padding(horizontal = 16.dp)) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { viewModel.deleteProfile(profile.key) }) {
                    Text(stringResource(R.string.profiles_delete))
                }
            }

            profile.currentArgs?.let { args ->
                Text(
                    text = stringResource(R.string.profiles_current),
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    text = args,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                profile.currentScore?.let { score ->
                    Text(
                        text = stringResource(R.string.profiles_score, score),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                profile.currentVerifiedAt?.let { at ->
                    Text(
                        text = stringResource(
                            R.string.profiles_last_optimized,
                            DateFormat.getDateTimeInstance().format(Date(at)),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            if (profile.history.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.profiles_history),
                    style = MaterialTheme.typography.labelMedium,
                )
                profile.history.forEach { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.profiles_score, entry.score) +
                                "  " + entry.args.let {
                                if (it.length > 40) it.take(40) + "…" else it
                            },
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.applyArgs(entry.args, entry.score) }) {
                            Text(stringResource(R.string.results_apply))
                        }
                    }
                }
            }

            OutlinedButton(onClick = { viewModel.checkProfile(profile.key) }) {
                Text(stringResource(R.string.profiles_check))
            }
        }
    }
}
