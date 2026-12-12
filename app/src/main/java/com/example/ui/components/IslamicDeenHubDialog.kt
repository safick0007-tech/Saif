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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.islamic.BukhariBookMeta
import com.example.core.islamic.BukhariHadithItem
import com.example.core.islamic.IslamicHubTab
import com.example.core.islamic.QuranAyahItem
import com.example.core.islamic.QuranCatalogRepository
import com.example.core.islamic.QuranSurahMeta
import com.example.core.islamic.SahihBukhariRepository
import com.example.ui.theme.OrbitronFamily
import kotlinx.coroutines.launch

internal val IslamicBgDeep = Color(0xFF051311)
internal val IslamicCardBg = Color(0xFF0B211D)
internal val IslamicCardBgAlt = Color(0xFF0F2B25)
internal val IslamicEmerald = Color(0xFF10B981)
internal val IslamicEmeraldBright = Color(0xFF34D399)
internal val IslamicGold = Color(0xFFF5C451)
internal val IslamicTextPrimary = Color(0xFFF1F8F5)
internal val IslamicTextSecondary = Color(0xFFA7C4BA)

/**
 * Full-screen interactive Islamic Deen Hub integrated directly into Girlfriend Mode:
 *  - Complete Al-Quran (All 114 Surahs & 6,236 Ayahs with Arabic, pronunciation & Bengali meaning)
 *  - Complete Sahih Bukhari Sharif (All 97 Books & Hadiths 1..7563 + Offline Treasury)
 *  - Complete 5-Waqt Namaz Shikkha Guide (Wudu, Ghusl, Tayammum, Adhan, Rakat Chart, 12 Steps)
 *  - Islamic Shariah & Historical Heritage (Prophets, Seerah, Khulafa-e-Rashideen, Golden Age)
 */
