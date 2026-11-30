package com.example

import com.example.ai.DailyRoutineVoiceAction
import com.example.ai.GroundingMode
import com.example.ai.LeviAiService
import com.example.ai.LeviCommandIntent
import com.example.ai.MediaStudioService
import com.example.data.AppReleaseConfig
import com.example.data.AppUpdateEvaluator
import com.example.voice.ContactPhoneMath
import com.example.voice.DailyScheduleConfig
import com.example.voice.DailyScheduleItem
import com.example.voice.DailyScheduleKind
import com.example.voice.DailyScheduleMath
import com.example.voice.MealAnchor
import com.example.voice.TouchActionType
import com.example.voice.VoicePrintMath
import com.example.voice.WakePhraseMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.sin

class LeviVoiceAndRouterTest {

    private fun synthesizeVoicePcm(
        durationSec: Double = 1.2,
        amplitude: Double = 0.4,
        harmonics: List<Pair<Double, Double>>
    ): ShortArray {
        val sampleRate = 16000
        val count = (sampleRate * durationSec).toInt()
        return ShortArray(count) { i ->
            val t = i.toDouble() / sampleRate
            var sample = 0.0
            for ((freq, weight) in harmonics) {
                sample += weight * sin(2.0 * PI * freq * t)
            }
            (sample * amplitude * 16000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    @Test
    fun `production VoicePrintMath matches enrolled speaker across volumes and rejects distinct speaker`() {
        val ownerHarmonics = listOf(120.0 to 1.0, 480.0 to 0.7, 1500.0 to 0.35)
        val intruderHarmonics = listOf(280.0 to 0.25, 920.0 to 0.85, 2700.0 to 1.0, 3150.0 to 0.8)

        val enrollVectors = listOf(
            synthesizeVoicePcm(amplitude = 0.55, harmonics = ownerHarmonics),
            synthesizeVoicePcm(amplitude = 0.45, harmonics = ownerHarmonics),
            synthesizeVoicePcm(amplitude = 0.65, harmonics = ownerHarmonics)
        ).mapNotNull { VoicePrintMath.extractAcousticVector(it) }

        assertEquals(3, enrollVectors.size)
        val centroid = VoicePrintMath.computeCentroid(enrollVectors)
        assertNotNull(centroid)

        // Same speaker speaking more quietly should pass
        val quieterOwnerPcm = synthesizeVoicePcm(amplitude = 0.15, harmonics = ownerHarmonics)
        val (ownerApproved, ownerScore) = VoicePrintMath.verifyAgainstVector(centroid!!, quieterOwnerPcm)
        assertTrue("Expected owner match >= 0.72, was $ownerScore", ownerApproved)
        assertTrue(ownerScore >= VoicePrintMath.VERIFY_THRESHOLD)

        // Distinct voice profile should be rejected
        val intruderPcm = synthesizeVoicePcm(amplitude = 0.55, harmonics = intruderHarmonics)
        val (intruderApproved, intruderScore) = VoicePrintMath.verifyAgainstVector(centroid, intruderPcm)
        assertFalse("Expected intruder rejection (< 0.72), was $intruderScore", intruderApproved)

        // Pure silence should be rejected cleanly with 0 score
        val silence = ShortArray(16000) { 0 }
        val (silenceApproved, silenceScore) = VoicePrintMath.verifyAgainstVector(centroid, silence)
        assertFalse(silenceApproved)
        assertEquals(0f, silenceScore, 0.0001f)
    }

    @Test
    fun `production VoicePrintMath encodeWav produces valid RIFF header`() {
        val wav = VoicePrintMath.encodeWav(ShortArray(400) { 100 })
        assertEquals(44 + 800, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
    }

    @Test
    fun `local command pre-router accurately routes apps calls alarms timers and messages`() {
        val ai = LeviAiService()

        val insta = ai.tryLocalCommandMatch("Hey Levi open instagram", "Hey Levi")
        assertTrue(insta is LeviCommandIntent.OpenAppOrUrl)
        assertEquals("instagram", (insta as LeviCommandIntent.OpenAppOrUrl).target)

        val wa = ai.tryLocalCommandMatch("open whatsapp", "Hey Levi")
        assertTrue(wa is LeviCommandIntent.OpenAppOrUrl)
        assertEquals("whatsapp", (wa as LeviCommandIntent.OpenAppOrUrl).target)

        val call = ai.tryLocalCommandMatch("call +15551234567", "Hey Levi")
        assertTrue(call is LeviCommandIntent.DialPhone)
        assertEquals("+15551234567", (call as LeviCommandIntent.DialPhone).phoneNumber)

        val timer = ai.tryLocalCommandMatch("set a timer for 5 minutes", "Hey Levi")
        assertTrue(timer is LeviCommandIntent.SetTimer)
        assertEquals(300, (timer as LeviCommandIntent.SetTimer).seconds)

        val alarm = ai.tryLocalCommandMatch("set alarm for 6:30 am", "Hey Levi")
        assertTrue(alarm is LeviCommandIntent.SetAlarm)
        assertEquals(6, (alarm as LeviCommandIntent.SetAlarm).hour)
        assertEquals(30, alarm.minute)

        val readWa = ai.tryLocalCommandMatch("read my whatsapp messages", "Hey Levi")
        assertTrue(readWa is LeviCommandIntent.ReadMessages)
        assertEquals("WhatsApp", (readWa as LeviCommandIntent.ReadMessages).appFilter)

        val general = ai.tryLocalCommandMatch("what is a good pasta recipe for dinner", "Hey Levi")
        assertNull(general)
    }

    @Test
    fun `grounding classifier routes search, maps, override, and general prompts accurately`() {
        assertEquals(
            GroundingMode.GOOGLE_MAPS,
            LeviAiService.classifyGroundingMode("Find coffee shops near me")
        )
        assertEquals(
            GroundingMode.GOOGLE_SEARCH,
            LeviAiService.classifyGroundingMode("What is the latest weather forecast today?")
        )
        assertEquals(
            GroundingMode.NONE,
            LeviAiService.classifyGroundingMode("Write a bedtime story about a brave owl")
        )
        assertEquals(
            GroundingMode.GOOGLE_MAPS,
            LeviAiService.classifyGroundingMode("Explain photosynthesis", GroundingMode.GOOGLE_MAPS)
        )
    }

    @Test
    fun `buildGroundingBundle parses, deduplicates, and formats web and maps sources`() {
        val bundle = LeviAiService.buildGroundingBundle(
            mode = GroundingMode.GOOGLE_MAPS,
            webItems = listOf(
                Triple("https://example.com/guide", "City Food Guide", "example.com"),
                Triple("https://example.com/guide", "Duplicate", "example.com"),
                Triple("   ", "Blank URI ignored", "example.com")
            ),
            mapsItems = listOf(
                Triple("https://maps.google.com/?cid=123", "Noodle House", "places/abc"),
                Triple("", "Coffee Corner", "places/def")
            ),
            searchWidgetHtml = "<div>chip</div>"
        )

        assertEquals(1, bundle.webSources.size)
        assertEquals("City Food Guide", bundle.webSources.first().title)
        assertEquals("example.com", bundle.webSources.first().domain)
        assertEquals(2, bundle.mapsSources.size)
        assertEquals("Noodle House", bundle.mapsSources[0].title)
        assertEquals("places/abc", bundle.mapsSources[0].placeId)
        assertTrue(bundle.mapsSources[1].uri.contains("Coffee+Corner"))
        assertEquals("<div>chip</div>", bundle.searchWidgetHtml)
        assertTrue(bundle.hasSources)
    }

    @Test
    fun `wake calls and greetings resolve locally without consuming AI quota`() {
        val ai = LeviAiService()

        val wakeOnly = ai.tryLocalCommandMatch("hey levi", "Hey Levi")
        assertTrue(wakeOnly is LeviCommandIntent.LocalReply)

        val greeting = ai.tryLocalCommandMatch("hello", "Hey Levi")
        assertTrue(greeting is LeviCommandIntent.LocalReply)

        val thanks = ai.tryLocalCommandMatch("thank you!", "Hey Levi")
        assertTrue(thanks is LeviCommandIntent.LocalReply)
    }

    @Test
    fun `intent router skips redundant AI call for conversational questions and formats quota errors cleanly`() {
        assertFalse(LeviAiService.shouldRunIntentRouter("What is the capital of France?", emptyList()))
        assertFalse(
            LeviAiService.shouldRunIntentRouter(
                "Find open restaurants",
                emptyList(),
                GroundingMode.GOOGLE_MAPS
            )
        )
        assertTrue(LeviAiService.shouldRunIntentRouter("open instagram and post", emptyList()))
        assertTrue(LeviAiService.shouldRunIntentRouter("add grocery task for milk", emptyList()))

        val quotaErr = IllegalStateException("Quota exceeded for metric generate_content_free_tier_requests")
        assertTrue(LeviAiService.isQuotaError(quotaErr))
        assertTrue(LeviAiService.formatFriendlyAiError(quotaErr).contains("Settings"))
    }

    @Test
    fun `contact calling and whatsapp recipient message routing work offline without API calls`() {
        val ai = LeviAiService()

        val callMom = ai.tryLocalCommandMatch("Hey Levi call Mom please", "Hey Levi")
        assertTrue(callMom is LeviCommandIntent.DialPhone)
        assertEquals("", (callMom as LeviCommandIntent.DialPhone).phoneNumber)
        assertEquals("Mom", callMom.contactLabel)

        val makeCall = ai.tryLocalCommandMatch("make a call to Rahul Sharma", "Hey Levi")
        assertTrue(makeCall is LeviCommandIntent.DialPhone)
        assertEquals("Rahul Sharma", (makeCall as LeviCommandIntent.DialPhone).contactLabel)

        val waSendTo = ai.tryLocalCommandMatch("send whatsapp to Mom saying I reached home", "Hey Levi")
        assertTrue(waSendTo is LeviCommandIntent.OpenAppOrUrl)
        assertEquals("whatsapp", (waSendTo as LeviCommandIntent.OpenAppOrUrl).target)
        assertEquals("Mom", waSendTo.recipientQuery)
        assertEquals("I reached home", waSendTo.prefillMessage)

        val waMsgOn = ai.tryLocalCommandMatch("message Rahul on whatsapp hello buddy", "Hey Levi")
        assertTrue(waMsgOn is LeviCommandIntent.OpenAppOrUrl)
        assertEquals("Rahul", (waMsgOn as LeviCommandIntent.OpenAppOrUrl).recipientQuery)
        assertEquals("hello buddy", waMsgOn.prefillMessage)

        val waOpenChat = ai.tryLocalCommandMatch("open whatsapp chat with John", "Hey Levi")
        assertTrue(waOpenChat is LeviCommandIntent.OpenAppOrUrl)
        assertEquals("John", (waOpenChat as LeviCommandIntent.OpenAppOrUrl).recipientQuery)
        assertNull(waOpenChat.prefillMessage)

        val waOpenAndMsg = ai.tryLocalCommandMatch("open whatsapp and message Priya saying call me", "Hey Levi")
        assertTrue(waOpenAndMsg is LeviCommandIntent.OpenAppOrUrl)
        assertEquals("Priya", (waOpenAndMsg as LeviCommandIntent.OpenAppOrUrl).recipientQuery)
        assertEquals("call me", waOpenAndMsg.prefillMessage)

        val followUp = ai.parseFollowUpWhatsAppCommand("send dinner is ready to Mom")
        assertNotNull(followUp)
        assertEquals("Mom", followUp!!.recipientQuery)
        assertEquals("dinner is ready", followUp.prefillMessage)
    }

    @Test
    fun `ContactPhoneMath normalizes dial numbers, WhatsApp digits, and ranks contact names`() {
        assertEquals("+919876543210", ContactPhoneMath.normalizeDialNumber("+91 98765-43210"))
        assertEquals("919876543210", ContactPhoneMath.toWhatsAppDigits("+91 98765-43210", "IN"))
        assertEquals("919876543210", ContactPhoneMath.toWhatsAppDigits("09876543210", "IN"))
        assertEquals("15551234567", ContactPhoneMath.toWhatsAppDigits("(555) 123-4567", "US"))

        val exact = ContactPhoneMath.scoreContactMatch("Rahul Sharma", "Rahul Sharma")
        val prefix = ContactPhoneMath.scoreContactMatch("Rahul Sharma", "Rahul")
        val noMatch = ContactPhoneMath.scoreContactMatch("Priya Nair", "Rahul")
        assertEquals(100, exact)
        assertTrue(prefix in 70..90)
        assertEquals(0, noMatch)
    }

    @Test
    fun `WakePhraseMath extracts commands accurately and enforces word boundaries`() {
        val withCmd = WakePhraseMath.extractCommandAfterWakePhrase("Hey Levi call Mom")
        assertTrue(withCmd.matchedWakePhrase)
        assertEquals("call Mom", withCmd.commandText)

        val wakeOnly = WakePhraseMath.extractCommandAfterWakePhrase("Hey Levi")
        assertTrue(wakeOnly.matchedWakePhrase)
        assertEquals("", wakeOnly.commandText)

        val okLevi = WakePhraseMath.extractCommandAfterWakePhrase("ok levi, scroll down")
        assertTrue(okLevi.matchedWakePhrase)
        assertEquals("scroll down", okLevi.commandText)

        val custom = WakePhraseMath.extractCommandAfterWakePhrase("Computer take screenshot", "Computer")
        assertTrue(custom.matchedWakePhrase)
        assertEquals("take screenshot", custom.commandText)

        val falsePositive = WakePhraseMath.extractCommandAfterWakePhrase("This will alleviate the issue")
        assertFalse(falsePositive.matchedWakePhrase)
    }

    @Test
    fun `touch control voice commands route locally for navigation gestures tap type and unlock`() {
        val ai = LeviAiService()

        val scrollDown = ai.tryLocalCommandMatch("Hey Levi scroll down", "Hey Levi")
        assertTrue(scrollDown is LeviCommandIntent.TouchControl)
        assertEquals(TouchActionType.SCROLL_DOWN, (scrollDown as LeviCommandIntent.TouchControl).action)

        val goBack = ai.tryLocalCommandMatch("go back", "Hey Levi")
        assertTrue(goBack is LeviCommandIntent.TouchControl)
        assertEquals(TouchActionType.BACK, (goBack as LeviCommandIntent.TouchControl).action)

        val goHome = ai.tryLocalCommandMatch("go home", "Hey Levi")
        assertTrue(goHome is LeviCommandIntent.TouchControl)
        assertEquals(TouchActionType.HOME, (goHome as LeviCommandIntent.TouchControl).action)

        val screenshot = ai.tryLocalCommandMatch("take screenshot", "Hey Levi")
        assertTrue(screenshot is LeviCommandIntent.TouchControl)
        assertEquals(TouchActionType.SCREENSHOT, (screenshot as LeviCommandIntent.TouchControl).action)

        val tapBtn = ai.tryLocalCommandMatch("tap Send", "Hey Levi")
        assertTrue(tapBtn is LeviCommandIntent.TouchControl)
        assertEquals(TouchActionType.TAP_ELEMENT, (tapBtn as LeviCommandIntent.TouchControl).action)
        assertEquals("Send", tapBtn.targetText)

        val typeTxt = ai.tryLocalCommandMatch("type hello world", "Hey Levi")
        assertTrue(typeTxt is LeviCommandIntent.TouchControl)
        assertEquals(TouchActionType.TYPE_TEXT, (typeTxt as LeviCommandIntent.TouchControl).action)
        assertEquals("hello world", typeTxt.targetText)

        val unlock = ai.tryLocalCommandMatch("unlock phone", "Hey Levi")
        assertTrue(unlock is LeviCommandIntent.TouchControl)
        assertEquals(TouchActionType.UNLOCK_PROMPT, (unlock as LeviCommandIntent.TouchControl).action)
    }

    @Test
    fun `ContactPhoneMath supports phonetic and fuzzy contact name matching`() {
        val exact = ContactPhoneMath.scoreContactMatch("Prasanth Kumar", "Prasanth")
        val phonetic = ContactPhoneMath.scoreContactMatch("Prashanth Kumar", "Prasanth")
        val fuzzy = ContactPhoneMath.scoreContactMatch("Karthik", "Kartik")
        assertTrue(exact >= 75)
        assertTrue("Expected phonetic match > 0, was $phonetic", phonetic >= 46)
        assertTrue("Expected fuzzy match > 0, was $fuzzy", fuzzy >= 46)
    }

    @Test
    fun `call answer, end call, mute reel, read screen, file search, studio media, and blind tamil assist route locally`() {
        val ai = LeviAiService()

        val pickCall = ai.tryLocalCommandMatch("pick the call", "Hey Levi")
        assertTrue(pickCall is LeviCommandIntent.PhoneCallControl)
        assertTrue((pickCall as LeviCommandIntent.PhoneCallControl).answerCall)

        val endCall = ai.tryLocalCommandMatch("end the call", "Hey Levi")
        assertTrue(endCall is LeviCommandIntent.PhoneCallControl)
        assertFalse((endCall as LeviCommandIntent.PhoneCallControl).answerCall)

        val muteReel = ai.tryLocalCommandMatch("mute facebook reel audio", "Hey Levi")
        assertTrue(muteReel is LeviCommandIntent.MuteMedia)
        assertFalse((muteReel as LeviCommandIntent.MuteMedia).unmute)

        val unmute = ai.tryLocalCommandMatch("unmute audio", "Hey Levi")
        assertTrue(unmute is LeviCommandIntent.MuteMedia)
        assertTrue((unmute as LeviCommandIntent.MuteMedia).unmute)

        val readPage = ai.tryLocalCommandMatch("read this page", "Hey Levi")
        assertTrue(readPage is LeviCommandIntent.ReadScreen)

        val findFile = ai.tryLocalCommandMatch("find resume pdf", "Hey Levi")
        assertTrue(findFile is LeviCommandIntent.SearchFiles)
        assertTrue((findFile as LeviCommandIntent.SearchFiles).query.contains("resume"))

        val sendFile = ai.tryLocalCommandMatch("send invoice pdf to Mom on whatsapp saying check this", "Hey Levi")
        assertTrue(sendFile is LeviCommandIntent.SearchFiles)
        assertEquals("Mom", (sendFile as LeviCommandIntent.SearchFiles).sendRecipient)
        assertEquals("check this", sendFile.sendMessage)

        val genImg = ai.tryLocalCommandMatch("generate image of sunrise over mountains", "Hey Levi")
        assertTrue(genImg is LeviCommandIntent.GenerateMedia)
        assertFalse((genImg as LeviCommandIntent.GenerateMedia).isVideo)
        assertTrue(genImg.prompt.contains("sunrise"))

        val genVid = ai.tryLocalCommandMatch("create video of ocean waves", "Hey Levi")
        assertTrue(genVid is LeviCommandIntent.GenerateMedia)
        assertTrue((genVid as LeviCommandIntent.GenerateMedia).isVideo)

        val blindKitchen = ai.tryLocalCommandMatch("i want go kitchen", "Hey Levi")
        assertTrue(blindKitchen is LeviCommandIntent.BlindAssistCommand)
        assertTrue((blindKitchen as LeviCommandIntent.BlindAssistCommand).start)
        assertEquals("kitchen", blindKitchen.destination)

        val blindStop = ai.tryLocalCommandMatch("stop blind assist", "Hey Levi")
        assertTrue(blindStop is LeviCommandIntent.BlindAssistCommand)
        assertFalse((blindStop as LeviCommandIntent.BlindAssistCommand).start)
    }

    @Test
    fun `daily schedule defaults to opt-in off and recalculates tablet times when meal anchor changes`() {
        val defaultCfg = DailyScheduleConfig()
        assertFalse("Daily schedule must be strictly opt-in (disabled by default)", defaultCfg.isEnabled)
        assertFalse(defaultCfg.tamilEnabled)

        val tablet = DailyScheduleItem(
            id = "tab_dolo",
            title = "Dolo 650",
            kind = DailyScheduleKind.TABLET,
            anchor = MealAnchor.AFTER_BREAKFAST,
            offsetMinutes = 20
        )
        val beforeShift = DailyScheduleConfig(isEnabled = true, breakfastMinutes = 8 * 60, items = listOf(tablet))
        assertEquals(8 * 60 + 20, DailyScheduleMath.resolveTriggerMinutes(tablet, beforeShift))

        // Shifting breakfast to 8:45 AM automatically moves After-Breakfast +20m tablet to 9:05 AM
        val afterShift = beforeShift.copy(breakfastMinutes = 8 * 60 + 45)
        assertEquals(9 * 60 + 5, DailyScheduleMath.resolveTriggerMinutes(tablet, afterShift))

        // Midnight wrap-around (e.g., 11:50 PM + 25m = 00:15 AM)
        val lateTablet = tablet.copy(anchor = MealAnchor.AFTER_DINNER, offsetMinutes = 25)
        val lateDinnerCfg = DailyScheduleConfig(isEnabled = true, dinnerMinutes = 23 * 60 + 50, items = listOf(lateTablet))
        assertEquals(15, DailyScheduleMath.resolveTriggerMinutes(lateTablet, lateDinnerCfg))

        // Next trigger epoch is strictly after `now`
        val tz = TimeZone.getTimeZone("Asia/Kolkata")
        val now = 1_760_000_000_000L
        val nextTrigger = DailyScheduleMath.computeNextTriggerEpochMillis(9 * 60 + 5, nowMillis = now, timeZone = tz)
        assertTrue(nextTrigger > now + 1000L)
    }

    @Test
    fun `daily schedule alert speech formats real phone clock in English and spoken Tamil`() {
        val tz = TimeZone.getTimeZone("Asia/Kolkata")
        val now = 1_760_000_000_000L
        val breakfast = DailyScheduleItem(
            id = "meal_breakfast",
            title = "Breakfast",
            kind = DailyScheduleKind.MEAL
        )
        val englishAlert = DailyScheduleMath.formatAlertSpeech(breakfast, nowMillis = now, isTamil = false, timeZone = tz)
        assertTrue(englishAlert.startsWith("Sir, you need to eat breakfast in time. The time is now "))

        val tamilAlert = DailyScheduleMath.formatAlertSpeech(breakfast, nowMillis = now, isTamil = true, timeZone = tz)
        assertTrue(tamilAlert.startsWith("சார், இப்போ போன்ல நேரம் "))
        assertTrue(tamilAlert.contains("காலை சாப்பாடு"))
    }

    @Test
    fun `product research and daily meal or tablet routine commands route locally`() {
        val ai = LeviAiService()

        val productScan = ai.tryLocalCommandMatch("Hey Levi analysis the product", "Hey Levi")
        assertTrue(productScan is LeviCommandIntent.AnalyzeProduct)
        assertTrue((productScan as LeviCommandIntent.AnalyzeProduct).useLiveCamera)
        assertFalse(productScan.inTamil)

        val tabletTamil = ai.tryLocalCommandMatch("search this tablet Dolo 650 in tamil", "Hey Levi")
        assertTrue(tabletTamil is LeviCommandIntent.AnalyzeProduct)
        assertEquals("Dolo 650", (tabletTamil as LeviCommandIntent.AnalyzeProduct).queryHint)
        assertTrue(tabletTamil.inTamil)

        val enableDaily = ai.tryLocalCommandMatch("enable daily schedule", "Hey Levi")
        assertTrue(enableDaily is LeviCommandIntent.ManageDailyRoutine)
        assertEquals(DailyRoutineVoiceAction.ENABLE, (enableDaily as LeviCommandIntent.ManageDailyRoutine).action)

        val disableDaily = ai.tryLocalCommandMatch("disable daily routine", "Hey Levi")
        assertTrue(disableDaily is LeviCommandIntent.ManageDailyRoutine)
        assertEquals(DailyRoutineVoiceAction.DISABLE, (disableDaily as LeviCommandIntent.ManageDailyRoutine).action)

        val addTablet = ai.tryLocalCommandMatch("take Dolo 650 tablet 20 mins after breakfast", "Hey Levi")
        assertTrue(addTablet is LeviCommandIntent.ManageDailyRoutine)
        val parsedTablet = addTablet as LeviCommandIntent.ManageDailyRoutine
        assertEquals(DailyRoutineVoiceAction.ADD_OR_UPDATE, parsedTablet.action)
        assertEquals("Dolo 650", parsedTablet.itemTitle)
        assertEquals(MealAnchor.AFTER_BREAKFAST, parsedTablet.anchor)
        assertEquals(20, parsedTablet.offsetMinutes)
        assertEquals(DailyScheduleKind.TABLET, parsedTablet.kind)

        val setBreakfast = ai.tryLocalCommandMatch("set breakfast time to 8:30 am", "Hey Levi")
        assertTrue(setBreakfast is LeviCommandIntent.ManageDailyRoutine)
        val parsedMeal = setBreakfast as LeviCommandIntent.ManageDailyRoutine
        assertEquals(DailyRoutineVoiceAction.SET_MEAL_TIME, parsedMeal.action)
        assertEquals("Breakfast", parsedMeal.itemTitle)
        assertEquals(8, parsedMeal.fixedHour)
        assertEquals(30, parsedMeal.fixedMinute)

        val tamilRoutine = ai.tryLocalCommandMatch("turn on tamil routine", "Hey Levi")
        assertTrue(tamilRoutine is LeviCommandIntent.ManageDailyRoutine)
        assertEquals(DailyRoutineVoiceAction.SET_TAMIL, (tamilRoutine as LeviCommandIntent.ManageDailyRoutine).action)
        assertEquals(true, tamilRoutine.tamilToggle)

        val stillChat = ai.tryLocalCommandMatch("what is a good pasta recipe for dinner", "Hey Levi")
        assertNull(stillChat)
    }

    @Test
    fun `token and App Check error classifier matches 403 or expired tokens and formats helpful recovery message`() {
        val appCheckErr = IllegalStateException("HTTP 403: Firebase App Check token is invalid or attestation failed")
        val authExpiredErr = IllegalStateException("FirebaseAuthInvalidUserException: The user's credential is no longer valid")
        val genericErr = IllegalStateException("Socket closed unexpectedly")

        assertTrue(LeviAiService.isTokenOrAppCheckError(appCheckErr))
        assertTrue(LeviAiService.isTokenOrAppCheckError(authExpiredErr))
        assertFalse(LeviAiService.isTokenOrAppCheckError(genericErr))

        val formattedAppCheck = LeviAiService.formatFriendlyAiError(appCheckErr)
        assertTrue(formattedAppCheck.contains("App Check", ignoreCase = true))
        assertTrue(formattedAppCheck.contains("Verify & Refresh Firebase Tokens", ignoreCase = true))

        val quotaErr = IllegalStateException("Quota exceeded for metric generate_content_free_tier_requests")
        val formattedQuota = LeviAiService.formatFriendlyAiError(quotaErr)
        assertTrue(formattedQuota.contains("10,000+", ignoreCase = true))
    }

    @Test
    fun `AppUpdateEvaluator detects newer server releases, enforces HTTPS URLs, and gates publisher permissions`() {
        val release = AppReleaseConfig(
            id = "release",
            maintainerUid = "owner_uid",
            latestVersionCode = 11L,
            minSupportedVersionCode = 9L,
            latestVersionName = "2.0",
            releaseNotes = "New server voice & update features.",
            updateUrl = "https://ais-pre-q3rcqeafgmuy2vj43x2bqo-157209128378.asia-east1.run.app",
            serverOnline = true,
            serverBanner = "v2.0 Live",
            forceUpdate = false
        )

        // Older build v8 (below minSupportedVersionCode 9) sees both updateAvailable and forceUpdateRequired
        val oldUserStatus = AppUpdateEvaluator.evaluate(
            installedVersionCode = 8,
            installedVersionName = "1.7",
            config = release,
            currentUid = "new_user_uid",
            currentEmail = "newuser@example.com"
        )
        assertTrue(oldUserStatus.serverConnected)
        assertTrue(oldUserStatus.updateAvailable)
        assertTrue(oldUserStatus.forceUpdateRequired)
        assertFalse(oldUserStatus.canPublishRelease)

        // Current build v9 sees optional update to v11 (not forced) and verified maintainer email can publish
        val maintainerStatus = AppUpdateEvaluator.evaluate(
            installedVersionCode = 9,
            installedVersionName = "1.8",
            config = release,
            currentUid = "different_uid",
            currentEmail = AppUpdateEvaluator.MAINTAINER_EMAIL
        )
        assertTrue(maintainerStatus.updateAvailable)
        assertFalse(maintainerStatus.forceUpdateRequired)
        assertTrue(maintainerStatus.canPublishRelease)

        // Up-to-date build v11 has updateAvailable == false
        val latestStatus = AppUpdateEvaluator.evaluate(
            installedVersionCode = 11,
            installedVersionName = "2.0",
            config = release,
            currentUid = "owner_uid",
            currentEmail = "other@example.com"
        )
        assertFalse(latestStatus.updateAvailable)
        assertFalse(latestStatus.forceUpdateRequired)
        assertTrue(latestStatus.canPublishRelease)

        // Non-HTTPS URLs fall back cleanly to safe HTTPS URL
        assertEquals(
            AppUpdateEvaluator.DEFAULT_UPDATE_URL,
            AppUpdateEvaluator.sanitizeHttpsUrl("http://insecure.example.com/app.apk")
        )
        assertEquals(
            AppUpdateEvaluator.DEFAULT_UPDATE_URL,
            AppUpdateEvaluator.sanitizeHttpsUrl("javascript:alert(1)")
        )
    }

    @Test
    fun `model standardization uses Gemini 4 single-model pipeline and Gemini 4 Firebase token diagnostics`() {
        assertEquals("gemini-4-hydrogen", LeviAiService.PRIMARY_MODEL)
        assertEquals("gemini-4-argon", LeviAiService.SECONDARY_MODEL)
        assertEquals("gemini-4-neon", LeviAiService.FALLBACK_CHAT_MODEL)
        assertEquals("gemini-4-hydrogen", LeviAiService.VOICE_MODEL)
        assertEquals("gemini-4-hydrogen", LeviAiService.CHAT_MODEL)
        assertEquals("gemini-4-hydrogen", LeviAiService.TRANSCRIBE_MODEL)
        assertEquals("gemini-4-hydrogen", com.example.voice.RealTimeVoiceEngine.SINGLE_VOICE_MODEL)
        assertEquals("gemini-4-hydrogen", MediaStudioService.IMAGE_HYDROGEN_MODEL)
        assertEquals("gemini-4-hydrogen", MediaStudioService.STORYBOARD_MODEL)
        assertEquals("gemini-4-argon", MediaStudioService.SECONDARY_STORYBOARD_MODEL)
        assertEquals("gemini-4-neon", MediaStudioService.FALLBACK_STORYBOARD_MODEL)

        val tokenDefaults = com.example.firebase.FirebaseTokenDiagnostics()
        assertEquals("gemini-4-hydrogen", tokenDefaults.gemini4Model)
        assertEquals(com.example.firebase.GEMINI_4_TOKEN_MODEL, tokenDefaults.gemini4Model)

        assertTrue(LeviAiService.isRecoverableModelFallbackError(IllegalStateException("HTTP 400: Requested modality IMAGE is not supported")))
        assertTrue(LeviAiService.isRecoverableModelFallbackError(IllegalStateException("HTTP 404: Model gemini-4-hydrogen not found")))
        assertTrue(LeviAiService.isRecoverableModelFallbackError(IllegalStateException("Quota exceeded for metric free_tier_requests")))
        assertFalse(LeviAiService.isRecoverableModelFallbackError(IllegalStateException("Network socket closed")))

        val ai = LeviAiService()
        listOf("stop guidance", "stop surroundings", "stop video call", "நிறுத்து").forEach { phrase ->
            val cmd = ai.tryLocalCommandMatch(phrase, "Hey Levi")
            assertTrue("Expected BlindAssistCommand stop for '$phrase'", cmd is LeviCommandIntent.BlindAssistCommand)
            assertFalse((cmd as LeviCommandIntent.BlindAssistCommand).start)
        }
    }

    @Test
    fun `spotify and amazon music mood-language routing, clarification, and playback controls work offline`() {
        val ai = LeviAiService()

        // Selecting Spotify / Amazon Music without specifying song or mood triggers clarification
        val openSpotify = ai.tryLocalCommandMatch("Hey Levi open spotify", "Hey Levi")
        assertTrue(openSpotify is LeviCommandIntent.PlayMusic)
        assertEquals(com.example.voice.MusicProvider.SPOTIFY, (openSpotify as LeviCommandIntent.PlayMusic).provider)
        assertTrue(openSpotify.needsClarification)

        val playAmazonGeneric = ai.tryLocalCommandMatch("play song on amazon music", "Hey Levi")
        assertTrue(playAmazonGeneric is LeviCommandIntent.PlayMusic)
        assertEquals(com.example.voice.MusicProvider.AMAZON_MUSIC, (playAmazonGeneric as LeviCommandIntent.PlayMusic).provider)
        assertTrue(playAmazonGeneric.needsClarification)

        // Mood + language routing (Tamil -> Tamil, English -> English)
        val tamilHappySpotify = ai.tryLocalCommandMatch("play happy tamil song on spotify", "Hey Levi")
        assertTrue(tamilHappySpotify is LeviCommandIntent.PlayMusic)
        val parsedTamil = tamilHappySpotify as LeviCommandIntent.PlayMusic
        assertEquals(com.example.voice.MusicProvider.SPOTIFY, parsedTamil.provider)
        assertEquals("Tamil", parsedTamil.languageHint)
        assertEquals("happy", parsedTamil.moodHint)
        assertFalse(parsedTamil.needsClarification)

        val englishCalmAmazon = ai.tryLocalCommandMatch("play calm english music on amazon music", "Hey Levi")
        assertTrue(englishCalmAmazon is LeviCommandIntent.PlayMusic)
        val parsedEnglish = englishCalmAmazon as LeviCommandIntent.PlayMusic
        assertEquals(com.example.voice.MusicProvider.AMAZON_MUSIC, parsedEnglish.provider)
        assertEquals("English", parsedEnglish.languageHint)
        assertEquals("calm", parsedEnglish.moodHint)
        assertFalse(parsedEnglish.needsClarification)

        // Media playback controls
        val pauseMusic = ai.tryLocalCommandMatch("pause music", "Hey Levi")
        assertTrue(pauseMusic is LeviCommandIntent.ControlMediaPlayback)
        assertEquals(com.example.voice.MusicPlaybackAction.PAUSE, (pauseMusic as LeviCommandIntent.ControlMediaPlayback).action)

        val nextSong = ai.tryLocalCommandMatch("next song", "Hey Levi")
        assertTrue(nextSong is LeviCommandIntent.ControlMediaPlayback)
        assertEquals(com.example.voice.MusicPlaybackAction.NEXT, (nextSong as LeviCommandIntent.ControlMediaPlayback).action)

        val prevTrack = ai.tryLocalCommandMatch("previous track", "Hey Levi")
        assertTrue(prevTrack is LeviCommandIntent.ControlMediaPlayback)
        assertEquals(com.example.voice.MusicPlaybackAction.PREVIOUS, (prevTrack as LeviCommandIntent.ControlMediaPlayback).action)

        // Blindness Guidance / Gemini Video Call AI triggers
        val videoCall = ai.tryLocalCommandMatch("open video call", "Hey Levi")
        assertTrue(videoCall is LeviCommandIntent.BlindAssistCommand)
        assertTrue((videoCall as LeviCommandIntent.BlindAssistCommand).start)
        assertTrue(videoCall.preferVideoCallUi)

        val whatDoYouSee = ai.tryLocalCommandMatch("what do you see", "Hey Levi")
        assertTrue(whatDoYouSee is LeviCommandIntent.BlindAssistCommand)
        assertTrue((whatDoYouSee as LeviCommandIntent.BlindAssistCommand).start)
        assertTrue(whatDoYouSee.preferVideoCallUi)
    }
}
