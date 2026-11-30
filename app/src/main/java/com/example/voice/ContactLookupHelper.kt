package com.example.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.min

data class ContactMatch(
    val displayName: String,
    val phoneNumber: String,
    val whatsappDigits: String,
    val score: Int,
    val sourceLabel: String = "Phone",
    val emailAddress: String? = null
)

object ContactPhoneMath {
    private val NON_DIAL_REGEX = Regex("""[^0-9+*#]""")
    private val NON_DIGIT_REGEX = Regex("""[^0-9]""")

    fun normalizeDialNumber(raw: String): String {
        val trimmed = raw.trim()
        val hasPlus = trimmed.startsWith("+")
        val cleaned = trimmed.replace(NON_DIAL_REGEX, "")
        val body = cleaned.replace("+", "")
        return if (hasPlus && body.isNotEmpty()) "+$body" else body
    }

    fun toWhatsAppDigits(rawPhone: String, localeCountryIso: String? = Locale.getDefault().country): String {
        val trimmed = rawPhone.trim()
        val hadPlus = trimmed.startsWith("+")
        var digits = trimmed.replace(NON_DIGIT_REGEX, "")
        if (digits.isEmpty()) return ""

        if (hadPlus) {
            return digits
        }
        if (digits.startsWith("00") && digits.length > 6) {
            digits = digits.drop(2)
            return digits
        }

        val country = localeCountryIso?.uppercase(Locale.US).orEmpty()
        if (digits.startsWith("0") && digits.length >= 10) {
            val stripped = digits.dropWhile { it == '0' }
            if (stripped.length == 10) {
                return when (country) {
                    "IN" -> "91$stripped"
                    "US", "CA" -> "1$stripped"
                    else -> stripped
                }
            }
            return stripped
        }

        if (digits.length == 10) {
            return when (country) {
                "IN" -> "91$digits"
                "US", "CA" -> "1$digits"
                else -> digits
            }
        }

        return digits
    }

