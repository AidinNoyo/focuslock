package org.ny.focuslock

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.util.Collections

object FocusAppLifecycle {
    private val resumedUiActivities = Collections.synchronizedSet(HashSet<String>())
    private val handler = Handler(Looper.getMainLooper())
    private var leaveRunnable: Runnable? = null

    private fun isExcludedActivity(activity: Activity): Boolean =
        activity is BlockedActivity || activity is AccountBlockedActivity

    private fun isLoginExemptActivity(activity: Activity): Boolean =
        activity is MainActivity ||
            activity is ProfileActivity ||
            activity is AccountBlockedActivity ||
            activity is BlockedActivity ||
            activity is AlarmActivity

    private fun redirectToMainForLogin(activity: Activity) {
        try {
            val intent = Intent(activity, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            activity.startActivity(intent)
        } catch (_: Exception) {
        }
        activity.finish()
    }

    fun isInsideApp(context: Context): Boolean {
        if (resumedUiActivities.isEmpty()) return false
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) return false
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isKeyguardLocked) return false
        return true
    }

    fun onActivityStarted(activity: Activity) {
        if (activity is AccountBlockedActivity || activity is BlockedActivity) return
        if (AuthApi.isBanned(activity)) {
            AuthApi.openBlockedScreen(activity)
            activity.finish()
            return
        }
        if (!isLoginExemptActivity(activity) && !AuthApi.isLoggedIn(activity)) {
            redirectToMainForLogin(activity)
            return
        }
        cancelLeaveCheck()
    }

    fun onActivityResumed(activity: Activity) {
        if (activity is AccountBlockedActivity || activity is BlockedActivity) return
        if (AuthApi.isBanned(activity)) {
            AuthApi.openBlockedScreen(activity)
            activity.finish()
            return
        }
        if (!isLoginExemptActivity(activity) && !AuthApi.isLoggedIn(activity)) {
            redirectToMainForLogin(activity)
            return
        }
        resumedUiActivities.add(activity.javaClass.name)
        AppUpdateChecker.maybeCheckInBackground(activity.applicationContext)
        CloudSyncManager.maybeSyncOnResume(activity.applicationContext)
        StatsSyncManager.maybeSyncInBackground(activity.applicationContext)
        cancelLeaveCheck()
        if (FocusStateManager.isRunning(activity)) {
            FocusTimerService.syncVisibility(activity.applicationContext)
        }
    }

    fun onActivityPaused(activity: Activity) {
        if (isExcludedActivity(activity)) return
        resumedUiActivities.remove(activity.javaClass.name)
        scheduleLeaveCheck(activity.applicationContext)
    }

    fun onActivityStopped(activity: Activity) {
        if (isExcludedActivity(activity)) return
        if (!isInsideApp(activity) && FocusStateManager.isRunning(activity)) {
            cancelLeaveCheck()
            FocusTimerService.ensureForegroundVisible(activity.applicationContext)
        }
    }

    private fun cancelLeaveCheck() {
        leaveRunnable?.let { handler.removeCallbacks(it) }
        leaveRunnable = null
    }

    private fun scheduleLeaveCheck(appCtx: Context) {
        cancelLeaveCheck()
        val r = Runnable {
            if (!isInsideApp(appCtx) && FocusStateManager.isRunning(appCtx)) {
                FocusTimerService.ensureForegroundVisible(appCtx)
            }
        }
        leaveRunnable = r
        handler.postDelayed(r, 180L)
    }
}

class FocusApplication : Application() {

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (!FocusStateManager.isRunning(context)) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> FocusTimerService.ensureForegroundVisible(context)
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> FocusTimerService.syncVisibility(context)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppUpdateChecker.initNetworkWatcher(this)
        CloudSyncManager.initNetworkWatcher(this)
        StatsSyncManager.initNetworkWatcher(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) = FocusAppLifecycle.onActivityStarted(activity)
            override fun onActivityResumed(activity: Activity) = FocusAppLifecycle.onActivityResumed(activity)
            override fun onActivityPaused(activity: Activity) = FocusAppLifecycle.onActivityPaused(activity)
            override fun onActivityStopped(activity: Activity) = FocusAppLifecycle.onActivityStopped(activity)
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(screenReceiver, filter)
        }
    }
}
