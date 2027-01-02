package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.podcast.PodcastEpisode
import com.music.bitchord.data.podcast.PodcastShow

/**
 * The Podcast page opened from Radio. Radio keeps one Continue listening row;
 * this page holds the full podcast experience: subscriptions, categories,
 * search, new episodes and continue listening.
 */
@Composable
fun PodcastScreen(
    shows: List<PodcastShow>,
    episodes: List<PodcastEpisode>,
    categories: List<String>,
    continueListening: List<PodcastEpisode>,
    followedShowIds: Set<String>,
    downloadedEpisodeIds: Set<String>,
    progress: Map<String, Long>,
    onBack: () -> Unit,
    onShowClick: (PodcastShow) -> Unit,
    onEpisodeClick: (PodcastEpisode) -> Unit,
    onFollowToggle: (PodcastShow) -> Unit,
    onDownload: (PodcastEpisode) -> Unit,
    contentPadding: PaddingValues = PaddingValues(),
) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    val allCategories = remember(categories, shows) {
        categories.ifEmpty {
            shows.flatMap { it.categories }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(24)
        }
    }
    val searchedShows = remember(shows, query, category) {
        shows.filter { show ->
            (category == null || show.categories.any { it.equals(category, true) }) &&
                (query.isBlank() || listOf(show.title, show.author).plus(show.categories)
                    .any { it.contains(query, ignoreCase = true) })
        }
    }
    val searchedEpisodes = remember(episodes, query, category) {
        episodes.filter { episode ->
            val show = shows.firstOrNull { it.id == episode.showId }
            (category == null || show?.categories?.any { it.equals(category, true) } == true) &&
                (query.isBlank() || episode.title.contains(query, true) || episode.showTitle.contains(query, true))
        }
    }
    val subscriptions = remember(shows, followedShowIds) { shows.filter { it.id in followedShowIds } }
    val searchedSubscriptions = remember(subscriptions, query, category) {
        subscriptions.filter { show ->
            (category == null || show.categories.any { it.equals(category, true) }) &&
                (query.isBlank() || show.title.contains(query, true) || show.author.contains(query, true))
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
    ) {
        item(key = "search-head") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Back",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onBack).padding(end = 12.dp),
                    )
                    Text(
                        text = "Podcasts",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text("Search podcasts and episodes") },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        }
        if (allCategories.isNotEmpty()) {
            item(key = "categories") {
                PodcastHeading("Categories")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PodcastCategoryChip("All", category == null) { category = null }
                    allCategories.forEach { item ->
                        PodcastCategoryChip(item, category == item) {
                            category = if (category == item) null else item
                        }
                    }
                }
            }
        }
        if (continueListening.isNotEmpty()) {
            item(key = "continue-title") { PodcastHeading("Continue listening") }
            items(continueListening, key = { "continue:${it.id}" }) { episode ->
                PodcastEpisodeRow(
                    episode = episode,
                    progressMs = progress[episode.id] ?: 0L,
                    onClick = { onEpisodeClick(episode) },
                )
            }
        }
        if (searchedSubscriptions.isNotEmpty()) {
            item(key = "subs-title") { PodcastHeading("Subscriptions") }
            items(searchedSubscriptions, key = { "sub:${it.id}" }) { show ->
                PodcastShowRow(
                    show = show,
                    followed = true,
                    onClick = { onShowClick(show) },
                    onFollow = { onFollowToggle(show) },
                )
            }
        }
        if (searchedShows.isNotEmpty()) {
            item(key = "shows-title") {
                PodcastHeading(if (query.isBlank()) "Browse shows" else "Shows")
            }
            items(searchedShows, key = { "show:${it.id}" }) { show ->
                PodcastShowRow(
                    show = show,
                    followed = show.id in followedShowIds,
                    onClick = { onShowClick(show) },
                    onFollow = { onFollowToggle(show) },
                )
            }
        }
        if (searchedEpisodes.isNotEmpty()) {
            item(key = "episodes-title") { PodcastHeading("New episodes") }
            items(searchedEpisodes, key = { "ep:${it.id}" }) { episode ->
                PodcastEpisodeRow(
                    episode = episode,
                    progressMs = progress[episode.id] ?: 0L,
                    downloaded = episode.id in downloadedEpisodeIds,
                    onClick = { onEpisodeClick(episode) },
                    onDownload = { onDownload(episode) },
                )
            }
        }
        if (searchedShows.isEmpty() && searchedEpisodes.isEmpty() && query.isNotBlank()) {
            item(key = "empty") {
                Text(
                    text = "No podcasts match this search.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp),
                )
            }
        }
    }
}
