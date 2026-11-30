package com.example.core.comms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale

private const val TAG = "ContactsLookupHelper"

data class ContactCandidate(
    val id: String,
    val displayName: String,
    val rawNumber: String,
    val normalizedNumber: String,   // e.g. +919876543210
    val whatsAppApiNumber: String,  // e.g. 919876543210 (digits only for api.whatsapp.com/send)
    val phoneLabel: String = "Mobile"
)

data class ContactLookupOutcome(
    val permissionGranted: Boolean,
    val matches: List<ContactCandidate> = emptyList(),
    val directNumberUsed: Boolean = false
)

/**
 * Cleans spaces, dashes, and formatting from phone numbers and automatically prepends
 * the default country code (+91) when no international prefix is present.
 */
object PhoneNumberNormalizer {

    data class NormalizedPhone(
        val withPlus: String,
        val digitsOnly: String
    )

    fun normalize(rawPhone: String, defaultCountryCode: String = "+91"): NormalizedPhone {
        val trimmed = rawPhone.trim()
        val hasLeadingPlus = trimmed.startsWith("+")
        val cleanedDigits = trimmed.filter { it.isDigit() }
        val defaultDigits = defaultCountryCode.filter { it.isDigit() }.ifBlank { "91" }

        if (cleanedDigits.isEmpty()) {
            return NormalizedPhone("", "")
        }

        val finalDigits = when {
            hasLeadingPlus -> cleanedDigits
            cleanedDigits.startsWith("00") && cleanedDigits.length > 4 -> cleanedDigits.drop(2)
            cleanedDigits.startsWith("0") && cleanedDigits.length == 11 -> defaultDigits + cleanedDigits.drop(1)
            cleanedDigits.length == 10 -> defaultDigits + cleanedDigits
            cleanedDigits.length in 11..15 && cleanedDigits.startsWith(defaultDigits) -> cleanedDigits
            cleanedDigits.length < 10 -> defaultDigits + cleanedDigits
            else -> cleanedDigits
        }

        return NormalizedPhone(
            withPlus = "+$finalDigits",
            digitsOnly = finalDigits
        )
    }

    fun looksLikePhoneNumber(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return false
        val digitCount = trimmed.count { it.isDigit() }
        val hasLetters = trimmed.any { it.isLetter() }
        return !hasLetters && digitCount >= 7
    }
}

/**
 * Queries Android `ContactsContract` safely using `READ_CONTACTS` to match spoken Bangla/English
 * contact names and normalize their phone numbers for WhatsApp messaging.
 */
object ContactsLookupHelper {

    fun hasReadContactsPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun findContacts(
        context: Context,
        nameOrNumberQuery: String,
        defaultCountryCode: String = "+91"
    ): ContactLookupOutcome {
        val cleanQuery = nameOrNumberQuery
            .trim()
            .removeSuffix("-কে")
            .removeSuffix("কে")
            .trim(' ', '-', ',', '.', ':', '"', '\'')

        if (cleanQuery.isBlank()) {
            return ContactLookupOutcome(permissionGranted = hasReadContactsPermission(context))
        }

        // Direct phone number spoken or typed — no contact query required
        if (PhoneNumberNormalizer.looksLikePhoneNumber(cleanQuery)) {
            val norm = PhoneNumberNormalizer.normalize(cleanQuery, defaultCountryCode)
            if (norm.digitsOnly.isNotBlank()) {
                return ContactLookupOutcome(
                    permissionGranted = true,
                    directNumberUsed = true,
                    matches = listOf(
                        ContactCandidate(
                            id = "direct_${norm.digitsOnly}",
                            displayName = norm.withPlus,
                            rawNumber = cleanQuery,
                            normalizedNumber = norm.withPlus,
                            whatsAppApiNumber = norm.digitsOnly,
                            phoneLabel = "Direct Number"
                        )
                    )
                )
            }
        }

        if (!hasReadContactsPermission(context)) {
            return ContactLookupOutcome(permissionGranted = false)
        }

        val queryLower = cleanQuery.lowercase(Locale.ROOT)
        val queryTokens = queryLower.split(Regex("\\s+")).filter { it.isNotBlank() }

        val exactMatches = LinkedHashMap<String, ContactCandidate>()
        val startsWithMatches = LinkedHashMap<String, ContactCandidate>()
        val wordMatches = LinkedHashMap<String, ContactCandidate>()
        val containsMatches = LinkedHashMap<String, ContactCandidate>()

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone._ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL
        )

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone._ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)

                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    val rawNum = if (numIdx >= 0) cursor.getString(numIdx)?.trim().orEmpty() else ""
                    if (name.isBlank() || rawNum.isBlank()) continue

                    val nameLower = name.lowercase(Locale.ROOT)
                    val norm = PhoneNumberNormalizer.normalize(rawNum, defaultCountryCode)
                    if (norm.digitsOnly.length < 7) continue

                    val dedupKey = "${nameLower}|${norm.digitsOnly}"
                    val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    val customLabel = if (labelIdx >= 0) cursor.getString(labelIdx) else null
                    val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                        context.resources,
                        type,
                        customLabel
                    )?.toString()?.ifBlank { "Mobile" } ?: "Mobile"

                    val candidate = ContactCandidate(
                        id = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else dedupKey,
                        displayName = name,
                        rawNumber = rawNum,
                        normalizedNumber = norm.withPlus,
                        whatsAppApiNumber = norm.digitsOnly,
                        phoneLabel = label
                    )

                    val nameWords = nameLower.split(Regex("\\s+"))
                    when {
                        nameLower == queryLower -> exactMatches.putIfAbsent(dedupKey, candidate)
                        nameLower.startsWith(queryLower) -> startsWithMatches.putIfAbsent(dedupKey, candidate)
                        queryTokens.all { tok -> nameWords.any { w -> w.startsWith(tok) } } -> {
                            wordMatches.putIfAbsent(dedupKey, candidate)
                        }
                        nameLower.contains(queryLower) -> containsMatches.putIfAbsent(dedupKey, candidate)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Contacts query failed", e)
        }

        val ordered = when {
            exactMatches.isNotEmpty() -> exactMatches.values.toList()
            startsWithMatches.isNotEmpty() -> (startsWithMatches.values + wordMatches.values)
                .distinctBy { "${it.displayName.lowercase(Locale.ROOT)}|${it.whatsAppApiNumber}" }
            wordMatches.isNotEmpty() -> wordMatches.values.toList()
            else -> containsMatches.values.toList()
        }.take(10)

        return ContactLookupOutcome(
            permissionGranted = true,
            matches = ordered
        )
    }
}
