package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.islamic.NamazAndIslamicHistoryData

/**
 * Complete 5-Waqt Namaz Shikkha Guide tab inside IslamicDeenHubDialog:
 *  - 5-Waqt + Witr + Jumma Rakat Chart & Farz/Wajib rules
 *  - Wudu, Ghusl, Tayammum & Adhan step-by-step with Arabic + pronunciation + meaning
 *  - Step 1 to Step 12 practical prayer guide (Sana, Ruku, Sajdah, Tashahhud, Durood, Dua Masura, Qunoot, Salam)
 */
@Composable
internal fun NamazShikkhaTab(
    onSpeakText: (String) -> Unit,
    onAskGirlfriendToTeach: (String) -> Unit
) {
    var subSection by remember { mutableIntStateOf(0) } // 0 = ধাপে ধাপে নামাজ, 1 = ৫ ওয়াক্ত রাকাত, 2 = ওযু ও পবিত্রতা

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                0 to "ধাপে ধাপে নামাজ (১–১২)",
                1 to "৫ ওয়াক্ত রাকাত",
                2 to "ওযু ও পবিত্রতা"
            ).forEach { (idx, label) ->
                val selected = subSection == idx
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) IslamicGold.copy(alpha = 0.22f) else IslamicCardBg,
                    border = BorderStroke(1.dp, if (selected) IslamicGold else IslamicEmerald.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { subSection = idx }
                        .testTag("namaz_subtab_$idx")
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (selected) IslamicGold else IslamicTextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        ),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (subSection) {
                0 -> {
                    items(NamazAndIslamicHistoryData.stepByStepNamazGuide, key = { it.stepNumber }) { step ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = IslamicCardBg,
                            border = BorderStroke(1.dp, IslamicEmerald.copy(alpha = 0.42f)),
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
                                    Text(
                                        text = step.titleBn,
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            color = IslamicGold,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row {
                                        IconButton(
                                            onClick = {
                                                onSpeakText("${step.titleBn}। ${step.postureBn} উচ্চারণ: ${step.pronunciationBn}। অর্থ: ${step.meaningBn}")
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                                contentDescription = "ধাপটি শুনুন",
                                                tint = IslamicEmeraldBright,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                onAskGirlfriendToTeach(
                                                    "নামাজের '${step.titleBn}' আমাকে সহজ বাংলায় প্র্যাকটিক্যালি শেখাও এবং উচ্চারণ অনুশীলন করাও।"
                                                )
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoAwesome,
                                                contentDescription = "মায়ার সাথে অনুশীলন",
                                                tint = IslamicGold,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = step.postureBn,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = IslamicTextSecondary,
                                        lineHeight = 19.sp
                                    )
                                )
                                Text(
                                    text = step.arabicText,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        color = Color.White,
                                        lineHeight = 30.sp
                                    ),
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "উচ্চারণ: ${step.pronunciationBn}",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = IslamicGold,
                                        lineHeight = 20.sp
                                    )
                                )
                                Text(
                                    text = "অর্থ: ${step.meaningBn}",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = IslamicTextPrimary,
                                        lineHeight = 20.sp
                                    )
                                )
                            }
                        }
                    }
                }

                1 -> {
                    items(NamazAndIslamicHistoryData.fiveWaqtSchedules, key = { it.nameBn }) { waqt ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = IslamicCardBgAlt,
                            border = BorderStroke(1.dp, IslamicGold.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = waqt.nameBn,
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            color = IslamicGold,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = IslamicEmerald.copy(alpha = 0.25f)
                                    ) {
                                        Text(
                                            text = waqt.totalRakatLabel,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = IslamicEmeraldBright,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "সময়: ${waqt.timeWindowBn}",
                                    style = MaterialTheme.typography.bodySmall.copy(color = IslamicTextSecondary)
                                )
                                Text(
                                    text = "রাকাত: ${waqt.rakatBreakdownBn}",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = IslamicTextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                                Text(
                                    text = waqt.tipBn,
                                    style = MaterialTheme.typography.bodySmall.copy(color = IslamicEmeraldBright)
                                )
                            }
                        }
                    }

                    item(key = "farz_wajib_summary") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = IslamicCardBg,
                            border = BorderStroke(1.dp, IslamicEmerald.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "নামাজের ফরজ (১৩টি) ও ওয়াজিবসমূহ",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        color = IslamicGold,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                NamazAndIslamicHistoryData.namazFarzAndWajibSummary.forEach { line ->
                                    Text(
                                        text = "• $line",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = IslamicTextPrimary,
                                            lineHeight = 20.sp
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    items(NamazAndIslamicHistoryData.purificationGuides, key = { it.titleBn }) { guide ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = IslamicCardBg,
                            border = BorderStroke(1.dp, IslamicEmerald.copy(alpha = 0.42f)),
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
                                    Text(
                                        text = guide.titleBn,
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            color = IslamicGold,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            val speech = buildString {
                                                append("${guide.titleBn}। ${guide.summaryBn} ")
                                                append(guide.stepsBn.joinToString(" "))
                                                if (guide.pronunciationBn.isNotBlank()) {
                                                    append(" দোয়া: ${guide.pronunciationBn}")
                                                }
                                            }
                                            onSpeakText(speech)
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                            contentDescription = "নিয়ম শুনুন",
                                            tint = IslamicEmeraldBright,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = guide.summaryBn,
                                    style = MaterialTheme.typography.bodySmall.copy(color = IslamicTextSecondary)
                                )
                                guide.stepsBn.forEach { stepLine ->
                                    Text(
                                        text = stepLine,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = IslamicTextPrimary,
                                            lineHeight = 20.sp
                                        )
                                    )
                                }
                                if (guide.arabicDua.isNotBlank()) {
                                    Text(
                                        text = guide.arabicDua,
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            color = Color.White,
                                            lineHeight = 30.sp
                                        ),
                                        textAlign = TextAlign.End,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text(
                                        text = "উচ্চারণ: ${guide.pronunciationBn}",
                                        style = MaterialTheme.typography.bodySmall.copy(color = IslamicGold)
                                    )
                                    Text(
                                        text = "অর্থ: ${guide.meaningBn}",
                                        style = MaterialTheme.typography.bodySmall.copy(color = IslamicEmeraldBright)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Complete Islamic Shariah & Historical Heritage tab inside IslamicDeenHubDialog.
 */
@Composable
internal fun IslamicHistoryTab(
    onSpeakText: (String) -> Unit,
    onAskGirlfriendToTeach: (String) -> Unit
) {
    var expandedId by remember { mutableStateOf(NamazAndIslamicHistoryData.islamicHistoryChapters.first().id) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(NamazAndIslamicHistoryData.islamicHistoryChapters, key = { it.id }) { chapter ->
            val isExpanded = expandedId == chapter.id
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isExpanded) IslamicCardBgAlt else IslamicCardBg,
                border = BorderStroke(
                    1.dp,
                    if (isExpanded) IslamicGold.copy(alpha = 0.65f) else IslamicEmerald.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expandedId = if (isExpanded) "" else chapter.id }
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
                                text = "${chapter.categoryBn} • ${chapter.eraLabelBn}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = IslamicEmeraldBright,
                                    fontWeight = FontWeight.Bold
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Text(
                            text = if (isExpanded) "▲" else "▼",
                            color = IslamicGold,
                            fontSize = 12.sp
                        )
                    }

                    Text(
                        text = chapter.titleBn,
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = IslamicGold,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = chapter.summaryBn,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = IslamicTextPrimary,
                            lineHeight = 20.sp
                        )
                    )

                    if (isExpanded) {
                        Spacer(Modifier.height(2.dp))
                        chapter.keyPointsBn.forEach { pt ->
                            Text(
                                text = "• $pt",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = IslamicTextPrimary,
                                    lineHeight = 20.sp
                                )
                            )
                        }
                        Text(
                            text = "মূল শিক্ষা: ${chapter.lessonBn}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = IslamicGold,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onSpeakText("${chapter.titleBn}। ${chapter.summaryBn} ${chapter.keyPointsBn.joinToString(" ")}")
                                },
                                border = BorderStroke(1.dp, IslamicEmeraldBright),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "ইতিহাস শুনুন",
                                    tint = IslamicEmeraldBright,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("শুনুন", color = IslamicEmeraldBright, fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    onAskGirlfriendToTeach(
                                        "আমাকে '${chapter.titleBn}' সম্পর্কে আরও গভীর ও সুন্দরভাবে ঐতিহাসিক গল্পের মতো বাংলায় শোনাও।"
                                    )
                                },
                                border = BorderStroke(1.dp, IslamicGold),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = "বিস্তারিত গল্প জানুন",
                                    tint = IslamicGold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("বিস্তারিত জানো", color = IslamicGold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