    /**
     * Phonetic skeleton that normalizes common speech-to-text spelling differences
     * in Indian, Tamil, and English names (e.g., "Prasanth" <-> "Prashant", "Karthik" <-> "Kartik").
     */
    fun phoneticSkeleton(raw: String): String {
        val cleaned = raw.lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9]"""), "")
            .replace("ph", "f")
            .replace("sh", "s")
            .replace("th", "t")
            .replace("dh", "d")
            .replace("bh", "b")
            .replace("kh", "k")
            .replace("gh", "g")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("aa", "a")
            .replace("v", "w")
            .replace("z", "s")
        if (cleaned.length <= 2) return cleaned
        val first = cleaned.first()
        val tail = cleaned.drop(1).replace(Regex("""[aeiouyh]"""), "")
        val collapsed = buildString {
            append(first)
            for (ch in tail) {
                if (lastOrNull() != ch) append(ch)
            }
        }
        return collapsed
    }

    fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    fun scoreContactMatch(displayName: String, rawQuery: String): Int {
        val name = displayName.trim().lowercase(Locale.US)
        val query = rawQuery.trim().lowercase(Locale.US)
        if (name.isEmpty() || query.isEmpty()) return 0

        if (name == query) return 100
        if (name.startsWith(query)) return 85

        val nameWords = name.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (nameWords.any { it == query }) return 80
        if (nameWords.any { it.startsWith(query) }) return 75
        if (name.contains(query)) return 60

        val queryTokens = query.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (queryTokens.isNotEmpty() && queryTokens.all { token -> name.contains(token) }) {
            return 55
        }

        // Phonetic & fuzzy voice ASR match for saved phone and Google/Gmail contacts
        val querySkel = phoneticSkeleton(query)
        val fullNameSkel = phoneticSkeleton(name)
        if (querySkel.length >= 3) {
            if (fullNameSkel == querySkel || fullNameSkel.startsWith(querySkel)) {
                return 52
            }
            for (word in nameWords) {
                val wordSkel = phoneticSkeleton(word)
                if (wordSkel == querySkel || wordSkel.startsWith(querySkel)) {
                    return 50
                }
                if (query.length >= 4 && word.length >= 4) {
                    val dist = levenshteinDistance(word, query)
                    val maxAllowed = if (query.length >= 7) 2 else 1
                    if (dist <= maxAllowed) return 46
                }
            }
        }
        return 0
    }
}

object ContactLookupHelper {
    private const val TAG = "ContactLookupHelper"

    fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

    fun hasCallPhonePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

    fun findMatchingContacts(
        context: Context,
        rawQuery: String,
        limit: Int = 5
    ): List<ContactMatch> {
        val query = rawQuery.trim()
        if (query.isEmpty() || !hasContactsPermission(context)) {
            return emptyList()
        }

        val localeCountry = Locale.getDefault().country
        val matches = mutableListOf<ContactMatch>()
        val emailsByContactId = mutableMapOf<Long, String>()
        val aliasesByContactId = mutableMapOf<Long, MutableList<String>>()
        val emailFallbackRows = mutableListOf<Triple<Long, String, String>>()

        // 1. Collect Google / Gmail emails & nicknames linked to contacts
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Email.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY,
                    ContactsContract.CommonDataKinds.Email.ADDRESS,
                    ContactsContract.RawContacts.ACCOUNT_TYPE
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY)
                val addrIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.ADDRESS)
                val accIdx = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)
                while (cursor.moveToNext()) {
                    val cid = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    val email = if (addrIdx >= 0) cursor.getString(addrIdx)?.trim().orEmpty() else ""
                    val accType = if (accIdx >= 0) cursor.getString(accIdx).orEmpty() else ""
                    if (email.isNotEmpty()) {
                        emailsByContactId.putIfAbsent(cid, email)
                        val labelName = name.ifBlank { email.substringBefore("@") }
                        emailFallbackRows.add(
                            Triple(
                                cid,
                                labelName,
                                if (accType.contains("google", ignoreCase = true)) "Gmail Contact" else "Email Contact"
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Email contact lookup skipped: ${e.message}")
        }

        // 2. Collect Nicknames / Organization aliases so voice calls by nickname work
        try {
            val aliasProjection = arrayOf(
                ContactsContract.Data.CONTACT_ID,
                ContactsContract.Data.MIMETYPE,
                ContactsContract.CommonDataKinds.Nickname.NAME
            )
            val selection = "${ContactsContract.Data.MIMETYPE} IN (?, ?)"
            val selectionArgs = arrayOf(
                ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE
            )
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                aliasProjection,
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.Data.CONTACT_ID)
                val valIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Nickname.NAME)
                while (cursor.moveToNext()) {
                    val cid = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val alias = if (valIdx >= 0) cursor.getString(valIdx)?.trim().orEmpty() else ""
                    if (alias.isNotEmpty()) {
                        aliasesByContactId.getOrPut(cid) { mutableListOf() }.add(alias)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Alias lookup skipped: ${e.message}")
        }

        // 3. Query all Phone numbers (including synced Google/Gmail Contacts & local device contacts)
        val matchedContactIds = mutableSetOf<Long>()
        val phoneProjection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.RawContacts.ACCOUNT_TYPE
        )

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                phoneProjection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val accIdx = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)

                while (cursor.moveToNext()) {
                    val cid = if (idIdx >= 0) cursor.getLong(idIdx) else -1L
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    val rawNum = if (numIdx >= 0) cursor.getString(numIdx)?.trim().orEmpty() else ""
                    val accType = if (accIdx >= 0) cursor.getString(accIdx).orEmpty() else ""
                    if (name.isEmpty() || rawNum.isEmpty()) continue

                    val email = if (cid >= 0) emailsByContactId[cid] else null
                    val aliases = if (cid >= 0) aliasesByContactId[cid].orEmpty() else emptyList()
                    val bestScore = maxOf(
                        ContactPhoneMath.scoreContactMatch(name, query),
                        aliases.maxOfOrNull { ContactPhoneMath.scoreContactMatch(it, query) } ?: 0,
                        email?.substringBefore("@")?.let { ContactPhoneMath.scoreContactMatch(it, query) } ?: 0
                    )
                    if (bestScore <= 0) continue

                    val dialNumber = ContactPhoneMath.normalizeDialNumber(rawNum)
                    val waDigits = ContactPhoneMath.toWhatsAppDigits(rawNum, localeCountry)
                    if (dialNumber.isBlank()) continue

                    if (cid >= 0) matchedContactIds.add(cid)
                    val sourceLabel = if (accType.contains("google", ignoreCase = true)) {
                        "Google Contact"
                    } else {
                        "Phone"
                    }

                    matches.add(
                        ContactMatch(
                            displayName = name,
                            phoneNumber = dialNumber,
                            whatsappDigits = waDigits,
                            score = bestScore,
                            sourceLabel = sourceLabel,
                            emailAddress = email
                        )
                    )
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "READ_CONTACTS permission missing while querying contacts", e)
            return emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Contact query failed", e)
            return emptyList()
        }

        // 4. If no phone-backed match was found, include Gmail/Email-only contact matches so user sees why
        if (matches.isEmpty()) {
            for ((cid, labelName, sourceLabel) in emailFallbackRows) {
                if (cid in matchedContactIds) continue
                val email = emailsByContactId[cid] ?: continue
                val emailPrefix = email.substringBefore("@")
                val score = maxOf(
                    ContactPhoneMath.scoreContactMatch(labelName, query),
                    ContactPhoneMath.scoreContactMatch(emailPrefix, query)
                )
                if (score > 0) {
                    matches.add(
                        ContactMatch(
                            displayName = labelName,
                            phoneNumber = "",
                            whatsappDigits = "",
                            score = score - 5,
                            sourceLabel = sourceLabel,
                            emailAddress = email
                        )
                    )
                }
            }
        }

        return matches
            .sortedWith(compareByDescending<ContactMatch> { it.score }.thenBy { it.displayName.length })
            .distinctBy { it.whatsappDigits.ifBlank { it.phoneNumber.ifBlank { it.emailAddress ?: it.displayName } } }
            .take(limit)
    }
}