@Composable
fun IslamicDeenHubDialog(
    initialTab: IslamicHubTab,
    onSpeakText: (String) -> Unit,
    onAskGirlfriendToTeach: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF040F0E), IslamicBgDeep, Color(0xFF030B0A))
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding()
                .testTag("islamic_deen_hub_dialog")
        ) {
            // Top Sacred Emerald-Gold Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(IslamicEmerald.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = "ইসলামিক দ্বীনি গাইড",
                            tint = IslamicGold,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "দ্বীনি গাইড • A to Z ইসলাম শিক্ষা",
                            style = MaterialTheme.typography.titleMedium.copy(
                                color = IslamicGold,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "কুরআন (১১৪ সূরা) • সহীহ বুখারী (৯৭ কিতাব) • নামাজ • ইতিহাস",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = IslamicTextSecondary,
                                fontSize = 11.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("islamic_hub_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "বন্ধ করুন",
                        tint = IslamicTextPrimary
                    )
                }
            }

            // 4 Interactive Section Tabs
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(IslamicHubTab.entries) { tab ->
                    val selected = tab == activeTab
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) IslamicEmerald.copy(alpha = 0.28f) else IslamicCardBg,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (selected) IslamicGold else IslamicEmerald.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .clickable { activeTab = tab }
                            .testTag("islamic_tab_${tab.name.lowercase()}")
                    ) {
                        Text(
                            text = tab.titleBn,
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = if (selected) IslamicGold else IslamicTextPrimary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Active Tab Content
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    IslamicHubTab.QURAN -> QuranExplorerTab(
                        onSpeakText = onSpeakText,
                        onAskGirlfriendToTeach = { prompt ->
                            onDismiss()
                            onAskGirlfriendToTeach(prompt)
                        }
                    )

                    IslamicHubTab.BUKHARI -> SahihBukhariExplorerTab(
                        onSpeakText = onSpeakText,
                        onAskGirlfriendToTeach = { prompt ->
                            onDismiss()
                            onAskGirlfriendToTeach(prompt)
                        }
                    )

                    IslamicHubTab.NAMAZ -> NamazShikkhaTab(
                        onSpeakText = onSpeakText,
                        onAskGirlfriendToTeach = { prompt ->
                            onDismiss()
                            onAskGirlfriendToTeach(prompt)
                        }
                    )

                    IslamicHubTab.HISTORY -> IslamicHistoryTab(
                        onSpeakText = onSpeakText,
                        onAskGirlfriendToTeach = { prompt ->
                            onDismiss()
                            onAskGirlfriendToTeach(prompt)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun QuranExplorerTab(
    onSpeakText: (String) -> Unit,
    onAskGirlfriendToTeach: (String) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedSurah by remember { mutableStateOf<QuranSurahMeta?>(null) }
    var ayahs by remember { mutableStateOf<List<QuranAyahItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showAyatAlKursi by remember { mutableStateOf(false) }

    LaunchedEffect(selectedSurah) {
        val surah = selectedSurah ?: return@LaunchedEffect
        errorMsg = null
        val offline = QuranCatalogRepository.getOfflineSurahIfAvailable(surah.number)
        if (offline != null) {
            ayahs = offline
        } else {
            ayahs = emptyList()
        }
        isLoading = true
        val res = QuranCatalogRepository.fetchSurahAyahs(surah.number)
        isLoading = false
        res.onSuccess { ayahs = it }
            .onFailure { err ->
                if (ayahs.isEmpty()) errorMsg = err.message ?: "সূরা লোড করা যায়নি।"
            }
    }

    if (selectedSurah != null) {
        val surah = selectedSurah!!
        Column(modifier = Modifier.fillMaxSize()) {
            // Surah Reader Top Bar
            Surface(
                color = IslamicCardBg,
                border = BorderStroke(1.dp, IslamicGold.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { selectedSurah = null }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "সব সূরায় ফিরে যান",
                            tint = IslamicGold
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${surah.number}. ${surah.banglaName} (${surah.arabicName})",
                            style = MaterialTheme.typography.titleSmall.copy(
                                color = IslamicGold,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Text(
                            text = "${surah.meaningBn} • ${surah.revelationTypeBn} • ${surah.ayahCount} আয়াত • ${surah.juzInfoBn}",
                            style = MaterialTheme.typography.labelSmall.copy(color = IslamicTextSecondary)
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onAskGirlfriendToTeach(
                                "আমাকে পবিত্র কুরআনের ${surah.banglaName} (সূরা নং ${surah.number}) সহজ বাংলায় উচ্চারণ, অর্থ ও মূল শিক্ষা ভালোবেসে শেখাও।"
                            )
                        },
                        border = BorderStroke(1.dp, IslamicEmeraldBright),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "মায়ার কাছে শিখুন",
                            tint = IslamicEmeraldBright,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("শিখুন", color = IslamicEmeraldBright, fontSize = 11.sp)
                    }
                }
            }

            if (isLoading && ayahs.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = IslamicGold)
                        Spacer(Modifier.height(10.dp))
                        Text("সম্পূর্ণ সূরা লোড হচ্ছে...", color = IslamicTextSecondary)
                    }
                }
            } else if (errorMsg != null && ayahs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = errorMsg.orEmpty(),
                            color = IslamicTextPrimary,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                onAskGirlfriendToTeach(
                                    "আমাকে ${surah.banglaName} (সূরা ${surah.number}) এর আরবি, বাংলা উচ্চারণ ও অর্থ শেখাও।"
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = IslamicEmerald)
                        ) {
                            Text("মায়া-কে জিজ্ঞেস করে পড়ো", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(ayahs, key = { it.numberInSurah }) { ayah ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = IslamicCardBg,
                            border = BorderStroke(1.dp, IslamicEmerald.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = IslamicEmerald.copy(alpha = 0.22f)
                                    ) {
                                        Text(
                                            text = "আয়াত ${ayah.numberInSurah}",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = IslamicGold,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        IconButton(
                                            onClick = {
                                                val readAloud = buildString {
                                                    append("${surah.banglaName}, আয়াত ${ayah.numberInSurah}। ")
                                                    if (ayah.pronunciationBnOrEn.isNotBlank()) {
                                                        append("উচ্চারণ: ${ayah.pronunciationBnOrEn}। ")
                                                    }
                                                    append("অর্থ: ${ayah.banglaTranslation}")
                                                }
                                                onSpeakText(readAloud)
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                                contentDescription = "আয়াত শুনুন",
                                                tint = IslamicEmeraldBright,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                onAskGirlfriendToTeach(
                                                    "${surah.banglaName}-এর ${ayah.numberInSurah} নম্বর আয়াতের সহজ বাংলা উচ্চারণ ও তাফসীর বুঝিয়ে দাও।"
                                                )
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoAwesome,
                                                contentDescription = "ব্যাখ্যা জানুন",
                                                tint = IslamicGold,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = ayah.arabicText,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        color = Color.White,
                                        lineHeight = 34.sp,
                                        fontWeight = FontWeight.Medium
                                    ),
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (ayah.pronunciationBnOrEn.isNotBlank()) {
                                    Text(
                                        text = "উচ্চারণ: ${ayah.pronunciationBnOrEn}",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = IslamicGold.copy(alpha = 0.92f),
                                            lineHeight = 19.sp
                                        )
                                    )
                                }
                                Text(
                                    text = ayah.banglaTranslation,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = IslamicTextPrimary,
                                        lineHeight = 22.sp
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    // All 114 Surahs Directory View
    val filteredSurahs = remember(searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) {
            QuranCatalogRepository.allSurahs
        } else {
            QuranCatalogRepository.allSurahs.filter { s ->
                s.number.toString() == q ||
                    s.banglaName.lowercase().contains(q) ||
                    s.englishName.lowercase().contains(q) ||
                    s.meaningBn.lowercase().contains(q) ||
                    s.arabicName.contains(q)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("১১৪ সূরা খুঁজুন (যেমন: ইয়াসীন, বাকারা, ৩৬, Fatiha)...", color = IslamicTextSecondary, fontSize = 13.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = "খুঁজুন", tint = IslamicGold) },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = IslamicTextPrimary,
                unfocusedTextColor = IslamicTextPrimary,
                focusedBorderColor = IslamicGold,
                unfocusedBorderColor = IslamicEmerald.copy(alpha = 0.45f),
                focusedContainerColor = IslamicCardBg,
                unfocusedContainerColor = IslamicCardBg
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .testTag("quran_search_input")
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Quick Offline Ayat-ul-Kursi Banner Card
            item(key = "ayat_al_kursi_card") {
                val kursi = QuranCatalogRepository.ayatAlKursiOffline
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = IslamicCardBgAlt,
                    border = BorderStroke(1.dp, IslamicGold.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAyatAlKursi = !showAyatAlKursi }
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "আয়াতুল কুরসি (সূরা বাকারা ২:২৫৫) — অফলাইন",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    color = IslamicGold,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Text(
                                text = if (showAyatAlKursi) "লুকান ▲" else "পড়ুন ▼",
                                style = MaterialTheme.typography.labelSmall.copy(color = IslamicEmeraldBright)
                            )
                        }
                        if (showAyatAlKursi) {
                            Text(
                                text = kursi.arabicText,
                                style = MaterialTheme.typography.titleMedium.copy(color = Color.White, lineHeight = 30.sp),
                                textAlign = TextAlign.End,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "উচ্চারণ: ${kursi.pronunciationBnOrEn}",
                                style = MaterialTheme.typography.bodySmall.copy(color = IslamicGold)
                            )
                            Text(
                                text = kursi.banglaTranslation,
                                style = MaterialTheme.typography.bodySmall.copy(color = IslamicTextPrimary)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { onSpeakText("আয়াতুল কুরসি। ${kursi.pronunciationBnOrEn}। অর্থ: ${kursi.banglaTranslation}") },
                                    border = BorderStroke(1.dp, IslamicEmeraldBright)
                                ) {
                                    Text("উচ্চারণ শুনুন", color = IslamicEmeraldBright, fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = { onAskGirlfriendToTeach("আমাকে আয়াতুল কুরসি ধীরে ধীরে মুখস্থ করিয়ে দাও এবং এর ফযীলত বলো।") },
                                    border = BorderStroke(1.dp, IslamicGold)
                                ) {
                                    Text("মায়ার সাথে মুখস্থ করো", color = IslamicGold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            items(filteredSurahs, key = { it.number }) { surah ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = IslamicCardBg,
                    border = BorderStroke(1.dp, IslamicEmerald.copy(alpha = 0.28f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { selectedSurah = surah }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(IslamicEmerald.copy(alpha = 0.20f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${surah.number}",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = OrbitronFamily,
                                    color = IslamicGold,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = surah.banglaName,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    color = IslamicTextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Text(
                                text = "${surah.meaningBn} • ${surah.revelationTypeBn} • ${surah.ayahCount} আয়াত",
                                style = MaterialTheme.typography.labelSmall.copy(color = IslamicTextSecondary)
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = surah.arabicName,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    color = IslamicGold,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                            Text(
                                text = surah.juzInfoBn,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = IslamicEmeraldBright,
                                    fontSize = 10.sp
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SahihBukhariExplorerTab(
    onSpeakText: (String) -> Unit,
    onAskGirlfriendToTeach: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var searchQuery by remember { mutableStateOf("") }
    var selectedBook by remember { mutableStateOf<BukhariBookMeta?>(null) }
    var bookHadiths by remember { mutableStateOf<List<BukhariHadithItem>>(emptyList()) }
    var lookedUpHadith by remember { mutableStateOf<BukhariHadithItem?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedBook) {
        val book = selectedBook ?: return@LaunchedEffect
        errorMsg = null
        bookHadiths = emptyList()
        isLoading = true
        val res = SahihBukhariRepository.fetchBookHadiths(book.bookNumber)
        isLoading = false
        res.onSuccess { bookHadiths = it }
            .onFailure { errorMsg = it.message ?: "হাদীস লোড করা যায়নি।" }
    }

    fun lookupByNumberIfPossible() {
        val num = searchQuery.trim().toIntOrNull() ?: return
        if (num !in 1..7563) return
        scope.launch {
            isLoading = true
            errorMsg = null
            val res = SahihBukhariRepository.fetchSingleHadith(num)
            isLoading = false
            res.onSuccess { lookedUpHadith = it }
                .onFailure { errorMsg = it.message }
        }
    }

    if (selectedBook != null) {
        val book = selectedBook!!
        Column(modifier = Modifier.fillMaxSize()) {
            Surface(
                color = IslamicCardBg,
                border = BorderStroke(1.dp, IslamicGold.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { selectedBook = null }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "সব কিতাবে ফিরে যান",
                            tint = IslamicGold
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "কিতাব ${book.bookNumber}: ${book.titleBn}",
                            style = MaterialTheme.typography.titleSmall.copy(
                                color = IslamicGold,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Text(
                            text = "সহীহ বুখারী শরীফ • হাদীস নং ${book.hadithStart}–${book.hadithEnd}",
                            style = MaterialTheme.typography.labelSmall.copy(color = IslamicTextSecondary)
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onAskGirlfriendToTeach(
                                "সহীহ বুখারী শরীফের '${book.titleBn}' (কিতাব ${book.bookNumber}) থেকে সবচেয়ে গুরুত্বপূর্ণ সহীহ হাদীসগুলো সহজ বাংলায় বুঝিয়ে দাও।"
                            )
                        },
                        border = BorderStroke(1.dp, IslamicEmeraldBright),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("শিখুন", color = IslamicEmeraldBright, fontSize = 11.sp)
                    }
                }
            }

            if (isLoading && bookHadiths.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = IslamicGold)
                        Spacer(Modifier.height(10.dp))
                        Text("সহীহ বুখারী হাদীস লোড হচ্ছে...", color = IslamicTextSecondary)
                    }
                }
            } else if (errorMsg != null && bookHadiths.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(errorMsg.orEmpty(), color = IslamicTextPrimary, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                onAskGirlfriendToTeach("সহীহ বুখারী শরীফের '${book.titleBn}' অধ্যায়ের গুরুত্বপূর্ণ হাদীসগুলো আমাকে বলো।")
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = IslamicEmerald)
                        ) {
                            Text("মায়া-কে জিজ্ঞেস করুন", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(bookHadiths, key = { it.hadithNumber }) { hadith ->
                        BukhariHadithCard(
                            hadith = hadith,
                            onSpeakText = onSpeakText,
                            onAskGirlfriendToTeach = onAskGirlfriendToTeach
                        )
                    }
                }
            }
        }
        return
    }

    val filteredBooks = remember(searchQuery) {
        val q = searchQuery.trim().lowercase()
        val num = q.toIntOrNull()
        if (q.isBlank()) {
            SahihBukhariRepository.all97Books
        } else {
            SahihBukhariRepository.all97Books.filter { b ->
                b.titleBn.lowercase().contains(q) ||
                    b.titleEn.lowercase().contains(q) ||
                    b.bookNumber.toString() == q ||
                    (num != null && num in b.hadithStart..b.hadithEnd)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    lookedUpHadith = null
                },
                placeholder = { Text("হাদীস নং (১–৭৫৬৩) বা কিতাব খুঁজুন...", color = IslamicTextSecondary, fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "খুঁজুন", tint = IslamicGold) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { lookupByNumberIfPossible() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = IslamicTextPrimary,
                    unfocusedTextColor = IslamicTextPrimary,
                    focusedBorderColor = IslamicGold,
                    unfocusedBorderColor = IslamicEmerald.copy(alpha = 0.45f),
                    focusedContainerColor = IslamicCardBg,
                    unfocusedContainerColor = IslamicCardBg
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("bukhari_search_input")
            )
            if (searchQuery.trim().toIntOrNull() in 1..7563) {
                Button(
                    onClick = { lookupByNumberIfPossible() },
                    colors = ButtonDefaults.buttonColors(containerColor = IslamicGold),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
                ) {
                    Text("পড়ুন", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            lookedUpHadith?.let { found ->
                item(key = "looked_up_${found.hadithNumber}") {
                    BukhariHadithCard(
                        hadith = found,
                        onSpeakText = onSpeakText,
                        onAskGirlfriendToTeach = onAskGirlfriendToTeach
                    )
                }
            }

            if (searchQuery.isBlank()) {
                item(key = "featured_hadith_header") {
                    Text(
                        text = "দৈনন্দিন প্রিয় সহীহ বুখারী হাদীস (অফলাইন ভান্ডার)",
                        style = MaterialTheme.typography.labelLarge.copy(
                            color = IslamicGold,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                items(SahihBukhariRepository.offlineFeaturedHadiths, key = { "feat_${it.hadithNumber}" }) { h ->
                    BukhariHadithCard(
                        hadith = h,
                        onSpeakText = onSpeakText,
                        onAskGirlfriendToTeach = onAskGirlfriendToTeach
                    )
                }
            }

            item(key = "all_97_books_header") {
                Text(
                    text = "সহীহ বুখারী শরীফ — সম্পূর্ণ ৯৭টি কিতাব (হাদীস ১–৭৫৬৩)",
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = IslamicEmeraldBright,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            items(filteredBooks, key = { "book_${it.bookNumber}" }) { book ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = IslamicCardBg,
                    border = BorderStroke(1.dp, IslamicEmerald.copy(alpha = 0.28f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { selectedBook = book }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(IslamicGold.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${book.bookNumber}",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = OrbitronFamily,
                                    color = IslamicGold,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = book.titleBn,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    color = IslamicTextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Text(
                                text = "${book.titleEn} • হাদীস ${book.hadithStart}–${book.hadithEnd}",
                                style = MaterialTheme.typography.labelSmall.copy(color = IslamicTextSecondary)
                            )
                        }
                        Text(
                            text = "পড়ুন ›",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = IslamicEmeraldBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BukhariHadithCard(
    hadith: BukhariHadithItem,
    onSpeakText: (String) -> Unit,
    onAskGirlfriendToTeach: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = IslamicCardBgAlt,
        border = BorderStroke(1.dp, IslamicGold.copy(alpha = 0.42f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = IslamicEmerald.copy(alpha = 0.22f)
                ) {
                    Text(
                        text = "সহীহ বুখারী #${hadith.hadithNumber} • ${hadith.bookTitleBn}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = IslamicGold,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Row {
                    IconButton(
                        onClick = {
                            onSpeakText("সহীহ বুখারী, হাদীস নম্বর ${hadith.hadithNumber}। ${hadith.banglaText}")
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "হাদীস শুনুন",
                            tint = IslamicEmeraldBright,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            onAskGirlfriendToTeach(
                                "সহীহ বুখারী হাদীস নম্বর ${hadith.hadithNumber} (${hadith.bookTitleBn}) এর সুন্দর ব্যাখ্যা ও বাস্তব জীবনের শিক্ষা আমাকে সহজ বাংলায় বোঝাও।"
                            )
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "ব্যাখ্যা জানুন",
                            tint = IslamicGold,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            if (hadith.arabicText.isNotBlank()) {
                Text(
                    text = hadith.arabicText,
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = Color.White,
                        lineHeight = 30.sp
                    ),
                    textAlign = TextAlign.End,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = hadith.banglaText,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = IslamicTextPrimary,
                    lineHeight = 22.sp
                )
            )
            if (hadith.lessonBn.isNotBlank()) {
                Text(
                    text = "শিক্ষা: ${hadith.lessonBn}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = IslamicEmeraldBright,
                        fontWeight = FontWeight.Medium
                    )
                )
            }
        }
    }
}
