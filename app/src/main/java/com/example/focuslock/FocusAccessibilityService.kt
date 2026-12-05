package com.example.focuslock

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

class FocusAccessibilityService : AccessibilityService() {

    private var lastLaunchTime = 0L
    private var lastScanTime = 0L
    private var lastNotifEnsureTime = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        val pkgName = event.packageName?.toString() ?: return
        if (pkgName == packageName) return

        if (pkgName != "com.android.systemui" && FocusStateManager.isRunning(this)) {
            val now = System.currentTimeMillis()
            if (now - lastNotifEnsureTime >= 1500L) {
                lastNotifEnsureTime = now
                try {
                    if (!FocusAppLifecycle.isInsideApp(this) && !FocusTimerService.isNotificationShowing(this)) {
                        FocusTimerService.ensureForegroundVisible(this)
                    }
                } catch (_: Throwable) {}
            }
        }

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val reason = FocusStateManager.checkAppBlockReason(this, pkgName)
            if (reason != null) {
                triggerBlockScreen(pkgName, reasonCode = reason, labelOverride = pkgName)
                return
            }
        }

        val checkPorn = FocusStateManager.isPornBlockerEnabled(this)
        val blockedSites = FocusStateManager.getActiveBlockedWebsites(this)
        if ((checkPorn || blockedSites.isNotEmpty()) && PornBlocker.isBrowserOrSearchApp(pkgName)) {
            val now = System.currentTimeMillis()
            if (now - lastScanTime < 350L) return
            lastScanTime = now

            val (pornHit, siteHit) = PornBlocker.scanBrowserWindow(rootInActiveWindow, checkPorn, blockedSites)
            if (pornHit) {
                performGlobalAction(GLOBAL_ACTION_HOME)
                triggerBlockScreen(pkgName, reasonCode = "ADULT_CONTENT", labelOverride = pkgName)
            } else if (siteHit != null) {
                performGlobalAction(GLOBAL_ACTION_HOME)
                triggerBlockScreen(
                    pkgName,
                    reasonCode = "WEBSITE_BLOCK",
                    labelOverride = siteHit,
                    logTitle = siteHit
                )
            }
        }
    }

    private fun triggerBlockScreen(
        pkgName: String,
        reasonCode: String,
        labelOverride: String,
        logTitle: String? = null
    ) {
        val now = System.currentTimeMillis()
        if (now - lastLaunchTime < 650L) return
        lastLaunchTime = now

        FocusStateManager.incrementBlockedAttempts(this)
        FocusStateManager.setLastBlockInfo(this, labelOverride, reasonCode)
        FocusStateManager.addBlockLog(this, pkgName, reasonCode, logTitle)

        val blockIntent = Intent(this, BlockedActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        startActivity(blockIntent)
    }

    override fun onInterrupt() {}
}
