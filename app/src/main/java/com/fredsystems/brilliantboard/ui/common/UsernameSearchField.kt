package com.fredsystems.brilliantboard.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.fredsystems.brilliantboard.data.repository.PlayerSuggestion
import com.fredsystems.brilliantboard.ui.SearchViewModel
import com.fredsystems.brilliantboard.ui.theme.SurfaceRaised

@Composable
fun UsernameSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    searchViewModel: SearchViewModel,
    onSelected: (PlayerSuggestion) -> Unit,
) {
    val searchState by searchViewModel.state.collectAsState()
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                onValueChange(it)
                searchViewModel.search(it)
            },
            label = { Text(label) },
            singleLine = true,
            trailingIcon = {
                if (searchState.searching) CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    modifier = Modifier.padding(4.dp),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (searchState.suggestions.isNotEmpty()) {
            Card(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceRaised),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    searchState.suggestions.take(8).forEach { suggestion ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onValueChange(suggestion.username)
                                    onSelected(suggestion)
                                    searchViewModel.clear()
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlayerAvatar(suggestion.avatarUrl, suggestion.username)
                            androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    suggestion.username,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    "${suggestion.source} · ${suggestion.platform.label}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            suggestion.rating?.let {
                                Text(it.toString(), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlayerAvatar(url: String?, username: String, size: androidx.compose.ui.unit.Dp = 34.dp) {
    val shape = Modifier.size(size).clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceVariant)
    if (url.isNullOrBlank()) {
        Box(shape, contentAlignment = Alignment.Center) {
            Text(
                username.take(1).uppercase(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        AsyncImage(
            model = url,
            contentDescription = "$username profile picture",
            modifier = shape,
            contentScale = ContentScale.Crop,
        )
    }
}
