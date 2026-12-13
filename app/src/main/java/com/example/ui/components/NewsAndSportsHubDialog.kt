package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsCricket
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.news.LiveNewsAndSportsRepository
import com.example.core.news.LiveSportMatchItem
import com.example.core.news.NewsArticleItem
import com.example.core.news.NewsSportsHubTab
import com.example.core.news.NewsSportsTabData
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright

private val NewsCrimsonBg = Color(0xFF190A14)
private val NewsRoseAccent = Color(0xFFFF5C8A)

@Composable
fun NewsAndSportsHubDialog(
    initialTab: NewsSportsHubTab,
    onSpeakText: (String) -> Unit,
    onAskGirlfriendLive: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var tabData by remember { mutableStateOf<NewsSportsTabData?>(null) }

    LaunchedEffect(activeTab, refreshNonce) {
        isLoading = true
        tabData = LiveNewsAndSportsRepository.loadTabData(
            tab = activeTab,
            forceRefresh = refreshNonce > 0
        )
        isLoading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(NewsCrimsonBg, HudDeepSpace, Color(0xFF040914))
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = NewsRoseAccent.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, NewsRoseAccent.copy(alpha = 0.7f)),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (activeTab == NewsSportsHubTab.CRICKET || activeTab == NewsSportsHubTab.ALL_SPORTS) {
                                    Icons.Default.SportsCricket
                                } else {
                                    Icons.Default.Public
                                },
                                contentDescription = "Live News and Sports Hub",
                                tint = JarvisGoldBright,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Spacer(Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "লাইভ নিউজ ও খেলাধুলা ❤️",
                            style = MaterialTheme.typography.titleMedium.copy(
                                color = JarvisGoldBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Text(
                            text = "দেশ-বিদেশের তাজা খবর • লাইভ ক্রিকেট স্কোর • সব খেলা",
                            style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(
                        onClick = { refreshNonce++ },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("news_hub_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh live feed",
                            tint = ArcCyanBright
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("news_hub_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close news hub",
                            tint = HudTextPrimary
                        )
                    }
                }

                // 4 Category Tabs
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(NewsSportsHubTab.entries) { tab ->
                        val selected = tab == activeTab
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = if (selected) NewsRoseAccent.copy(alpha = 0.24f) else HudPanelDark,
                            border = BorderStroke(
                                1.2.dp,
                                if (selected) JarvisGoldBright else HudBorderCyan.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .heightIn(min = 42.dp)
                                .clickable { activeTab = tab }
                                .testTag("news_hub_tab_${tab.name.lowercase()}")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = tab.titleBn,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        color = if (selected) JarvisGoldBright else HudTextPrimary,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Instant Voice Briefing Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val data = tabData
                            val spokenSummary = buildBriefingToSpeak(activeTab, data)
                            if (spokenSummary.isNotBlank()) {
                                onSpeakText(spokenSummary)
                            } else {
                                onAskGirlfriendLive(
                                    when (activeTab) {
                                        NewsSportsHubTab.NATIONAL -> "আজকের দেশের সবচেয়ে বড় তাজা খবরগুলো আমাকে শোনাও"
                                        NewsSportsHubTab.INTERNATIONAL -> "আজকের আন্তর্জাতিক ও বিদেশের গুরুত্বপূর্ণ খবরগুলো বলো"
                                        NewsSportsHubTab.CRICKET -> "আজকের লাইভ ক্রিকেট স্কোর আর ম্যাচের সর্বশেষ আপডেট আমাকে বলো"
                                        NewsSportsHubTab.ALL_SPORTS -> "আজকের ফুটবল, ক্রিকেট আর সব খেলাধুলার লাইভ স্কোর ও খবর আমাকে বলো"
                                    }
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NewsRoseAccent.copy(alpha = 0.88f),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("news_hub_read_aloud_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Read briefing aloud",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "মুখে শোনাও",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onAskGirlfriendLive(
                                when (activeTab) {
                                    NewsSportsHubTab.NATIONAL -> "আজকের বাংলাদেশ ও ভারতের দেশের সবচেয়ে গুরুত্বপূর্ণ সর্বশেষ খবরগুলো গুছিয়ে আমাকে বলো"
                                    NewsSportsHubTab.INTERNATIONAL -> "আজকের বিশ্বের ও বিদেশের সর্বশেষ ব্রেকিং নিউজগুলো আমাকে গুছিয়ে বলো"
                                    NewsSportsHubTab.CRICKET -> "এখন লাইভ কোন কোন ক্রিকেট ম্যাচ চলছে? লাইভ ক্রিকেট স্কোর, রান-উইকেট আর সর্বশেষ আপডেট বলো"
                                    NewsSportsHubTab.ALL_SPORTS -> "আজকের ফুটবল, ক্রিকেট, টেনিস ও বিশ্ব ক্রীড়াঙ্গনের সব লাইভ স্কোর আর তাজা খবর বলো"
                                }
                            )
                        },
                        border = BorderStroke(1.dp, JarvisGoldBright),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("news_hub_ask_live_ai_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Ask girlfriend for live search briefing",
                            tint = JarvisGoldBright,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "লাইভ আপডেট জানো",
                            style = MaterialTheme.typography.labelLarge.copy(
                                color = JarvisGoldBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Main Content Feed
                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = JarvisGoldBright)
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "${activeTab.titleBn} লোড হচ্ছে...",
                                    style = MaterialTheme.typography.bodyMedium.copy(color = HudTextSecondary)
                                )
                            }
                        }
                    }

                    tabData?.errorMessage != null && tabData?.articles.isNullOrEmpty() && tabData?.matches.isNullOrEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = tabData?.errorMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                                )
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    onClick = { refreshNonce++ },
                                    colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("news_hub_retry_button")
                                ) {
                                    Text("আবার চেষ্টা করো", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    else -> {
                        val current = tabData
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (current != null && current.matches.isNotEmpty()) {
                                item(key = "matches_header") {
                                    Text(
                                        text = if (activeTab == NewsSportsHubTab.CRICKET) {
                                            "লাইভ ক্রিকেট স্কোরবোর্ড (${current.matches.size})"
                                        } else {
                                            "লাইভ স্পোর্টস স্কোরবোর্ড (${current.matches.size})"
                                        },
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            color = HudEmerald,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                }
                                items(current.matches, key = { it.id }) { match ->
                                    LiveSportMatchCard(
                                        match = match,
                                        onSpeak = { onSpeakText("${match.sportLabelBn} আপডেট: ${match.scoreLine}. ${match.statusBadge}") },
                                        onAskDetails = {
                                            onDismiss()
                                            onAskGirlfriendLive("${match.title} ম্যাচের বর্তমান লাইভ স্কোর ও বিস্তারিত আপডেট আমাকে বলো")
                                        }
                                    )
                                }
                            }

                            if (current != null && current.articles.isNotEmpty()) {
                                item(key = "articles_header") {
                                    Text(
                                        text = "সর্বশেষ তাজা সংবাদ (${current.articles.size})",
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            color = JarvisGoldBright,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                                items(current.articles, key = { it.id }) { article ->
                                    NewsHeadlineCard(
                                        article = article,
                                        onSpeak = { onSpeakText("${article.source} থেকে খবর: ${article.title}") },
                                        onAskDetails = {
                                            onDismiss()
                                            onAskGirlfriendLive("এই খবরটা আমাকে সহজ করে বিস্তারিত বুঝিয়ে বলো: ${article.title}")
                                        }
                                    )
                                }
                            }

                            item { Spacer(Modifier.height(16.dp)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveSportMatchCard(
    match: LiveSportMatchItem,
    onSpeak: () -> Unit,
    onAskDetails: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = HudPanelDark.copy(alpha = 0.94f),
        border = BorderStroke(
            1.2.dp,
            if (match.isLive) HudEmerald.copy(alpha = 0.85f) else HudBorderCyan.copy(alpha = 0.55f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (match.isLive) HudCrimsonAlert.copy(alpha = 0.24f) else ArcCyan.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, if (match.isLive) HudCrimsonAlert else ArcCyan)
                ) {
                    Text(
                        text = if (match.isLive) "● ${match.statusBadge}" else match.statusBadge,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (match.isLive) Color(0xFFFF8A8A) else ArcCyanBright,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Text(
                    text = match.sportLabelBn,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = JarvisGoldBright,
                        fontWeight = FontWeight.Bold
                    )
                )
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = match.scoreLine,
                style = MaterialTheme.typography.titleSmall.copy(
                    color = HudTextPrimary,
                    fontWeight = FontWeight.Bold
                )
            )
            if (match.title != match.scoreLine) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = match.title,
                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onSpeak,
                    border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.7f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Speak match score",
                        tint = ArcCyanBright,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("শোনো", color = ArcCyanBright, style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onAskDetails,
                    border = BorderStroke(1.dp, JarvisGold.copy(alpha = 0.8f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text("বিস্তারিত বলো", color = JarvisGoldBright, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun NewsHeadlineCard(
    article: NewsArticleItem,
    onSpeak: () -> Unit,
    onAskDetails: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = HudPanelDark.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, HudBorderCyan.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = article.source,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = NewsRoseAccent,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = article.publishedLabel,
                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextMuted)
                )
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = article.title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = HudTextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            )

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onSpeak,
                    border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.7f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Read headline aloud",
                        tint = ArcCyanBright,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("শোনাও", color = ArcCyanBright, style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onAskDetails,
                    border = BorderStroke(1.dp, JarvisGold.copy(alpha = 0.8f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text("বিস্তারিত বলো", color = JarvisGoldBright, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

private fun buildBriefingToSpeak(tab: NewsSportsHubTab, data: NewsSportsTabData?): String {
    if (data == null) return ""
    val parts = mutableListOf<String>()
    when (tab) {
        NewsSportsHubTab.CRICKET -> {
            if (data.matches.isNotEmpty()) {
                parts.add("শোনো জান, এখনকার লাইভ ক্রিকেট স্কোর বলছি।")
                data.matches.take(3).forEach { m -> parts.add(m.scoreLine) }
            }
            if (data.articles.isNotEmpty()) {
                parts.add("আর ক্রিকেটের সর্বশেষ খবর হলো:")
                data.articles.take(2).forEach { a -> parts.add(a.title) }
            }
        }
        NewsSportsHubTab.ALL_SPORTS -> {
            if (data.matches.isNotEmpty()) {
                parts.add("শোনো জান, আজকের লাইভ খেলার স্কোর বলছি।")
                data.matches.take(3).forEach { m -> parts.add("${m.sportLabelBn}: ${m.scoreLine}") }
            }
            if (data.articles.isNotEmpty()) {
                parts.add("খেলাধুলার তাজা খবর:")
                data.articles.take(3).forEach { a -> parts.add(a.title) }
            }
        }
        NewsSportsHubTab.NATIONAL -> {
            if (data.articles.isNotEmpty()) {
                parts.add("শোনো জান, আজকের দেশের তাজা খবরগুলো বলছি।")
                data.articles.take(4).forEachIndexed { i, a -> parts.add("${i + 1} নম্বর: ${a.title}") }
            }
        }
        NewsSportsHubTab.INTERNATIONAL -> {
            if (data.articles.isNotEmpty()) {
                parts.add("শোনো জান, আজকের বিদেশের ও আন্তর্জাতিক তাজা খবরগুলো বলছি।")
                data.articles.take(4).forEachIndexed { i, a -> parts.add("${i + 1} নম্বর: ${a.title}") }
            }
        }
    }
    return parts.joinToString("। ")
}
