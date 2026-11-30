package com.example.voice

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

enum class TouchActionType(val label: String) {
    BACK("Go Back"),
    HOME("Go Home"),
    RECENTS("Recent Apps"),
    NOTIFICATIONS("Notifications"),
    QUICK_SETTINGS("Quick Settings"),
    SCREENSHOT("Take Screenshot"),
    SCROLL_DOWN("Scroll Down"),
    SCROLL_UP("Scroll Up"),
    SWIPE_LEFT("Swipe Left"),
    SWIPE_RIGHT("Swipe Right"),
    TAP_ELEMENT("Tap Element"),
    TYPE_TEXT("Type Text"),
    UNLOCK_PROMPT("Wake & Unlock Prompt")
}

data class ScreenReadingResult(
    val packageName: String,
    val visibleText: String
)

class LeviAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "LeviTouchService"
        private var instanceRef: WeakReference<LeviAccessibilityService>? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun executeTouchAction(action: TouchActionType, argument: String? = null): AutomationExecResult {
            val service = instanceRef?.get()
                ?: return AutomationExecResult(
                    launchedSystemIntent = false,
                    summary = "Enable \"Levi AI Voice Touch Control\" in Accessibility Settings to control taps, swipes, and buttons by voice."
                )

            return when (action) {
                TouchActionType.BACK -> {
                    val ok = service.performGlobalAction(GLOBAL_ACTION_BACK)
                    AutomationExecResult(false, if (ok) "Navigated back." else "Could not go back.")
                }
                TouchActionType.HOME -> {
                    val ok = service.performGlobalAction(GLOBAL_ACTION_HOME)
                    AutomationExecResult(false, if (ok) "Returned to Home screen." else "Could not open Home screen.")
                }
                TouchActionType.RECENTS -> {
                    val ok = service.performGlobalAction(GLOBAL_ACTION_RECENTS)
                    AutomationExecResult(false, if (ok) "Opened recent apps." else "Could not open recent apps.")
                }
                TouchActionType.NOTIFICATIONS -> {
                    val ok = service.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                    AutomationExecResult(false, if (ok) "Opened notifications shade." else "Could not open notifications.")
                }
                TouchActionType.QUICK_SETTINGS -> {
                    val ok = service.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                    AutomationExecResult(false, if (ok) "Opened Quick Settings." else "Could not open Quick Settings.")
                }
                TouchActionType.SCREENSHOT -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val ok = service.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                        AutomationExecResult(false, if (ok) "Captured screenshot." else "Screenshot failed.")
                    } else {
                        AutomationExecResult(false, "Voice screenshot requires Android 9 or higher.")
                    }
                }
                TouchActionType.SCROLL_DOWN -> {
                    val ok = service.dispatchDirectionalSwipe(SwipeDir.SCROLL_DOWN)
                    AutomationExecResult(false, if (ok) "Scrolled down." else "Could not scroll down.")
                }
                TouchActionType.SCROLL_UP -> {
                    val ok = service.dispatchDirectionalSwipe(SwipeDir.SCROLL_UP)
                    AutomationExecResult(false, if (ok) "Scrolled up." else "Could not scroll up.")
                }
                TouchActionType.SWIPE_LEFT -> {
                    val ok = service.dispatchDirectionalSwipe(SwipeDir.SWIPE_LEFT)
                    AutomationExecResult(false, if (ok) "Swiped left." else "Could not swipe left.")
                }
                TouchActionType.SWIPE_RIGHT -> {
                    val ok = service.dispatchDirectionalSwipe(SwipeDir.SWIPE_RIGHT)
                    AutomationExecResult(false, if (ok) "Swiped right." else "Could not swipe right.")
                }
                TouchActionType.TAP_ELEMENT -> {
                    val query = argument?.trim().orEmpty()
                    if (query.isBlank()) {
                        AutomationExecResult(false, "Tell me which button or text on screen to tap.")
                    } else {
                        service.tapVisibleElement(query)
                    }
                }
                TouchActionType.TYPE_TEXT -> {
                    val text = argument?.trim().orEmpty()
                    if (text.isBlank()) {
                        AutomationExecResult(false, "Tell me what text to type.")
                    } else {
                        service.typeIntoFocusedInput(text)
                    }
                }
                TouchActionType.UNLOCK_PROMPT -> {
                    AutomationExecResult(
                        launchedSystemIntent = false,
                        summary = "For Android security, say your command with the screen off or locked and Levi will wake the screen, open the Fingerprint/PIN prompt, and run the task immediately after unlock."
                    )
                }
            }
        }

        /**
         * Captures visible non-password text from the active window ONLY when the user explicitly
         * asks Levi to read or understand the screen. Never stores or inspects password fields.
         */
        fun captureVisibleScreenSummary(): ScreenReadingResult? {
            val service = instanceRef?.get() ?: return null
            val root = service.rootInActiveWindow ?: return null
            val pkg = root.packageName?.toString().orEmpty()
            val lines = LinkedHashSet<String>()
            service.collectVisibleText(root, lines, maxLines = 45)
            val joined = lines.joinToString("\n").take(2600)
            return if (joined.isBlank()) null else ScreenReadingResult(pkg, joined)
        }

        /**
         * Mutes or unmutes active Facebook/Instagram Reel audio via on-screen mute controls first,
         * then reinforces via Android AudioManager media volume control.
         */
        fun muteActiveReelOrMedia(context: Context, unmute: Boolean): AutomationExecResult {
            val service = instanceRef?.get()
            var tappedControl = false
            if (service != null) {
                val root = service.rootInActiveWindow
                if (root != null) {
                    val keywords = if (unmute) {
                        listOf("unmute", "sound on", "audio on", "volume on", "turn on sound")
                    } else {
                        listOf("mute", "sound off", "audio off", "turn off sound", "silence")
                    }
                    for (kw in keywords) {
                        val node = service.findNodeMatching(root, kw)
                        if (node != null && service.clickNodeOrBounds(node)) {
                            tappedControl = true
                            break
                        }
                    }
                }
            }

            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            var adjustedStream = false
            if (audioManager != null) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        audioManager.adjustStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            if (unmute) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE,
                            0
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        audioManager.setStreamMute(AudioManager.STREAM_MUSIC, !unmute)
                    }
                    adjustedStream = true
                }
            }

            return when {
                tappedControl && adjustedStream ->
                    AutomationExecResult(false, if (unmute) "Unmuted reel and media audio." else "Muted reel and media audio.")
                tappedControl ->
                    AutomationExecResult(false, if (unmute) "Unmuted on-screen audio control." else "Muted on-screen reel audio.")
                adjustedStream ->
                    AutomationExecResult(false, if (unmute) "Unmuted media audio." else "Muted media audio.")
                else ->
                    AutomationExecResult(false, "Could not adjust audio on this device.")
            }
        }
    }

    private enum class SwipeDir {
        SCROLL_DOWN, SCROLL_UP, SWIPE_LEFT, SWIPE_RIGHT
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentional no-op: window nodes are inspected strictly on-demand when the user issues a touch/read/mute voice command.
    }

    override fun onInterrupt() {
        _isConnected.value = false
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        _isConnected.value = false
    }

    private fun collectVisibleText(
        node: AccessibilityNodeInfo,
        out: MutableSet<String>,
        maxLines: Int
    ) {
        if (out.size >= maxLines || node.isPassword) return

        val text = node.text?.toString()?.trim().orEmpty()
        if (text.length >= 2) {
            out.add(text)
        } else {
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (desc.length >= 2) {
                out.add(desc)
            }
        }

        for (i in 0 until node.childCount) {
            if (out.size >= maxLines) break
            val child = node.getChild(i) ?: continue
            collectVisibleText(child, out, maxLines)
        }
    }

    private fun dispatchDirectionalSwipe(dir: SwipeDir): Boolean {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat().coerceAtLeast(320f)
        val h = metrics.heightPixels.toFloat().coerceAtLeast(480f)
        val path = Path()
        when (dir) {
            SwipeDir.SCROLL_DOWN -> {
                path.moveTo(w * 0.5f, h * 0.72f)
                path.lineTo(w * 0.5f, h * 0.28f)
            }
            SwipeDir.SCROLL_UP -> {
                path.moveTo(w * 0.5f, h * 0.30f)
                path.lineTo(w * 0.5f, h * 0.74f)
            }
            SwipeDir.SWIPE_LEFT -> {
                path.moveTo(w * 0.82f, h * 0.5f)
                path.lineTo(w * 0.18f, h * 0.5f)
            }
            SwipeDir.SWIPE_RIGHT -> {
                path.moveTo(w * 0.18f, h * 0.5f)
                path.lineTo(w * 0.82f, h * 0.5f)
            }
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun clickNodeOrBounds(match: AccessibilityNodeInfo): Boolean {
        var clickableNode: AccessibilityNodeInfo? = match
        while (clickableNode != null && !clickableNode.isClickable) {
            clickableNode = clickableNode.parent
        }
        if (clickableNode != null && clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        val rect = Rect()
        match.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            val tapPath = Path().apply {
                moveTo(rect.exactCenterX(), rect.exactCenterY())
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(tapPath, 0L, 70L))
                .build()
            return dispatchGesture(gesture, null, null)
        }
        return false
    }

    private fun tapVisibleElement(query: String): AutomationExecResult {
        val root = rootInActiveWindow ?: return AutomationExecResult(false, "No active screen available to tap.")
        val targetLower = query.lowercase()
        val match = findNodeMatching(root, targetLower)
            ?: return AutomationExecResult(false, "I couldn't see \"$query\" on the current screen.")

        return if (clickNodeOrBounds(match)) {
            AutomationExecResult(false, "Tapped \"$query\".")
        } else {
            AutomationExecResult(false, "Found \"$query\", but could not tap it.")
        }
    }

    private fun findNodeMatching(node: AccessibilityNodeInfo, targetLower: String): AccessibilityNodeInfo? {
        if (node.isPassword) return null

        val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
        if (text == targetLower || desc == targetLower ||
            (text.isNotEmpty() && text.contains(targetLower)) ||
            (desc.isNotEmpty() && desc.contains(targetLower))
        ) {
            return node
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNodeMatching(child, targetLower)
            if (found != null) return found
        }
        return null
    }

    private fun typeIntoFocusedInput(text: String): AutomationExecResult {
        val root = rootInActiveWindow ?: return AutomationExecResult(false, "No active screen available for typing.")
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditable(root)
        if (focused == null || focused.isPassword) {
            return AutomationExecResult(false, "Tap a non-password text field first, then ask Levi to type.")
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return AutomationExecResult(
            launchedSystemIntent = false,
            summary = if (ok) "Typed \"$text\"." else "Could not type into that text field."
        )
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isPassword) return null
        if (node.isEditable && node.isEnabled) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFirstEditable(child)
            if (found != null) return found
        }
        return null
    }
}
